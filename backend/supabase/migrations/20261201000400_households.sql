-- ============================================================================
-- ProMoney Management — 0400 households (family sharing core)
-- Private personal data NEVER becomes visible through household membership:
-- household members only see rows in household-scoped tables.
-- ============================================================================

create type public.household_role as enum ('admin', 'member', 'viewer');

create table public.households (
  id            uuid primary key default gen_random_uuid(),
  name          text not null check (char_length(name) between 1 and 80),
  base_currency char(3) not null default 'PKR' references public.currencies(code),
  created_by    uuid not null default auth.uid() references public.profiles(id),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);

create table public.household_members (
  id           uuid primary key default gen_random_uuid(),
  household_id uuid not null references public.households(id) on delete cascade,
  user_id      uuid not null references public.profiles(id) on delete cascade,
  role         public.household_role not null default 'member',
  status       text not null default 'active' check (status in ('active','left','removed')),
  display_name text check (char_length(display_name) <= 100),
  invited_by   uuid references public.profiles(id),
  joined_at    timestamptz not null default now(),
  left_at      timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (household_id, user_id)
);
create index household_members_user_idx on public.household_members (user_id) where status = 'active';

create table public.household_invitations (
  id           uuid primary key default gen_random_uuid(),
  household_id uuid not null references public.households(id) on delete cascade,
  email        extensions.citext not null,
  role         public.household_role not null default 'member',
  token_hash   text not null unique,                -- sha256(token); plaintext token is only emailed
  invited_by   uuid not null default auth.uid() references public.profiles(id),
  status       text not null default 'pending' check (status in ('pending','accepted','declined','revoked','expired')),
  expires_at   timestamptz not null default now() + interval '7 days',
  accepted_by  uuid references public.profiles(id),
  accepted_at  timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
create index household_invitations_email_idx on public.household_invitations (email) where status = 'pending';

-- ---------------------------------------------------------------------------
-- Membership helpers (SECURITY DEFINER to avoid RLS recursion on members).
-- ---------------------------------------------------------------------------
create or replace function private.household_role(p_household uuid)
returns public.household_role language sql stable security definer set search_path = '' as $$
  select m.role from public.household_members m
   where m.household_id = p_household and m.user_id = auth.uid()
     and m.status = 'active' and m.deleted_at is null
$$;

create or replace function private.is_household_member(p_household uuid)
returns boolean language sql stable security definer set search_path = '' as $$
  select private.household_role(p_household) is not null
$$;

create or replace function private.has_household_role(p_household uuid, p_roles public.household_role[])
returns boolean language sql stable security definer set search_path = '' as $$
  select coalesce(private.household_role(p_household) = any (p_roles), false)
$$;

create or replace function private.my_household_ids()
returns setof uuid language sql stable security definer set search_path = '' as $$
  select m.household_id from public.household_members m
   where m.user_id = auth.uid() and m.status = 'active' and m.deleted_at is null
$$;

-- ---------------------------------------------------------------------------
-- Triggers
-- ---------------------------------------------------------------------------
create or replace function private.tg_household_created()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  insert into public.household_members (household_id, user_id, role, invited_by)
  values (new.id, new.created_by, 'admin', new.created_by);
  return null;
end $$;

-- Non-admins may only leave (status active -> left). Last admin cannot leave
-- or be demoted. Service role (auth.uid() is null) is exempt.
create or replace function private.tg_household_member_guard()
returns trigger language plpgsql set search_path = '' as $$
declare v_other_admins int;
begin
  if auth.uid() is null or private.internal_op() then return new; end if;
  if not private.has_household_role(old.household_id, array['admin']::public.household_role[]) then
    if old.user_id <> auth.uid()
       or new.role <> old.role
       or not (old.status = 'active' and new.status = 'left')
    then
      raise exception using errcode = 'PM403', message = 'household_permission_denied';
    end if;
  end if;
  if old.role = 'admin' and old.status = 'active' and (new.role <> 'admin' or new.status <> 'active') then
    select count(*) into v_other_admins from public.household_members
     where household_id = old.household_id and role = 'admin' and status = 'active'
       and deleted_at is null and id <> old.id;
    if v_other_admins = 0 then
      raise exception using errcode = 'PM409', message = 'last_admin_cannot_leave';
    end if;
  end if;
  if new.status <> 'active' and old.status = 'active' then new.left_at := now(); end if;
  return new;
end $$;

call private.register_table('public.households', 'id');
call private.register_table('public.household_members', 'household_id');
call private.register_table('public.household_invitations', 'household_id');
create trigger tg_50_created after insert on public.households
  for each row execute function private.tg_household_created();
create trigger tg_10_guard before update on public.household_members
  for each row execute function private.tg_household_member_guard();

-- ---------------------------------------------------------------------------
-- Policies
-- ---------------------------------------------------------------------------
create policy households_member_select on public.households for select to authenticated
  using (private.is_household_member(id) or created_by = (select auth.uid()));
create policy households_insert on public.households for insert to authenticated
  with check (created_by = (select auth.uid()));
create policy households_admin_update on public.households for update to authenticated
  using (private.has_household_role(id, array['admin']::public.household_role[]))
  with check (private.has_household_role(id, array['admin']::public.household_role[]));

create policy household_members_select on public.household_members for select to authenticated
  using (private.is_household_member(household_id) or user_id = (select auth.uid()));
create policy household_members_update on public.household_members for update to authenticated
  using (private.has_household_role(household_id, array['admin']::public.household_role[])
         or user_id = (select auth.uid()))
  with check (private.has_household_role(household_id, array['admin']::public.household_role[])
              or user_id = (select auth.uid()));
-- No INSERT policy: members are added by the creation trigger or by
-- accept_household_invitation().

create policy household_invitations_select on public.household_invitations for select to authenticated
  using (private.has_household_role(household_id, array['admin']::public.household_role[])
         or email = (select auth.jwt() ->> 'email'));
create policy household_invitations_admin_update on public.household_invitations for update to authenticated
  using (private.has_household_role(household_id, array['admin']::public.household_role[]))
  with check (private.has_household_role(household_id, array['admin']::public.household_role[]));
-- No INSERT policy: use create_household_invitation() so the token is server-generated.

create policy sync_changes_select on public.sync_changes for select to authenticated
  using (scope_id = (select auth.uid()) or private.is_household_member(scope_id));

-- ---------------------------------------------------------------------------
-- RPCs
-- ---------------------------------------------------------------------------

-- Returns the plaintext token ONCE; the `v1/household-invite` Edge Function
-- emails it. Only the sha256 hash is stored.
create or replace function public.create_household_invitation(
  p_household_id uuid, p_email text, p_role public.household_role default 'member')
returns text language plpgsql security definer set search_path = '' as $$
declare v_token text;
begin
  if not private.has_household_role(p_household_id, array['admin']::public.household_role[]) then
    raise exception using errcode = 'PM403', message = 'household_permission_denied';
  end if;
  if p_email !~* '^[^@\s]+@[^@\s]+\.[^@\s]+$' then
    raise exception using errcode = 'PM422', message = 'invalid_email';
  end if;
  v_token := encode(extensions.gen_random_bytes(32), 'hex');
  update public.household_invitations set status = 'revoked'
   where household_id = p_household_id and email = p_email::extensions.citext and status = 'pending';
  insert into public.household_invitations (household_id, email, role, token_hash, invited_by)
  values (p_household_id, p_email, p_role, encode(extensions.digest(v_token, 'sha256'), 'hex'), auth.uid());
  return v_token;
end $$;

create or replace function public.accept_household_invitation(p_token text)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
  v_inv public.household_invitations;
  v_email text := auth.jwt() ->> 'email';
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into v_inv from public.household_invitations
   where token_hash = encode(extensions.digest(p_token, 'sha256'), 'hex')
   for update;
  if not found or v_inv.status <> 'pending' then
    raise exception using errcode = 'PM404', message = 'invitation_not_found';
  end if;
  if v_inv.expires_at < now() then
    update public.household_invitations set status = 'expired' where id = v_inv.id;
    raise exception using errcode = 'PM410', message = 'invitation_expired';
  end if;
  if v_email is null or lower(v_email) <> lower(v_inv.email::text) then
    raise exception using errcode = 'PM403', message = 'invitation_email_mismatch';
  end if;

  perform private.begin_internal_op();
  insert into public.household_members (household_id, user_id, role, invited_by)
  values (v_inv.household_id, auth.uid(), v_inv.role, v_inv.invited_by)
  on conflict (household_id, user_id) do update
    set role = excluded.role, status = 'active', left_at = null, joined_at = now();
  perform private.end_internal_op();

  update public.household_invitations
     set status = 'accepted', accepted_by = auth.uid(), accepted_at = now()
   where id = v_inv.id;
  return v_inv.household_id;
end $$;
