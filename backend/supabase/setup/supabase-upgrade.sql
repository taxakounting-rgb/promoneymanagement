-- ============================================================================
-- ProMoney Management — UPGRADE an existing Supabase project to the latest schema
-- Paste this whole file into Supabase Dashboard -> SQL Editor -> New query -> Run.
-- It contains only the migrations from 20261201001600 onward, and every one of them is
-- safe to run again, so running it on an already up-to-date project changes nothing.
-- Generated from the migrations folder. Do not edit by hand.
-- ============================================================================


-- >>> 20261201001600_v3_onboarding.sql
-- ============================================================================
-- ProMoney Management — 1600 v3 onboarding + naming alignment
--   * public.complete_onboarding(): the 4-step wizard (currency → first account
--     → optional monthly budget → done) committed atomically in ONE call, used
--     identically by web, Android and iOS.
--   * public.subcategories: the brief's `subcategories` entity. Subcategories
--     are stored as categories with a parent_id (one tree, one RLS policy set);
--     this security-invoker view exposes them under the brief's name.
-- Runs after 1500_hardening, so it grants its own privileges.
-- ============================================================================

-- ---------------------------------------------------------------------------
-- Onboarding wizard commit
-- ---------------------------------------------------------------------------
-- SECURITY INVOKER: every write goes through the caller's RLS policies and
-- column grants, exactly as if the client had issued the statements itself.
-- Idempotent: once onboarding is complete, repeated calls (double-submit,
-- retry after a dropped response) create nothing and return the first result.
create or replace function public.complete_onboarding(
  p_default_currency char(3),
  p_account_name     text,
  p_account_type     public.account_type,
  p_opening_balance  numeric,
  p_monthly_budget   numeric default null
) returns jsonb
language plpgsql security invoker set search_path = '' as $$
declare
  v_uid     uuid := auth.uid();
  v_profile public.profiles%rowtype;
  v_minor   smallint;
  v_account uuid;
  v_budget  uuid;
  v_month   date;
begin
  if v_uid is null then
    raise exception using errcode = 'PM401', message = 'not_authenticated';
  end if;

  -- Serialises concurrent submits from two tabs/devices.
  select * into v_profile from public.profiles where id = v_uid for update;
  if not found then
    raise exception using errcode = 'PM404', message = 'profile_not_found';
  end if;

  if v_profile.onboarding_completed_at is not null then
    select a.id into v_account from public.accounts a
     where a.user_id = v_uid and a.deleted_at is null order by a.created_at limit 1;
    select b.id into v_budget from public.budgets b
     where b.user_id = v_uid and b.deleted_at is null order by b.created_at limit 1;
    return jsonb_build_object('already_completed', true, 'account_id', v_account, 'budget_id', v_budget,
                              'completed_at', v_profile.onboarding_completed_at);
  end if;

  -- Step 1: currency
  select c.minor_units into v_minor from public.currencies c where c.code = upper(p_default_currency);
  if v_minor is null then
    raise exception using errcode = 'PM422', message = 'unsupported_currency', detail = p_default_currency;
  end if;

  -- Step 2: first account (asset types only — cards and loans have their own flows)
  if p_account_type not in ('cash', 'bank_current', 'bank_savings', 'digital_wallet') then
    raise exception using errcode = 'PM422', message = 'onboarding_account_type_not_allowed';
  end if;
  if p_account_name is null or char_length(btrim(p_account_name)) not between 1 and 80 then
    raise exception using errcode = 'PM422', message = 'invalid_account_name';
  end if;
  if p_opening_balance is null or p_opening_balance < 0 then
    raise exception using errcode = 'PM422', message = 'invalid_amount';
  end if;
  if p_opening_balance <> private.round_half_even(p_opening_balance, v_minor) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
  end if;

  -- Step 3: optional monthly budget
  if p_monthly_budget is not null then
    if p_monthly_budget <= 0 then
      raise exception using errcode = 'PM422', message = 'invalid_amount';
    end if;
    if p_monthly_budget <> private.round_half_even(p_monthly_budget, v_minor) then
      raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
    end if;
  end if;

  update public.profiles
     set default_currency = upper(p_default_currency),
         onboarding_completed_at = now(),
         version = v_profile.version
   where id = v_uid;

  update public.user_settings s
     set reporting_currency = upper(p_default_currency),
         version = s.version
   where s.user_id = v_uid;

  insert into public.accounts (name, type, currency_code, opening_balance, opening_date)
  values (btrim(p_account_name), p_account_type, upper(p_default_currency), p_opening_balance,
          (now() at time zone v_profile.timezone)::date)
  returning id into v_account;

  if p_monthly_budget is not null then
    v_month := date_trunc('month', now() at time zone v_profile.timezone)::date;
    insert into public.budgets (name, period, start_date, currency_code, total_limit)
    values ('Monthly budget', 'monthly', v_month, upper(p_default_currency), p_monthly_budget)
    returning id into v_budget;
  end if;

  -- Audit: the profile, settings, account and budget writes above are each
  -- recorded by their tables' tg_90_audit triggers (audit_logs is not client-writable).

  return jsonb_build_object('already_completed', false, 'account_id', v_account, 'budget_id', v_budget,
                            'completed_at', now());
end $$;

revoke execute on function public.complete_onboarding(char, text, public.account_type, numeric, numeric) from public, anon;
grant  execute on function public.complete_onboarding(char, text, public.account_type, numeric, numeric) to authenticated;

-- ---------------------------------------------------------------------------
-- subcategories (view over the category tree)
-- ---------------------------------------------------------------------------
create or replace view public.subcategories
with (security_invoker = true, security_barrier = true) as
select c.id, c.user_id, c.parent_id as category_id, c.kind, c.name, c.system_key, c.icon, c.color,
       c.sort_order, c.archived_at, c.created_at, c.updated_at, c.deleted_at, c.version
  from public.categories c
 where c.parent_id is not null;

comment on view public.subcategories is
  'Subcategories = categories with a parent. Write through public.categories (parent_id); this view is read-only.';

revoke all on public.subcategories from anon, authenticated, public;
grant select on public.subcategories to authenticated;

-- ---------------------------------------------------------------------------
-- Optional email verification (never a gate)
-- ---------------------------------------------------------------------------
-- With direct signup Supabase Auth auto-confirms the address, so "confirmed"
-- proves nothing. The apps show a dismissible banner; tapping it emails a
-- sign-in link (Supabase OTP/magic link). When the user returns through that
-- link (or signs in with Google/Apple, which verify addresses), the session's
-- `amr` claim records the method, and this function stamps email_verified_at.
-- Clients cannot write the column directly (not in the profiles column grant).
alter table public.profiles add column if not exists email_verified_at timestamptz;

create or replace function public.mark_email_verified()
returns timestamptz
language plpgsql security definer set search_path = '' as $$
declare
  v_uid  uuid := auth.uid();
  v_amr  jsonb := coalesce(auth.jwt() -> 'amr', '[]'::jsonb);
  v_ok   boolean;
  v_when timestamptz;
begin
  if v_uid is null then
    raise exception using errcode = 'PM401', message = 'not_authenticated';
  end if;
  select exists (
    select 1 from jsonb_array_elements(v_amr) e
     where e ->> 'method' in ('otp', 'magiclink', 'oauth', 'email/signup')
       and to_timestamp((e ->> 'timestamp')::double precision) > now() - interval '15 minutes'
  ) into v_ok;
  if not v_ok then
    raise exception using errcode = 'PM403', message = 'email_link_session_required';
  end if;
  update public.profiles set email_verified_at = coalesce(email_verified_at, now()), version = version
   where id = v_uid
  returning email_verified_at into v_when;
  return v_when;
end $$;

revoke execute on function public.mark_email_verified() from public, anon;
grant  execute on function public.mark_email_verified() to authenticated;

-- >>> 20261201001700_fx_rate_recursion_fix.sql
-- ============================================================================
-- ProMoney Management — 1700 fix: fx_rate infinite recursion
-- The USD triangulation called fx_rate(p_from,'USD') / fx_rate('USD',p_to) with
-- the guard in a WHERE clause, which is evaluated AFTER the set-returning call.
-- With no stored rate, fx_rate('USD','PKR') therefore called itself forever
-- ("stack depth limit exceeded"), breaking net_worth for any user holding a
-- foreign-currency account before the first daily rate refresh.
-- Now: direct → inverse → triangulate only when neither side is USD; no rate
-- returns an empty result (net_worth reports it in missing_rates).
-- Signature, privileges and results for every case that worked are unchanged.
-- ============================================================================
create or replace function public.fx_rate(p_from char(3), p_to char(3), p_on date default current_date,
                                          p_max_age_days int default 3)
returns table (rate numeric, rate_date date, is_stale boolean)
language plpgsql stable set search_path = '' as $$
declare
  r1 record; r2 record;
begin
  if p_from = p_to then
    return query select 1::numeric, p_on, false; return;
  end if;

  select e.rate, e.rate_date into r1 from public.exchange_rates e
   where e.base_currency = p_from and e.quote_currency = p_to and e.rate_date <= p_on
   order by e.rate_date desc, e.fetched_at desc limit 1;
  if found then
    return query select r1.rate, r1.rate_date, (p_on - r1.rate_date) > p_max_age_days; return;
  end if;

  select e.rate, e.rate_date into r1 from public.exchange_rates e
   where e.base_currency = p_to and e.quote_currency = p_from and e.rate_date <= p_on
   order by e.rate_date desc, e.fetched_at desc limit 1;
  if found then
    return query select round(1 / r1.rate, 10), r1.rate_date, (p_on - r1.rate_date) > p_max_age_days; return;
  end if;

  -- Triangulate through USD only when neither leg is USD itself (each leg is then
  -- a direct/inverse lookup, so the recursion depth is at most 1).
  if p_from <> 'USD' and p_to <> 'USD' then
    select x.rate, x.rate_date into r1 from public.fx_rate(p_from, 'USD', p_on, p_max_age_days) x;
    select x.rate, x.rate_date into r2 from public.fx_rate('USD', p_to, p_on, p_max_age_days) x;
    if r1.rate is not null and r2.rate is not null then
      return query select round(r1.rate * r2.rate, 10), least(r1.rate_date, r2.rate_date),
                          (p_on - least(r1.rate_date, r2.rate_date)) > p_max_age_days;
    end if;
  end if;
  return;  -- no rate known: empty result, caller must handle (net_worth → missing_rates)
end $$;

revoke execute on function public.fx_rate(char, char, date, int) from public, anon;
grant  execute on function public.fx_rate(char, char, date, int) to authenticated;

-- >>> 20261201001800_delete_account_now.sql
-- ============================================================================
-- ProMoney Management — 1800 immediate account deletion
-- request_account_deletion() keeps the 30-day grace period. delete_account_now()
-- lets a signed-in user erase their own account at once. It only ever acts on
-- auth.uid(): a caller can never delete anyone else.
--   * personal rows go through the existing ON DELETE CASCADE chain
--     (auth.users -> profiles -> every user-owned table);
--   * household rows that reference the user without a cascade are removed or
--     handed to the next member first (the user's share of other members'
--     expenses moves to the payer), so shared households keep working for the
--     people who stay;
--   * storage objects (receipts, avatars, exports) are removed by the daily
--     purge job, as Supabase does not allow deleting them from SQL.
-- ============================================================================
-- Row guard: created_by stays immutable for every client write. The one exception
-- is a trusted server-side operation (promoney.internal_op, which clients cannot
-- set), used below to hand a household to the next member. Otherwise unchanged.
create or replace function private.tg_row_meta()
returns trigger language plpgsql set search_path = '' as $$
declare
  o jsonb; n jsonb; k text;
begin
  if tg_op = 'INSERT' then
    new.created_at := now();
    new.updated_at := now();
    new.version := 1;
    return new;
  end if;

  if new.version is distinct from old.version then
    raise exception using
      errcode = 'PM409',
      message = 'version_conflict',
      detail  = format('table=%s id=%s client_version=%s server_version=%s',
                       tg_table_name, old.id, new.version, old.version);
  end if;

  o := to_jsonb(old);
  n := to_jsonb(new);
  foreach k in array array['id','user_id','household_id','created_by'] loop
    if k = 'created_by' and private.internal_op() then continue; end if;
    if o ? k and (n -> k) is distinct from (o -> k) then
      raise exception using errcode = 'PM403', message = 'immutable_column',
        detail = format('%s.%s cannot be changed', tg_table_name, k);
    end if;
  end loop;

  new.created_at := old.created_at;
  new.updated_at := now();
  new.version := old.version + 1;
  return new;
end $$;

create or replace function public.delete_account_now()
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := auth.uid();
  h record;
  s record;
  v_admin uuid;
begin
  if v_uid is null then
    raise exception using errcode = '42501', message = 'not_authenticated';
  end if;
  -- Server-side clean-up: household guards (admin-only changes) do not apply here.
  perform set_config('promoney.internal_op', 'on', true);

  -- Shared expenses the user created or paid go with the account.
  delete from public.shared_expenses where created_by = v_uid or paid_by = v_uid;

  -- The user's share in other members' expenses moves to the payer, so every
  -- expense still adds up. If the payer has left the household, the share is dropped.
  for s in select a.id, a.share_amount, e.id as expense_id, e.household_id, e.paid_by
             from public.shared_expense_splits a
             join public.shared_expenses e on e.id = a.shared_expense_id
            where a.user_id = v_uid loop
    delete from public.shared_expense_splits where id = s.id;
    begin
      update public.shared_expense_splits
         set share_amount = share_amount + s.share_amount, updated_at = now()
       where shared_expense_id = s.expense_id and user_id = s.paid_by and deleted_at is null;
      if not found then
        insert into public.shared_expense_splits (household_id, shared_expense_id, user_id, share_amount)
        values (s.household_id, s.expense_id, s.paid_by, s.share_amount);
      end if;
    exception when others then
      null;
    end;
  end loop;

  -- Invitations the user sent are withdrawn; other references become anonymous.
  delete from public.household_invitations where invited_by = v_uid;
  update public.household_invitations set accepted_by = null where accepted_by = v_uid;
  update public.household_members     set invited_by  = null where invited_by  = v_uid;

  -- Households the user created or belongs to: keep them for the people who stay
  -- (making the longest-standing member admin if the user was the only admin),
  -- or delete them when nobody else is left.
  for h in select x.id, x.created_by from public.households x
            where x.created_by = v_uid
               or x.id in (select household_id from public.household_members
                            where user_id = v_uid and status = 'active' and deleted_at is null) loop
    select m.user_id into v_admin
      from public.household_members m
     where m.household_id = h.id and m.user_id <> v_uid and m.status = 'active' and m.deleted_at is null
     order by (m.role = 'admin') desc, m.joined_at
     limit 1;
    if v_admin is null then
      delete from public.households where id = h.id;
    else
      update public.household_members set role = 'admin', updated_at = now()
       where household_id = h.id and user_id = v_admin and role <> 'admin';
      if h.created_by = v_uid then
        update public.households set created_by = v_admin, updated_at = now() where id = h.id;
      end if;
      update public.shared_budgets set created_by = v_admin, updated_at = now()
       where household_id = h.id and created_by = v_uid;
    end if;
  end loop;
  delete from public.shared_budgets where created_by = v_uid;

  -- Everything personal cascades from the auth user (profiles -> every user-owned table).
  delete from auth.users where id = v_uid;
end $$;

revoke execute on function public.delete_account_now() from public, anon;
grant  execute on function public.delete_account_now() to authenticated;

-- >>> 20261201001900_household_join_codes.sql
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

-- >>> 20261201002000_committees.sql
-- ============================================================================
-- ProMoney Management — 2000 committees (ROSCA / "committee" / "BC") and a
-- schema version the app can check.
--   * A committee has N members who each pay the same installment every round
--     (weekly, fortnightly or monthly); each round one member receives the pot
--     (installment x N). The user records which round is theirs.
--   * Each committee gets its own account (type other_asset, "Committee: name").
--     Paying an installment is a transfer from a bank/cash account into it and
--     receiving the pot is a transfer out of it, so income and expense figures
--     are not distorted and the account balance is the user's position:
--     positive = paid in and not yet received, negative = received early and
--     still owing installments.
--   * create_committee() can start mid-way: rounds already paid (and the pot
--     if already received) are recorded without moving money today; they go
--     into the account's opening balance.
--   * public.app_schema_version() lets the app tell the user when the server
--     database is older than the app.
--   * Safe to run again (everything is "if not exists" / "or replace").
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2000 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

do $$
begin
  if to_regclass('public.committees') is null then
    create table public.committees (
      id                 uuid primary key default gen_random_uuid(),
      user_id            uuid not null default auth.uid() references public.profiles(id) on delete cascade,
      name               text not null check (char_length(name) between 1 and 120),
      organizer_name     text check (char_length(organizer_name) <= 120),
      i_am_organizer     boolean not null default false,
      currency_code      char(3) not null references public.currencies(code),
      installment_amount numeric(19,4) not null check (installment_amount > 0),
      members_count      smallint not null check (members_count between 2 and 100),
      frequency          text not null default 'monthly' check (frequency in ('weekly','fortnightly','monthly')),
      start_date         date not null,
      my_payout_round    smallint not null check (my_payout_round >= 1),
      account_id         uuid not null,
      status             text not null default 'active' check (status in ('active','completed','cancelled')),
      notes              text check (char_length(notes) <= 2000),
      created_at timestamptz not null default now(),
      updated_at timestamptz not null default now(),
      deleted_at timestamptz,
      version    int not null default 1,
      unique (id, user_id),
      foreign key (account_id, user_id) references public.accounts(id, user_id),
      check (my_payout_round <= members_count)
    );
    create index committees_user_idx on public.committees (user_id, status) where deleted_at is null;

    create table public.committee_payments (
      id           uuid primary key default gen_random_uuid(),
      user_id      uuid not null default auth.uid() references public.profiles(id) on delete cascade,
      committee_id uuid not null,
      round_no     smallint not null check (round_no >= 1),
      kind         text not null check (kind in ('contribution','payout')),
      amount       numeric(19,4) not null check (amount > 0),
      paid_on      date not null,
      transfer_id  uuid,          -- null for rounds recorded as "already paid" when the committee was added
      notes        text check (char_length(notes) <= 500),
      created_at timestamptz not null default now(),
      updated_at timestamptz not null default now(),
      deleted_at timestamptz,
      version    int not null default 1,
      foreign key (committee_id, user_id) references public.committees(id, user_id)
    );
    -- One installment per round, and the pot only once.
    create unique index committee_payments_round_uq on public.committee_payments (committee_id, round_no)
      where deleted_at is null and kind = 'contribution';
    create unique index committee_payments_payout_uq on public.committee_payments (committee_id)
      where deleted_at is null and kind = 'payout';

    call private.register_table('public.committees', 'user_id');
    call private.register_table('public.committee_payments', 'user_id');
    call private.apply_owner_policies('public.committees');
    call private.apply_owner_policies('public.committee_payments');
    revoke all on public.committees, public.committee_payments from public, anon, authenticated;
    grant select, insert, update on public.committees, public.committee_payments to authenticated;
  end if;
end $$;

-- ---------------------------------------------------------------------------
-- Due date of a round: start + (round - 1) periods (month ends are clamped).
create or replace function public.committee_round_date(p_start date, p_frequency text, p_round int)
returns date language sql immutable set search_path = '' as $$
  select case p_frequency
           when 'weekly'      then p_start + (p_round - 1) * 7
           when 'fortnightly' then p_start + (p_round - 1) * 14
           else (p_start + make_interval(months => p_round - 1))::date
         end
$$;

