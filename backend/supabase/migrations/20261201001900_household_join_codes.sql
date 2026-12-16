-- ============================================================================
-- ProMoney Management — 1900 family sharing: 6-digit join codes, equal splits,
-- balances and settle-up.
--   * An admin gets a 6-digit code (valid 24 hours, usable by several people,
--     one active code per household; a new code replaces the old one). Anyone
--     signed in can join with it — no email invitation needed.
--   * Guessing is limited: 10 wrong codes per user per hour, then rate_limited.
--   * add_shared_expense() records the expense and splits it equally between the
--     active members in one step, so balances always add up.
--   * household_balances() returns what each member paid, their share and the
--     net (positive = is owed money). settle_household_debt() records a payment
--     from the caller to another member.
--   * Member rows carry the member's display name, so others see real names.
--   * Safe to run again (everything is "if not exists" / "or replace").
-- ============================================================================

create table if not exists public.household_join_codes (
  id           uuid primary key default gen_random_uuid(),
  household_id uuid not null references public.households(id) on delete cascade,
  code         text not null check (code ~ '^[0-9]{6}$'),
  role         public.household_role not null default 'member',
  created_by   uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  expires_at   timestamptz not null default now() + interval '24 hours',
  revoked_at   timestamptz,
  created_at   timestamptz not null default now()
);
-- A code is unique while it is live, so it always points at one household.
create unique index if not exists household_join_codes_live_uq on public.household_join_codes (code) where revoked_at is null;
create index if not exists household_join_codes_household_idx on public.household_join_codes (household_id) where revoked_at is null;

alter table public.household_join_codes enable row level security;
-- Only the household's admins can see its code. Codes are created and used only through the functions below.
drop policy if exists household_join_codes_admin_select on public.household_join_codes;
create policy household_join_codes_admin_select on public.household_join_codes for select to authenticated
  using (private.has_household_role(household_id, array['admin']::public.household_role[]));
revoke all on public.household_join_codes from anon, authenticated;
grant select on public.household_join_codes to authenticated;

create table if not exists private.household_join_attempts (
  user_id      uuid not null,
  attempted_at timestamptz not null default now()
);
create index if not exists household_join_attempts_idx on private.household_join_attempts (user_id, attempted_at);
revoke all on private.household_join_attempts from public, anon, authenticated;

-- ---------------------------------------------------------------------------
create or replace function public.create_household_join_code(
  p_household_id uuid, p_role public.household_role default 'member')
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_code text;
  v_expires timestamptz;
  v_try int := 0;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if not private.has_household_role(p_household_id, array['admin']::public.household_role[]) then
    raise exception using errcode = 'PM403', message = 'household_permission_denied';
  end if;
  -- One live code per household; expired codes everywhere are retired so their numbers can be reused.
  update public.household_join_codes set revoked_at = now()
   where revoked_at is null and (household_id = p_household_id or expires_at < now());
  loop
    v_code := lpad(((('x' || encode(extensions.gen_random_bytes(4), 'hex'))::bit(32)::bigint) % 1000000)::text, 6, '0');
    exit when not exists (select 1 from public.household_join_codes where code = v_code and revoked_at is null);
    v_try := v_try + 1;
    if v_try > 50 then raise exception using errcode = 'PM503', message = 'code_generation_failed'; end if;
  end loop;
  insert into public.household_join_codes (household_id, code, role, created_by)
  values (p_household_id, v_code, p_role, auth.uid())
  returning expires_at into v_expires;
  return jsonb_build_object('code', v_code, 'expires_at', v_expires, 'role', p_role);
end $$;

