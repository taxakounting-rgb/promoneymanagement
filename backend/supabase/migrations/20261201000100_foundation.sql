-- ============================================================================
-- ProMoney Management — 0100 foundation
-- Extensions, private schema, exact money arithmetic helpers, and the generic
-- machinery every user-data table is registered with:
--   * row metadata + optimistic concurrency   (private.tg_row_meta)
--   * audit logging                           (private.tg_audit)
--   * commit-ordered sync change log          (private.tg_sync_change)
-- See docs/architecture/offline-sync-design.md and docs/security/auth-design.md.
-- ============================================================================

create schema if not exists extensions;
create extension if not exists pgcrypto with schema extensions;
create extension if not exists citext   with schema extensions;
create extension if not exists pg_trgm  with schema extensions;

-- Functions/tables that must never be reachable through the PostgREST API.
create schema if not exists private;
revoke all on schema private from public;
grant usage on schema private to authenticated, service_role;

-- ---------------------------------------------------------------------------
-- Exact decimal helpers. NUMERIC multiplication is exact; division is not, so
-- every division that produces money goes through div_round_half_even, which
-- uses integer quotient/remainder for an exact banker's rounding decision.
-- ---------------------------------------------------------------------------
create or replace function private.div_round_half_even(num numeric, den numeric, places int)
returns numeric language plpgsql immutable strict parallel safe set search_path = '' as $$
declare
  n numeric; d numeric; q numeric; r numeric; twice numeric; neg boolean;
begin
  if den = 0 then raise exception using errcode = '22012', message = 'division_by_zero'; end if;
  neg := (num < 0) <> (den < 0);
  n := abs(num) * power(10::numeric, places);
  d := abs(den);
  -- make n and d integers so div/mod are exact
  while n <> trunc(n) or d <> trunc(d) loop
    n := n * 10; d := d * 10;
  end loop;
  q := div(n, d);
  r := n - q * d;
  twice := 2 * r;
  if twice > d or (twice = d and mod(q, 2) = 1) then
    q := q + 1;
  end if;
  q := q / power(10::numeric, places);
  q := round(q, greatest(places, 0));
  return case when neg then -q else q end;
end $$;

create or replace function private.round_half_even(v numeric, places int)
returns numeric language sql immutable strict parallel safe set search_path = '' as $$
  select private.div_round_half_even(v, 1, places)
$$;

-- Adds months to a date, clamping to the last day of the target month
-- (2026-01-31 + 1 month = 2026-02-28). Always computed from the anchor date,
-- never cumulatively, so schedules don't drift (calculation-spec §7.3).
create or replace function private.add_months_clamped(anchor date, months int)
returns date language sql immutable strict parallel safe set search_path = '' as $$
  select (anchor + make_interval(months => months))::date
$$;

-- ---------------------------------------------------------------------------
-- Internal-operation flag. Guard triggers that forbid direct client edits
-- (e.g. editing one leg of a transfer) are bypassed only inside server RPCs
-- that set this transaction-local flag. Clients cannot set GUCs: PostgREST
-- only exposes functions in the `public` schema.
-- ---------------------------------------------------------------------------
create or replace function private.begin_internal_op() returns void
language sql volatile set search_path = '' as $$ select set_config('promoney.internal_op', 'on', true); $$;
create or replace function private.end_internal_op() returns void
language sql volatile set search_path = '' as $$ select set_config('promoney.internal_op', 'off', true); $$;
create or replace function private.internal_op() returns boolean
language sql stable set search_path = '' as $$ select coalesce(current_setting('promoney.internal_op', true), '') = 'on' $$;

-- ---------------------------------------------------------------------------
-- Audit log (append-only; written only by trigger / service role).
-- user_id intentionally has no FK: audit rows must survive account erasure in
-- pseudonymised form (docs/security/auth-design.md §9).
-- ---------------------------------------------------------------------------
create table public.audit_logs (
  id             uuid primary key default gen_random_uuid(),
  user_id        uuid,
  actor_id       uuid,
  actor_role     text,
  action         text not null check (action in
                   ('INSERT','UPDATE','DELETE','SOFT_DELETE','RESTORE',
                    'LOGIN','LOGOUT','PASSWORD_CHANGE','DEVICE_ADDED','DEVICE_REVOKED',
                    'SESSION_REVOKED','DATA_EXPORT','ACCOUNT_DELETION_REQUESTED',
                    'ACCOUNT_DELETION_CANCELLED','PIN_LOCKOUT','MFA_CHANGE')),
  table_name     text,
  record_id      uuid,
  old_data       jsonb,
  new_data       jsonb,
  changed_fields text[],
  ip_address     text,
  user_agent     text,
  created_at     timestamptz not null default now()
);
create index audit_logs_user_created_idx on public.audit_logs (user_id, created_at desc);
create index audit_logs_record_idx on public.audit_logs (table_name, record_id);
alter table public.audit_logs enable row level security;
create policy audit_logs_owner_select on public.audit_logs
  for select to authenticated using (user_id = (select auth.uid()));

-- ---------------------------------------------------------------------------
-- Sync change log. One row per synced record holding the sequence number of
-- its latest committed change. Sequence numbers are assigned at COMMIT time
-- under a per-scope advisory lock, so within a scope (a user or a household)
-- seq order == commit order and a client cursor can never skip a change.
-- ---------------------------------------------------------------------------
create sequence private.sync_seq as bigint;