create or replace function public.create_committee(
  p_id uuid, p_name text, p_currency char(3), p_installment numeric, p_members int, p_frequency text,
  p_start date, p_my_round int, p_organizer_name text default null, p_i_am_organizer boolean default false,
  p_rounds_already_paid int default 0, p_payout_already_received boolean default false, p_notes text default null)
returns uuid language plpgsql set search_path = '' as $$
declare
  v_account uuid := gen_random_uuid();
  v_opening numeric;
  r int;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.committees where id = p_id) then return p_id; end if;   -- replay
  if p_installment is null or p_installment <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if p_members is null or p_members < 2 or p_members > 100 or p_my_round is null or p_my_round < 1 or p_my_round > p_members
     or coalesce(p_rounds_already_paid, 0) < 0 or coalesce(p_rounds_already_paid, 0) > p_members then
    raise exception using errcode = 'PM422', message = 'invalid_committee';
  end if;
  v_opening := coalesce(p_rounds_already_paid, 0) * p_installment
             - case when p_payout_already_received then p_installment * p_members else 0 end;

  insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date, notes)
  values (v_account, left('Committee: ' || btrim(p_name), 80), 'other_asset', p_currency, v_opening, least(p_start, current_date),
          'Holds what you have paid into this committee minus what you have received.');
  insert into public.committees (id, name, organizer_name, i_am_organizer, currency_code, installment_amount, members_count,
                                 frequency, start_date, my_payout_round, account_id, notes)
  values (p_id, btrim(p_name), nullif(btrim(p_organizer_name), ''), coalesce(p_i_am_organizer, false), p_currency, p_installment,
          p_members, p_frequency, p_start, p_my_round, v_account, p_notes);
  for r in 1 .. coalesce(p_rounds_already_paid, 0) loop
    insert into public.committee_payments (committee_id, round_no, kind, amount, paid_on, notes)
    values (p_id, r, 'contribution', p_installment, least(public.committee_round_date(p_start, p_frequency, r), current_date), 'Paid before tracking');
  end loop;
  if p_payout_already_received then
    insert into public.committee_payments (committee_id, round_no, kind, amount, paid_on, notes)
    values (p_id, p_my_round, 'payout', p_installment * p_members,
            least(public.committee_round_date(p_start, p_frequency, p_my_round), current_date), 'Received before tracking');
  end if;
  return p_id;
end $$;

-- Pays an installment (account -> committee) or receives the pot (committee -> account).
create or replace function public.record_committee_payment(
  p_id uuid, p_committee_id uuid, p_kind text, p_round int, p_account_id uuid, p_amount numeric, p_date date,
  p_notes text default null)
returns uuid language plpgsql set search_path = '' as $$
declare
  c record; a record; v_transfer uuid := gen_random_uuid();
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.committee_payments where id = p_id) then return p_id; end if;   -- replay
  select * into c from public.committees where id = p_committee_id and user_id = auth.uid() and deleted_at is null;
  if c.id is null then raise exception using errcode = 'PM404', message = 'committee_not_found'; end if;
  if c.status <> 'active' then raise exception using errcode = 'PM409', message = 'committee_not_active'; end if;
  if p_kind not in ('contribution','payout') or p_round is null or p_round < 1 or p_round > c.members_count then
    raise exception using errcode = 'PM422', message = 'invalid_committee';
  end if;
  if p_amount is null or p_amount <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  -- The committee account counts movements from its opening date (the start, or the day it was added).
  if p_date < (select opening_date from public.accounts where id = c.account_id) then
    raise exception using errcode = 'PM422', message = 'committee_date_before_start';
  end if;
  select id, currency_code into a from public.accounts where id = p_account_id and user_id = auth.uid() and deleted_at is null;
  if a.id is null then raise exception using errcode = 'PM404', message = 'account_not_found'; end if;
  if a.currency_code <> c.currency_code then raise exception using errcode = 'PM422', message = 'committee_currency_mismatch'; end if;
  if p_kind = 'contribution' and exists (select 1 from public.committee_payments where committee_id = c.id and kind = 'contribution'
                                          and round_no = p_round and deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'committee_round_already_paid';
  end if;
  if p_kind = 'payout' and exists (select 1 from public.committee_payments where committee_id = c.id and kind = 'payout' and deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'committee_payout_already_received';
  end if;

  if p_kind = 'contribution' then
    perform public.create_transfer(v_transfer, p_account_id, c.account_id, p_amount, p_date,
                                   p_description => c.name || ' committee — installment ' || p_round);
  else
    perform public.create_transfer(v_transfer, c.account_id, p_account_id, p_amount, p_date,
                                   p_description => c.name || ' committee — received');
  end if;
  insert into public.committee_payments (id, committee_id, round_no, kind, amount, paid_on, transfer_id, notes)
  values (p_id, c.id, p_round, p_kind, p_amount, p_date, v_transfer, p_notes);
  return p_id;
end $$;

-- Undo a recorded installment / pot (its transfer is removed too).
create or replace function public.delete_committee_payment(p_id uuid)
returns void language plpgsql set search_path = '' as $$
declare p record; v_ver int;
begin
  select * into p from public.committee_payments where id = p_id and user_id = auth.uid() and deleted_at is null;
  if p.id is null then raise exception using errcode = 'PM404', message = 'committee_payment_not_found'; end if;
  if p.transfer_id is not null then
    select version into v_ver from public.transfers where id = p.transfer_id and deleted_at is null;
    if v_ver is not null then perform public.delete_transfer(p.transfer_id, v_ver); end if;
  else
    -- Recorded as "already paid" when the committee was added: it sits in the opening balance.
    update public.accounts a set opening_balance = opening_balance
        - case when p.kind = 'contribution' then p.amount else -p.amount end
      from public.committees c where c.id = p.committee_id and a.id = c.account_id;
  end if;
  update public.committee_payments set deleted_at = now() where id = p_id;
end $$;

-- Removes a committee added by mistake: its payments (and their transfers) and its account.
create or replace function public.delete_committee(p_id uuid)
returns void language plpgsql set search_path = '' as $$
declare c record; p record;
begin
  select * into c from public.committees where id = p_id and user_id = auth.uid() and deleted_at is null;
  if c.id is null then raise exception using errcode = 'PM404', message = 'committee_not_found'; end if;
  for p in select id from public.committee_payments where committee_id = c.id and deleted_at is null and transfer_id is not null loop
    perform public.delete_committee_payment(p.id);
  end loop;
  update public.committee_payments set deleted_at = now() where committee_id = c.id and deleted_at is null;
  update public.committees set deleted_at = now() where id = c.id;
  update public.accounts set deleted_at = now() where id = c.account_id;
end $$;

revoke execute on function public.committee_round_date(date, text, int),
                           public.create_committee(uuid, text, char, numeric, int, text, date, int, text, boolean, int, boolean, text),
                           public.record_committee_payment(uuid, uuid, text, int, uuid, numeric, date, text),
                           public.delete_committee_payment(uuid),
                           public.delete_committee(uuid)
  from public, anon;
grant execute on function public.committee_round_date(date, text, int),
                          public.create_committee(uuid, text, char, numeric, int, text, date, int, text, boolean, int, boolean, text),
                          public.record_committee_payment(uuid, uuid, text, int, uuid, numeric, date, text),
                          public.delete_committee_payment(uuid),
                          public.delete_committee(uuid)
  to authenticated;

-- >>> 20261201002200_debts_manage.sql
-- ============================================================================
-- ProMoney Management — 2200 manage debts and committees after adding them.
--   * create_debt(): adds a debt in one step (with its installment schedule).
--     When an account is chosen and p_move_money is true, the borrowed money
--     goes into that account (debt_in) or the lent money leaves it (debt_out).
--   * update_debt(): name, type, email, due date and notes can always change.
--     Amount, dates, interest and account can change while nothing has been
--     paid; the schedule and the opening entry are rebuilt to match.
--   * delete_debt(): removes a debt with its payments, charges, schedule and
--     every account entry they made.
--   * delete_debt_payment() / update_debt_payment(): undo or correct a payment
--     (its account entries go with it; a settled debt becomes active again).
--   * update_debt_charge() / delete_debt_charge(): correct or remove a charge.
--   * update_committee(): edit a committee's details after adding it.
--   * Safe to run again (everything is "create or replace").
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2200 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

-- Shared checks for the money terms of a debt.
create or replace function private.check_debt_terms(
  p_name text, p_currency char(3), p_principal numeric, p_start date, p_due date, p_method text, p_rate numeric,
  p_tenure int, p_first_due date, p_account uuid)
returns void language plpgsql stable set search_path = '' as $$
declare v_places int; a record;
begin
  if p_name is null or char_length(btrim(p_name)) not between 1 and 120 then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'name';
  end if;
  select minor_units into v_places from public.currencies where code = p_currency;
  if v_places is null then raise exception using errcode = 'PM422', message = 'unsupported_currency'; end if;
  if p_principal is null or p_principal <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if p_principal <> private.round_half_even(p_principal, v_places) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
  end if;
  if p_start is null or (p_due is not null and p_due < p_start) then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'dates';
  end if;
  if p_method is null or p_method not in ('none','simple','reducing_balance','flat') then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'interest_method';
  end if;
  if p_method <> 'none' and (p_rate is null or p_rate < 0 or p_rate > 100) then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'rate';
  end if;
  if p_rate is not null and p_rate <> round(p_rate, 4) then
    raise exception using errcode = 'PM422', message = 'rate_precision_exceeded';
  end if;
  if p_method in ('reducing_balance','flat') and (p_tenure is null or p_tenure not between 1 and 480 or p_first_due is null) then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'tenure';
  end if;
  if p_account is not null then
    select id, currency_code into a from public.accounts where id = p_account and user_id = auth.uid() and deleted_at is null;
    if a.id is null then raise exception using errcode = 'PM404', message = 'account_not_found'; end if;
    if a.currency_code <> p_currency then raise exception using errcode = 'PM422', message = 'debt_account_currency_mismatch'; end if;
  end if;
end $$;

-- The account entry made when the debt was added (borrowed money in / lent money out).
create or replace function private.write_debt_opening(p_debt uuid, p_txn uuid)
returns void language plpgsql set search_path = '' as $$
declare d record;
begin
  select * into d from public.debts where id = p_debt;
  insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date, description, debt_id)
  values (coalesce(p_txn, gen_random_uuid()), d.user_id, d.linked_account_id,
          case when d.direction = 'borrowed' then 'debt_in' else 'debt_out' end::public.txn_kind,
          d.principal, d.currency_code, d.principal, d.start_date,
          case when d.direction = 'borrowed' then 'Borrowed from ' else 'Lent to ' end || d.counterparty_name, d.id);
end $$;

create or replace function public.create_debt(
  p_id uuid, p_direction text, p_type text, p_name text, p_email text, p_currency char(3), p_principal numeric,
  p_start date, p_due date, p_method text, p_rate numeric, p_tenure int, p_first_due date, p_account uuid,
  p_notes text default null, p_move_money boolean default false, p_txn_id uuid default null)
returns uuid language plpgsql set search_path = '' as $$
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.debts where id = p_id) then return p_id; end if;   -- replay
  if p_direction is null or p_direction not in ('borrowed','lent') then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'direction';
  end if;
  perform private.check_debt_terms(p_name, p_currency, p_principal, p_start, p_due, p_method, p_rate, p_tenure, p_first_due, p_account);

  insert into public.debts (id, direction, debt_type, counterparty_name, counterparty_email, currency_code, principal, start_date,
                            due_date, interest_method, annual_rate, tenure_months, first_due_date, linked_account_id, notes)
  values (p_id, p_direction,
          case when p_type in ('personal','family','friend','bank_loan','employer_advance','other') then p_type else 'personal' end,
          btrim(p_name), nullif(btrim(p_email), ''), p_currency, p_principal, p_start,
          case when p_method in ('reducing_balance','flat') then null else p_due end,
          p_method, case when p_method = 'none' then 0 else p_rate end,
          case when p_method in ('reducing_balance','flat') then p_tenure end,
          case when p_method in ('reducing_balance','flat') then p_first_due end,
          p_account, nullif(btrim(p_notes), ''));
  if p_method in ('reducing_balance','flat') then perform public.generate_debt_schedule(p_id); end if;
  if p_account is not null and coalesce(p_move_money, false) then
    perform private.begin_internal_op();
    perform private.write_debt_opening(p_id, p_txn_id);
    perform private.end_internal_op();
  end if;
  return p_id;
end $$;

create or replace function public.update_debt(
  p_id uuid, p_type text, p_name text, p_email text, p_principal numeric, p_start date, p_due date, p_method text,
  p_rate numeric, p_tenure int, p_first_due date, p_account uuid, p_notes text default null)