create or replace function public.revoke_household_join_code(p_household_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
begin
  if not private.has_household_role(p_household_id, array['admin']::public.household_role[]) then
    raise exception using errcode = 'PM403', message = 'household_permission_denied';
  end if;
  update public.household_join_codes set revoked_at = now() where household_id = p_household_id and revoked_at is null;
end $$;

-- Returns the household id, or NULL when the code is wrong or expired (the failed
-- attempt is recorded, so it counts towards the limit even though nothing is raised).
create or replace function public.join_household_with_code(p_code text)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := auth.uid();
  v_code text := regexp_replace(coalesce(p_code, ''), '\D', '', 'g');
  v public.household_join_codes;
  v_name text;
begin
  if v_uid is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if (select count(*) from private.household_join_attempts
       where user_id = v_uid and attempted_at > now() - interval '1 hour') >= 10 then
    raise exception using errcode = 'PM429', message = 'rate_limited';
  end if;
  select * into v from public.household_join_codes
   where code = v_code and revoked_at is null and expires_at > now();
  if not found then
    insert into private.household_join_attempts (user_id) values (v_uid);
    return null;
  end if;
  select display_name into v_name from public.profiles where id = v_uid;

  perform private.begin_internal_op();
  insert into public.household_members (household_id, user_id, role, invited_by, display_name)
  values (v.household_id, v_uid, v.role, v.created_by, v_name)
  on conflict (household_id, user_id) do update
    set role = case when public.household_members.status = 'active' then public.household_members.role else excluded.role end,
        status = 'active', left_at = null,
        joined_at = case when public.household_members.status = 'active' then public.household_members.joined_at else now() end,
        display_name = coalesce(excluded.display_name, public.household_members.display_name);
  perform private.end_internal_op();
  return v.household_id;
end $$;

-- ---------------------------------------------------------------------------
-- Member names: filled from the profile when someone creates, joins or accepts.
create or replace function private.tg_household_created()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  insert into public.household_members (household_id, user_id, role, invited_by, display_name)
  values (new.id, new.created_by, 'admin', new.created_by,
          (select display_name from public.profiles where id = new.created_by));
  return null;
end $$;

create or replace function private.tg_member_display_name()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if new.display_name is null then
    new.display_name := (select display_name from public.profiles where id = new.user_id);
  end if;
  return new;
end $$;
drop trigger if exists tg_05_display_name on public.household_members;
create trigger tg_05_display_name before insert on public.household_members
  for each row execute function private.tg_member_display_name();

update public.household_members m set display_name = p.display_name
  from public.profiles p where p.id = m.user_id and m.display_name is null and p.display_name is not null;

-- ---------------------------------------------------------------------------
-- Shared expense + equal split in one step. 'pooled' = paid from a common pot (no shares).
create or replace function public.add_shared_expense(
  p_household_id uuid, p_description text, p_amount numeric, p_currency text, p_date date,
  p_split text default 'equal', p_id uuid default null)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
  v_id uuid := coalesce(p_id, gen_random_uuid());
  v_members uuid[];
  v_n int;
  v_minor int;
  v_each numeric;
  v_rest numeric;
  i int;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if not private.has_household_role(p_household_id, array['admin','member']::public.household_role[]) then
    raise exception using errcode = 'PM403', message = 'household_permission_denied';
  end if;
  if p_amount is null or p_amount <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if exists (select 1 from public.shared_expenses where id = v_id) then return v_id; end if;   -- idempotent replay

  insert into public.shared_expenses (id, household_id, created_by, paid_by, entry_type, description, amount, currency_code, expense_date, split_method)
  values (v_id, p_household_id, auth.uid(), auth.uid(), 'expense', p_description, p_amount, upper(p_currency), p_date,
          case when p_split = 'pooled' then 'pooled' else 'equal' end);

  if p_split <> 'pooled' then
    select array_agg(user_id order by joined_at, user_id) into v_members
      from public.household_members
     where household_id = p_household_id and status = 'active' and deleted_at is null;
    v_n := coalesce(array_length(v_members, 1), 0);
    if v_n > 0 then
      select minor_units into v_minor from public.currencies where code = upper(p_currency);
      v_each := trunc(p_amount / v_n, coalesce(v_minor, 2));
      v_rest := p_amount - v_each * v_n;   -- the leftover cents go to the payer's share
      for i in 1 .. v_n loop
        insert into public.shared_expense_splits (household_id, shared_expense_id, user_id, share_amount)
        values (p_household_id, v_id, v_members[i], v_each + case when v_members[i] = auth.uid() then v_rest else 0 end);
      end loop;
      if not (auth.uid() = any (v_members)) and v_rest <> 0 then
        update public.shared_expense_splits set share_amount = share_amount + v_rest
         where shared_expense_id = v_id and user_id = v_members[1];
      end if;
    end if;
  end if;
  return v_id;
end $$;

-- Per member and currency: paid, share and net (positive = the household owes them).
create or replace function public.household_balances(p_household_id uuid)
returns table (user_id uuid, display_name text, currency_code text, paid numeric, share numeric, net numeric)
language sql stable security definer set search_path = '' as $$
  with ok as (select private.is_household_member(p_household_id) as yes),
  ex as (
    select e.* from public.shared_expenses e, ok
     where ok.yes and e.household_id = p_household_id and e.deleted_at is null
       and exists (select 1 from public.shared_expense_splits s where s.shared_expense_id = e.id and s.deleted_at is null)
  ),
  paid as (select paid_by as uid, currency_code, sum(amount) as amt from ex group by 1, 2),
  owed as (
    select s.user_id as uid, e.currency_code, sum(s.share_amount) as amt
      from public.shared_expense_splits s join ex e on e.id = s.shared_expense_id
     where s.deleted_at is null group by 1, 2
  ),
  keys as (select uid, currency_code from paid union select uid, currency_code from owed)
  select k.uid, m.display_name, k.currency_code::text,
         coalesce(p.amt, 0), coalesce(o.amt, 0), coalesce(p.amt, 0) - coalesce(o.amt, 0)
    from keys k
    left join paid p on p.uid = k.uid and p.currency_code = k.currency_code
    left join owed o on o.uid = k.uid and o.currency_code = k.currency_code
    left join public.household_members m on m.household_id = p_household_id and m.user_id = k.uid
   order by 6 desc
$$;

-- The caller pays another member back: recorded as a settlement the receiver "owes" in full.
create or replace function public.settle_household_debt(
  p_household_id uuid, p_to_user uuid, p_amount numeric, p_currency text, p_id uuid default null)
returns uuid language plpgsql security definer set search_path = '' as $$
declare v_id uuid := coalesce(p_id, gen_random_uuid());
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if not private.has_household_role(p_household_id, array['admin','member']::public.household_role[]) then
    raise exception using errcode = 'PM403', message = 'household_permission_denied';
  end if;
  if not private.is_active_member(p_household_id, p_to_user) or p_to_user = auth.uid() then
    raise exception using errcode = 'PM422', message = 'split_user_not_member';
  end if;
  if p_amount is null or p_amount <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if exists (select 1 from public.shared_expenses where id = v_id) then return v_id; end if;
  insert into public.shared_expenses (id, household_id, created_by, paid_by, entry_type, description, amount, currency_code, expense_date, split_method)
  values (v_id, p_household_id, auth.uid(), auth.uid(), 'settlement', 'Settlement', p_amount, upper(p_currency), current_date, 'assigned');
  insert into public.shared_expense_splits (household_id, shared_expense_id, user_id, share_amount)
  values (p_household_id, v_id, p_to_user, p_amount);
  return v_id;
end $$;

revoke execute on function public.create_household_join_code(uuid, public.household_role),
                           public.revoke_household_join_code(uuid),
                           public.join_household_with_code(text),
                           public.add_shared_expense(uuid, text, numeric, text, date, text, uuid),
                           public.household_balances(uuid),
                           public.settle_household_debt(uuid, uuid, numeric, text, uuid)
  from public, anon;
grant execute on function public.create_household_join_code(uuid, public.household_role),
                          public.revoke_household_join_code(uuid),
                          public.join_household_with_code(text),
                          public.add_shared_expense(uuid, text, numeric, text, date, text, uuid),
                          public.household_balances(uuid),
                          public.settle_household_debt(uuid, uuid, numeric, text, uuid)
  to authenticated;