create table public.sync_changes (
  table_name text   not null,
  row_id     uuid   not null,
  scope_id   uuid   not null,          -- user id or household id
  seq        bigint not null,
  changed_at timestamptz not null default now(),
  primary key (table_name, row_id)
);
create index sync_changes_scope_seq_idx on public.sync_changes (scope_id, seq);
alter table public.sync_changes enable row level security;
-- SELECT policy is created in the households migration (needs membership helper).

-- ---------------------------------------------------------------------------
-- Generic trigger functions
-- ---------------------------------------------------------------------------

-- BEFORE INSERT OR UPDATE: timestamps, version, immutable ownership, and
-- optimistic concurrency. Clients MUST send the version they edited; a stale
-- version raises PM409 (mapped to HTTP 409 by the API layer).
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

-- AFTER INSERT/UPDATE/DELETE: append to audit_logs.
create or replace function private.tg_audit()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
  v_old jsonb; v_new jsonb; v_row jsonb; v_action text; v_changed text[];
  v_headers jsonb; v_claims jsonb;
begin
  if tg_op in ('UPDATE','DELETE') then v_old := to_jsonb(old); end if;
  if tg_op in ('INSERT','UPDATE') then v_new := to_jsonb(new); end if;
  v_row := coalesce(v_new, v_old);
  v_action := tg_op;

  if tg_op = 'UPDATE' then
    select array_agg(k order by k) into v_changed
      from jsonb_object_keys(v_new) k
     where (v_new -> k) is distinct from (v_old -> k)
       and k not in ('updated_at','version');
    if v_changed is null then return null; end if;          -- no-op update
    if (v_old ->> 'deleted_at') is null and (v_new ->> 'deleted_at') is not null then
      v_action := 'SOFT_DELETE';
    elsif (v_old ->> 'deleted_at') is not null and (v_new ->> 'deleted_at') is null then
      v_action := 'RESTORE';
    end if;
  end if;

  begin
    v_headers := nullif(current_setting('request.headers', true), '')::jsonb;
  exception when others then v_headers := null;
  end;
  v_claims := coalesce(nullif(current_setting('request.jwt.claims', true), '')::jsonb, '{}'::jsonb);

  insert into public.audit_logs
    (user_id, actor_id, actor_role, action, table_name, record_id,
     old_data, new_data, changed_fields, ip_address, user_agent)
  values (
    coalesce((v_row ->> 'user_id')::uuid, (v_claims ->> 'sub')::uuid, (v_row ->> 'created_by')::uuid),
    (v_claims ->> 'sub')::uuid,
    coalesce(v_claims ->> 'role', current_user),
    v_action, tg_table_name, (v_row ->> 'id')::uuid,
    v_old, v_new, v_changed,
    split_part(coalesce(v_headers ->> 'x-forwarded-for', ''), ',', 1),
    left(v_headers ->> 'user-agent', 512)
  );
  return null;
end $$;

-- DEFERRED constraint trigger: runs at commit. TG_ARGV[0] = scope column.
create or replace function private.tg_sync_change()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
  v_scope uuid;
begin
  v_scope := (to_jsonb(new) ->> tg_argv[0])::uuid;
  if v_scope is null then return null; end if;
  -- Serialise commits per scope so seq order equals commit order.
  perform pg_advisory_xact_lock(hashtextextended('promoney.sync:' || v_scope::text, 0));
  insert into public.sync_changes (table_name, row_id, scope_id, seq, changed_at)
  values (tg_table_name, new.id, v_scope, nextval('private.sync_seq'), now())
  on conflict (table_name, row_id) do update
    set seq = excluded.seq, scope_id = excluded.scope_id, changed_at = excluded.changed_at;
  return null;
end $$;

-- ---------------------------------------------------------------------------
-- Registration helpers used by every later migration.
-- ---------------------------------------------------------------------------

-- Attach row-meta, audit and sync triggers and enable RLS.
create or replace procedure private.register_table(
  p_table regclass, p_scope_column text, p_audit boolean default true, p_sync boolean default true)
language plpgsql set search_path = '' as $$
begin
  execute format('create trigger tg_00_row_meta before insert or update on %s
                  for each row execute function private.tg_row_meta()', p_table);
  if p_audit then
    execute format('create trigger tg_90_audit after insert or update or delete on %s
                    for each row execute function private.tg_audit()', p_table);
  end if;
  if p_sync then
    execute format('create constraint trigger tg_99_sync after insert or update on %s
                    deferrable initially deferred
                    for each row execute function private.tg_sync_change(%L)', p_table, p_scope_column);
  end if;
  execute format('alter table %s enable row level security', p_table);
end $$;

-- Standard "owner only" policies. There is deliberately NO delete policy:
-- user data is soft-deleted (deleted_at) so deletions sync as tombstones and
-- financial history is never silently destroyed.
create or replace procedure private.apply_owner_policies(
  p_table regclass, p_owner_column text default 'user_id', p_writable boolean default true)
language plpgsql set search_path = '' as $$
declare
  t text := (select relname from pg_class where oid = p_table);
begin
  execute format('create policy %I on %s for select to authenticated using (%I = (select auth.uid()))',
                 t || '_owner_select', p_table, p_owner_column);
  if p_writable then
    execute format('create policy %I on %s for insert to authenticated with check (%I = (select auth.uid()))',
                   t || '_owner_insert', p_table, p_owner_column);
    execute format('create policy %I on %s for update to authenticated using (%I = (select auth.uid())) with check (%I = (select auth.uid()))',
                   t || '_owner_update', p_table, p_owner_column, p_owner_column);
  end if;
end $$;