returns uuid language plpgsql set search_path = '' as $$
declare d record; v_terms_changed boolean; v_opening uuid;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into d from public.debts where id = p_id and user_id = auth.uid() and deleted_at is null for update;
  if d.id is null then raise exception using errcode = 'PM404', message = 'debt_not_found'; end if;
  perform private.check_debt_terms(p_name, d.currency_code, p_principal, p_start, p_due, p_method, p_rate, p_tenure, p_first_due, p_account);

  v_terms_changed := p_principal <> d.principal or p_start <> d.start_date or p_method <> d.interest_method
    or coalesce(case when p_method = 'none' then 0 else p_rate end, 0) <> d.annual_rate
    or (p_method in ('reducing_balance','flat') and (p_tenure is distinct from d.tenure_months::int or p_first_due is distinct from d.first_due_date))
    or p_account is distinct from d.linked_account_id;
  if v_terms_changed and exists (select 1 from public.debt_payments where debt_id = d.id and deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'debt_has_payments';
  end if;

  update public.debts set
    debt_type = case when p_type in ('personal','family','friend','bank_loan','employer_advance','other') then p_type else debt_type end,
    counterparty_name = btrim(p_name), counterparty_email = nullif(btrim(p_email), ''), notes = nullif(btrim(p_notes), ''),
    due_date = case when p_method in ('reducing_balance','flat') then null else p_due end,
    principal = p_principal, start_date = p_start, interest_method = p_method,
    annual_rate = case when p_method = 'none' then 0 else p_rate end,
    tenure_months = case when p_method in ('reducing_balance','flat') then p_tenure end,
    first_due_date = case when p_method in ('reducing_balance','flat') then p_first_due end,
    linked_account_id = p_account
  where id = d.id;

  if v_terms_changed then
    update public.debt_schedule set deleted_at = now() where debt_id = d.id and deleted_at is null;
    if p_method in ('reducing_balance','flat') then perform public.generate_debt_schedule(d.id); end if;
    -- Rebuild the opening entry (if one was made) for the new amount, date or account.
    select id into v_opening from public.transactions
     where debt_id = d.id and debt_payment_id is null and deleted_at is null limit 1;
    if v_opening is not null then
      perform private.begin_internal_op();
      update public.transactions set deleted_at = now() where debt_id = d.id and debt_payment_id is null and deleted_at is null;
      if p_account is not null then perform private.write_debt_opening(d.id, null); end if;
      perform private.end_internal_op();
    end if;
  elsif d.counterparty_name <> btrim(p_name) then
    perform private.begin_internal_op();
    update public.transactions
       set description = case when d.direction = 'borrowed' then 'Borrowed from ' else 'Lent to ' end || btrim(p_name)
     where debt_id = d.id and debt_payment_id is null and deleted_at is null;
    perform private.end_internal_op();
  end if;
  return d.id;
end $$;

create or replace function public.delete_debt(p_id uuid)
returns uuid language plpgsql set search_path = '' as $$
declare d record;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into d from public.debts where id = p_id and user_id = auth.uid() and deleted_at is null for update;
  if d.id is null then raise exception using errcode = 'PM404', message = 'debt_not_found'; end if;
  perform private.begin_internal_op();
  update public.transactions  set deleted_at = now() where debt_id = d.id and deleted_at is null;
  update public.debt_payments set deleted_at = now() where debt_id = d.id and deleted_at is null;
  update public.debt_charges  set deleted_at = now() where debt_id = d.id and deleted_at is null;
  update public.debt_schedule set deleted_at = now() where debt_id = d.id and deleted_at is null;
  update public.debts         set deleted_at = now() where id = d.id;
  perform private.end_internal_op();
  return d.id;
end $$;

create or replace function public.delete_debt_payment(p_id uuid)
returns uuid language plpgsql set search_path = '' as $$
declare p record;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into p from public.debt_payments where id = p_id and user_id = auth.uid() and deleted_at is null;
  if p.id is null then raise exception using errcode = 'PM404', message = 'debt_payment_not_found'; end if;
  perform 1 from public.debts where id = p.debt_id for update;
  perform private.begin_internal_op();
  update public.transactions  set deleted_at = now() where debt_payment_id = p.id and deleted_at is null;
  update public.debt_payments set deleted_at = now() where id = p.id;
  update public.debts set status = 'active', settled_at = null where id = p.debt_id and status = 'settled';
  perform private.end_internal_op();
  return p.debt_id;
end $$;

-- Correcting a payment = undo it and record the corrected one, in one step.
create or replace function public.update_debt_payment(
  p_id uuid, p_new_id uuid, p_amount numeric, p_payment_date date, p_account_id uuid default null,
  p_is_early_settlement boolean default false, p_notes text default null)
returns jsonb language plpgsql set search_path = '' as $$
declare v_debt uuid;
begin
  if exists (select 1 from public.debt_payments where id = p_new_id) then
    return jsonb_build_object('payment_id', p_new_id, 'replayed', true);
  end if;
  v_debt := public.delete_debt_payment(p_id);
  return public.record_debt_payment(p_new_id, v_debt, p_amount, p_payment_date, p_account_id, null, null, null,
                                    p_is_early_settlement, p_notes, gen_random_uuid(), gen_random_uuid(), gen_random_uuid());
end $$;

-- Charges cannot drop below what payments have already covered.
create or replace function private.check_debt_charges(p_debt uuid)
returns void language plpgsql stable set search_path = '' as $$
begin
  if coalesce((select sum(amount) from public.debt_charges where debt_id = p_debt and deleted_at is null), 0)
     < coalesce((select sum(charges_portion) from public.debt_payments where debt_id = p_debt and deleted_at is null), 0) then
    raise exception using errcode = 'PM409', message = 'debt_charge_paid';
  end if;
end $$;

create or replace function public.update_debt_charge(p_id uuid, p_amount numeric, p_date date, p_description text)
returns uuid language plpgsql set search_path = '' as $$
declare c record; v_places int;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select ch.*, d.currency_code into c from public.debt_charges ch join public.debts d on d.id = ch.debt_id
   where ch.id = p_id and ch.user_id = auth.uid() and ch.deleted_at is null;
  if c.id is null then raise exception using errcode = 'PM404', message = 'debt_charge_not_found'; end if;
  select minor_units into v_places from public.currencies where code = c.currency_code;
  if p_amount is null or p_amount <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if p_amount <> private.round_half_even(p_amount, v_places) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
  end if;
  update public.debt_charges set amount = p_amount, charge_date = coalesce(p_date, charge_date),
         description = left(nullif(btrim(p_description), ''), 200) where id = p_id;
  perform private.check_debt_charges(c.debt_id);
  return p_id;
end $$;

create or replace function public.delete_debt_charge(p_id uuid)
returns uuid language plpgsql set search_path = '' as $$
declare c record;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into c from public.debt_charges where id = p_id and user_id = auth.uid() and deleted_at is null;
  if c.id is null then raise exception using errcode = 'PM404', message = 'debt_charge_not_found'; end if;
  update public.debt_charges set deleted_at = now() where id = p_id;
  perform private.check_debt_charges(c.debt_id);
  return p_id;
end $$;

-- Edit a committee. Rounds already recorded must still fit the new members count.
create or replace function public.update_committee(
  p_id uuid, p_name text, p_installment numeric, p_members int, p_frequency text, p_start date, p_my_round int,
  p_organizer_name text default null, p_i_am_organizer boolean default false, p_notes text default null)
returns uuid language plpgsql set search_path = '' as $$
declare c record; v_places int;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into c from public.committees where id = p_id and user_id = auth.uid() and deleted_at is null for update;
  if c.id is null then raise exception using errcode = 'PM404', message = 'committee_not_found'; end if;
  select minor_units into v_places from public.currencies where code = c.currency_code;
  if p_installment is null or p_installment <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if p_installment <> private.round_half_even(p_installment, v_places) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
  end if;
  if p_name is null or char_length(btrim(p_name)) not between 1 and 120 or p_start is null
     or p_frequency is null or p_frequency not in ('weekly','fortnightly','monthly')
     or p_members is null or p_members < 2 or p_members > 100 or p_my_round is null or p_my_round < 1 or p_my_round > p_members
     or p_members < coalesce((select max(round_no) from public.committee_payments where committee_id = c.id and deleted_at is null), 0) then
    raise exception using errcode = 'PM422', message = 'invalid_committee';
  end if;
  update public.committees set name = btrim(p_name), installment_amount = p_installment, members_count = p_members,
         frequency = p_frequency, start_date = p_start, my_payout_round = p_my_round,
         organizer_name = nullif(btrim(p_organizer_name), ''), i_am_organizer = coalesce(p_i_am_organizer, false),
         notes = nullif(btrim(p_notes), '')
   where id = c.id;
  update public.committee_payments set round_no = p_my_round where committee_id = c.id and kind = 'payout' and deleted_at is null;
  update public.accounts set name = left('Committee: ' || btrim(p_name), 80), opening_date = least(opening_date, p_start)
   where id = c.account_id;
  return c.id;
end $$;

revoke execute on function
  private.check_debt_terms(text, char, numeric, date, date, text, numeric, int, date, uuid),
  private.write_debt_opening(uuid, uuid),
  private.check_debt_charges(uuid)
from public, anon;
grant execute on function
  private.check_debt_terms(text, char, numeric, date, date, text, numeric, int, date, uuid),
  private.write_debt_opening(uuid, uuid),
  private.check_debt_charges(uuid)
to authenticated;

revoke execute on function
  public.create_debt(uuid, text, text, text, text, char, numeric, date, date, text, numeric, int, date, uuid, text, boolean, uuid),
  public.update_debt(uuid, text, text, text, numeric, date, date, text, numeric, int, date, uuid, text),
  public.delete_debt(uuid),
  public.delete_debt_payment(uuid),
  public.update_debt_payment(uuid, uuid, numeric, date, uuid, boolean, text),
  public.update_debt_charge(uuid, numeric, date, text),
  public.delete_debt_charge(uuid),
  public.update_committee(uuid, text, numeric, int, text, date, int, text, boolean, text)
from public, anon;
grant execute on function
  public.create_debt(uuid, text, text, text, text, char, numeric, date, date, text, numeric, int, date, uuid, text, boolean, uuid),
  public.update_debt(uuid, text, text, text, numeric, date, date, text, numeric, int, date, uuid, text),
  public.delete_debt(uuid),
  public.delete_debt_payment(uuid),
  public.update_debt_payment(uuid, uuid, numeric, date, uuid, boolean, text),
  public.update_debt_charge(uuid, numeric, date, text),
  public.delete_debt_charge(uuid),
  public.update_committee(uuid, text, numeric, int, text, date, int, text, boolean, text)
to authenticated;

notify pgrst, 'reload schema';

-- >>> 20261201002300_delete_account_everything.sql
-- ============================================================================
-- ProMoney Management — 2300 deleting an account erases everything.
--   * private.erase_user() does the whole erase: households are handed on or
--     removed (as before), personal rows go through the cascade, and then the
--     rows the cascade cannot reach are removed too: the user's audit history
--     (which holds copies of their records), their sync change log and join-code
--     attempts. In other members' household history the user's id is cleared.
--   * public.delete_account_now() erases the signed-in user at once.
--   * The 30-day "Delete account" now really happens: private.purge_expired_data()
--     (run daily where scheduled jobs are set up) erases accounts whose date has
--     passed, and public.process_due_account_deletions() lets the app trigger it
--     for a user who signs in after their date.
--   * Owners may now delete their own files in the receipts, documents, avatars
--     and exports buckets (paths start with their user id), so the app removes
--     them before erasing the account.
--   * Safe to run again.
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2300 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

create or replace function private.erase_user(p_uid uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := p_uid;
  h record;
  s record;
  v_admin uuid;
begin
  if v_uid is null then
    raise exception using errcode = '42501', message = 'not_authenticated';
  end if;
  -- Server-side clean-up: household guards (admin-only changes) do not apply here.
  perform set_config('promoney.internal_op', 'on', true);

  -- Shared expenses the user created or paid go with the account.
  delete from public.shared_expenses where created_by = v_uid or paid_by = v_uid;

  -- The user's share in other members' expenses moves to the payer, so every
  -- expense still adds up. If the payer has left the household, the share is dropped.
  for s in select a.id, a.share_amount, e.id as expense_id, e.household_id, e.paid_by
             from public.shared_expense_splits a
             join public.shared_expenses e on e.id = a.shared_expense_id
            where a.user_id = v_uid loop
    delete from public.shared_expense_splits where id = s.id;
    begin
      update public.shared_expense_splits
         set share_amount = share_amount + s.share_amount, updated_at = now()
       where shared_expense_id = s.expense_id and user_id = s.paid_by and deleted_at is null;
      if not found then
        insert into public.shared_expense_splits (household_id, shared_expense_id, user_id, share_amount)
        values (s.household_id, s.expense_id, s.paid_by, s.share_amount);
      end if;
    exception when others then
      null;
    end;
  end loop;

  -- Invitations the user sent are withdrawn; other references become anonymous.
  delete from public.household_invitations where invited_by = v_uid;
  update public.household_invitations set accepted_by = null where accepted_by = v_uid;
  update public.household_members     set invited_by  = null where invited_by  = v_uid;

  -- Households the user created or belongs to: keep them for the people who stay
  -- (making the longest-standing member admin if the user was the only admin),
  -- or delete them when nobody else is left.
  for h in select x.id, x.created_by from public.households x
            where x.created_by = v_uid
               or x.id in (select household_id from public.household_members
                            where user_id = v_uid and status = 'active' and deleted_at is null) loop
    select m.user_id into v_admin
      from public.household_members m
     where m.household_id = h.id and m.user_id <> v_uid and m.status = 'active' and m.deleted_at is null
     order by (m.role = 'admin') desc, m.joined_at
     limit 1;
    if v_admin is null then
      delete from public.households where id = h.id;
    else
      update public.household_members set role = 'admin', updated_at = now()
       where household_id = h.id and user_id = v_admin and role <> 'admin';
      if h.created_by = v_uid then
        update public.households set created_by = v_admin, updated_at = now() where id = h.id;
      end if;
      update public.shared_budgets set created_by = v_admin, updated_at = now()
       where household_id = h.id and created_by = v_uid;
    end if;
  end loop;
  delete from public.shared_budgets where created_by = v_uid;

  -- Everything personal cascades from the auth user (profiles -> every user-owned table).
  delete from auth.users where id = v_uid;

  -- What the cascade does not reach. The cascade itself writes audit rows (the deleted
  -- records' contents), and sync log rows are written by deferred triggers, so fire
  -- those now and clean up after them.
  set constraints all immediate;
  delete from public.audit_logs where user_id = v_uid;
  update public.audit_logs set actor_id = null where actor_id = v_uid;   -- other members' history stays, without the name
  delete from public.sync_changes where scope_id = v_uid;
  delete from private.household_join_attempts where user_id = v_uid;

  -- Files (receipt photos, documents, avatar, exports) are kept under "<user id>/".
  -- The app removes them through the Storage API first; this catches any left over where
  -- the project still allows it (newer Supabase projects refuse SQL deletes of files).
  begin
    delete from storage.objects
     where bucket_id in ('receipts','documents','avatars','exports') and (storage.foldername(name))[1] = v_uid::text;
  exception when others then
    null;
  end;
end $$;

revoke execute on function private.erase_user(uuid) from public, anon, authenticated;

create or replace function public.delete_account_now()
returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then
    raise exception using errcode = '42501', message = 'not_authenticated';
  end if;
  perform private.erase_user(auth.uid());
end $$;
revoke execute on function public.delete_account_now() from public, anon;
grant  execute on function public.delete_account_now() to authenticated;

-- Accounts whose 30-day deletion date has passed.
create or replace function private.erase_due_accounts()
returns int language plpgsql security definer set search_path = '' as $$
declare r record; n int := 0;
begin
  for r in select id from public.profiles where deletion_scheduled_for is not null and deletion_scheduled_for <= now() loop
    perform private.erase_user(r.id);
    n := n + 1;
  end loop;
  return n;
end $$;
revoke execute on function private.erase_due_accounts() from public, anon, authenticated;

-- A signed-in user whose deletion date has passed is erased now (the app calls this at start).
create or replace function public.process_due_account_deletions()
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then return false; end if;
  if exists (select 1 from public.profiles where id = auth.uid()
              and deletion_scheduled_for is not null and deletion_scheduled_for <= now()) then
    perform private.erase_user(auth.uid());
    return true;
  end if;
  return false;
end $$;
revoke execute on function public.process_due_account_deletions() from public, anon;
grant  execute on function public.process_due_account_deletions() to authenticated;

create or replace function private.purge_expired_data()
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.erase_due_accounts();
  delete from public.notification_log where created_at < now() - interval '30 days';
  delete from public.sync_queue      where created_at < now() - interval '30 days';
  delete from public.audit_logs      where created_at < now() - interval '2 years';
  update public.household_invitations set status = 'expired'
   where status = 'pending' and expires_at < now();
  update public.user_data_exports set status = 'expired'
   where status = 'ready' and expires_at < now();
end $$;
revoke execute on function private.purge_expired_data() from public, anon, authenticated;

-- Owners may delete their own files.
do $$
declare b text;
begin
  foreach b in array array['receipts','documents','avatars','exports'] loop
    execute format('drop policy if exists %I on storage.objects', b || ': owner delete');
    execute format('create policy %I on storage.objects for delete to authenticated using (bucket_id = %L and (storage.foldername(name))[1] = (select auth.uid()::text))',
                   b || ': owner delete', b);
  end loop;
end $$;

notify pgrst, 'reload schema';

-- >>> 20261201002400_clear_my_data.sql
-- ============================================================================
-- ProMoney Management — 2400 "Clear all data" (start fresh, keep the account).
--   * public.clear_my_data() erases the signed-in user's own money records:
--     accounts, transactions, transfers, budgets, cards, EMI plans, debts,
--     savings goals, emergency fund, bills, subscriptions, reminders,
--     committees, documents, insights and exports, with their audit history
--     and sync log. Categories go back to the defaults.
--   * Kept: the sign-in, profile, settings (currency, theme, notifications),
--     devices, and family groups with their shared expenses (other members'
--     data). A shared expense that pointed at one of the user's transactions
--     keeps its amount but loses the link.
--   * Onboarding starts again (the first account is created there), and
--     profiles.data_cleared_at records when it happened. sync_pull() returns it
--     so the user's other phones clear their copies too.
--   * Safe to run again.
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2400 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

-- Set only by clear_my_data(); clients cannot write it (profiles uses column grants).
alter table public.profiles add column if not exists data_cleared_at timestamptz;

create or replace function public.clear_my_data()
returns timestamptz language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := auth.uid();
  v_tables text[] := array[
    'transaction_tags', 'transaction_attachments', 'credit_card_transactions', 'card_installments',
    'card_installment_plans', 'card_statements', 'savings_contributions', 'emergency_funds',
    'debt_payments', 'debt_charges', 'debt_schedule', 'committee_payments', 'subscription_price_history',
    'recurring_instances', 'reminders', 'notification_log', 'bills', 'subscriptions', 'budget_history',
    'budget_categories', 'budgets', 'merchant_category_rules', 'transactions', 'transfers', 'debts',
    'committees', 'savings_goals', 'recurring_rules', 'credit_cards', 'accounts', 'merchants', 'tags',
    'categories', 'documents', 'ai_insights', 'user_data_exports', 'sync_queue', 'sync_conflicts'];
  v_left text[];
  v_failed text[];
  t text;
  v_pass int := 0;
  v_now timestamptz := now();
begin
  if v_uid is null then
    raise exception using errcode = '42501', message = 'not_authenticated';
  end if;
  perform 1 from public.profiles where id = v_uid for update;   -- one clear at a time per user
  if not found then
    raise exception using errcode = 'PM404', message = 'profile_not_found';
  end if;
  -- Trusted server-side clean-up: the "use the compound API" guards do not apply.
  perform set_config('promoney.internal_op', 'on', true);

  -- Family expenses stay for the other members; only the link to the user's own entry goes.
  update public.shared_expenses set source_transaction_id = null, updated_at = now()
   where created_by = v_uid and source_transaction_id is not null;

  -- Rows refer to each other (a payment to its debt, an entry to its account), so tables
  -- are emptied in dependency order; any table still held by a reference is retried.
  v_left := v_tables;
  while array_length(v_left, 1) > 0 loop
    v_pass := v_pass + 1;
    v_failed := '{}';
    foreach t in array v_left loop
      begin
        execute format('delete from public.%I where user_id = $1', t) using v_uid;
      exception when foreign_key_violation then
        v_failed := v_failed || t;
      end;
    end loop;
    if array_length(v_failed, 1) is null then exit; end if;
    if v_pass >= 6 then
      raise exception using errcode = 'PM409', message = 'clear_data_blocked', detail = array_to_string(v_failed, ',');
    end if;
    v_left := v_failed;
  end loop;

  -- Default categories, as for a new account.
  perform private.seed_default_categories(v_uid);

  update public.profiles
     set onboarding_completed_at = null, data_cleared_at = v_now, updated_at = now()
   where id = v_uid;

  -- The deletes above wrote audit rows holding the erased records; deferred sync triggers
  -- fire now so their log rows can be removed as well.
  set constraints all immediate;
  delete from public.audit_logs
   where user_id = v_uid and (table_name is null or table_name = any (v_tables));
  delete from public.sync_changes
   where scope_id = v_uid and table_name = any (v_tables)
     and not exists (select 1 from public.categories c where c.id = row_id);   -- keep the new default categories

  -- Receipt photos, documents and exports are kept under "<user id>/" (the avatar stays).
  -- The app removes them through the Storage API first; this catches any left over where
  -- the project still allows it.
  begin
    delete from storage.objects
     where bucket_id in ('receipts','documents','exports') and (storage.foldername(name))[1] = v_uid::text;
  exception when others then
    null;
  end;
  return v_now;
end $$;
revoke execute on function public.clear_my_data() from public, anon;
grant  execute on function public.clear_my_data() to authenticated;

-- sync_pull also reports when the user last cleared their data, so every phone can start fresh.
create or replace function public.sync_pull(p_cursor bigint default 0, p_limit int default 500, p_scope uuid default null)
returns jsonb language plpgsql stable set search_path = '' as $$
declare
  v_scope uuid := coalesce(p_scope, auth.uid());
  r record; v_row jsonb; v_rows jsonb := '[]'::jsonb; v_next bigint := p_cursor; v_n int := 0;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if v_scope <> auth.uid() and not private.is_household_member(v_scope) then
    raise exception using errcode = 'PM403', message = 'scope_not_accessible';
  end if;
  p_limit := least(greatest(p_limit, 1), 1000);
  for r in select c.table_name, c.row_id, c.seq from public.sync_changes c
            where c.scope_id = v_scope and c.seq > p_cursor
            order by c.seq limit p_limit + 1 loop
    v_n := v_n + 1;
    exit when v_n > p_limit;
    execute format('select to_jsonb(t) from public.%I t where t.id = $1', r.table_name) into v_row using r.row_id;
    if v_row is not null then
      v_rows := v_rows || jsonb_build_array(jsonb_build_object('table', r.table_name, 'seq', r.seq, 'row', v_row));
    end if;
    v_next := r.seq;
  end loop;
  return jsonb_build_object(
    'scope', v_scope, 'changes', v_rows, 'next_cursor', v_next, 'has_more', v_n > p_limit,
    'households', coalesce((select jsonb_agg(h) from private.my_household_ids() h), '[]'::jsonb),
    'data_cleared_at', (select p.data_cleared_at from public.profiles p where p.id = auth.uid()),
    'server_time', now());
end $$;

notify pgrst, 'reload schema';

-- >>> 20261201002500_admin_console.sql
-- ============================================================================
-- ProMoney Management — 2500 Admin console.
--   * Platform admins (owner / admin / support) live in private.platform_admins.
--     The first owner is added once from the SQL Editor:
--       select private.grant_platform_admin('you@example.com', 'owner');
--   * Plans (app_plans), features (app_features), which plan gets which feature
--     (app_plan_features) and per-user overrides (user_feature_overrides).
--     Every existing feature starts ON for every plan, so nothing changes for
--     users until an admin switches something off.
--   * Each user's plan (plan_subscriptions, with history in
--     plan_subscription_events) and payments recorded by an admin (plan_payments).
--     Card numbers are never stored: a reference that looks like one is refused.
--   * In-app announcements, app-wide settings (maintenance, minimum app version,
--     sign-ups open), and an audit log of every admin action.
--   * public.my_entitlements() is what the app reads: plan, features, settings,
--     announcements. public.app_public_config() is readable before sign-in.
--   * Every admin_* function checks the caller's admin role on the server and
--     writes to the audit log. No service-role key is needed anywhere.
--   * Safe to run again.
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2500 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

-- ---------------------------------------------------------------------------
-- Admins and audit log (private: never exposed through the API directly)
-- ---------------------------------------------------------------------------
create table if not exists private.platform_admins (
  user_id    uuid primary key references auth.users(id) on delete cascade,
  role       text not null check (role in ('owner','admin','support')),
  created_at timestamptz not null default now(),
  created_by uuid
);

create table if not exists private.admin_audit_log (
  id             bigint generated always as identity primary key,
  admin_id       uuid,
  action         text not null,
  target_user_id uuid,
  details        jsonb not null default '{}'::jsonb,
  created_at     timestamptz not null default now()
);
create index if not exists admin_audit_log_created_idx on private.admin_audit_log (created_at desc);
create index if not exists admin_audit_log_target_idx  on private.admin_audit_log (target_user_id);

create or replace function private.admin_rank(p_role text)
returns int language sql immutable set search_path = '' as $$
  select case p_role when 'owner' then 3 when 'admin' then 2 when 'support' then 1 else 0 end
$$;

-- The caller's admin role, or null.
create or replace function private.current_admin_role()
returns text language sql stable security definer set search_path = '' as $$
  select a.role from private.platform_admins a where a.user_id = auth.uid()
$$;

-- Raises not_admin unless the caller holds at least p_min.
create or replace function private.require_admin(p_min text default 'support')
returns text language plpgsql stable security definer set search_path = '' as $$
declare v_role text;
begin
  if auth.uid() is null then
    raise exception using errcode = '42501', message = 'not_authenticated';
  end if;
  v_role := private.current_admin_role();
  if v_role is null or private.admin_rank(v_role) < private.admin_rank(p_min) then
    raise exception using errcode = '42501', message = 'not_admin';
  end if;
  return v_role;
end $$;

create or replace function private.admin_log(p_action text, p_target uuid default null, p_details jsonb default '{}'::jsonb)
returns void language sql security definer set search_path = '' as $$
  insert into private.admin_audit_log (admin_id, action, target_user_id, details)
  values (auth.uid(), p_action, p_target, coalesce(p_details, '{}'::jsonb))
$$;

-- Run from the SQL Editor to add the first owner (or any admin) by email.
create or replace function private.grant_platform_admin(p_email text, p_role text default 'owner')
returns uuid language plpgsql security definer set search_path = '' as $$
declare v_uid uuid;
begin
  select id into v_uid from auth.users where lower(email) = lower(trim(p_email));
  if v_uid is null then
    raise exception using errcode = 'P0002', message = 'user_not_found';
  end if;
  insert into private.platform_admins (user_id, role) values (v_uid, p_role)
  on conflict (user_id) do update set role = excluded.role;
  return v_uid;
end $$;

revoke execute on function private.grant_platform_admin(text, text) from public, anon, authenticated;
revoke execute on function private.admin_log(text, uuid, jsonb) from public, anon, authenticated;
revoke execute on function private.require_admin(text) from public, anon, authenticated;
revoke execute on function private.current_admin_role() from public, anon, authenticated;

-- ---------------------------------------------------------------------------
-- Plans, features, entitlements
-- ---------------------------------------------------------------------------
create table if not exists private.app_plans (
  id             uuid primary key default gen_random_uuid(),
  code           text not null unique check (code ~ '^[a-z][a-z0-9_]{1,31}$'),
  name           text not null check (char_length(name) between 1 and 60),
  description    text not null default '' check (char_length(description) <= 500),
  price          numeric(19,4) not null default 0 check (price >= 0),
  currency_code  char(3) not null default 'PKR' check (currency_code ~ '^[A-Z]{3}$'),
  billing_period text not null default 'monthly' check (billing_period in ('free','monthly','quarterly','yearly','lifetime')),
  trial_days     int not null default 0 check (trial_days between 0 and 365),
  is_default     boolean not null default false,
  is_active      boolean not null default true,
  sort_order     int not null default 0,
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now()
);
create unique index if not exists app_plans_one_default on private.app_plans (is_default) where is_default;

create table if not exists private.app_features (
  key               text primary key check (key ~ '^[a-z][a-z0-9_]{1,40}$'),
  name              text not null check (char_length(name) between 1 and 60),
  description       text not null default '' check (char_length(description) <= 300),
  category          text not null default 'General' check (char_length(category) <= 40),
  enabled_globally  boolean not null default true,
  sort_order        int not null default 0,
  updated_at        timestamptz not null default now()
);

create table if not exists private.app_plan_features (
  plan_id     uuid not null references private.app_plans(id) on delete cascade,
  feature_key text not null references private.app_features(key) on delete cascade,
  enabled     boolean not null default true,
  primary key (plan_id, feature_key)
);

create table if not exists private.user_feature_overrides (
  user_id     uuid not null references auth.users(id) on delete cascade,
  feature_key text not null references private.app_features(key) on delete cascade,
  enabled     boolean not null,
  note        text not null default '' check (char_length(note) <= 300),
  expires_at  timestamptz,
  created_at  timestamptz not null default now(),
  created_by  uuid,
  primary key (user_id, feature_key)
);

create table if not exists private.plan_subscriptions (
  user_id    uuid primary key references auth.users(id) on delete cascade,
  plan_id    uuid not null references private.app_plans(id),
  status     text not null default 'active' check (status in ('trial','active','past_due','cancelled','expired')),
  started_at timestamptz not null default now(),
  expires_at timestamptz,
  auto_renew boolean not null default false,
  note       text not null default '' check (char_length(note) <= 500),
  updated_at timestamptz not null default now(),
  updated_by uuid
);
create index if not exists plan_subscriptions_plan_idx on private.plan_subscriptions (plan_id);
create index if not exists plan_subscriptions_expiry_idx on private.plan_subscriptions (expires_at) where expires_at is not null;

create table if not exists private.plan_subscription_events (
  id         bigint generated always as identity primary key,
  user_id    uuid not null references auth.users(id) on delete cascade,
  plan_id    uuid references private.app_plans(id) on delete set null,
  status     text not null,
  expires_at timestamptz,
  action     text not null,
  note       text not null default '',
  admin_id   uuid,
  created_at timestamptz not null default now()
);
create index if not exists plan_subscription_events_user_idx on private.plan_subscription_events (user_id, created_at desc);

create table if not exists private.plan_payments (
  id            uuid primary key default gen_random_uuid(),
  user_id       uuid references auth.users(id) on delete set null,   -- kept (without the person) if the account is erased
  plan_id       uuid references private.app_plans(id) on delete set null,
  amount        numeric(19,4) not null check (amount >= 0),
  currency_code char(3) not null default 'PKR' check (currency_code ~ '^[A-Z]{3}$'),
  method        text not null default 'other' check (method in ('cash','bank_transfer','jazzcash','easypaisa','card','google_play','other')),
  status        text not null default 'paid' check (status in ('paid','refunded','failed','pending')),
  reference     text not null default '' check (char_length(reference) <= 80 and reference !~ '[0-9][0-9 -]{11,}[0-9]'),
  period_start  date,
  period_end    date,
  paid_at       timestamptz not null default now(),
  note          text not null default '' check (char_length(note) <= 500),
  recorded_by   uuid,
  created_at    timestamptz not null default now()
);
create index if not exists plan_payments_user_idx on private.plan_payments (user_id, paid_at desc);
create index if not exists plan_payments_paid_idx on private.plan_payments (paid_at desc);

-- ---------------------------------------------------------------------------
-- Announcements and app settings
-- ---------------------------------------------------------------------------
create table if not exists private.announcements (
  id         uuid primary key default gen_random_uuid(),
  title      text not null check (char_length(title) between 1 and 120),
  body       text not null default '' check (char_length(body) <= 2000),
  level      text not null default 'info' check (level in ('info','success','warning')),
  audience   text not null default 'all' check (audience in ('all','plan','user')),
  plan_id    uuid references private.app_plans(id) on delete cascade,
  user_id    uuid references auth.users(id) on delete cascade,
  starts_at  timestamptz not null default now(),
  ends_at    timestamptz,
  is_active  boolean not null default true,
  created_by uuid,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check ((audience = 'plan') = (plan_id is not null)),
  check ((audience = 'user') = (user_id is not null))
);

create table if not exists private.announcement_reads (
  announcement_id uuid not null references private.announcements(id) on delete cascade,
  user_id         uuid not null references auth.users(id) on delete cascade,
  read_at         timestamptz not null default now(),
  primary key (announcement_id, user_id)
);

create table if not exists private.app_settings (
  key         text primary key check (key ~ '^[a-z][a-z0-9_]{1,40}$'),
  value       jsonb not null,
  description text not null default '',
  is_public   boolean not null default false,   -- readable before sign-in
  updated_at  timestamptz not null default now(),
  updated_by  uuid
);

-- These tables live in the private schema, which the API does not expose: only the
-- functions below (which check the caller) read or write them. RLS is on as a second lock.
do $$
declare t text;
begin
  foreach t in array array['app_plans','app_features','app_plan_features','user_feature_overrides',
                           'plan_subscriptions','plan_subscription_events','plan_payments',
                           'announcements','announcement_reads','app_settings',
                           'platform_admins','admin_audit_log'] loop
    execute format('alter table private.%I enable row level security', t);
    execute format('revoke all on private.%I from public, anon, authenticated', t);
  end loop;
end $$;

-- ---------------------------------------------------------------------------
-- Seed data (only what is missing)
-- ---------------------------------------------------------------------------
insert into private.app_plans (code, name, description, price, billing_period, is_default, sort_order)
values ('free', 'Free', 'Every feature, as before.', 0, 'free', true, 0),
       ('pro',  'Pro',  'For paying customers. Set the price in the admin panel.', 0, 'monthly', false, 1)
on conflict (code) do nothing;

insert into private.app_features (key, name, description, category, sort_order) values
  ('budgets',        'Budgets',               'Category limits and alerts',              'Planning',   10),
  ('bills',          'Bills',                 'Recurring bills recorded on the due date','Planning',   20),
  ('subscriptions',  'Subscriptions',         'Streaming, software and other services',  'Planning',   30),
  ('calendar',       'Financial calendar',    'Every due date in one view',              'Planning',   40),
  ('goals',          'Savings goals',         'Targets and progress',                    'Savings',    50),
  ('emergency_fund', 'Emergency fund',        'Months of expenses covered',              'Savings',    60),
  ('debts',          'Debts and loans',       'I owe / owed to me',                      'Debts',      70),
  ('payoff_planner', 'Payoff planner',        'Snowball and Avalanche',                  'Debts',      80),
  ('credit_cards',   'Credit cards',          'Limits, statements and utilization',      'Cards',      90),
  ('emi',            'Convert to EMI',        'Installment plans on card purchases',     'Cards',     100),
  ('committees',     'Committees (BC)',       'Rounds, installments and the pot',        'Committees',110),
  ('family',         'Family sharing',        'Shared expenses and settle up',           'Family',    120),
  ('receipt_scan',   'Receipt scan',          'Read amount and date from a photo',       'Tools',     130),
  ('insights',       'Smart insights',        'Health score and spending insights',      'Insights',  140),
  ('reports',        'Reports',               'Income, expenses, cash flow, net worth',  'Reports',   150),
  ('export_pdf',     'PDF export',            'Statements and reports as PDF',           'Reports',   160),
  ('export_excel',   'Excel export',          'Reports as Excel files',                  'Reports',   170),
  ('export_csv',     'CSV export',            'Raw data as CSV',                         'Reports',   180),
  ('app_lock',       'App lock',              'PIN and fingerprint lock',                'Security',  190)
on conflict (key) do nothing;

insert into private.app_plan_features (plan_id, feature_key, enabled)
select p.id, f.key, true from private.app_plans p cross join private.app_features f
on conflict do nothing;

insert into private.app_settings (key, value, description, is_public) values
  ('maintenance_mode',         'false'::jsonb, 'When on, the app shows the maintenance message instead of its screens.', true),
  ('maintenance_message',      '""'::jsonb,    'Text shown during maintenance.', true),
  ('signups_open',             'true'::jsonb,  'When off, new accounts cannot be created.', true),
  ('support_email',            '""'::jsonb,    'Shown to users who need help.', true)
on conflict (key) do nothing;

-- ---------------------------------------------------------------------------
-- What a user is entitled to
-- ---------------------------------------------------------------------------
create or replace function private.default_plan_id()
returns uuid language sql stable security definer set search_path = '' as $$
  select id from private.app_plans where is_default order by sort_order limit 1
$$;

-- The plan in force: the assigned plan while it is current, otherwise the default plan.
create or replace function private.effective_plan(p_uid uuid)
returns table (plan_id uuid, status text, expires_at timestamptz, assigned boolean)
language sql stable security definer set search_path = '' as $$
  with s as (select * from private.plan_subscriptions where user_id = p_uid)
  select case when s.user_id is not null and s.status in ('trial','active','past_due')
                   and (s.expires_at is null or s.expires_at > now())
              then s.plan_id else private.default_plan_id() end,
         case when s.user_id is null then 'active'
              when s.status in ('trial','active','past_due') and s.expires_at is not null and s.expires_at <= now() then 'expired'
              else s.status end,
         s.expires_at,
         s.user_id is not null
    from (select 1) one left join s on true
$$;

-- Feature map {key: bool}. An override for the user wins; otherwise a feature that is
-- off globally is off; otherwise the plan decides (a feature the plan does not list is on).
create or replace function private.feature_map(p_uid uuid)
returns jsonb language sql stable security definer set search_path = '' as $$
  select coalesce(jsonb_object_agg(f.key,
           coalesce(o.enabled,
                    case when not f.enabled_globally then false
                         else coalesce(pf.enabled, true) end)), '{}'::jsonb)
    from private.app_features f
    left join private.user_feature_overrides o
           on o.user_id = p_uid and o.feature_key = f.key and (o.expires_at is null or o.expires_at > now())
    left join private.app_plan_features pf
           on pf.feature_key = f.key and pf.plan_id = (select plan_id from private.effective_plan(p_uid))
$$;

create or replace function private.config_json(p_public_only boolean)
returns jsonb language sql stable security definer set search_path = '' as $$
  select coalesce(jsonb_object_agg(key, value), '{}'::jsonb) from private.app_settings
   where is_public or not p_public_only
$$;

-- Settings the app may read before anyone signs in (maintenance, minimum version, sign-ups).
create or replace function public.app_public_config()
returns jsonb language sql stable security definer set search_path = '' as $$
  select private.config_json(true)
$$;
revoke execute on function public.app_public_config() from public;
grant  execute on function public.app_public_config() to anon, authenticated;

-- Everything the app needs to know about the signed-in user's access.
create or replace function public.my_entitlements()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_uid uuid := auth.uid();
  v_plan record;
  v_banned boolean := false;
begin
  if v_uid is null then
    raise exception using errcode = '42501', message = 'not_authenticated';
  end if;
  select * into v_plan from private.effective_plan(v_uid);
  begin
    execute 'select coalesce(banned_until > now(), false) from auth.users where id = $1' into v_banned using v_uid;
  exception when undefined_column then
    v_banned := false;
  end;
  return jsonb_build_object(
    'plan', (select jsonb_build_object('code', p.code, 'name', p.name, 'status', v_plan.status,
                                       'expires_at', v_plan.expires_at, 'assigned', v_plan.assigned)
               from private.app_plans p where p.id = v_plan.plan_id),
    'features', private.feature_map(v_uid),
    'config', private.config_json(true),
    'blocked', coalesce(v_banned, false),
    'announcements', coalesce((
      select jsonb_agg(jsonb_build_object('id', a.id, 'title', a.title, 'body', a.body, 'level', a.level,
                                          'starts_at', a.starts_at, 'read', r.user_id is not null)
                       order by a.starts_at desc)
        from (select * from private.announcements a
               where a.is_active and a.starts_at <= now() and (a.ends_at is null or a.ends_at > now())
                 and (a.audience = 'all'
                      or (a.audience = 'user' and a.user_id = v_uid)
                      or (a.audience = 'plan' and a.plan_id = v_plan.plan_id))
               order by a.starts_at desc limit 10) a
        left join private.announcement_reads r on r.announcement_id = a.id and r.user_id = v_uid), '[]'::jsonb)
  );
end $$;
revoke execute on function public.my_entitlements() from public, anon;
grant  execute on function public.my_entitlements() to authenticated;

create or replace function public.mark_announcement_read(p_id uuid)
returns void language sql security definer set search_path = '' as $$
  insert into private.announcement_reads (announcement_id, user_id)
  select p_id, auth.uid() where auth.uid() is not null
     and exists (select 1 from private.announcements where id = p_id)
  on conflict do nothing
$$;
revoke execute on function public.mark_announcement_read(uuid) from public, anon;
grant  execute on function public.mark_announcement_read(uuid) to authenticated;

-- Sign-ups can be closed from the admin panel.
create or replace function private.check_signups_open()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if coalesce((select value from private.app_settings where key = 'signups_open'), 'true'::jsonb) = 'false'::jsonb then
    raise exception using errcode = '42501', message = 'signups_closed';
  end if;
  return new;
end $$;
drop trigger if exists check_signups_open on auth.users;
create trigger check_signups_open before insert on auth.users
  for each row execute function private.check_signups_open();

-- ---------------------------------------------------------------------------
-- Admin: who am I, dashboard
-- ---------------------------------------------------------------------------
create or replace function public.admin_whoami()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v_role text;
begin
  v_role := private.require_admin('support');
  return jsonb_build_object('user_id', auth.uid(), 'role', v_role,
                            'email', (select email from auth.users where id = auth.uid()));
end $$;

create or replace function public.admin_stats()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v jsonb;
  v_active7 bigint := null;
  v_banned bigint := null;
begin
  perform private.require_admin('support');
  begin
    execute 'select count(*) filter (where last_sign_in_at > now() - interval ''7 days''),
                    count(*) filter (where banned_until > now()) from auth.users'
       into v_active7, v_banned;
  exception when undefined_column then null;
  end;
  select jsonb_build_object(
    'users_total',      (select count(*) from auth.users),
    'signups_today',    (select count(*) from auth.users where created_at >= date_trunc('day', now())),
    'signups_7d',       (select count(*) from auth.users where created_at > now() - interval '7 days'),
    'signups_30d',      (select count(*) from auth.users where created_at > now() - interval '30 days'),
    'active_7d',        v_active7,
    'banned',           v_banned,
    'onboarded',        (select count(*) from public.profiles where onboarding_completed_at is not null),
    'scheduled_deletion', (select count(*) from public.profiles where deletion_scheduled_for is not null),
    'admins',           (select count(*) from private.platform_admins),
    'by_plan', coalesce((
        select jsonb_agg(jsonb_build_object('code', p.code, 'name', p.name, 'users', x.n) order by p.sort_order)
          from private.app_plans p
          join (select e.plan_id, count(*) n
                  from auth.users u cross join lateral private.effective_plan(u.id) e
                 group by e.plan_id) x on x.plan_id = p.id), '[]'::jsonb),
    'expiring_7d',      (select count(*) from private.plan_subscriptions
                          where expires_at between now() and now() + interval '7 days'
                            and status in ('trial','active','past_due')),
    'revenue_this_month', coalesce((
        select jsonb_agg(jsonb_build_object('currency', currency_code, 'amount', round(amount, 2)::text))
          from (select currency_code, sum(amount) amount from private.plan_payments
                 where status = 'paid' and paid_at >= date_trunc('month', now())
                 group by currency_code) r), '[]'::jsonb),
    'signups_by_day', coalesce((
        select jsonb_agg(jsonb_build_object('day', d::date, 'n', (select count(*) from auth.users
                                                                  where created_at >= d and created_at < d + interval '1 day'))
                         order by d)
          from generate_series(date_trunc('day', now()) - interval '29 days', date_trunc('day', now()), interval '1 day') d), '[]'::jsonb),
    'open_announcements', (select count(*) from private.announcements
                            where is_active and starts_at <= now() and (ends_at is null or ends_at > now()))
  ) into v;
  return v;
end $$;

-- ---------------------------------------------------------------------------
-- Admin: users
-- ---------------------------------------------------------------------------
-- Reads auth.users columns that a plain test database may not have; missing ones come back null.
create or replace function private.auth_user_extra(p_uid uuid)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v jsonb;
begin
  begin
    execute 'select jsonb_build_object(''last_sign_in_at'', last_sign_in_at, ''email_confirmed_at'', email_confirmed_at,
                                       ''banned_until'', banned_until)
               from auth.users where id = $1' into v using p_uid;
  exception when undefined_column then
    v := jsonb_build_object('last_sign_in_at', null, 'email_confirmed_at', null, 'banned_until', null);
  end;
  return coalesce(v, '{}'::jsonb);
end $$;

create or replace function public.admin_list_users(
  p_search text default null, p_plan text default null, p_filter text default null,
  p_limit int default 50, p_offset int default 0)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_rows jsonb;
  v_total bigint;
  v_q text := nullif(trim(coalesce(p_search, '')), '');
begin
  perform private.require_admin('support');
  with base as (
    select u.id, u.email, u.created_at, pr.display_name, pr.default_currency, pr.onboarding_completed_at,
           pr.deletion_scheduled_for, private.auth_user_extra(u.id) x,
           e.plan_id, e.status as plan_status, e.expires_at, p.code as plan_code, p.name as plan_name,
           exists (select 1 from private.platform_admins a where a.user_id = u.id) as is_admin
      from auth.users u
      left join public.profiles pr on pr.id = u.id
      cross join lateral private.effective_plan(u.id) e
      left join private.app_plans p on p.id = e.plan_id
     where (v_q is null or u.email ilike '%' || v_q || '%' or pr.display_name ilike '%' || v_q || '%'
            or u.id::text = v_q)
       and (p_plan is null or p.code = p_plan)
  ), filtered as (
    select * from base b
     where case coalesce(p_filter, '')
             when 'banned'      then (b.x->>'banned_until') is not null and (b.x->>'banned_until')::timestamptz > now()
             when 'unconfirmed' then (b.x->>'email_confirmed_at') is null
             when 'admins'      then b.is_admin
             when 'deleting'    then b.deletion_scheduled_for is not null
             when 'expiring'    then b.expires_at between now() and now() + interval '7 days'
             when 'expired'     then b.plan_status = 'expired'
             else true end
  )
  select (select count(*) from filtered),
         coalesce((select jsonb_agg(jsonb_build_object(
            'id', f.id, 'email', f.email, 'name', f.display_name, 'created_at', f.created_at,
            'last_sign_in_at', f.x->'last_sign_in_at', 'email_confirmed_at', f.x->'email_confirmed_at',
            'banned_until', f.x->'banned_until', 'plan_code', f.plan_code, 'plan_name', f.plan_name,
            'plan_status', f.plan_status, 'plan_expires_at', f.expires_at, 'is_admin', f.is_admin,
            'onboarded', f.onboarding_completed_at is not null, 'deletion_scheduled_for', f.deletion_scheduled_for)
            order by f.created_at desc)
            from (select * from filtered order by created_at desc
                   limit least(greatest(coalesce(p_limit, 50), 1), 200) offset greatest(coalesce(p_offset, 0), 0)) f), '[]'::jsonb)
    into v_total, v_rows;
  return jsonb_build_object('total', v_total, 'rows', v_rows);
end $$;

create or replace function public.admin_get_user(p_uid uuid)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_user record;
  v_plan record;
begin
  perform private.require_admin('support');
  select u.id, u.email, u.created_at, u.raw_user_meta_data into v_user from auth.users u where u.id = p_uid;
  if v_user.id is null then
    raise exception using errcode = 'P0002', message = 'user_not_found';
  end if;
  select * into v_plan from private.effective_plan(p_uid);
  return jsonb_build_object(
    'id', v_user.id, 'email', v_user.email, 'created_at', v_user.created_at,
    'auth', private.auth_user_extra(p_uid),
    'profile', (select jsonb_build_object('display_name', display_name, 'default_currency', default_currency,
                                          'country_code', country_code, 'language', language, 'timezone', timezone,
                                          'onboarding_completed_at', onboarding_completed_at,
                                          'deletion_scheduled_for', deletion_scheduled_for,
                                          'data_cleared_at', data_cleared_at)
                  from public.profiles where id = p_uid),
    'admin_role', (select role from private.platform_admins where user_id = p_uid),
    'plan', (select jsonb_build_object('id', p.id, 'code', p.code, 'name', p.name, 'status', v_plan.status,
                                       'expires_at', v_plan.expires_at, 'assigned', v_plan.assigned)
               from private.app_plans p where p.id = v_plan.plan_id),
    'subscription', (select to_jsonb(s) from private.plan_subscriptions s where s.user_id = p_uid),
    'features', private.feature_map(p_uid),
    'overrides', coalesce((select jsonb_agg(jsonb_build_object('feature_key', feature_key, 'enabled', enabled,
                                                               'note', note, 'expires_at', expires_at) order by feature_key)
                             from private.user_feature_overrides where user_id = p_uid), '[]'::jsonb),
    'payments', coalesce((select jsonb_agg(jsonb_build_object('id', pp.id, 'amount', round(pp.amount, 2)::text, 'currency', pp.currency_code,
                                                              'method', pp.method, 'status', pp.status, 'reference', pp.reference,
                                                              'paid_at', pp.paid_at, 'plan', p.name, 'note', pp.note,
                                                              'period_start', pp.period_start, 'period_end', pp.period_end)
                                           order by pp.paid_at desc)
                            from private.plan_payments pp left join private.app_plans p on p.id = pp.plan_id
                           where pp.user_id = p_uid), '[]'::jsonb),
    'history', coalesce((select jsonb_agg(jsonb_build_object('action', e.action, 'status', e.status, 'plan', p.name,
                                                             'expires_at', e.expires_at, 'note', e.note, 'created_at', e.created_at)
                                          order by e.created_at desc)
                           from private.plan_subscription_events e left join private.app_plans p on p.id = e.plan_id
                          where e.user_id = p_uid), '[]'::jsonb),
    'counts', jsonb_build_object(
       'accounts',     (select count(*) from public.accounts where user_id = p_uid and deleted_at is null),
       'transactions', (select count(*) from public.transactions where user_id = p_uid and deleted_at is null),
       'budgets',      (select count(*) from public.budgets where user_id = p_uid and deleted_at is null),
       'debts',        (select count(*) from public.debts where user_id = p_uid and deleted_at is null),
       'households',   (select count(*) from public.household_members where user_id = p_uid and status = 'active' and deleted_at is null)),
    'last_transaction_at', (select max(created_at) from public.transactions where user_id = p_uid)
  );
end $$;

-- Ends every session of the user (their phones are signed out at the next refresh).
create or replace function private.revoke_sessions(p_uid uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  begin
    execute 'delete from auth.sessions where user_id = $1' using p_uid;
    return true;
  exception when undefined_table or insufficient_privilege then
    return false;
  end;
end $$;
revoke execute on function private.revoke_sessions(uuid) from public, anon, authenticated;

create or replace function public.admin_sign_out_user(p_uid uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
declare v boolean;
begin
  perform private.require_admin('support');
  v := private.revoke_sessions(p_uid);
  perform private.admin_log('sign_out_user', p_uid, jsonb_build_object('revoked', v));
  return v;
end $$;

-- Blocks sign-in until p_until (null unblocks). Admins cannot block themselves or an owner.
create or replace function public.admin_set_ban(p_uid uuid, p_until timestamptz, p_reason text default '')
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  if p_uid = auth.uid() then
    raise exception using errcode = '42501', message = 'cannot_ban_self';
  end if;
  if exists (select 1 from private.platform_admins where user_id = p_uid and role = 'owner') then
    raise exception using errcode = '42501', message = 'cannot_ban_owner';
  end if;
  execute 'update auth.users set banned_until = $2, updated_at = now() where id = $1' using p_uid, p_until;
  if p_until is not null and p_until > now() then
    perform private.revoke_sessions(p_uid);
  end if;
  perform private.admin_log(case when p_until is null then 'unban_user' else 'ban_user' end, p_uid,
                            jsonb_build_object('until', p_until, 'reason', coalesce(p_reason, '')));
end $$;

-- Sets a new password (bcrypt, as Supabase Auth stores it) and signs the user out everywhere.
create or replace function public.admin_set_password(p_uid uuid, p_password text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_revoked boolean;
begin
  perform private.require_admin('admin');
  if p_password is null or char_length(p_password) < 8 or char_length(p_password) > 72 then
    raise exception using errcode = '22023', message = 'password_length';
  end if;
  if exists (select 1 from private.platform_admins where user_id = p_uid and role = 'owner')
     and private.current_admin_role() <> 'owner' then
    raise exception using errcode = '42501', message = 'owner_only';
  end if;
  execute 'update auth.users set encrypted_password = extensions.crypt($2, extensions.gen_salt(''bf'', 10)),
                                 updated_at = now() where id = $1' using p_uid, p_password;
  v_revoked := private.revoke_sessions(p_uid);
  perform private.admin_log('set_password', p_uid, jsonb_build_object('sessions_revoked', v_revoked));
  return jsonb_build_object('password_set', true, 'sessions_revoked', v_revoked);
end $$;

create or replace function public.admin_confirm_email(p_uid uuid)
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  execute 'update auth.users set email_confirmed_at = coalesce(email_confirmed_at, now()), updated_at = now() where id = $1'
    using p_uid;
  perform private.admin_log('confirm_email', p_uid);
end $$;

create or replace function public.admin_update_profile(p_uid uuid, p_display_name text)
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  if char_length(coalesce(trim(p_display_name), '')) not between 1 and 100 then
    raise exception using errcode = '22023', message = 'invalid_name';
  end if;
  update public.profiles set display_name = trim(p_display_name), updated_at = now() where id = p_uid;
  perform private.admin_log('update_profile', p_uid, jsonb_build_object('display_name', trim(p_display_name)));
end $$;

-- Records that a password-reset email was sent from the panel (the email itself goes through Supabase Auth).
create or replace function public.admin_note_action(p_action text, p_uid uuid default null, p_details jsonb default '{}'::jsonb)
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  if p_action not in ('send_password_reset','send_magic_link','export_users') then
    raise exception using errcode = '22023', message = 'invalid_action';
  end if;
  perform private.admin_log(p_action, p_uid, p_details);
end $$;

-- Erases an account and everything in it (same as the user's own "Delete account now").
create or replace function public.admin_delete_user(p_uid uuid, p_confirm_email text)
returns void language plpgsql security definer set search_path = '' as $$
declare v_email text;
begin
  perform private.require_admin('admin');
  select email into v_email from auth.users where id = p_uid;
  if v_email is null then
    raise exception using errcode = 'P0002', message = 'user_not_found';
  end if;
  if lower(coalesce(p_confirm_email, '')) <> lower(v_email) then
    raise exception using errcode = '22023', message = 'confirm_mismatch';
  end if;
  if p_uid = auth.uid() then
    raise exception using errcode = '42501', message = 'cannot_delete_self';
  end if;
  if exists (select 1 from private.platform_admins where user_id = p_uid and role = 'owner') then
    raise exception using errcode = '42501', message = 'cannot_delete_owner';
  end if;
  perform private.admin_log('delete_user', p_uid);
  perform private.erase_user(p_uid);
end $$;

-- Read-only view of a user's money records. Every view is written to the audit log.
create or replace function public.admin_user_financials(p_uid uuid, p_reason text)
returns jsonb language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  if char_length(coalesce(trim(p_reason), '')) < 5 then
    raise exception using errcode = '22023', message = 'reason_required';
  end if;
  perform private.admin_log('view_financial_data', p_uid, jsonb_build_object('reason', trim(p_reason)));
  return jsonb_build_object(
    'accounts', coalesce((select jsonb_agg(jsonb_build_object('name', b.name, 'type', b.type, 'currency', b.currency_code,
                                                              'balance', b.balance::text, 'archived', b.archived_at is not null)
                                           order by b.name)
                            from public.account_balances b where b.user_id = p_uid), '[]'::jsonb),
    'transactions', coalesce((select jsonb_agg(jsonb_build_object('date', t.txn_date, 'kind', t.kind, 'amount', t.amount::text,
                                                                  'currency', t.currency_code, 'description', t.description,
                                                                  'account', a.name, 'category', c.name)
                                               order by t.txn_date desc, t.created_at desc)
                                from (select * from public.transactions where user_id = p_uid and deleted_at is null
                                       order by txn_date desc, created_at desc limit 100) t
                                left join public.accounts a on a.id = t.account_id
                                left join public.categories c on c.id = t.category_id), '[]'::jsonb),
    'budgets', coalesce((select jsonb_agg(jsonb_build_object('name', name, 'period', period, 'limit', total_limit::text,
                                                             'currency', currency_code))
                           from public.budgets where user_id = p_uid and deleted_at is null), '[]'::jsonb),
    'debts', coalesce((select jsonb_agg(jsonb_build_object('counterparty', counterparty_name, 'direction', direction,
                                                           'outstanding', total_outstanding::text, 'currency', currency_code,
                                                           'status', status))
                         from public.debt_balances where user_id = p_uid), '[]'::jsonb),
    'bills', coalesce((select jsonb_agg(jsonb_build_object('name', name, 'type', bill_type, 'amount', expected_amount::text,
                                                           'currency', currency_code, 'status', status))
                         from public.bills where user_id = p_uid and deleted_at is null), '[]'::jsonb),
    'subscriptions', coalesce((select jsonb_agg(jsonb_build_object('name', name, 'amount', amount::text,
                                                                   'currency', currency_code, 'status', status))
                                 from public.subscriptions where user_id = p_uid and deleted_at is null), '[]'::jsonb)
  );
end $$;

-- ---------------------------------------------------------------------------
-- Admin: plans, features, subscriptions, payments
-- ---------------------------------------------------------------------------
create or replace function public.admin_list_plans()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return coalesce((select jsonb_agg(jsonb_build_object(
      'id', p.id, 'code', p.code, 'name', p.name, 'description', p.description, 'price', round(p.price, 2)::text,
      'currency', p.currency_code, 'billing_period', p.billing_period, 'trial_days', p.trial_days,
      'is_default', p.is_default, 'is_active', p.is_active, 'sort_order', p.sort_order,
      'features', coalesce((select jsonb_object_agg(pf.feature_key, pf.enabled) from private.app_plan_features pf
                             where pf.plan_id = p.id), '{}'::jsonb),
      'users', (select count(*) from private.plan_subscriptions s where s.plan_id = p.id
                 and s.status in ('trial','active','past_due') and (s.expires_at is null or s.expires_at > now())))
    order by p.sort_order, p.name) from private.app_plans p), '[]'::jsonb);
end $$;

create or replace function public.admin_save_plan(
  p_id uuid, p_code text, p_name text, p_description text, p_price numeric, p_currency text,
  p_billing_period text, p_trial_days int, p_is_active boolean, p_sort_order int)
returns uuid language plpgsql security definer set search_path = '' as $$
declare v_id uuid := p_id;
begin
  perform private.require_admin('admin');
  if v_id is null then
    insert into private.app_plans (code, name, description, price, currency_code, billing_period, trial_days, is_active, sort_order)
    values (lower(trim(p_code)), trim(p_name), coalesce(p_description, ''), coalesce(p_price, 0), upper(coalesce(p_currency, 'PKR')),
            coalesce(p_billing_period, 'monthly'), coalesce(p_trial_days, 0), coalesce(p_is_active, true), coalesce(p_sort_order, 0))
    returning id into v_id;
    -- A new plan starts with every feature on.
    insert into private.app_plan_features (plan_id, feature_key, enabled)
    select v_id, key, true from private.app_features on conflict do nothing;
    perform private.admin_log('create_plan', null, jsonb_build_object('plan', lower(trim(p_code))));
  else
    if exists (select 1 from private.app_plans where id = v_id and is_default) and p_is_active is false then
      raise exception using errcode = '22023', message = 'default_plan_must_stay_active';
    end if;
    update private.app_plans
       set name = trim(p_name), description = coalesce(p_description, ''), price = coalesce(p_price, 0),
           currency_code = upper(coalesce(p_currency, currency_code)), billing_period = coalesce(p_billing_period, billing_period),
           trial_days = coalesce(p_trial_days, trial_days), is_active = coalesce(p_is_active, is_active),
           sort_order = coalesce(p_sort_order, sort_order), updated_at = now()
     where id = v_id;
    if not found then
      raise exception using errcode = 'P0002', message = 'plan_not_found';
    end if;
    perform private.admin_log('update_plan', null, jsonb_build_object('plan_id', v_id, 'name', trim(p_name),
                                                                      'price', coalesce(p_price, 0)::text));
  end if;
  return v_id;
end $$;

create or replace function public.admin_set_default_plan(p_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  if not exists (select 1 from private.app_plans where id = p_id and is_active) then
    raise exception using errcode = 'P0002', message = 'plan_not_found';
  end if;
  update private.app_plans set is_default = false, updated_at = now() where is_default and id <> p_id;
  update private.app_plans set is_default = true, updated_at = now() where id = p_id;
  perform private.admin_log('set_default_plan', null, jsonb_build_object('plan_id', p_id));
end $$;

create or replace function public.admin_list_features()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return coalesce((select jsonb_agg(jsonb_build_object(
      'key', f.key, 'name', f.name, 'description', f.description, 'category', f.category,
      'enabled_globally', f.enabled_globally,
      'overrides', (select count(*) from private.user_feature_overrides o where o.feature_key = f.key))
    order by f.sort_order, f.name) from private.app_features f), '[]'::jsonb);
end $$;

create or replace function public.admin_set_feature_global(p_key text, p_enabled boolean)
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  update private.app_features set enabled_globally = p_enabled, updated_at = now() where key = p_key;
  if not found then raise exception using errcode = 'P0002', message = 'feature_not_found'; end if;
  perform private.admin_log('set_feature_global', null, jsonb_build_object('feature', p_key, 'enabled', p_enabled));
end $$;

create or replace function public.admin_set_plan_feature(p_plan uuid, p_key text, p_enabled boolean)
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  insert into private.app_plan_features (plan_id, feature_key, enabled) values (p_plan, p_key, p_enabled)
  on conflict (plan_id, feature_key) do update set enabled = excluded.enabled;
  perform private.admin_log('set_plan_feature', null, jsonb_build_object('plan_id', p_plan, 'feature', p_key, 'enabled', p_enabled));
end $$;

-- p_enabled null removes the override (the plan decides again).
create or replace function public.admin_set_user_feature(p_uid uuid, p_key text, p_enabled boolean,
                                                         p_note text default '', p_expires_at timestamptz default null)
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  if p_enabled is null then
    delete from private.user_feature_overrides where user_id = p_uid and feature_key = p_key;
  else
    insert into private.user_feature_overrides (user_id, feature_key, enabled, note, expires_at, created_by)
    values (p_uid, p_key, p_enabled, coalesce(p_note, ''), p_expires_at, auth.uid())
    on conflict (user_id, feature_key) do update
      set enabled = excluded.enabled, note = excluded.note, expires_at = excluded.expires_at,
          created_by = excluded.created_by, created_at = now();
  end if;
  perform private.admin_log('set_user_feature', p_uid, jsonb_build_object('feature', p_key, 'enabled', p_enabled,
                                                                          'expires_at', p_expires_at));
end $$;

-- Puts a user on a plan. p_expires_at null = no end date.
create or replace function public.admin_set_user_plan(p_uid uuid, p_plan uuid, p_status text,
                                                      p_expires_at timestamptz, p_note text default '')
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  if not exists (select 1 from auth.users where id = p_uid) then
    raise exception using errcode = 'P0002', message = 'user_not_found';
  end if;
  if not exists (select 1 from private.app_plans where id = p_plan) then
    raise exception using errcode = 'P0002', message = 'plan_not_found';
  end if;
  insert into private.plan_subscriptions (user_id, plan_id, status, expires_at, note, updated_by)
  values (p_uid, p_plan, coalesce(p_status, 'active'), p_expires_at, coalesce(p_note, ''), auth.uid())
  on conflict (user_id) do update
    set plan_id = excluded.plan_id, status = excluded.status, expires_at = excluded.expires_at,
        note = excluded.note, updated_by = excluded.updated_by, updated_at = now(),
        started_at = case when private.plan_subscriptions.plan_id <> excluded.plan_id then now()
                          else private.plan_subscriptions.started_at end;
  insert into private.plan_subscription_events (user_id, plan_id, status, expires_at, action, note, admin_id)
  values (p_uid, p_plan, coalesce(p_status, 'active'), p_expires_at, 'set_plan', coalesce(p_note, ''), auth.uid());
  perform private.admin_log('set_user_plan', p_uid, jsonb_build_object('plan_id', p_plan, 'status', p_status,
                                                                       'expires_at', p_expires_at));
end $$;

-- Back to the default plan.
create or replace function public.admin_clear_user_plan(p_uid uuid, p_note text default '')
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  delete from private.plan_subscriptions where user_id = p_uid;
  insert into private.plan_subscription_events (user_id, plan_id, status, action, note, admin_id)
  values (p_uid, private.default_plan_id(), 'active', 'reset_to_default', coalesce(p_note, ''), auth.uid());
  perform private.admin_log('clear_user_plan', p_uid);
end $$;

create or replace function public.admin_list_subscriptions(p_filter text default null, p_limit int default 100, p_offset int default 0)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return jsonb_build_object(
    'total', (select count(*) from private.plan_subscriptions s
               where case coalesce(p_filter, '')
                       when 'expiring' then s.expires_at between now() and now() + interval '7 days'
                       when 'expired'  then s.expires_at <= now() or s.status = 'expired'
                       when 'trial'    then s.status = 'trial'
                       else true end),
    'rows', coalesce((select jsonb_agg(r order by (r->>'expires_at') nulls last) from (
        select jsonb_build_object('user_id', s.user_id, 'email', u.email, 'name', pr.display_name,
                                  'plan', p.name, 'plan_code', p.code, 'status', s.status, 'started_at', s.started_at,
                                  'expires_at', s.expires_at, 'note', s.note, 'updated_at', s.updated_at) r
          from private.plan_subscriptions s
          join auth.users u on u.id = s.user_id
          left join public.profiles pr on pr.id = s.user_id
          join private.app_plans p on p.id = s.plan_id
         where case coalesce(p_filter, '')
                 when 'expiring' then s.expires_at between now() and now() + interval '7 days'
                 when 'expired'  then s.expires_at <= now() or s.status = 'expired'
                 when 'trial'    then s.status = 'trial'
                 else true end
         order by s.expires_at nulls last
         limit least(greatest(coalesce(p_limit, 100), 1), 500) offset greatest(coalesce(p_offset, 0), 0)) x), '[]'::jsonb));
end $$;

create or replace function public.admin_record_payment(
  p_uid uuid, p_plan uuid, p_amount numeric, p_currency text, p_method text, p_status text,
  p_reference text, p_paid_at timestamptz, p_period_start date, p_period_end date, p_note text,
  p_extend_plan boolean default false)
returns uuid language plpgsql security definer set search_path = '' as $$
declare v_id uuid;
begin
  perform private.require_admin('admin');
  if p_amount is null or p_amount < 0 then
    raise exception using errcode = '22023', message = 'invalid_amount';
  end if;
  insert into private.plan_payments (user_id, plan_id, amount, currency_code, method, status, reference,
                                    paid_at, period_start, period_end, note, recorded_by)
  values (p_uid, p_plan, round(p_amount, 2), upper(coalesce(p_currency, 'PKR')), coalesce(p_method, 'other'),
          coalesce(p_status, 'paid'), coalesce(trim(p_reference), ''), coalesce(p_paid_at, now()),
          p_period_start, p_period_end, coalesce(p_note, ''), auth.uid())
  returning id into v_id;
  -- Optionally put the user on that plan until the end of the paid period (the last day counts in full,
  -- Pakistan time, the same as dates picked in the admin panel).
  if coalesce(p_extend_plan, false) and p_uid is not null and p_plan is not null and coalesce(p_status, 'paid') = 'paid' then
    perform public.admin_set_user_plan(p_uid, p_plan, 'active',
            case when p_period_end is null then null
                 else (p_period_end::timestamp + interval '23 hours 59 minutes 59 seconds') at time zone 'Asia/Karachi' end,
            'Payment ' || coalesce(nullif(trim(p_reference), ''), v_id::text));
  end if;
  perform private.admin_log('record_payment', p_uid, jsonb_build_object('payment_id', v_id, 'amount', round(p_amount, 2)::text,
                                                                        'currency', upper(coalesce(p_currency, 'PKR'))));
  return v_id;
end $$;

create or replace function public.admin_update_payment_status(p_id uuid, p_status text, p_note text default null)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid uuid;
begin
  perform private.require_admin('admin');
  update private.plan_payments set status = p_status, note = coalesce(p_note, note) where id = p_id returning user_id into v_uid;
  if not found then raise exception using errcode = 'P0002', message = 'payment_not_found'; end if;
  perform private.admin_log('update_payment', v_uid, jsonb_build_object('payment_id', p_id, 'status', p_status));
end $$;

create or replace function public.admin_list_payments(p_search text default null, p_limit int default 100, p_offset int default 0)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v_q text := nullif(trim(coalesce(p_search, '')), '');
begin
  perform private.require_admin('support');
  return jsonb_build_object(
    'totals', coalesce((select jsonb_agg(jsonb_build_object('currency', currency_code, 'amount', round(amount, 2)::text))
                          from (select currency_code, sum(amount) amount from private.plan_payments
                                 where status = 'paid' group by currency_code) t), '[]'::jsonb),
    'rows', coalesce((select jsonb_agg(r order by (r->>'paid_at') desc) from (
        select jsonb_build_object('id', pp.id, 'user_id', pp.user_id, 'email', u.email, 'plan', p.name,
                                  'amount', round(pp.amount, 2)::text, 'currency', pp.currency_code, 'method', pp.method,
                                  'status', pp.status, 'reference', pp.reference, 'paid_at', pp.paid_at,
                                  'period_start', pp.period_start, 'period_end', pp.period_end, 'note', pp.note) r
          from private.plan_payments pp
          left join auth.users u on u.id = pp.user_id
          left join private.app_plans p on p.id = pp.plan_id
         where v_q is null or u.email ilike '%' || v_q || '%' or pp.reference ilike '%' || v_q || '%'
         order by pp.paid_at desc
         limit least(greatest(coalesce(p_limit, 100), 1), 500) offset greatest(coalesce(p_offset, 0), 0)) x), '[]'::jsonb));
end $$;

-- ---------------------------------------------------------------------------
-- Admin: announcements, settings, admins, audit log
-- ---------------------------------------------------------------------------
create or replace function public.admin_list_announcements()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return coalesce((select jsonb_agg(jsonb_build_object(
      'id', a.id, 'title', a.title, 'body', a.body, 'level', a.level, 'audience', a.audience,
      'plan_id', a.plan_id, 'plan', p.name, 'user_id', a.user_id, 'user_email', u.email,
      'starts_at', a.starts_at, 'ends_at', a.ends_at, 'is_active', a.is_active, 'created_at', a.created_at,
      'reads', (select count(*) from private.announcement_reads r where r.announcement_id = a.id))
    order by a.created_at desc)
    from private.announcements a
    left join private.app_plans p on p.id = a.plan_id
    left join auth.users u on u.id = a.user_id), '[]'::jsonb);
end $$;

create or replace function public.admin_save_announcement(
  p_id uuid, p_title text, p_body text, p_level text, p_audience text, p_plan uuid, p_user uuid,
  p_starts_at timestamptz, p_ends_at timestamptz, p_is_active boolean)
returns uuid language plpgsql security definer set search_path = '' as $$
declare v_id uuid := p_id;
begin
  perform private.require_admin('admin');
  if v_id is null then
    insert into private.announcements (title, body, level, audience, plan_id, user_id, starts_at, ends_at, is_active, created_by)
    values (trim(p_title), coalesce(p_body, ''), coalesce(p_level, 'info'), coalesce(p_audience, 'all'),
            case when p_audience = 'plan' then p_plan end, case when p_audience = 'user' then p_user end,
            coalesce(p_starts_at, now()), p_ends_at, coalesce(p_is_active, true), auth.uid())
    returning id into v_id;
    perform private.admin_log('create_announcement', p_user, jsonb_build_object('id', v_id, 'title', trim(p_title)));
  else
    update private.announcements
       set title = trim(p_title), body = coalesce(p_body, ''), level = coalesce(p_level, level),
           audience = coalesce(p_audience, audience),
           plan_id = case when coalesce(p_audience, audience) = 'plan' then p_plan end,
           user_id = case when coalesce(p_audience, audience) = 'user' then p_user end,
           starts_at = coalesce(p_starts_at, starts_at), ends_at = p_ends_at,
           is_active = coalesce(p_is_active, is_active), updated_at = now()
     where id = v_id;
    if not found then raise exception using errcode = 'P0002', message = 'announcement_not_found'; end if;
    perform private.admin_log('update_announcement', p_user, jsonb_build_object('id', v_id, 'title', trim(p_title)));
  end if;
  return v_id;
end $$;

create or replace function public.admin_delete_announcement(p_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  delete from private.announcements where id = p_id;
  perform private.admin_log('delete_announcement', null, jsonb_build_object('id', p_id));
end $$;

create or replace function public.admin_get_config()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return coalesce((select jsonb_agg(jsonb_build_object('key', key, 'value', value, 'description', description,
                                                       'is_public', is_public, 'updated_at', updated_at) order by key)
                     from private.app_settings), '[]'::jsonb);
end $$;

create or replace function public.admin_set_config(p_key text, p_value jsonb)
returns void language plpgsql security definer set search_path = '' as $$
declare v_old jsonb;
begin
  perform private.require_admin('admin');
  select value into v_old from private.app_settings where key = p_key;
  if not found then raise exception using errcode = 'P0002', message = 'setting_not_found'; end if;
  if jsonb_typeof(v_old) <> jsonb_typeof(p_value) then
    raise exception using errcode = '22023', message = 'setting_type_mismatch';
  end if;
  update private.app_settings set value = p_value, updated_at = now(), updated_by = auth.uid() where key = p_key;
  perform private.admin_log('set_config', null, jsonb_build_object('key', p_key, 'from', v_old, 'to', p_value));
end $$;

-- App versions (public.app_config, read by the apps for the force-update screen).
create or replace function public.admin_list_app_versions()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return coalesce((select jsonb_agg(jsonb_build_object('platform', platform, 'min_supported_version', min_supported_version,
                                                       'latest_version', latest_version, 'update_message', update_message,
                                                       'store_url', store_url, 'updated_at', updated_at) order by platform)
                     from public.app_config), '[]'::jsonb);
end $$;

create or replace function public.admin_set_app_version(p_platform text, p_min text, p_latest text,
                                                        p_message text, p_store_url text)
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.require_admin('admin');
  if p_min !~ '^[0-9]+(\.[0-9]+){0,3}$' or p_latest !~ '^[0-9]+(\.[0-9]+){0,3}$' then
    raise exception using errcode = '22023', message = 'invalid_version';
  end if;
  update public.app_config
     set min_supported_version = p_min, latest_version = p_latest,
         update_message = nullif(trim(coalesce(p_message, '')), ''),
         store_url = nullif(trim(coalesce(p_store_url, '')), ''), updated_at = now()
   where platform = p_platform;
  if not found then raise exception using errcode = 'P0002', message = 'platform_not_found'; end if;
  perform private.admin_log('set_app_version', null, jsonb_build_object('platform', p_platform, 'min', p_min, 'latest', p_latest));
end $$;

create or replace function public.admin_list_admins()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return coalesce((select jsonb_agg(jsonb_build_object('user_id', a.user_id, 'email', u.email, 'name', pr.display_name,
                                                       'role', a.role, 'created_at', a.created_at) order by a.created_at)
                     from private.platform_admins a
                     join auth.users u on u.id = a.user_id
                     left join public.profiles pr on pr.id = a.user_id), '[]'::jsonb);
end $$;

create or replace function public.admin_set_admin(p_email text, p_role text)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid uuid;
begin
  perform private.require_admin('owner');
  select id into v_uid from auth.users where lower(email) = lower(trim(p_email));
  if v_uid is null then raise exception using errcode = 'P0002', message = 'user_not_found'; end if;
  if v_uid = auth.uid() then raise exception using errcode = '42501', message = 'cannot_change_self'; end if;
  if p_role is null then
    delete from private.platform_admins where user_id = v_uid;
  elsif p_role in ('owner','admin','support') then
    insert into private.platform_admins (user_id, role, created_by) values (v_uid, p_role, auth.uid())
    on conflict (user_id) do update set role = excluded.role;
  else
    raise exception using errcode = '22023', message = 'invalid_role';
  end if;
  perform private.admin_log('set_admin', v_uid, jsonb_build_object('role', p_role));
end $$;

create or replace function public.admin_audit_log(p_target uuid default null, p_action text default null,
                                                  p_limit int default 100, p_offset int default 0)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return coalesce((select jsonb_agg(r order by (r->>'created_at') desc) from (
      select jsonb_build_object('id', l.id, 'action', l.action, 'details', l.details, 'created_at', l.created_at,
                                'admin_email', ua.email, 'target_user_id', l.target_user_id, 'target_email', ut.email) r
        from private.admin_audit_log l
        left join auth.users ua on ua.id = l.admin_id
        left join auth.users ut on ut.id = l.target_user_id
       where (p_target is null or l.target_user_id = p_target)
         and (p_action is null or l.action = p_action)
       order by l.created_at desc
       limit least(greatest(coalesce(p_limit, 100), 1), 500) offset greatest(coalesce(p_offset, 0), 0)) x), '[]'::jsonb);
end $$;

-- Every admin_* function is callable by signed-in users and checks the role itself.
do $$
declare f record;
begin
  for f in select p.oid::regprocedure as sig from pg_proc p join pg_namespace n on n.oid = p.pronamespace
            where n.nspname = 'public' and p.proname like 'admin\_%' loop
    execute format('revoke execute on function %s from public, anon', f.sig);
    execute format('grant execute on function %s to authenticated', f.sig);
  end loop;
  for f in select p.oid::regprocedure as sig from pg_proc p join pg_namespace n on n.oid = p.pronamespace
            where n.nspname = 'private' and p.proname in ('admin_rank','effective_plan','feature_map','config_json',
                                                          'default_plan_id','auth_user_extra','check_signups_open') loop
    execute format('revoke execute on function %s from public, anon, authenticated', f.sig);
  end loop;
end $$;

notify pgrst, 'reload schema';

-- >>> 20261201002600_admin_enforcement.sql
-- ============================================================================
-- ProMoney Management — 2600 admin enforcement and admin tools
--   * A feature switched off in the admin panel is now refused by the database
--     itself: new rows for that feature are rejected with `feature_disabled`
--     (any app version, any client). Existing rows can still be read, edited and
--     deleted, so nothing gets stuck. Scheduled jobs (no signed-in user) are not
--     affected.
--   * Faster admin lists and dashboard (no per-row dynamic SQL).
--   * New admin functions: revenue report, feature usage, user notes, user
--     activity (devices, data counts), bulk actions, CSV exports, list sorting.
--   * Safe to run again.
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2600 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

-- ---------------------------------------------------------------------------
-- One feature for one user (same rules as private.feature_map, without building the whole map)
-- ---------------------------------------------------------------------------
create or replace function private.feature_enabled(p_uid uuid, p_key text)
returns boolean language sql stable security definer set search_path = '' as $$
  select coalesce(
    (select o.enabled from private.user_feature_overrides o
      where o.user_id = p_uid and o.feature_key = p_key and (o.expires_at is null or o.expires_at > now())),
    (select case when not f.enabled_globally then false
                 else coalesce((select pf.enabled from private.app_plan_features pf
                                 where pf.feature_key = f.key
                                   and pf.plan_id = (select plan_id from private.effective_plan(p_uid))), true) end
       from private.app_features f where f.key = p_key),
    true)
$$;
revoke execute on function private.feature_enabled(uuid, text) from public, anon, authenticated;

-- Before-insert gate. TG_ARGV[0] is the feature key, or 'recurring' for recurring_rules
-- (bill and reminder rules belong to Bills, subscription rules to Subscriptions).
create or replace function private.tg_feature_gate()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := auth.uid();
  v_key text := tg_argv[0];
  v_dup boolean;
begin
  if v_uid is null then
    return new;                      -- scheduled jobs and the SQL Editor
  end if;
  if v_key = 'recurring' then
    v_key := case new.rule_type when 'bill' then 'bills' when 'reminder' then 'bills'
                                when 'subscription' then 'subscriptions' else null end;
    if v_key is null then return new; end if;
  end if;
  if private.feature_enabled(v_uid, v_key) then
    return new;
  end if;
  -- The app replays a create it already sent (same id) and the server ignores the duplicate:
  -- let such a replay through so it is ignored, not refused.
  if to_jsonb(new) ? 'id' then
    execute format('select exists (select 1 from %I.%I where id = $1)', tg_table_schema, tg_table_name)
      into v_dup using new.id;
    if v_dup then return new; end if;
  end if;
  -- The optional first budget made by onboarding is skipped rather than failing sign-up.
  if tg_table_name = 'budgets'
     and (select onboarding_completed_at from public.profiles where id = v_uid) = now() then
    return null;
  end if;
  raise exception using errcode = 'P0001', message = 'feature_disabled', detail = v_key,
                        hint = 'This feature is switched off for this account.';
end $$;
revoke execute on function private.tg_feature_gate() from public, anon, authenticated;

do $$
declare
  g record;
begin
  for g in select * from (values
      ('budgets', 'budgets'), ('budget_categories', 'budgets'),
      ('bills', 'bills'), ('recurring_rules', 'recurring'), ('subscriptions', 'subscriptions'),
      ('savings_goals', 'goals'), ('savings_contributions', 'goals'),
      ('emergency_funds', 'emergency_fund'),
      ('debts', 'debts'), ('debt_payments', 'debts'), ('debt_charges', 'debts'),
      ('credit_cards', 'credit_cards'), ('card_installment_plans', 'emi'),
      ('committees', 'committees'), ('committee_payments', 'committees'),
      ('households', 'family'), ('household_members', 'family'), ('household_invitations', 'family'),
      ('household_join_codes', 'family'), ('shared_expenses', 'family')) as t(tbl, feature)
  loop
    if to_regclass('public.' || g.tbl) is not null then
      execute format('drop trigger if exists tg_00_feature_gate on public.%I', g.tbl);
      execute format('create trigger tg_00_feature_gate before insert on public.%I
                        for each row execute function private.tg_feature_gate(%L)', g.tbl, g.feature);
    end if;
  end loop;
end $$;

-- Which table holds a feature's data (for usage counts in the admin panel).
create or replace function private.feature_table(p_key text)
returns text language sql immutable set search_path = '' as $$
  select case p_key
    when 'budgets' then 'budgets' when 'bills' then 'bills' when 'subscriptions' then 'subscriptions'
    when 'goals' then 'savings_goals' when 'emergency_fund' then 'emergency_funds'
    when 'debts' then 'debts' when 'credit_cards' then 'credit_cards' when 'emi' then 'card_installment_plans'
    when 'committees' then 'committees' when 'family' then 'household_members' end
$$;

-- ---------------------------------------------------------------------------
-- Faster reads: auth columns are read directly (every Supabase project has them)
-- ---------------------------------------------------------------------------
create or replace function private.auth_user_extra(p_uid uuid)
returns jsonb language sql stable security definer set search_path = '' as $$
  select coalesce((select jsonb_build_object('last_sign_in_at', last_sign_in_at,
                                             'email_confirmed_at', email_confirmed_at,
                                             'banned_until', banned_until)
                     from auth.users where id = p_uid), '{}'::jsonb)
$$;

-- Every user with their plan in force, in one pass (no function call per row).
create or replace function private.users_with_plan()
returns table (id uuid, email text, created_at timestamptz, last_sign_in_at timestamptz,
               email_confirmed_at timestamptz, banned_until timestamptz, display_name text,
               default_currency char(3), onboarding_completed_at timestamptz, deletion_scheduled_for timestamptz,
               plan_id uuid, plan_code text, plan_name text, plan_price numeric, plan_status text,
               plan_expires_at timestamptz, plan_assigned boolean, admin_role text)
language sql stable security definer set search_path = '' as $$
  with d as (select private.default_plan_id() as id),
  b as (
    select u.id, u.email::text, u.created_at, u.last_sign_in_at, u.email_confirmed_at, u.banned_until,
           pr.display_name::text, pr.default_currency, pr.onboarding_completed_at, pr.deletion_scheduled_for,
           case when s.user_id is not null and s.status in ('trial','active','past_due')
                     and (s.expires_at is null or s.expires_at > now())
                then s.plan_id else (select id from d) end as plan_id,
           case when s.user_id is null then 'active'
                when s.status in ('trial','active','past_due') and s.expires_at is not null and s.expires_at <= now() then 'expired'
                else s.status end as plan_status,
           s.expires_at, s.user_id is not null as assigned, a.role
      from auth.users u
      left join public.profiles pr on pr.id = u.id
      left join private.plan_subscriptions s on s.user_id = u.id
      left join private.platform_admins a on a.user_id = u.id)
  select b.id, b.email, b.created_at, b.last_sign_in_at, b.email_confirmed_at, b.banned_until, b.display_name,
         b.default_currency, b.onboarding_completed_at, b.deletion_scheduled_for,
         b.plan_id, p.code, p.name, p.price, b.plan_status, b.expires_at, b.assigned, b.role
    from b left join private.app_plans p on p.id = b.plan_id
$$;
revoke execute on function private.users_with_plan() from public, anon, authenticated;

create or replace function private.admin_users_query(
  p_search text, p_plan text, p_filter text, p_sort text, p_limit int, p_offset int, p_cap int)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_q text := nullif(trim(coalesce(p_search, '')), '');
  v_total bigint;
  v_rows jsonb;
begin
  with f as materialized (
    select * from private.users_with_plan() b
     where (v_q is null or b.email ilike '%' || v_q || '%' or b.display_name ilike '%' || v_q || '%'
            or b.id::text = v_q)
       and (p_plan is null or p_plan = '' or b.plan_code = p_plan)
       and case coalesce(p_filter, '')
             when 'banned'      then b.banned_until > now()
             when 'unconfirmed' then b.email_confirmed_at is null
             when 'admins'      then b.admin_role is not null
             when 'deleting'    then b.deletion_scheduled_for is not null
             when 'expiring'    then b.plan_expires_at between now() and now() + interval '7 days'
             when 'expired'     then b.plan_status = 'expired'
             when 'active7'     then b.last_sign_in_at > now() - interval '7 days'
             when 'inactive30'  then b.last_sign_in_at is null or b.last_sign_in_at < now() - interval '30 days'
             when 'paid'        then b.plan_assigned and coalesce(b.plan_price, 0) > 0 and b.plan_status <> 'expired'
             when 'not_onboarded' then b.onboarding_completed_at is null
             else true end)
  select (select count(*) from f),
         coalesce((select jsonb_agg(jsonb_build_object(
            'id', x.id, 'email', x.email, 'name', x.display_name, 'created_at', x.created_at,
            'last_sign_in_at', x.last_sign_in_at, 'email_confirmed_at', x.email_confirmed_at,
            'banned_until', x.banned_until, 'plan_code', x.plan_code, 'plan_name', x.plan_name,
            'plan_status', x.plan_status, 'plan_expires_at', x.plan_expires_at, 'is_admin', x.admin_role is not null,
            'admin_role', x.admin_role, 'currency', x.default_currency,
            'onboarded', x.onboarding_completed_at is not null, 'deletion_scheduled_for', x.deletion_scheduled_for)
            order by x.rn)
            from (select f.*, row_number() over (order by
                          case when p_sort = 'oldest' then f.created_at end asc,
                          case when p_sort = 'last_sign_in' then f.last_sign_in_at end desc nulls last,
                          case when p_sort = 'email' then lower(f.email) end asc,
                          case when p_sort = 'name' then lower(coalesce(f.display_name, f.email)) end asc,
                          f.created_at desc) rn
                    from f
                   order by rn
                   limit least(greatest(coalesce(p_limit, 50), 1), p_cap) offset greatest(coalesce(p_offset, 0), 0)) x),
           '[]'::jsonb)
    into v_total, v_rows;
  return jsonb_build_object('total', v_total, 'rows', v_rows);
end $$;
revoke execute on function private.admin_users_query(text, text, text, text, int, int, int) from public, anon, authenticated;

drop function if exists public.admin_list_users(text, text, text, int, int);
create or replace function public.admin_list_users(
  p_search text default null, p_plan text default null, p_filter text default null,
  p_limit int default 50, p_offset int default 0, p_sort text default null)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return private.admin_users_query(p_search, p_plan, p_filter, p_sort, p_limit, p_offset, 200);
end $$;

-- Up to 10 000 users for a CSV download (admins only; logged).
create or replace function public.admin_export_users(
  p_search text default null, p_plan text default null, p_filter text default null, p_sort text default null)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v jsonb;
begin
  perform private.require_admin('admin');
  v := private.admin_users_query(p_search, p_plan, p_filter, p_sort, 10000, 0, 10000);
  perform private.admin_log('export_users', null, jsonb_build_object('rows', jsonb_array_length(v->'rows'),
                            'search', p_search, 'plan', p_plan, 'filter', p_filter));
  return v;
end $$;

create or replace function public.admin_stats()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v jsonb;
begin
  perform private.require_admin('support');
  with u as materialized (select * from private.users_with_plan())
  select jsonb_build_object(
    'users_total',      (select count(*) from u),
    'signups_today',    (select count(*) from u where created_at >= date_trunc('day', now() at time zone 'Asia/Karachi') at time zone 'Asia/Karachi'),
    'signups_7d',       (select count(*) from u where created_at > now() - interval '7 days'),
    'signups_30d',      (select count(*) from u where created_at > now() - interval '30 days'),
    'active_today',     (select count(*) from u where last_sign_in_at > now() - interval '1 day'),
    'active_7d',        (select count(*) from u where last_sign_in_at > now() - interval '7 days'),
    'active_30d',       (select count(*) from u where last_sign_in_at > now() - interval '30 days'),
    'banned',           (select count(*) from u where banned_until > now()),
    'unconfirmed',      (select count(*) from u where email_confirmed_at is null),
    'onboarded',        (select count(*) from u where onboarding_completed_at is not null),
    'scheduled_deletion', (select count(*) from u where deletion_scheduled_for is not null),
    'admins',           (select count(*) from private.platform_admins),
    'paying',           (select count(*) from u where plan_assigned and coalesce(plan_price, 0) > 0 and plan_status <> 'expired'),
    'by_plan', coalesce((
        select jsonb_agg(jsonb_build_object('code', p.code, 'name', p.name, 'users', coalesce(x.n, 0)) order by p.sort_order)
          from private.app_plans p
          left join (select plan_id, count(*) n from u group by plan_id) x on x.plan_id = p.id
         where p.is_active or coalesce(x.n, 0) > 0), '[]'::jsonb),
    'expiring_7d',      (select count(*) from private.plan_subscriptions
                          where expires_at between now() and now() + interval '7 days'
                            and status in ('trial','active','past_due')),
    'features_off',     (select count(*) from private.app_features where not enabled_globally),
    'revenue_this_month', coalesce((
        select jsonb_agg(jsonb_build_object('currency', currency_code, 'amount', round(amount, 2)::text))
          from (select currency_code, sum(amount) amount from private.plan_payments
                 where status = 'paid' and paid_at >= date_trunc('month', now())
                 group by currency_code) r), '[]'::jsonb),
    'signups_by_day', coalesce((
        select jsonb_agg(jsonb_build_object('day', d.day, 'n', coalesce(c.n, 0)) order by d.day)
          from (select generate_series((now() at time zone 'Asia/Karachi')::date - 29,
                                       (now() at time zone 'Asia/Karachi')::date, interval '1 day')::date as day) d
          left join (select (created_at at time zone 'Asia/Karachi')::date as day, count(*) n
                       from u where created_at > now() - interval '31 days' group by 1) c on c.day = d.day), '[]'::jsonb),
    'open_announcements', (select count(*) from private.announcements
                            where is_active and starts_at <= now() and (ends_at is null or ends_at > now())),
    'maintenance_mode', coalesce((select value from private.app_settings where key = 'maintenance_mode'), 'false'::jsonb),
    'signups_open',     coalesce((select value from private.app_settings where key = 'signups_open'), 'true'::jsonb),
    'recent_signups', coalesce((
        select jsonb_agg(jsonb_build_object('id', id, 'email', email, 'name', display_name, 'created_at', created_at)
                         order by created_at desc)
          from (select * from u order by created_at desc limit 5) r), '[]'::jsonb)
  ) into v;
  return v;
end $$;

-- ---------------------------------------------------------------------------
-- User notes (support notes only admins see)
-- ---------------------------------------------------------------------------
create table if not exists private.admin_user_notes (
  id         uuid primary key default gen_random_uuid(),
  user_id    uuid not null references auth.users(id) on delete cascade,
  body       text not null check (char_length(body) between 1 and 1000),
  created_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now()
);
create index if not exists admin_user_notes_user_idx on private.admin_user_notes (user_id, created_at desc);
alter table private.admin_user_notes enable row level security;
revoke all on private.admin_user_notes from public, anon, authenticated;

create or replace function public.admin_add_user_note(p_uid uuid, p_body text)
returns uuid language plpgsql security definer set search_path = '' as $$
declare v_id uuid;
begin
  perform private.require_admin('support');
  if char_length(trim(coalesce(p_body, ''))) = 0 then
    raise exception using errcode = '22023', message = 'note_empty';
  end if;
  if not exists (select 1 from auth.users where id = p_uid) then
    raise exception using errcode = 'P0002', message = 'user_not_found';
  end if;
  insert into private.admin_user_notes (user_id, body, created_by) values (p_uid, left(trim(p_body), 1000), auth.uid())
  returning id into v_id;
  perform private.admin_log('add_user_note', p_uid, jsonb_build_object('note_id', v_id));
  return v_id;
end $$;

create or replace function public.admin_delete_user_note(p_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare v_uid uuid; v_by uuid;
begin
  perform private.require_admin('support');
  select user_id, created_by into v_uid, v_by from private.admin_user_notes where id = p_id;
  if v_uid is null then raise exception using errcode = 'P0002', message = 'note_not_found'; end if;
  -- Support staff may delete only their own notes; admins and owners any note.
  if v_by is distinct from auth.uid() and private.admin_rank(private.current_admin_role()) < private.admin_rank('admin') then
    raise exception using errcode = '42501', message = 'not_admin';
  end if;
  delete from private.admin_user_notes where id = p_id;
  perform private.admin_log('delete_user_note', v_uid, jsonb_build_object('note_id', p_id));
end $$;

-- Counts one table's live rows for a user; 0 when the table or column does not exist.
create or replace function private.count_rows(p_table text, p_uid uuid)
returns bigint language plpgsql stable security definer set search_path = '' as $$
declare v bigint;
begin
  if to_regclass('public.' || p_table) is null then return 0; end if;
  begin
    execute format('select count(*) from public.%I where user_id = $1 and deleted_at is null', p_table) into v using p_uid;
  exception when undefined_column then
    execute format('select count(*) from public.%I where user_id = $1', p_table) into v using p_uid;
  end;
  return coalesce(v, 0);
end $$;
revoke execute on function private.count_rows(text, uuid) from public, anon, authenticated;

create or replace function public.admin_get_user(p_uid uuid)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_user record;
  v_plan record;
begin
  perform private.require_admin('support');
  select u.id, u.email, u.created_at, u.raw_user_meta_data into v_user from auth.users u where u.id = p_uid;
  if v_user.id is null then
    raise exception using errcode = 'P0002', message = 'user_not_found';
  end if;
  select * into v_plan from private.effective_plan(p_uid);
  return jsonb_build_object(
    'id', v_user.id, 'email', v_user.email, 'created_at', v_user.created_at,
    'auth', private.auth_user_extra(p_uid),
    'profile', (select jsonb_build_object('display_name', display_name, 'default_currency', default_currency,
                                          'country_code', country_code, 'language', language, 'timezone', timezone,
                                          'onboarding_completed_at', onboarding_completed_at,
                                          'deletion_scheduled_for', deletion_scheduled_for,
                                          'data_cleared_at', data_cleared_at)
                  from public.profiles where id = p_uid),
    'admin_role', (select role from private.platform_admins where user_id = p_uid),
    'plan', (select jsonb_build_object('id', p.id, 'code', p.code, 'name', p.name, 'status', v_plan.status,
                                       'expires_at', v_plan.expires_at, 'assigned', v_plan.assigned)
               from private.app_plans p where p.id = v_plan.plan_id),
    'subscription', (select to_jsonb(s) from private.plan_subscriptions s where s.user_id = p_uid),
    'features', private.feature_map(p_uid),
    'overrides', coalesce((select jsonb_agg(jsonb_build_object('feature_key', feature_key, 'enabled', enabled,
                                                               'note', note, 'expires_at', expires_at) order by feature_key)
                             from private.user_feature_overrides where user_id = p_uid), '[]'::jsonb),
    'payments', coalesce((select jsonb_agg(jsonb_build_object('id', pp.id, 'amount', round(pp.amount, 2)::text, 'currency', pp.currency_code,
                                                              'method', pp.method, 'status', pp.status, 'reference', pp.reference,
                                                              'paid_at', pp.paid_at, 'plan', p.name, 'note', pp.note,
                                                              'period_start', pp.period_start, 'period_end', pp.period_end)
                                           order by pp.paid_at desc)
                            from private.plan_payments pp left join private.app_plans p on p.id = pp.plan_id
                           where pp.user_id = p_uid), '[]'::jsonb),
    'history', coalesce((select jsonb_agg(jsonb_build_object('action', e.action, 'status', e.status, 'plan', p.name,
                                                             'expires_at', e.expires_at, 'note', e.note, 'created_at', e.created_at)
                                          order by e.created_at desc)
                           from private.plan_subscription_events e left join private.app_plans p on p.id = e.plan_id
                          where e.user_id = p_uid), '[]'::jsonb),
    'counts', jsonb_build_object(
       'accounts',       private.count_rows('accounts', p_uid),
       'transactions',   private.count_rows('transactions', p_uid),
       'budgets',        private.count_rows('budgets', p_uid),
       'bills',          private.count_rows('bills', p_uid),
       'subscriptions',  private.count_rows('subscriptions', p_uid),
       'goals',          private.count_rows('savings_goals', p_uid),
       'debts',          private.count_rows('debts', p_uid),
       'credit_cards',   private.count_rows('credit_cards', p_uid),
       'committees',     private.count_rows('committees', p_uid),
       'households',     (select count(*) from public.household_members where user_id = p_uid and status = 'active' and deleted_at is null)),
    'last_transaction_at', (select max(created_at) from public.transactions where user_id = p_uid),
    'devices', coalesce((select jsonb_agg(jsonb_build_object('id', d.id, 'platform', d.platform, 'device_name', d.device_name,
                                                             'model', d.model, 'os_version', d.os_version,
                                                             'app_version', d.app_version, 'last_seen_at', d.last_seen_at,
                                                             'revoked_at', d.revoked_at, 'created_at', d.created_at)
                                          order by d.last_seen_at desc nulls last)
                           from public.user_devices d where d.user_id = p_uid and d.deleted_at is null), '[]'::jsonb),
    'notes', coalesce((select jsonb_agg(jsonb_build_object('id', n.id, 'body', n.body, 'created_at', n.created_at,
                                                           'by', ua.email, 'mine', n.created_by = auth.uid())
                                        order by n.created_at desc)
                         from private.admin_user_notes n left join auth.users ua on ua.id = n.created_by
                        where n.user_id = p_uid), '[]'::jsonb),
    'recent_admin_actions', coalesce((select jsonb_agg(r order by (r->>'created_at') desc) from (
        select jsonb_build_object('action', l.action, 'details', l.details, 'created_at', l.created_at, 'admin_email', ua.email) r
          from private.admin_audit_log l left join auth.users ua on ua.id = l.admin_id
         where l.target_user_id = p_uid order by l.created_at desc limit 20) x), '[]'::jsonb)
  );
end $$;

-- ---------------------------------------------------------------------------
-- Bulk actions (each user is handled on its own; one failure does not stop the rest)
-- ---------------------------------------------------------------------------
create or replace function private.bulk_check(p_uids uuid[])
returns void language plpgsql immutable set search_path = '' as $$
begin
  if p_uids is null or cardinality(p_uids) = 0 then
    raise exception using errcode = '22023', message = 'no_users_selected';
  end if;
  if cardinality(p_uids) > 500 then
    raise exception using errcode = '22023', message = 'too_many_users';
  end if;
end $$;

create or replace function public.admin_bulk_action(p_uids uuid[], p_action text, p_args jsonb default '{}'::jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid;
  v_done int := 0;
  v_failed jsonb := '[]'::jsonb;
  a jsonb := coalesce(p_args, '{}'::jsonb);
begin
  perform private.require_admin(case when p_action = 'sign_out' then 'support' else 'admin' end);
  perform private.bulk_check(p_uids);
  if p_action not in ('set_plan','clear_plan','ban','unban','sign_out','set_feature','confirm_email') then
    raise exception using errcode = '22023', message = 'invalid_action';
  end if;
  foreach v_uid in array (select array_agg(distinct x) from unnest(p_uids) x) loop
    begin
      case p_action
        when 'set_plan' then
          perform public.admin_set_user_plan(v_uid, (a->>'plan_id')::uuid, coalesce(a->>'status', 'active'),
                                             nullif(a->>'expires_at', '')::timestamptz, coalesce(a->>'note', 'Bulk'));
        when 'clear_plan' then
          perform public.admin_clear_user_plan(v_uid, coalesce(a->>'note', 'Bulk'));
        when 'ban' then
          perform public.admin_set_ban(v_uid, (a->>'until')::timestamptz, coalesce(a->>'reason', ''));
        when 'unban' then
          perform public.admin_set_ban(v_uid, null, coalesce(a->>'reason', ''));
        when 'sign_out' then
          perform public.admin_sign_out_user(v_uid);
        when 'set_feature' then
          perform public.admin_set_user_feature(v_uid, a->>'feature', (a->>'enabled')::boolean, coalesce(a->>'note', 'Bulk'), null);
        when 'confirm_email' then
          perform public.admin_confirm_email(v_uid);
      end case;
      v_done := v_done + 1;
    exception when others then
      v_failed := v_failed || jsonb_build_object('id', v_uid, 'error', sqlerrm);
    end;
  end loop;
  perform private.admin_log('bulk_' || p_action, null,
                            jsonb_build_object('users', cardinality(p_uids), 'done', v_done,
                                               'failed', jsonb_array_length(v_failed), 'args', a));
  return jsonb_build_object('done', v_done, 'failed', v_failed);
end $$;

-- ---------------------------------------------------------------------------
-- Revenue
-- ---------------------------------------------------------------------------
create or replace function public.admin_revenue(p_months int default 12)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_from timestamptz;
  v_months int := least(greatest(coalesce(p_months, 12), 1), 36);
begin
  perform private.require_admin('support');
  v_from := date_trunc('month', now() at time zone 'Asia/Karachi') at time zone 'Asia/Karachi'
            - make_interval(months => v_months - 1);
  return jsonb_build_object(
    'months', v_months,
    'by_month', coalesce((select jsonb_agg(jsonb_build_object('month', m, 'currency', currency_code,
                                                              'amount', round(amount, 2)::text, 'payments', n)
                                           order by m, currency_code)
        from (select to_char(paid_at at time zone 'Asia/Karachi', 'YYYY-MM') m, currency_code, sum(amount) amount, count(*) n
                from private.plan_payments where status = 'paid' and paid_at >= v_from
               group by 1, 2) t), '[]'::jsonb),
    'by_plan', coalesce((select jsonb_agg(jsonb_build_object('plan', coalesce(plan, 'No plan'), 'currency', currency_code,
                                                             'amount', round(amount, 2)::text, 'payments', n)
                                          order by amount desc)
        from (select p.name plan, pp.currency_code, sum(pp.amount) amount, count(*) n
                from private.plan_payments pp left join private.app_plans p on p.id = pp.plan_id
               where pp.status = 'paid' and pp.paid_at >= v_from group by 1, 2) t), '[]'::jsonb),
    'by_method', coalesce((select jsonb_agg(jsonb_build_object('method', method, 'currency', currency_code,
                                                               'amount', round(amount, 2)::text, 'payments', n)
                                            order by amount desc)
        from (select method, currency_code, sum(amount) amount, count(*) n
                from private.plan_payments where status = 'paid' and paid_at >= v_from group by 1, 2) t), '[]'::jsonb),
    'totals', coalesce((select jsonb_agg(jsonb_build_object('currency', currency_code, 'amount', round(amount, 2)::text,
                                                            'payments', n, 'refunded', round(refunded, 2)::text))
        from (select currency_code, sum(amount) filter (where status = 'paid') amount, count(*) filter (where status = 'paid') n,
                     coalesce(sum(amount) filter (where status = 'refunded'), 0) refunded
                from private.plan_payments where paid_at >= v_from group by 1) t), '[]'::jsonb),
    -- Monthly recurring revenue from current paid plans (quarterly / 3, yearly / 12; lifetime and free count 0).
    'mrr', coalesce((select jsonb_agg(jsonb_build_object('currency', currency_code, 'amount', round(amount, 2)::text))
        from (select p.currency_code,
                     sum(case p.billing_period when 'monthly' then p.price when 'quarterly' then p.price / 3
                                               when 'yearly' then p.price / 12 else 0 end) amount
                from private.plan_subscriptions s join private.app_plans p on p.id = s.plan_id
               where s.status in ('active','past_due') and (s.expires_at is null or s.expires_at > now()) and p.price > 0
               group by 1) t), '[]'::jsonb),
    'paying_users', (select count(*) from private.plan_subscriptions s join private.app_plans p on p.id = s.plan_id
                      where s.status in ('active','past_due') and (s.expires_at is null or s.expires_at > now()) and p.price > 0),
    'trial_users', (select count(*) from private.plan_subscriptions
                     where status = 'trial' and (expires_at is null or expires_at > now())),
    'expiring_30d', (select count(*) from private.plan_subscriptions
                      where status in ('trial','active','past_due') and expires_at between now() and now() + interval '30 days'),
    'expired_30d', (select count(*) from private.plan_subscriptions
                     where expires_at between now() - interval '30 days' and now()),
    'new_paying_30d', (select count(*) from (select user_id from private.plan_payments where status = 'paid' and user_id is not null
                                              group by user_id having min(paid_at) > now() - interval '30 days') t),
    'pending_payments', (select count(*) from private.plan_payments where status = 'pending')
  );
end $$;

-- Up to 10 000 payments for a CSV download (admins only; logged).
create or replace function public.admin_export_payments(p_search text default null)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_q text := nullif(trim(coalesce(p_search, '')), ''); v jsonb;
begin
  perform private.require_admin('admin');
  select coalesce(jsonb_agg(r order by (r->>'paid_at') desc), '[]'::jsonb) into v from (
    select jsonb_build_object('id', pp.id, 'email', u.email, 'plan', p.name, 'amount', round(pp.amount, 2)::text,
                              'currency', pp.currency_code, 'method', pp.method, 'status', pp.status,
                              'reference', pp.reference, 'paid_at', pp.paid_at, 'period_start', pp.period_start,
                              'period_end', pp.period_end, 'note', pp.note) r
      from private.plan_payments pp
      left join auth.users u on u.id = pp.user_id
      left join private.app_plans p on p.id = pp.plan_id
     where v_q is null or u.email ilike '%' || v_q || '%' or pp.reference ilike '%' || v_q || '%'
     order by pp.paid_at desc limit 10000) x;
  perform private.admin_log('export_payments', null, jsonb_build_object('rows', jsonb_array_length(v), 'search', p_search));
  return v;
end $$;

-- ---------------------------------------------------------------------------
-- Feature usage: who can use each feature and how many people have data in it
-- ---------------------------------------------------------------------------
create or replace function public.admin_feature_usage()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  f record;
  v_tbl text;
  v_users bigint;
  v_out jsonb := '[]'::jsonb;
begin
  perform private.require_admin('support');
  for f in select * from private.app_features order by sort_order loop
    v_tbl := private.feature_table(f.key);
    v_users := null;
    if v_tbl is not null and to_regclass('public.' || v_tbl) is not null then
      begin
        execute format('select count(distinct user_id) from public.%I where deleted_at is null', v_tbl) into v_users;
      exception when undefined_column then
        execute format('select count(distinct user_id) from public.%I', v_tbl) into v_users;
      end;
    end if;
    v_out := v_out || jsonb_build_object(
      'key', f.key, 'name', f.name, 'category', f.category, 'enabled_globally', f.enabled_globally,
      'users_with_data', v_users,
      'overrides_on',  (select count(*) from private.user_feature_overrides o
                         where o.feature_key = f.key and o.enabled and (o.expires_at is null or o.expires_at > now())),
      'overrides_off', (select count(*) from private.user_feature_overrides o
                         where o.feature_key = f.key and not o.enabled and (o.expires_at is null or o.expires_at > now())),
      'plans_off', coalesce((select jsonb_agg(p.name order by p.sort_order) from private.app_plan_features pf
                              join private.app_plans p on p.id = pf.plan_id
                             where pf.feature_key = f.key and not pf.enabled), '[]'::jsonb),
      'enforced_by_server', v_tbl is not null);
  end loop;
  return v_out;
end $$;

-- Every user who has a feature switched on or off personally.
create or replace function public.admin_feature_overrides(p_key text)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_admin('support');
  return coalesce((select jsonb_agg(jsonb_build_object('user_id', o.user_id, 'email', u.email, 'enabled', o.enabled,
                                                       'note', o.note, 'expires_at', o.expires_at, 'created_at', o.created_at)
                                    order by o.created_at desc)
                     from private.user_feature_overrides o join auth.users u on u.id = o.user_id
                    where o.feature_key = p_key), '[]'::jsonb);
end $$;

-- ---------------------------------------------------------------------------
-- Audit log: filter by admin, action and text
-- ---------------------------------------------------------------------------
drop function if exists public.admin_audit_log(uuid, text, int, int);
create or replace function public.admin_audit_log(p_target uuid default null, p_action text default null,
                                                  p_limit int default 100, p_offset int default 0,
                                                  p_search text default null)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v_q text := nullif(trim(coalesce(p_search, '')), '');
begin
  perform private.require_admin('support');
  return coalesce((select jsonb_agg(r order by (r->>'created_at') desc) from (
      select jsonb_build_object('id', l.id, 'action', l.action, 'details', l.details, 'created_at', l.created_at,
                                'admin_email', ua.email, 'target_user_id', l.target_user_id, 'target_email', ut.email) r
        from private.admin_audit_log l
        left join auth.users ua on ua.id = l.admin_id
        left join auth.users ut on ut.id = l.target_user_id
       where (p_target is null or l.target_user_id = p_target)
         and (p_action is null or p_action = '' or l.action = p_action)
         and (v_q is null or ua.email ilike '%' || v_q || '%' or ut.email ilike '%' || v_q || '%')
       order by l.created_at desc
       limit least(greatest(coalesce(p_limit, 100), 1), 500) offset greatest(coalesce(p_offset, 0), 0)) x), '[]'::jsonb);
end $$;

create index if not exists admin_audit_log_action_idx on private.admin_audit_log (action, created_at desc);
create index if not exists plan_payments_status_idx on private.plan_payments (status, paid_at desc);
create index if not exists user_feature_overrides_key_idx on private.user_feature_overrides (feature_key);

-- ---------------------------------------------------------------------------
-- Grants: every admin_* function is callable by signed-in users and checks the role itself
-- ---------------------------------------------------------------------------
do $$
declare f record;
begin
  for f in select p.oid::regprocedure as sig from pg_proc p join pg_namespace n on n.oid = p.pronamespace
            where n.nspname = 'public' and p.proname like 'admin\_%' loop
    execute format('revoke execute on function %s from public, anon', f.sig);
    execute format('grant execute on function %s to authenticated', f.sig);
  end loop;
  for f in select p.oid::regprocedure as sig from pg_proc p join pg_namespace n on n.oid = p.pronamespace
            where n.nspname = 'private' and p.proname in ('auth_user_extra','users_with_plan','admin_users_query',
                                                          'feature_enabled','tg_feature_gate','count_rows',
                                                          'bulk_check','feature_table') loop
    execute format('revoke execute on function %s from public, anon, authenticated', f.sig);
  end loop;
end $$;

notify pgrst, 'reload schema';

-- >>> 20261201002700_speed_android_scope.sql
-- ============================================================================
-- ProMoney Management — 2700 speed and Android-only admin switches
--   * Faster sign-up: the default categories were looked up without an index
--     (every sign-up read every user's categories; it got slower as users grew).
--   * Indexes for every per-user table and every foreign key that had none,
--     plus transactions by (user, category, date) for category reports.
--   * Admin switches (feature on/off, sign-ups closed) now apply to the Android
--     app only. The iOS and web apps keep working as before. The Android app
--     marks its requests with the header `x-pm-platform: android` and its
--     sign-ups with `platform = android` in the user metadata.
--   * No existing column, function argument or result field is changed.
--   * Safe to run again.
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2700 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

-- ---------------------------------------------------------------------------
-- Which app sent this request ('android', 'ios', 'web' or null when unknown)
-- ---------------------------------------------------------------------------
create or replace function private.request_platform()
returns text language plpgsql stable set search_path = '' as $$
declare
  v text := nullif(current_setting('request.headers', true), '');
begin
  if v is null then return null; end if;
  return lower(nullif(v::jsonb ->> 'x-pm-platform', ''));
exception when others then
  return null;
end $$;
revoke execute on function private.request_platform() from public, anon, authenticated;

-- ---------------------------------------------------------------------------
-- Default categories: the parent lookup now uses the (user_id, system_key) index
-- ---------------------------------------------------------------------------
create or replace function private.seed_default_categories(p_user uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
  r record; v_parent uuid;
begin
  for r in
    select * from (values
      -- kind, parent_key, key, name, icon
      ('income',  null, 'income.salary',        'Salary',               'briefcase'),
      ('income',  null, 'income.freelance',     'Freelancing',          'laptop'),
      ('income',  null, 'income.business',      'Business income',      'store'),
      ('income',  null, 'income.rental',        'Rental income',        'home'),
      ('income',  null, 'income.commission',    'Commission',           'percent'),
      ('income',  null, 'income.investment',    'Investment income',    'trending-up'),
      ('income',  null, 'income.interest',      'Interest received',    'landmark'),
      ('income',  null, 'income.gifts',         'Gifts received',       'gift'),
      ('income',  null, 'income.other',         'Other income',         'plus-circle'),
      ('expense', null, 'expense.food',         'Food',                 'utensils'),
      ('expense', 'expense.food', 'expense.food.groceries', 'Groceries',  'shopping-cart'),
      ('expense', 'expense.food', 'expense.food.dining',    'Dining out', 'coffee'),
      ('expense', null, 'expense.transport',    'Transport',            'car'),
      ('expense', 'expense.transport', 'expense.transport.fuel',        'Fuel',               'fuel'),
      ('expense', 'expense.transport', 'expense.transport.ride_hailing','Ride hailing',       'navigation'),
      ('expense', 'expense.transport', 'expense.transport.maintenance', 'Vehicle maintenance','wrench'),
      ('expense', null, 'expense.housing',      'Housing',              'home'),
      ('expense', 'expense.housing', 'expense.housing.rent',        'Rent',        'key'),
      ('expense', 'expense.housing', 'expense.housing.maintenance', 'Maintenance', 'hammer'),
      ('expense', null, 'expense.utilities',    'Utilities',            'zap'),
      ('expense', 'expense.utilities', 'expense.utilities.electricity', 'Electricity', 'zap'),
      ('expense', 'expense.utilities', 'expense.utilities.gas',         'Gas',         'flame'),
      ('expense', 'expense.utilities', 'expense.utilities.water',       'Water',       'droplet'),
      ('expense', 'expense.utilities', 'expense.utilities.internet',    'Internet',    'wifi'),
      ('expense', 'expense.utilities', 'expense.utilities.mobile',      'Mobile',      'smartphone'),
      ('expense', null, 'expense.education',    'Education',            'graduation-cap'),
      ('expense', null, 'expense.health',       'Health',               'heart-pulse'),
      ('expense', null, 'expense.insurance',    'Insurance',            'shield'),
      ('expense', null, 'expense.shopping',     'Shopping',             'shopping-bag'),
      ('expense', null, 'expense.family',       'Family & household',   'users'),
      ('expense', null, 'expense.entertainment','Entertainment',        'film'),
      ('expense', null, 'expense.subscriptions','Subscriptions',        'repeat'),
      ('expense', null, 'expense.travel',       'Travel',               'plane'),
      ('expense', null, 'expense.personal_care','Personal care',        'sparkles'),
      ('expense', null, 'expense.giving',       'Zakat, charity & gifts','hand-heart'),
      ('expense', null, 'expense.financial',    'Financial charges',    'landmark'),
      ('expense', 'expense.financial', 'expense.financial.bank_fees',     'Bank fees',            'receipt'),
      ('expense', 'expense.financial', 'expense.financial.card_interest', 'Card interest & fees', 'credit-card'),
      ('expense', 'expense.financial', 'expense.financial.loan_interest', 'Loan interest',        'percent'),
      ('expense', 'expense.financial', 'expense.financial.taxes',         'Taxes',                'file-text'),
      ('expense', null, 'expense.other',        'Other expenses',       'more-horizontal')
    ) as v(kind, parent_key, key, name, icon)
  loop
    v_parent := null;
    if r.parent_key is not null then
      select id into v_parent from public.categories where user_id = p_user and system_key = r.parent_key and deleted_at is null;
    end if;
    insert into public.categories (user_id, parent_id, kind, name, system_key, icon)
    values (p_user, v_parent, r.kind::public.category_kind, r.name, r.key, r.icon)
    on conflict do nothing;
  end loop;
end $$;

-- Time zone check: only when the time zone is set or changed, with a fast path
-- for the common ones (pg_timezone_names builds the whole list on every call).
create or replace function private.tg_validate_profile()
returns trigger language plpgsql set search_path = '' as $$
begin
  if (tg_op = 'INSERT' or new.timezone is distinct from old.timezone)
     and new.timezone not in ('Asia/Karachi', 'UTC', 'Asia/Dubai', 'Asia/Riyadh', 'Europe/London')
     and not exists (select 1 from pg_catalog.pg_timezone_names where name = new.timezone) then
    raise exception using errcode = 'PM422', message = 'invalid_timezone', detail = new.timezone;
  end if;
  if new.marketing_consent and (tg_op = 'INSERT' or not old.marketing_consent) then
    new.marketing_consent_at := now();
  end if;
  return new;
end $$;

-- ---------------------------------------------------------------------------
-- Admin switches apply to the Android app only
-- ---------------------------------------------------------------------------
create or replace function private.tg_feature_gate()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := auth.uid();
  v_key text := tg_argv[0];
  v_dup boolean;
begin
  if v_uid is null then
    return new;                      -- scheduled jobs and the SQL Editor
  end if;
  if private.request_platform() is distinct from 'android' then
    return new;                      -- iOS and web are not affected by admin switches
  end if;
  if v_key = 'recurring' then
    v_key := case new.rule_type when 'bill' then 'bills' when 'reminder' then 'bills'
                                when 'subscription' then 'subscriptions' else null end;
    if v_key is null then return new; end if;
  end if;
  if private.feature_enabled(v_uid, v_key) then
    return new;
  end if;
  -- The app replays a create it already sent (same id) and the server ignores the duplicate:
  -- let such a replay through so it is ignored, not refused.
  if to_jsonb(new) ? 'id' then
    execute format('select exists (select 1 from %I.%I where id = $1)', tg_table_schema, tg_table_name)
      into v_dup using new.id;
    if v_dup then return new; end if;
  end if;
  -- The optional first budget made by onboarding is skipped rather than failing sign-up.
  if tg_table_name = 'budgets'
     and (select onboarding_completed_at from public.profiles where id = v_uid) = now() then
    return null;
  end if;
  raise exception using errcode = 'P0001', message = 'feature_disabled', detail = v_key,
                        hint = 'This feature is switched off for this account.';
end $$;
revoke execute on function private.tg_feature_gate() from public, anon, authenticated;

create or replace function private.check_signups_open()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if lower(coalesce(new.raw_user_meta_data ->> 'platform', '')) = 'android'
     and coalesce((select value from private.app_settings where key = 'signups_open'), 'true'::jsonb) = 'false'::jsonb then
    raise exception using errcode = '42501', message = 'signups_closed';
  end if;
  return new;
end $$;

update private.app_settings set description = 'When off, new accounts cannot be created in the Android app.'
 where key = 'signups_open';

-- ---------------------------------------------------------------------------
-- Indexes
-- ---------------------------------------------------------------------------
create index if not exists transactions_user_category_date_idx
  on public.transactions (user_id, category_id, txn_date desc) where deleted_at is null;

do $$
declare
  r record;
begin
  for r in select * from (values
      ('user_sessions','device_id'), ('households','created_by'), ('household_members','invited_by'),
      ('household_invitations','household_id'), ('household_invitations','invited_by'), ('household_invitations','accepted_by'),
      ('categories','parent_id'), ('merchants','default_category_id'), ('merchants','merged_into_id'),
      ('transfers','from_account_id'), ('transfers','to_account_id'), ('transaction_tags','user_id'),
      ('transaction_attachments','user_id'), ('merchant_category_rules','category_id'),
      ('budget_categories','user_id'), ('budget_categories','category_id'), ('budget_history','user_id'), ('budget_history','category_id'),
      ('credit_cards','user_id'), ('card_statements','user_id'), ('card_installment_plans','user_id'), ('card_installment_plans','card_id'),
      ('card_installments','statement_id'), ('card_installments','markup_transaction_id'),
      ('credit_card_transactions','user_id'), ('credit_card_transactions','statement_id'), ('credit_card_transactions','installment_plan_id'),
      ('debt_charges','user_id'), ('debt_charges','debt_id'), ('debts','linked_account_id'), ('debt_schedule','user_id'),
      ('debt_payments','user_id'), ('debt_payments','account_id'), ('transactions','debt_payment_id'), ('transactions','recurring_rule_id'),
      ('savings_goals','user_id'), ('savings_goals','linked_account_id'), ('savings_contributions','user_id'), ('savings_contributions','transfer_id'),
      ('emergency_funds','savings_goal_id'),
      ('recurring_rules','user_id'), ('recurring_rules','merchant_id'), ('recurring_rules','account_id'), ('recurring_rules','category_id'),
      ('recurring_instances','transaction_id'),
      ('bills','user_id'), ('bills','merchant_id'), ('bills','account_id'), ('bills','category_id'),
      ('subscriptions','user_id'), ('subscriptions','merchant_id'), ('subscriptions','account_id'), ('subscriptions','category_id'),
      ('subscription_price_history','user_id'), ('subscription_price_history','subscription_id'),
      ('reminders','user_id'), ('reminders','recurring_rule_id'), ('notification_log','reminder_id'),
      ('shared_expenses','created_by'), ('shared_expenses','paid_by'), ('shared_expenses','source_transaction_id'),
      ('shared_expense_splits','household_id'), ('shared_expense_splits','user_id'),
      ('shared_budgets','household_id'), ('shared_budgets','created_by'),
      ('sync_metadata','device_id'), ('user_data_exports','user_id'), ('committee_payments','user_id'),
      ('committees','account_id'), ('webhooks','user_id'), ('webhook_deliveries','user_id'),
      ('household_join_codes','created_by')) as t(tbl, col)
  loop
    if exists (select 1 from information_schema.columns
                where table_schema = 'public' and table_name = r.tbl and column_name = r.col) then
      execute format('create index if not exists %I on public.%I (%I)', left(r.tbl || '_' || r.col || '_idx', 63), r.tbl, r.col);
    end if;
  end loop;
end $$;

analyze public.categories;
analyze public.transactions;
