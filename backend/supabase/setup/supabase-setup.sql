-- ============================================================================
-- ProMoney Management — ONE-TIME SETUP for a new Supabase project
-- Paste this whole file into Supabase Dashboard -> SQL Editor -> New query -> Run.
-- It is all migrations in backend/supabase/migrations EXCEPT 1400_scheduled_jobs
-- (cron jobs call Edge Functions that are not built yet).
-- Generated from the migrations folder. Do not edit by hand.
-- Run it only once per project. For later changes use the Supabase CLI (supabase db push).
-- ============================================================================


-- >>> 20261201000100_foundation.sql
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

-- >>> 20261201000200_reference_data.sql
-- ============================================================================
-- ProMoney Management — 0200 reference data
-- currencies (ISO 4217), exchange_rates (historical, global), app_config
-- (minimum supported client versions for the force-update flow).
-- ============================================================================

create table public.currencies (
  code             char(3) primary key check (code ~ '^[A-Z]{3}$'),
  name             text     not null,
  symbol           text     not null,
  minor_units      smallint not null check (minor_units between 0 and 4),   -- ISO 4217; storage/calc precision
  display_decimals smallint not null check (display_decimals between 0 and 4), -- default UI precision
  is_active        boolean  not null default true,
  sort_order       int      not null default 1000,
  check (display_decimals <= minor_units)
);
alter table public.currencies enable row level security;
create policy currencies_read on public.currencies for select to anon, authenticated using (true);

-- Generated by backend/database/scripts/gen-currencies.ts
insert into public.currencies (code, name, symbol, minor_units, display_decimals, sort_order) values
  ('AED', 'United Arab Emirates Dirham', 'AED', 2, 2, 3),
  ('AFN', 'Afghan Afghani', 'AFN', 2, 0, 1000),
  ('ALL', 'Albanian Lek', 'ALL', 2, 0, 1000),
  ('AMD', 'Armenian Dram', 'AMD', 2, 2, 1000),
  ('ANG', 'Netherlands Antillean Guilder', 'ANG', 2, 2, 1000),
  ('AOA', 'Angolan Kwanza', 'AOA', 2, 2, 1000),
  ('ARS', 'Argentine Peso', 'ARS', 2, 2, 1000),
  ('AUD', 'Australian Dollar', 'A$', 2, 2, 8),
  ('AWG', 'Aruban Florin', 'AWG', 2, 2, 1000),
  ('AZN', 'Azerbaijani Manat', 'AZN', 2, 2, 1000),
  ('BAM', 'Bosnia-Herzegovina Convertible Mark', 'BAM', 2, 2, 1000),
  ('BBD', 'Barbadian Dollar', 'BBD', 2, 2, 1000),
  ('BDT', 'Bangladeshi Taka', 'BDT', 2, 2, 1000),
  ('BGN', 'Bulgarian Lev', 'BGN', 2, 2, 1000),
  ('BHD', 'Bahraini Dinar', 'BHD', 3, 3, 1000),
  ('BIF', 'Burundian Franc', 'BIF', 0, 0, 1000),
  ('BMD', 'Bermudan Dollar', 'BMD', 2, 2, 1000),
  ('BND', 'Brunei Dollar', 'BND', 2, 2, 1000),
  ('BOB', 'Bolivian Boliviano', 'BOB', 2, 2, 1000),
  ('BRL', 'Brazilian Real', 'R$', 2, 2, 1000),
  ('BSD', 'Bahamian Dollar', 'BSD', 2, 2, 1000),
  ('BTN', 'Bhutanese Ngultrum', 'BTN', 2, 2, 1000),
  ('BWP', 'Botswanan Pula', 'BWP', 2, 2, 1000),
  ('BYN', 'Belarusian Ruble', 'BYN', 2, 2, 1000),
  ('BZD', 'Belize Dollar', 'BZD', 2, 2, 1000),
  ('CAD', 'Canadian Dollar', 'CA$', 2, 2, 7),
  ('CDF', 'Congolese Franc', 'CDF', 2, 2, 1000),
  ('CHF', 'Swiss Franc', 'CHF', 2, 2, 1000),
  ('CLP', 'Chilean Peso', 'CLP', 0, 0, 1000),
  ('CNY', 'Chinese Yuan', 'CN¥', 2, 2, 1000),
  ('COP', 'Colombian Peso', 'COP', 2, 0, 1000),
  ('CRC', 'Costa Rican Colón', 'CRC', 2, 2, 1000),
  ('CUC', 'Cuban Convertible Peso', 'CUC', 2, 2, 1000),
  ('CUP', 'Cuban Peso', 'CUP', 2, 2, 1000),
  ('CVE', 'Cape Verdean Escudo', 'CVE', 2, 2, 1000),
  ('CZK', 'Czech Koruna', 'CZK', 2, 2, 1000),
  ('DJF', 'Djiboutian Franc', 'DJF', 0, 0, 1000),
  ('DKK', 'Danish Krone', 'DKK', 2, 2, 1000),
  ('DOP', 'Dominican Peso', 'DOP', 2, 2, 1000),
  ('DZD', 'Algerian Dinar', 'DZD', 2, 2, 1000),
  ('EGP', 'Egyptian Pound', 'EGP', 2, 2, 1000),
  ('ERN', 'Eritrean Nakfa', 'ERN', 2, 2, 1000),
  ('ETB', 'Ethiopian Birr', 'ETB', 2, 2, 1000),
  ('EUR', 'Euro', '€', 2, 2, 5),
  ('FJD', 'Fijian Dollar', 'FJD', 2, 2, 1000),
  ('FKP', 'Falkland Islands Pound', 'FKP', 2, 2, 1000),
  ('GBP', 'British Pound', '£', 2, 2, 4),
  ('GEL', 'Georgian Lari', 'GEL', 2, 2, 1000),
  ('GHS', 'Ghanaian Cedi', 'GHS', 2, 2, 1000),
  ('GIP', 'Gibraltar Pound', 'GIP', 2, 2, 1000),
  ('GMD', 'Gambian Dalasi', 'GMD', 2, 2, 1000),
  ('GNF', 'Guinean Franc', 'GNF', 0, 0, 1000),
  ('GTQ', 'Guatemalan Quetzal', 'GTQ', 2, 2, 1000),
  ('GYD', 'Guyanaese Dollar', 'GYD', 2, 2, 1000),
  ('HKD', 'Hong Kong Dollar', 'HK$', 2, 2, 1000),
  ('HNL', 'Honduran Lempira', 'HNL', 2, 2, 1000),
  ('HRK', 'Croatian Kuna', 'HRK', 2, 2, 1000),
  ('HTG', 'Haitian Gourde', 'HTG', 2, 2, 1000),
  ('HUF', 'Hungarian Forint', 'HUF', 2, 0, 1000),
  ('IDR', 'Indonesian Rupiah', 'IDR', 2, 0, 1000),
  ('ILS', 'Israeli New Shekel', '₪', 2, 2, 1000),
  ('INR', 'Indian Rupee', '₹', 2, 2, 9),
  ('IQD', 'Iraqi Dinar', 'IQD', 3, 0, 1000),
  ('IRR', 'Iranian Rial', 'IRR', 2, 0, 1000),
  ('ISK', 'Icelandic Króna', 'ISK', 0, 0, 1000),
  ('JMD', 'Jamaican Dollar', 'JMD', 2, 2, 1000),
  ('JOD', 'Jordanian Dinar', 'JOD', 3, 3, 1000),
  ('JPY', 'Japanese Yen', '¥', 0, 0, 1000),
  ('KES', 'Kenyan Shilling', 'KES', 2, 2, 1000),
  ('KGS', 'Kyrgyz Som', 'KGS', 2, 2, 1000),
  ('KHR', 'Cambodian Riel', 'KHR', 2, 2, 1000),
  ('KMF', 'Comorian Franc', 'KMF', 0, 0, 1000),
  ('KPW', 'North Korean Won', 'KPW', 2, 0, 1000),
  ('KRW', 'South Korean Won', '₩', 0, 0, 1000),
  ('KWD', 'Kuwaiti Dinar', 'KWD', 3, 3, 1000),
  ('KYD', 'Cayman Islands Dollar', 'KYD', 2, 2, 1000),
  ('KZT', 'Kazakhstani Tenge', 'KZT', 2, 2, 1000),
  ('LAK', 'Laotian Kip', 'LAK', 2, 0, 1000),
  ('LBP', 'Lebanese Pound', 'LBP', 2, 0, 1000),
  ('LKR', 'Sri Lankan Rupee', 'LKR', 2, 2, 1000),
  ('LRD', 'Liberian Dollar', 'LRD', 2, 2, 1000),
  ('LSL', 'Lesotho Loti', 'LSL', 2, 2, 1000),
  ('LYD', 'Libyan Dinar', 'LYD', 3, 3, 1000),
  ('MAD', 'Moroccan Dirham', 'MAD', 2, 2, 1000),
  ('MDL', 'Moldovan Leu', 'MDL', 2, 2, 1000),
  ('MGA', 'Malagasy Ariary', 'MGA', 2, 0, 1000),
  ('MKD', 'Macedonian Denar', 'MKD', 2, 2, 1000),
  ('MMK', 'Myanmar Kyat', 'MMK', 2, 0, 1000),
  ('MNT', 'Mongolian Tugrik', 'MNT', 2, 2, 1000),
  ('MOP', 'Macanese Pataca', 'MOP', 2, 2, 1000),
  ('MRU', 'Mauritanian Ouguiya', 'MRU', 2, 2, 1000),
  ('MUR', 'Mauritian Rupee', 'MUR', 2, 2, 1000),
  ('MVR', 'Maldivian Rufiyaa', 'MVR', 2, 2, 1000),
  ('MWK', 'Malawian Kwacha', 'MWK', 2, 2, 1000),
  ('MXN', 'Mexican Peso', 'MX$', 2, 2, 1000),
  ('MYR', 'Malaysian Ringgit', 'MYR', 2, 2, 1000),
  ('MZN', 'Mozambican Metical', 'MZN', 2, 2, 1000),
  ('NAD', 'Namibian Dollar', 'NAD', 2, 2, 1000),
  ('NGN', 'Nigerian Naira', 'NGN', 2, 2, 1000),
  ('NIO', 'Nicaraguan Córdoba', 'NIO', 2, 2, 1000),
  ('NOK', 'Norwegian Krone', 'NOK', 2, 2, 1000),
  ('NPR', 'Nepalese Rupee', 'NPR', 2, 2, 1000),
  ('NZD', 'New Zealand Dollar', 'NZ$', 2, 2, 1000),
  ('OMR', 'Omani Rial', 'OMR', 3, 3, 1000),
  ('PAB', 'Panamanian Balboa', 'PAB', 2, 2, 1000),
  ('PEN', 'Peruvian Sol', 'PEN', 2, 2, 1000),
  ('PGK', 'Papua New Guinean Kina', 'PGK', 2, 2, 1000),
  ('PHP', 'Philippine Peso', '₱', 2, 2, 1000),
  ('PKR', 'Pakistani Rupee', 'PKR', 2, 0, 1),
  ('PLN', 'Polish Zloty', 'PLN', 2, 2, 1000),
  ('PYG', 'Paraguayan Guarani', 'PYG', 0, 0, 1000),
  ('QAR', 'Qatari Riyal', 'QAR', 2, 2, 1000),
  ('RON', 'Romanian Leu', 'RON', 2, 2, 1000),
  ('RSD', 'Serbian Dinar', 'RSD', 2, 2, 1000),
  ('RUB', 'Russian Ruble', 'RUB', 2, 2, 1000),
  ('RWF', 'Rwandan Franc', 'RWF', 0, 0, 1000),
  ('SAR', 'Saudi Riyal', 'SAR', 2, 2, 6),
  ('SBD', 'Solomon Islands Dollar', 'SBD', 2, 2, 1000),
  ('SCR', 'Seychellois Rupee', 'SCR', 2, 2, 1000),
  ('SDG', 'Sudanese Pound', 'SDG', 2, 2, 1000),
  ('SEK', 'Swedish Krona', 'SEK', 2, 2, 1000),
  ('SGD', 'Singapore Dollar', 'SGD', 2, 2, 1000),
  ('SHP', 'St. Helena Pound', 'SHP', 2, 2, 1000),
  ('SLE', 'Sierra Leonean Leone', 'SLE', 2, 2, 1000),
  ('SLL', 'Sierra Leonean Leone (1964—2022)', 'SLL', 2, 0, 1000),
  ('SOS', 'Somali Shilling', 'SOS', 2, 0, 1000),
  ('SRD', 'Surinamese Dollar', 'SRD', 2, 2, 1000),
  ('SSP', 'South Sudanese Pound', 'SSP', 2, 2, 1000),
  ('STN', 'São Tomé & Príncipe Dobra', 'STN', 2, 2, 1000),
  ('SVC', 'Salvadoran Colón', 'SVC', 2, 2, 1000),
  ('SYP', 'Syrian Pound', 'SYP', 2, 0, 1000),
  ('SZL', 'Swazi Lilangeni', 'SZL', 2, 2, 1000),
  ('THB', 'Thai Baht', 'THB', 2, 2, 1000),
  ('TJS', 'Tajikistani Somoni', 'TJS', 2, 2, 1000),
  ('TMT', 'Turkmenistani Manat', 'TMT', 2, 2, 1000),
  ('TND', 'Tunisian Dinar', 'TND', 3, 3, 1000),
  ('TOP', 'Tongan Paʻanga', 'TOP', 2, 2, 1000),
  ('TRY', 'Turkish Lira', 'TRY', 2, 2, 1000),
  ('TTD', 'Trinidad & Tobago Dollar', 'TTD', 2, 2, 1000),
  ('TWD', 'New Taiwan Dollar', 'NT$', 2, 2, 1000),
  ('TZS', 'Tanzanian Shilling', 'TZS', 2, 2, 1000),
  ('UAH', 'Ukrainian Hryvnia', 'UAH', 2, 2, 1000),
  ('UGX', 'Ugandan Shilling', 'UGX', 0, 0, 1000),
  ('USD', 'US Dollar', '$', 2, 2, 2),
  ('UYU', 'Uruguayan Peso', 'UYU', 2, 2, 1000),
  ('UZS', 'Uzbekistani Som', 'UZS', 2, 2, 1000),
  ('VES', 'Venezuelan Bolívar', 'VES', 2, 2, 1000),
  ('VND', 'Vietnamese Dong', '₫', 0, 0, 1000),
  ('VUV', 'Vanuatu Vatu', 'VUV', 0, 0, 1000),
  ('WST', 'Samoan Tala', 'WST', 2, 2, 1000),
  ('XAF', 'Central African CFA Franc', 'FCFA', 0, 0, 1000),
  ('XCD', 'East Caribbean Dollar', 'EC$', 2, 2, 1000),
  ('XCG', 'Caribbean guilder', 'Cg.', 2, 2, 1000),
  ('XOF', 'West African CFA Franc', 'F CFA', 0, 0, 1000),
  ('XPF', 'CFP Franc', 'CFPF', 0, 0, 1000),
  ('YER', 'Yemeni Rial', 'YER', 2, 0, 1000),
  ('ZAR', 'South African Rand', 'ZAR', 2, 2, 1000),
  ('ZMW', 'Zambian Kwacha', 'ZMW', 2, 2, 1000),
  ('ZWG', 'Zimbabwean Gold', 'ZWG', 2, 2, 1000),
  ('ZWL', 'Zimbabwean Dollar (2009–2024)', 'ZWL', 2, 2, 1000)
on conflict (code) do nothing;

-- Rates are stored as: 1 unit of base_currency = rate units of quote_currency.
-- The refresh job stores USD-based rates; cross rates are triangulated.
create table public.exchange_rates (
  id             uuid primary key default gen_random_uuid(),
  base_currency  char(3) not null references public.currencies(code),
  quote_currency char(3) not null references public.currencies(code),
  rate           numeric(24,10) not null check (rate > 0),
  rate_date      date not null,
  source         text not null default 'openexchangerates',
  fetched_at     timestamptz not null default now(),
  unique (base_currency, quote_currency, rate_date, source),
  check (base_currency <> quote_currency)
);
create index exchange_rates_lookup_idx on public.exchange_rates (base_currency, quote_currency, rate_date desc);
alter table public.exchange_rates enable row level security;
create policy exchange_rates_read on public.exchange_rates for select to authenticated using (true);

-- Rate to convert 1 unit of p_from into p_to on p_on (latest rate on or before
-- that date). Direct pair first, then inverse, then triangulation via USD.
-- is_stale = the newest rate used is older than p_max_age_days.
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

  -- triangulate through USD: from->USD and USD->to
  select x.rate, x.rate_date into r1 from public.fx_rate(p_from, 'USD', p_on, p_max_age_days) x
   where p_from <> 'USD';
  select x.rate, x.rate_date into r2 from public.fx_rate('USD', p_to, p_on, p_max_age_days) x
   where p_to <> 'USD';
  if r1.rate is not null and r2.rate is not null then
    return query select round(r1.rate * r2.rate, 10), least(r1.rate_date, r2.rate_date),
                        (p_on - least(r1.rate_date, r2.rate_date)) > p_max_age_days;
  end if;
  return;  -- no rate known: empty result, caller must handle
end $$;

create table public.app_config (
  platform              text primary key check (platform in ('web','android','ios')),
  min_supported_version text not null,     -- below this: blocking force-update screen
  latest_version        text not null,     -- below this: soft update prompt
  update_message        text,
  store_url             text,
  updated_at            timestamptz not null default now()
);
alter table public.app_config enable row level security;
create policy app_config_read on public.app_config for select to anon, authenticated using (true);
insert into public.app_config (platform, min_supported_version, latest_version) values
  ('web', '0.1.0', '0.1.0'), ('android', '0.1.0', '0.1.0'), ('ios', '0.1.0', '0.1.0');

-- >>> 20261201000300_identity.sql
-- ============================================================================
-- ProMoney Management — 0300 identity
-- profiles, user_settings, user_devices, user_sessions, signup bootstrap,
-- account deletion request/cancel.
-- ============================================================================

create table public.profiles (
  id                      uuid primary key references auth.users(id) on delete cascade,
  display_name            text check (char_length(display_name) <= 100),
  avatar_path             text,
  country_code            char(2) not null default 'PK' check (country_code ~ '^[A-Z]{2}$'),
  phone                   text check (phone ~ '^\+[1-9][0-9]{6,14}$'),
  default_currency        char(3) not null default 'PKR' references public.currencies(code),
  language                text not null default 'en' check (language in ('en','ur')),
  timezone                text not null default 'Asia/Karachi',
  onboarding_completed_at timestamptz,
  terms_accepted_version  text,
  terms_accepted_at       timestamptz,
  marketing_consent       boolean not null default false,
  marketing_consent_at    timestamptz,
  deletion_requested_at   timestamptz,
  deletion_scheduled_for  timestamptz,
  created_at              timestamptz not null default now(),
  updated_at              timestamptz not null default now(),
  deleted_at              timestamptz,
  version                 int not null default 1
);

create or replace function private.tg_validate_profile()
returns trigger language plpgsql set search_path = '' as $$
begin
  if not exists (select 1 from pg_catalog.pg_timezone_names where name = new.timezone) then
    raise exception using errcode = 'PM422', message = 'invalid_timezone', detail = new.timezone;
  end if;
  if new.marketing_consent and (tg_op = 'INSERT' or not old.marketing_consent) then
    new.marketing_consent_at := now();
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.profiles
  for each row execute function private.tg_validate_profile();
call private.register_table('public.profiles', 'id');
call private.apply_owner_policies('public.profiles', 'id', false);
create policy profiles_owner_update on public.profiles for update to authenticated
  using (id = (select auth.uid())) with check (id = (select auth.uid()));
-- Column-level: users may not write deletion/terms bookkeeping directly.
revoke insert, update on public.profiles from authenticated, anon;
grant update (display_name, avatar_path, country_code, phone, default_currency, language, timezone,
              onboarding_completed_at, marketing_consent, version) on public.profiles to authenticated;

create table public.user_settings (
  id                       uuid primary key default gen_random_uuid(),
  user_id                  uuid not null unique default auth.uid() references public.profiles(id) on delete cascade,
  theme                    text not null default 'dark' check (theme in ('dark','light','system')),
  high_contrast            boolean not null default false,
  reporting_currency       char(3) not null default 'PKR' references public.currencies(code),
  week_start               smallint not null default 1 check (week_start between 1 and 7),  -- ISO: 1 = Monday
  date_format              text not null default 'dd/MM/yyyy',
  amount_display           text not null default 'currency_default' check (amount_display in ('currency_default','always_minor_units')),
  notification_prefs       jsonb not null default '{
     "bill_due": true, "budget": true, "card_due": true, "loan_due": true, "unusual_spending": true,
     "savings_milestone": true, "sync_error": true, "security": true, "monthly_summary": true,
     "channels": {"push": true, "email": false, "in_app": true}}'::jsonb,
  quiet_hours_start        time default '23:00',
  quiet_hours_end          time default '07:00',
  payment_allocation       text not null default 'interest_first' check (payment_allocation in ('interest_first','principal_first')),
  budget_alert_thresholds  smallint[] not null default '{50,80,100}',
  auto_categorize          boolean not null default true,
  ai_insights_opt_in       boolean not null default false,  -- consent to send aggregated, anonymised totals to the AI provider
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
call private.register_table('public.user_settings', 'user_id');
call private.apply_owner_policies('public.user_settings');

create table public.user_devices (
  id                    uuid primary key,                -- client-generated installation id
  user_id               uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  platform              text not null check (platform in ('web','android','ios')),
  device_name           text check (char_length(device_name) <= 100),
  model                 text,
  os_version            text,
  app_version           text,
  app_build             int,
  locale                text,
  push_provider         text check (push_provider in ('fcm','apns','webpush')),
  push_token            text,
  web_push_subscription jsonb,
  push_token_updated_at timestamptz,
  dashboard_layout      jsonb,                           -- per-device widget order/visibility
  last_seen_at          timestamptz,
  revoked_at            timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id)
);
create unique index user_devices_push_token_uq on public.user_devices (push_token)
  where push_token is not null and revoked_at is null and deleted_at is null;
create index user_devices_user_idx on public.user_devices (user_id);
call private.register_table('public.user_devices', 'user_id');
call private.apply_owner_policies('public.user_devices');
-- revoked_at is set only by the session/device Edge Function (service role).
revoke update on public.user_devices from authenticated;
grant update (device_name, model, os_version, app_version, app_build, locale, push_provider, push_token,
              web_push_subscription, push_token_updated_at, dashboard_layout, last_seen_at, deleted_at, version)
  on public.user_devices to authenticated;

-- Mirror of auth sessions enriched with device info. Written by the
-- `v1/sessions` Edge Function (service role); users can only read.
create table public.user_sessions (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null references public.profiles(id) on delete cascade,
  auth_session_id uuid not null unique,
  device_id       uuid,
  ip_address      text,
  user_agent      text,
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  last_active_at  timestamptz,
  revoked_at      timestamptz,
  revoked_reason  text,
  deleted_at      timestamptz,
  version         int not null default 1,
  foreign key (device_id, user_id) references public.user_devices(id, user_id)
);
create index user_sessions_user_idx on public.user_sessions (user_id, created_at desc);
call private.register_table('public.user_sessions', 'user_id', p_audit => false);
call private.apply_owner_policies('public.user_sessions', 'user_id', false);

-- ---------------------------------------------------------------------------
-- Signup bootstrap: profile + settings + default categories.
-- (seed_default_categories is defined in the ledger migration.)
-- ---------------------------------------------------------------------------
create or replace function private.on_auth_user_created()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
  v_currency char(3) := coalesce(nullif(new.raw_user_meta_data ->> 'default_currency', ''), 'PKR');
  v_lang     text    := coalesce(nullif(new.raw_user_meta_data ->> 'language', ''), 'en');
begin
  if not exists (select 1 from public.currencies where code = v_currency) then v_currency := 'PKR'; end if;
  if v_lang not in ('en','ur') then v_lang := 'en'; end if;
  insert into public.profiles (id, display_name, default_currency, language)
  values (new.id, left(new.raw_user_meta_data ->> 'display_name', 100), v_currency, v_lang);
  insert into public.user_settings (user_id, reporting_currency) values (new.id, v_currency);
  perform private.seed_default_categories(new.id);
  return new;
end $$;
create trigger on_auth_user_created after insert on auth.users
  for each row execute function private.on_auth_user_created();

-- ---------------------------------------------------------------------------
-- Account deletion: 30-day recovery window, then the purge job erases data.
-- ---------------------------------------------------------------------------
create or replace function public.request_account_deletion()
returns timestamptz language plpgsql security definer set search_path = '' as $$
declare v_when timestamptz := now() + interval '30 days';
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  update public.profiles
     set deletion_requested_at = now(), deletion_scheduled_for = v_when
   where id = auth.uid();
  insert into public.audit_logs (user_id, actor_id, action, table_name, record_id)
  values (auth.uid(), auth.uid(), 'ACCOUNT_DELETION_REQUESTED', 'profiles', auth.uid());
  return v_when;
end $$;

create or replace function public.cancel_account_deletion()
returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  update public.profiles
     set deletion_requested_at = null, deletion_scheduled_for = null
   where id = auth.uid() and deletion_scheduled_for > now();
  insert into public.audit_logs (user_id, actor_id, action, table_name, record_id)
  values (auth.uid(), auth.uid(), 'ACCOUNT_DELETION_CANCELLED', 'profiles', auth.uid());
end $$;

-- >>> 20261201000400_households.sql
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

-- >>> 20261201000500_ledger.sql
-- ============================================================================
-- ProMoney Management — 0500 ledger
-- accounts, categories, merchants, tags, transfers, transactions,
-- transaction_tags, transaction_attachments, merchant_category_rules.
--
-- Single-ledger rule: every money movement is exactly one row in
-- public.transactions against exactly one account. Amounts are always
-- positive; the sign comes from `kind`. Transfers are TWO rows (out + in)
-- linked by public.transfers and are never income or expense.
-- Cross-user references are impossible: every FK to a user-owned row is a
-- composite (id, user_id) FK.
-- ============================================================================

create type public.account_type as enum
  ('cash','bank_current','bank_savings','digital_wallet','credit_card','investment','loan','other_asset','other_liability');
create type public.txn_kind as enum
  ('income','expense','refund','transfer_in','transfer_out','adjustment_in','adjustment_out','debt_in','debt_out');
create type public.txn_status as enum ('posted','pending');
create type public.payment_method as enum
  ('cash','debit_card','credit_card','bank_transfer','digital_wallet','cheque','other');
create type public.txn_source as enum ('manual','recurring','import','ocr','template','system');
create type public.category_kind as enum ('income','expense');
create type public.transfer_purpose as enum ('transfer','card_payment','savings_deposit','savings_withdrawal','cash_withdrawal','cash_deposit');

-- ---------------------------------------------------------------------------
create table public.accounts (
  id                   uuid primary key default gen_random_uuid(),
  user_id              uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name                 text not null check (char_length(name) between 1 and 80),
  type                 public.account_type not null,
  currency_code        char(3) not null references public.currencies(code),
  -- Signed from the owner's perspective: liabilities are negative when owed.
  opening_balance      numeric(19,4) not null default 0,
  opening_date         date not null default current_date,
  institution_name     text check (char_length(institution_name) <= 100),
  account_last4        char(4) check (account_last4 ~ '^[0-9]{4}$'),   -- never store full numbers
  is_liability         boolean generated always as (type in ('credit_card','loan','other_liability')) stored,
  include_in_net_worth boolean not null default true,
  color                text,
  icon                 text,
  sort_order           int not null default 0,
  notes                text check (char_length(notes) <= 2000),
  archived_at          timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id)
);
create index accounts_user_idx on public.accounts (user_id) where deleted_at is null;

-- ---------------------------------------------------------------------------
create table public.categories (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  parent_id       uuid,
  kind            public.category_kind not null,
  name            text not null check (char_length(name) between 1 and 60),
  system_key      text,                         -- e.g. 'expense.utilities.electricity'; i18n key
  name_customized boolean not null default false,
  icon            text,
  color           text,
  sort_order      int not null default 0,
  archived_at     timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (parent_id, user_id) references public.categories(id, user_id)
);
create unique index categories_name_uq on public.categories
  (user_id, coalesce(parent_id, '00000000-0000-0000-0000-000000000000'::uuid), kind, lower(name))
  where deleted_at is null;
create unique index categories_system_key_uq on public.categories (user_id, system_key)
  where system_key is not null and deleted_at is null;

create or replace function private.tg_validate_category()
returns trigger language plpgsql set search_path = '' as $$
declare p record;
begin
  if new.parent_id is not null then
    select parent_id, kind into p from public.categories where id = new.parent_id;
    if p.parent_id is not null then
      raise exception using errcode = 'PM422', message = 'category_depth_exceeded', detail = 'max 2 levels';
    end if;
    if p.kind <> new.kind then
      raise exception using errcode = 'PM422', message = 'category_kind_mismatch';
    end if;
  end if;
  if tg_op = 'UPDATE' and new.name <> old.name and new.system_key is not null then
    new.name_customized := true;
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.categories
  for each row execute function private.tg_validate_category();

-- ---------------------------------------------------------------------------
create table public.merchants (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name                text not null check (char_length(name) between 1 and 120),
  normalized_name     text generated always as (lower(regexp_replace(btrim(name), '\s+', ' ', 'g'))) stored,
  aliases             text[] not null default '{}',
  default_category_id uuid,
  merged_into_id      uuid,
  website             text,
  notes               text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (default_category_id, user_id) references public.categories(id, user_id),
  foreign key (merged_into_id, user_id) references public.merchants(id, user_id),
  check (merged_into_id is null or merged_into_id <> id)
);
create index merchants_name_trgm_idx on public.merchants using gin (normalized_name extensions.gin_trgm_ops);
create unique index merchants_name_uq on public.merchants (user_id, normalized_name) where deleted_at is null;

-- ---------------------------------------------------------------------------
create table public.tags (
  id      uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name    text not null check (char_length(name) between 1 and 40),
  color   text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id)
);
create unique index tags_name_uq on public.tags (user_id, lower(name)) where deleted_at is null;

-- ---------------------------------------------------------------------------
create table public.transfers (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  from_account_id uuid not null,
  to_account_id   uuid not null,
  from_amount     numeric(19,4) not null check (from_amount > 0),   -- in from-account currency
  to_amount       numeric(19,4) not null check (to_amount > 0),     -- in to-account currency
  fx_rate         numeric(24,10) check (fx_rate > 0),               -- to_amount / from_amount (cross-currency only)
  fee_amount      numeric(19,4) not null default 0 check (fee_amount >= 0), -- charged on from-account, posted as expense
  purpose         public.transfer_purpose not null default 'transfer',
  transfer_date   date not null,
  description     text check (char_length(description) <= 200),
  notes           text check (char_length(notes) <= 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (from_account_id, user_id) references public.accounts(id, user_id),
  foreign key (to_account_id, user_id) references public.accounts(id, user_id),
  check (from_account_id <> to_account_id)
);
create index transfers_user_date_idx on public.transfers (user_id, transfer_date desc);

-- ---------------------------------------------------------------------------
create table public.transactions (
  id                uuid primary key default gen_random_uuid(),   -- client-generated UUID = idempotency key
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  account_id        uuid not null,
  kind              public.txn_kind not null,
  status            public.txn_status not null default 'posted',
  amount            numeric(19,4) not null check (amount > 0),              -- original amount, transaction currency
  currency_code     char(3) not null references public.currencies(code),
  account_amount    numeric(19,4) not null check (account_amount > 0),      -- amount in the account's currency
  fx_rate           numeric(24,10) check (fx_rate > 0),                     -- account_amount / amount (cross-currency only)
  signed_amount     numeric(19,4) generated always as (
                      case when kind in ('income','refund','transfer_in','adjustment_in','debt_in')
                           then account_amount else -account_amount end) stored,
  txn_date          date not null,                                          -- booking date in the user's timezone
  occurred_at       timestamptz,
  description       text check (char_length(description) <= 200),
  notes             text check (char_length(notes) <= 2000),
  category_id       uuid,
  merchant_id       uuid,
  payment_method    public.payment_method,
  transfer_id       uuid,
  refund_of_id      uuid,
  debt_id           uuid,          -- FK added in debts migration
  debt_payment_id   uuid,          -- FK added in debts migration
  split_group_id    uuid,          -- groups rows of one split payment (across categories/accounts)
  recurring_rule_id uuid,          -- FK added in recurring migration
  source            public.txn_source not null default 'manual',
  import_hash       text,          -- normalised (date|amount|description) hash for duplicate detection
  external_ref      text,
  reconciled_at     timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (account_id, user_id)   references public.accounts(id, user_id),
  foreign key (category_id, user_id)  references public.categories(id, user_id),
  foreign key (merchant_id, user_id)  references public.merchants(id, user_id),
  foreign key (transfer_id, user_id)  references public.transfers(id, user_id),
  foreign key (refund_of_id, user_id) references public.transactions(id, user_id),
  check (kind not in ('transfer_in','transfer_out') or transfer_id is not null),
  check (kind <> 'refund' or refund_of_id is not null),
  check (kind not in ('debt_in','debt_out') or debt_id is not null),
  check (kind in ('income','expense','refund') or category_id is null),
  check (refund_of_id is null or kind = 'refund')
);
create index transactions_user_date_idx    on public.transactions (user_id, txn_date desc) where deleted_at is null;
create index transactions_account_date_idx on public.transactions (account_id, txn_date desc) where deleted_at is null;
create index transactions_category_idx     on public.transactions (category_id) where deleted_at is null;
create index transactions_merchant_idx     on public.transactions (merchant_id) where merchant_id is not null;
create index transactions_transfer_idx     on public.transactions (transfer_id) where transfer_id is not null;
create index transactions_refund_of_idx    on public.transactions (refund_of_id) where refund_of_id is not null;
create index transactions_debt_idx         on public.transactions (debt_id) where debt_id is not null;
create index transactions_import_hash_idx  on public.transactions (user_id, import_hash) where import_hash is not null;
create index transactions_desc_trgm_idx    on public.transactions using gin (description extensions.gin_trgm_ops);

create or replace function private.tg_validate_transaction()
returns trigger language plpgsql set search_path = '' as $$
declare
  a record; v_minor int; v_cat public.category_kind; o record; v_refunded numeric;
begin
  -- Legs of transfers / debt payments may only change through their RPCs.
  if not private.internal_op() and (
       new.transfer_id is not null or new.debt_payment_id is not null
       or new.kind in ('transfer_in','transfer_out','debt_in','debt_out')
       or (tg_op = 'UPDATE' and (old.transfer_id is not null or old.debt_payment_id is not null))) then
    raise exception using errcode = 'PM403', message = 'use_compound_operation_api',
      detail = 'transfer and debt legs are managed by create_transfer / delete_transfer / record_debt_payment';
  end if;

  select ac.type, ac.currency_code, ac.archived_at, ac.deleted_at into a
    from public.accounts ac where ac.id = new.account_id and ac.user_id = new.user_id;
  if not found then
    raise exception using errcode = 'PM404', message = 'account_not_found';
  end if;
  if tg_op = 'INSERT' and (a.archived_at is not null or a.deleted_at is not null) then
    raise exception using errcode = 'PM422', message = 'account_archived';
  end if;
  if tg_op = 'UPDATE' and new.account_id <> old.account_id and (a.archived_at is not null or a.deleted_at is not null) then
    raise exception using errcode = 'PM422', message = 'account_archived';
  end if;

  -- Currency precision: reject (never silently round) amounts finer than ISO minor units.
  select c.minor_units into v_minor from public.currencies c where c.code = new.currency_code;
  if new.amount <> private.round_half_even(new.amount, v_minor) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded',
      detail = format('%s allows %s decimal places', new.currency_code, v_minor);
  end if;

  if new.currency_code = a.currency_code then
    new.account_amount := coalesce(new.account_amount, new.amount);
    if new.account_amount <> new.amount then
      raise exception using errcode = 'PM422', message = 'account_amount_mismatch';
    end if;
    new.fx_rate := null;
  else
    if new.account_amount is null then
      raise exception using errcode = 'PM422', message = 'fx_account_amount_required';
    end if;
    select c.minor_units into v_minor from public.currencies c where c.code = a.currency_code;
    if new.account_amount <> private.round_half_even(new.account_amount, v_minor) then
      raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
    end if;
    new.fx_rate := coalesce(new.fx_rate, round(new.account_amount / new.amount, 10));
  end if;

  if new.kind = 'refund' then
    -- Lock the original so concurrent refunds cannot exceed it.
    select t.kind, t.currency_code, t.amount, t.category_id, t.deleted_at into o
      from public.transactions t where t.id = new.refund_of_id and t.user_id = new.user_id for update;
    if not found or o.kind <> 'expense' or o.deleted_at is not null then
      raise exception using errcode = 'PM422', message = 'refund_target_invalid';
    end if;
    if new.currency_code <> o.currency_code then
      raise exception using errcode = 'PM422', message = 'refund_currency_mismatch';
    end if;
    new.category_id := coalesce(new.category_id, o.category_id);
    if new.deleted_at is null then
      select coalesce(sum(t.amount), 0) into v_refunded from public.transactions t
       where t.refund_of_id = new.refund_of_id and t.kind = 'refund' and t.deleted_at is null and t.id <> new.id;
      if v_refunded + new.amount > o.amount then
        raise exception using errcode = 'PM422', message = 'refund_exceeds_original',
          detail = format('original=%s already_refunded=%s requested=%s', o.amount, v_refunded, new.amount);
      end if;
    end if;
  end if;

  if new.category_id is not null then
    select c.kind into v_cat from public.categories c where c.id = new.category_id and c.user_id = new.user_id;
    if (new.kind = 'income' and v_cat <> 'income') or (new.kind in ('expense','refund') and v_cat <> 'expense') then
      raise exception using errcode = 'PM422', message = 'category_kind_mismatch';
    end if;
  end if;

  if tg_op = 'UPDATE' and old.deleted_at is null and new.deleted_at is not null and new.kind = 'expense'
     and exists (select 1 from public.transactions r where r.refund_of_id = new.id and r.deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'expense_has_refunds',
      detail = 'delete the refunds first';
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.transactions
  for each row execute function private.tg_validate_transaction();

-- Account currency cannot change once it has transactions.
create or replace function private.tg_validate_account()
returns trigger language plpgsql set search_path = '' as $$
begin
  if tg_op = 'UPDATE' and new.currency_code <> old.currency_code
     and exists (select 1 from public.transactions t where t.account_id = old.id) then
    raise exception using errcode = 'PM409', message = 'account_currency_locked';
  end if;
  if tg_op = 'UPDATE' and new.type <> old.type
     and (old.type = 'credit_card' or new.type = 'credit_card')
     and exists (select 1 from public.transactions t where t.account_id = old.id) then
    raise exception using errcode = 'PM409', message = 'account_type_locked';
  end if;
  return new;
end $$;
create trigger tg_10_validate before update on public.accounts
  for each row execute function private.tg_validate_account();

-- Transfers are created/edited only by create_transfer/delete_transfer.
create or replace function private.tg_guard_transfer()
returns trigger language plpgsql set search_path = '' as $$
begin
  if not private.internal_op() then
    raise exception using errcode = 'PM403', message = 'use_compound_operation_api';
  end if;
  return new;
end $$;
create trigger tg_10_guard before insert or update on public.transfers
  for each row execute function private.tg_guard_transfer();

-- ---------------------------------------------------------------------------
create table public.transaction_tags (
  id             uuid primary key default gen_random_uuid(),
  user_id        uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  transaction_id uuid not null,
  tag_id         uuid not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (transaction_id, user_id) references public.transactions(id, user_id),
  foreign key (tag_id, user_id) references public.tags(id, user_id)
);
create unique index transaction_tags_uq on public.transaction_tags (transaction_id, tag_id) where deleted_at is null;
create index transaction_tags_tag_idx on public.transaction_tags (tag_id);

-- ---------------------------------------------------------------------------
create table public.transaction_attachments (
  id               uuid primary key default gen_random_uuid(),
  user_id          uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  transaction_id   uuid,                        -- null while an OCR draft is being reviewed
  kind             text not null default 'receipt' check (kind in ('receipt','invoice','statement','other')),
  storage_bucket   text not null default 'receipts' check (storage_bucket = 'receipts'),
  storage_path     text not null,
  mime_type        text not null check (mime_type in ('image/jpeg','image/png','image/webp','image/heic','application/pdf')),
  size_bytes       int not null check (size_bytes between 1 and 10485760),
  sha256           text check (sha256 ~ '^[0-9a-f]{64}$'),
  ocr_status       text not null default 'none' check (ocr_status in ('none','extracted','confirmed','rejected')),
  ocr_engine       text,                         -- 'mlkit_v2' | 'apple_vision' | 'gcv'
  ocr_result       jsonb,                        -- {merchant:{value,confidence}, amount:{...}, date, tax, currency}
  ocr_confirmed_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (transaction_id, user_id) references public.transactions(id, user_id),
  -- files live under <user_id>/... so storage RLS and row ownership agree
  check (split_part(storage_path, '/', 1) = user_id::text),
  -- OCR output is never attached to a saved transaction until the user reviewed it
  check (transaction_id is null or ocr_status <> 'extracted'),
  check ((ocr_status = 'confirmed') = (ocr_confirmed_at is not null))
);
create index transaction_attachments_txn_idx on public.transaction_attachments (transaction_id);

-- ---------------------------------------------------------------------------
-- Auto-categorisation rules. user_id NULL = global system rule (read-only).
create table public.merchant_category_rules (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid references public.profiles(id) on delete cascade,
  pattern             text not null check (char_length(pattern) between 2 and 120),
  match_type          text not null default 'contains' check (match_type in ('contains','starts_with','exact')),
  category_id         uuid,
  category_system_key text,
  priority            int not null default 100,
  source              text not null default 'user' check (source in ('system','user','learned')),
  hit_count           int not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (category_id, user_id) references public.categories(id, user_id),
  check ((user_id is null and category_system_key is not null and category_id is null)
      or (user_id is not null and category_id is not null))
);
create index merchant_category_rules_user_idx on public.merchant_category_rules (user_id, priority);

-- ---------------------------------------------------------------------------
-- Registration + policies
-- ---------------------------------------------------------------------------
call private.register_table('public.accounts', 'user_id');
call private.register_table('public.categories', 'user_id');
call private.register_table('public.merchants', 'user_id');
call private.register_table('public.tags', 'user_id');
call private.register_table('public.transfers', 'user_id');
call private.register_table('public.transactions', 'user_id');
call private.register_table('public.transaction_tags', 'user_id');
call private.register_table('public.transaction_attachments', 'user_id');
call private.register_table('public.merchant_category_rules', 'user_id');

call private.apply_owner_policies('public.accounts');
call private.apply_owner_policies('public.categories');
call private.apply_owner_policies('public.merchants');
call private.apply_owner_policies('public.tags');
call private.apply_owner_policies('public.transfers');   -- direct writes blocked by tg_10_guard; RPCs only
call private.apply_owner_policies('public.transactions');
call private.apply_owner_policies('public.transaction_tags');
call private.apply_owner_policies('public.transaction_attachments');
call private.apply_owner_policies('public.merchant_category_rules');
create policy merchant_category_rules_global_select on public.merchant_category_rules
  for select to authenticated using (user_id is null);

-- ---------------------------------------------------------------------------
-- Default categories (called on signup). system_key doubles as i18n key.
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
      select id into v_parent from public.categories where user_id = p_user and system_key = r.parent_key;
    end if;
    insert into public.categories (user_id, parent_id, kind, name, system_key, icon)
    values (p_user, v_parent, r.kind::public.category_kind, r.name, r.key, r.icon)
    on conflict do nothing;
  end loop;
end $$;

-- >>> 20261201000600_budgets.sql
-- ============================================================================
-- ProMoney Management — 0600 budgets
-- Spending against a budget is always computed from the ledger
-- (calculation-spec §5); budget_history stores per-period snapshots written
-- by the period-close job and the alert de-duplication state.
-- ============================================================================

create type public.budget_period as enum ('weekly','monthly','annual','custom');

create table public.budgets (
  id               uuid primary key default gen_random_uuid(),
  user_id          uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name             text not null check (char_length(name) between 1 and 80),
  period           public.budget_period not null default 'monthly',
  start_date       date not null,                    -- anchor of the first period
  end_date         date,                             -- custom periods only
  currency_code    char(3) not null references public.currencies(code),
  total_limit      numeric(19,4) check (total_limit > 0),   -- optional overall cap
  rollover_enabled boolean not null default false,
  alert_thresholds smallint[] not null default '{50,80,100}',
  is_template      boolean not null default false,
  status           text not null default 'active' check (status in ('active','archived')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  check (period <> 'custom' or (end_date is not null and end_date >= start_date))
);
create index budgets_user_idx on public.budgets (user_id) where deleted_at is null;

-- A category budget on a parent category includes its subcategories.
create table public.budget_categories (
  id           uuid primary key default gen_random_uuid(),
  user_id      uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  budget_id    uuid not null,
  category_id  uuid not null,
  limit_amount numeric(19,4) not null check (limit_amount > 0),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (budget_id, user_id) references public.budgets(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id)
);
create unique index budget_categories_uq on public.budget_categories (budget_id, category_id) where deleted_at is null;

-- Written by the budget job (service role). category_id NULL = whole budget.
create table public.budget_history (
  id            uuid primary key default gen_random_uuid(),
  user_id       uuid not null references public.profiles(id) on delete cascade,
  budget_id     uuid not null,
  category_id   uuid,
  period_start  date not null,
  period_end    date not null,
  limit_amount  numeric(19,4) not null,
  rollover_in   numeric(19,4) not null default 0,
  actual_spent  numeric(19,4) not null default 0,
  alerts_sent   smallint[] not null default '{}',     -- thresholds already notified this period
  closed_at     timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (budget_id, user_id) references public.budgets(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id)
);
create unique index budget_history_period_uq on public.budget_history
  (budget_id, coalesce(category_id, '00000000-0000-0000-0000-000000000000'::uuid), period_start);

call private.register_table('public.budgets', 'user_id');
call private.register_table('public.budget_categories', 'user_id');
call private.register_table('public.budget_history', 'user_id', p_audit => false);
call private.apply_owner_policies('public.budgets');
call private.apply_owner_policies('public.budget_categories');
call private.apply_owner_policies('public.budget_history', 'user_id', false);

-- >>> 20261201000700_credit_cards.sql
-- ============================================================================
-- ProMoney Management — 0700 credit cards
--
-- A credit card IS an account (accounts.type = 'credit_card') whose balance is
-- negative while money is owed. Consequences (calculation-spec §4):
--   * card purchase  = ONE expense transaction on the card account
--   * card payment   = transfer bank -> card (purpose 'card_payment'):
--                      reduces bank balance and card outstanding, NO expense
--   * interest/fees  = expense transactions on the card account
-- credit_card_transactions is a server-maintained INDEX over those ledger rows
-- (statement assignment, EMI linkage); it never carries its own amounts, so
-- nothing can be double-counted.
-- ============================================================================

create table public.credit_cards (
  id                           uuid primary key default gen_random_uuid(),
  user_id                      uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  account_id                   uuid not null unique,
  bank_name                    text not null check (char_length(bank_name) between 1 and 80),
  card_name                    text check (char_length(card_name) <= 80),
  network                      text check (network in ('visa','mastercard','unionpay','amex','paypak','jcb','other')),
  last4                        char(4) check (last4 ~ '^[0-9]{4}$'),         -- never PAN, CVV or PIN
  credit_limit                 numeric(19,4) not null check (credit_limit >= 0),
  cash_advance_limit           numeric(19,4) check (cash_advance_limit >= 0),
  statement_day                smallint not null check (statement_day between 1 and 31),  -- 29-31 clamp to month end
  payment_due_days             smallint not null default 20 check (payment_due_days between 1 and 60),
  min_payment_percent          numeric(7,4) not null default 5 check (min_payment_percent between 0 and 100),
  min_payment_floor            numeric(19,4) not null default 0 check (min_payment_floor >= 0),
  interest_rate_apr            numeric(9,4) check (interest_rate_apr >= 0),
  late_payment_fee             numeric(19,4) check (late_payment_fee >= 0),
  annual_fee                   numeric(19,4) check (annual_fee >= 0),
  annual_fee_month             smallint check (annual_fee_month between 1 and 12),
  include_pending_in_available boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (account_id, user_id) references public.accounts(id, user_id)
);

create or replace function private.tg_validate_credit_card()
returns trigger language plpgsql set search_path = '' as $$
begin
  if (select type from public.accounts where id = new.account_id) <> 'credit_card' then
    raise exception using errcode = 'PM422', message = 'account_not_credit_card';
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.credit_cards
  for each row execute function private.tg_validate_credit_card();

-- ---------------------------------------------------------------------------
create table public.card_statements (
  id                    uuid primary key default gen_random_uuid(),
  user_id               uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  card_id               uuid not null,
  period_start          date not null,
  statement_date        date not null,
  due_date              date not null,
  -- snapshot as computed from the ledger at issue time (positive = owed)
  opening_balance       numeric(19,4) not null default 0,
  purchases             numeric(19,4) not null default 0,
  cash_advances         numeric(19,4) not null default 0,
  fees                  numeric(19,4) not null default 0,
  interest              numeric(19,4) not null default 0,
  refunds_credits       numeric(19,4) not null default 0,
  payments              numeric(19,4) not null default 0,
  emi_billed            numeric(19,4) not null default 0,
  closing_balance       numeric(19,4) not null default 0,
  minimum_due           numeric(19,4) not null default 0,
  bank_reported_balance numeric(19,4),          -- what the bank's statement says (reconciliation)
  status                text not null default 'open' check (status in ('open','issued','paid','partially_paid','overdue')),
  paid_amount           numeric(19,4) not null default 0,
  paid_at               timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (card_id, user_id) references public.credit_cards(id, user_id),
  check (statement_date >= period_start and due_date >= statement_date)
);
create unique index card_statements_period_uq on public.card_statements (card_id, statement_date) where deleted_at is null;

-- ---------------------------------------------------------------------------
create table public.card_installment_plans (
  id                      uuid primary key default gen_random_uuid(),
  user_id                 uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  card_id                 uuid not null,
  purchase_transaction_id uuid not null,
  principal               numeric(19,4) not null check (principal > 0),
  rate_method             text not null default 'reducing_balance' check (rate_method in ('reducing_balance','flat')),
  annual_rate             numeric(9,4) not null default 0 check (annual_rate >= 0),
  tenure_months           smallint not null check (tenure_months between 1 and 120),
  monthly_installment     numeric(19,4) not null check (monthly_installment > 0),
  total_markup            numeric(19,4) not null default 0 check (total_markup >= 0),
  processing_fee          numeric(19,4) not null default 0 check (processing_fee >= 0),
  first_due_date          date not null,
  status                  text not null default 'active' check (status in ('active','completed','settled_early','cancelled')),
  settled_at              timestamptz,
  settlement_amount       numeric(19,4),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (card_id, user_id) references public.credit_cards(id, user_id),
  foreign key (purchase_transaction_id, user_id) references public.transactions(id, user_id)
);
create unique index card_installment_plans_purchase_uq on public.card_installment_plans (purchase_transaction_id)
  where deleted_at is null and status <> 'cancelled';

create table public.card_installments (
  id                    uuid primary key default gen_random_uuid(),
  user_id               uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  plan_id               uuid not null,
  seq_no                smallint not null check (seq_no >= 1),
  due_date              date not null,
  principal_component   numeric(19,4) not null check (principal_component >= 0),
  markup_component      numeric(19,4) not null check (markup_component >= 0),
  amount                numeric(19,4) generated always as (principal_component + markup_component) stored,
  status                text not null default 'scheduled' check (status in ('scheduled','billed','paid','cancelled')),
  statement_id          uuid,
  markup_transaction_id uuid,        -- expense posted for the markup when billed
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (plan_id, seq_no),
  foreign key (plan_id, user_id) references public.card_installment_plans(id, user_id),
  foreign key (statement_id, user_id) references public.card_statements(id, user_id),
  foreign key (markup_transaction_id, user_id) references public.transactions(id, user_id)
);
create index card_installments_due_idx on public.card_installments (user_id, due_date) where status = 'scheduled';

-- ---------------------------------------------------------------------------
create table public.credit_card_transactions (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null references public.profiles(id) on delete cascade,
  card_id             uuid not null,
  transaction_id      uuid not null unique,
  entry_type          text not null check (entry_type in
                        ('purchase','refund','payment','fee','interest','cash_advance','credit','adjustment')),
  posted_date         date not null,
  statement_id        uuid,
  installment_plan_id uuid,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (card_id, user_id) references public.credit_cards(id, user_id),
  foreign key (transaction_id, user_id) references public.transactions(id, user_id),
  foreign key (statement_id, user_id) references public.card_statements(id, user_id),
  foreign key (installment_plan_id, user_id) references public.card_installment_plans(id, user_id)
);
create index credit_card_transactions_card_idx on public.credit_card_transactions (card_id, posted_date);

-- Keeps credit_card_transactions in step with ledger rows on card accounts.
create or replace function private.tg_index_card_transaction()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
  v_card uuid; v_key text; v_type text;
begin
  select cc.id into v_card from public.credit_cards cc
   where cc.account_id = new.account_id and cc.deleted_at is null;
  if v_card is null then
    -- moved off a card account
    if tg_op = 'UPDATE' then
      update public.credit_card_transactions set deleted_at = now()
       where transaction_id = new.id and deleted_at is null;
    end if;
    return null;
  end if;

  select c.system_key into v_key from public.categories c where c.id = new.category_id;
  v_type := case
    when new.kind = 'expense' and v_key = 'expense.financial.card_interest' then 'interest'
    when new.kind = 'expense' and v_key = 'expense.financial.bank_fees'     then 'fee'
    when new.kind = 'expense'      then 'purchase'
    when new.kind = 'refund'       then 'refund'
    when new.kind = 'transfer_in'  then 'payment'
    when new.kind = 'transfer_out' then 'cash_advance'
    when new.kind = 'income'       then 'credit'
    else 'adjustment' end;

  insert into public.credit_card_transactions (user_id, card_id, transaction_id, entry_type, posted_date, deleted_at)
  values (new.user_id, v_card, new.id, v_type, new.txn_date, new.deleted_at)
  on conflict (transaction_id) do update
    set card_id = excluded.card_id, entry_type = excluded.entry_type,
        posted_date = excluded.posted_date, deleted_at = excluded.deleted_at;
  return null;
end $$;
create trigger tg_50_index_card after insert or update on public.transactions
  for each row execute function private.tg_index_card_transaction();

call private.register_table('public.credit_cards', 'user_id');
call private.register_table('public.card_statements', 'user_id');
call private.register_table('public.card_installment_plans', 'user_id');
call private.register_table('public.card_installments', 'user_id');
call private.register_table('public.credit_card_transactions', 'user_id', p_audit => false);
call private.apply_owner_policies('public.credit_cards');
call private.apply_owner_policies('public.card_statements');
call private.apply_owner_policies('public.card_installment_plans');
call private.apply_owner_policies('public.card_installments');
call private.apply_owner_policies('public.credit_card_transactions', 'user_id', false);  -- server-maintained

-- >>> 20261201000800_debts_savings.sql
-- ============================================================================
-- ProMoney Management — 0800 personal debts & loans, savings, emergency fund
--
-- Debt accounting (calculation-spec §6):
--   * money borrowed in / lent out  -> debt_in / debt_out ledger rows (not income/expense)
--   * repayment principal           -> debt_out (borrowed) / debt_in (lent) ledger row
--   * repayment interest            -> expense 'Loan interest' (borrowed) / income 'Interest received' (lent)
--   * charges (late fees etc.)      -> expense (borrowed) / income (lent)
-- Savings goals are EARMARKS, not accounts: contributions do not change net
-- worth unless they are linked to a real transfer between accounts.
-- ============================================================================

create table public.debts (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  direction           text not null check (direction in ('borrowed','lent')),
  debt_type           text not null default 'personal' check (debt_type in ('personal','family','friend','bank_loan','employer_advance','other')),
  counterparty_name   text not null check (char_length(counterparty_name) between 1 and 120),
  counterparty_phone  text,
  counterparty_email  text,
  currency_code       char(3) not null references public.currencies(code),
  principal           numeric(19,4) not null check (principal > 0),
  start_date          date not null,
  due_date            date,
  interest_method     text not null default 'none' check (interest_method in ('none','simple','reducing_balance','flat')),
  annual_rate         numeric(9,4) not null default 0 check (annual_rate >= 0),
  tenure_months       smallint check (tenure_months between 1 and 480),
  first_due_date      date,
  allocation_order    text not null default 'interest_first' check (allocation_order in ('interest_first','principal_first')),
  linked_account_id   uuid,
  status              text not null default 'active' check (status in ('active','settled','written_off')),
  settled_at          timestamptz,
  notes               text check (char_length(notes) <= 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (linked_account_id, user_id) references public.accounts(id, user_id),
  check (interest_method not in ('reducing_balance','flat') or (tenure_months is not null and first_due_date is not null)),
  check (interest_method <> 'none' or annual_rate = 0)
);
create index debts_user_idx on public.debts (user_id, status) where deleted_at is null;

-- Installment schedule (generated by generate_debt_schedule()).
create table public.debt_schedule (
  id            uuid primary key default gen_random_uuid(),
  user_id       uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  debt_id       uuid not null,
  seq_no        smallint not null check (seq_no >= 1),
  due_date      date not null,
  principal_due numeric(19,4) not null check (principal_due >= 0),
  interest_due  numeric(19,4) not null check (interest_due >= 0),
  total_due     numeric(19,4) generated always as (principal_due + interest_due) stored,
  status        text not null default 'due' check (status in ('due','partially_paid','paid','waived')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (debt_id, user_id) references public.debts(id, user_id)
);
create unique index debt_schedule_uq on public.debt_schedule (debt_id, seq_no) where deleted_at is null;

create table public.debt_charges (
  id          uuid primary key default gen_random_uuid(),
  user_id     uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  debt_id     uuid not null,
  charge_date date not null,
  amount      numeric(19,4) not null check (amount > 0),
  description text check (char_length(description) <= 200),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (debt_id, user_id) references public.debts(id, user_id)
);

create table public.debt_payments (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  debt_id             uuid not null,
  payment_date        date not null,
  amount              numeric(19,4) not null check (amount > 0),
  principal_portion   numeric(19,4) not null default 0 check (principal_portion >= 0),
  interest_portion    numeric(19,4) not null default 0 check (interest_portion >= 0),
  charges_portion     numeric(19,4) not null default 0 check (charges_portion >= 0),
  account_id          uuid,                   -- null = recorded without a money movement
  is_early_settlement boolean not null default false,
  notes               text check (char_length(notes) <= 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (debt_id, user_id) references public.debts(id, user_id),
  foreign key (account_id, user_id) references public.accounts(id, user_id),
  check (principal_portion + interest_portion + charges_portion = amount)
);
create index debt_payments_debt_idx on public.debt_payments (debt_id, payment_date);

create or replace function private.tg_guard_debt_payment()
returns trigger language plpgsql set search_path = '' as $$
begin
  if not private.internal_op() then
    raise exception using errcode = 'PM403', message = 'use_compound_operation_api',
      detail = 'debt payments are recorded with record_debt_payment()';
  end if;
  return new;
end $$;
create trigger tg_10_guard before insert or update on public.debt_payments
  for each row execute function private.tg_guard_debt_payment();

alter table public.transactions
  add foreign key (debt_id, user_id) references public.debts(id, user_id),
  add foreign key (debt_payment_id, user_id) references public.debt_payments(id, user_id);

-- ---------------------------------------------------------------------------
create table public.savings_goals (
  id                uuid primary key default gen_random_uuid(),
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name              text not null check (char_length(name) between 1 and 80),
  goal_type         text not null default 'general' check (goal_type in
                      ('general','emergency','travel','house','car','education','wedding','hajj_umrah','retirement','other')),
  currency_code     char(3) not null references public.currencies(code),
  target_amount     numeric(19,4) not null check (target_amount > 0),
  opening_amount    numeric(19,4) not null default 0 check (opening_amount >= 0),
  target_date       date,
  monthly_target    numeric(19,4) check (monthly_target > 0),
  linked_account_id uuid,
  priority          smallint not null default 3 check (priority between 1 and 5),
  icon              text,
  color             text,
  status            text not null default 'active' check (status in ('active','achieved','paused','archived')),
  achieved_at       timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (linked_account_id, user_id) references public.accounts(id, user_id)
);

create table public.savings_contributions (
  id                uuid primary key default gen_random_uuid(),
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  goal_id           uuid not null,
  kind              text not null check (kind in ('contribution','withdrawal')),
  amount            numeric(19,4) not null check (amount > 0),
  contribution_date date not null,
  transfer_id       uuid,
  notes             text check (char_length(notes) <= 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (goal_id, user_id) references public.savings_goals(id, user_id),
  foreign key (transfer_id, user_id) references public.transfers(id, user_id)
);
create index savings_contributions_goal_idx on public.savings_contributions (goal_id, contribution_date);

-- Withdrawals may not take a goal below zero (goal row locked against races).
create or replace function private.tg_validate_savings_contribution()
returns trigger language plpgsql set search_path = '' as $$
declare v_balance numeric;
begin
  perform 1 from public.savings_goals where id = new.goal_id for update;
  select g.opening_amount
         + coalesce(sum(case when c.kind = 'contribution' then c.amount else -c.amount end)
                    filter (where c.deleted_at is null and c.id <> new.id), 0)
    into v_balance
    from public.savings_goals g left join public.savings_contributions c on c.goal_id = g.id
   where g.id = new.goal_id group by g.opening_amount;
  if new.deleted_at is null and new.kind = 'withdrawal' and new.amount > v_balance then
    raise exception using errcode = 'PM422', message = 'withdrawal_exceeds_goal_balance',
      detail = format('balance=%s requested=%s', v_balance, new.amount);
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.savings_contributions
  for each row execute function private.tg_validate_savings_contribution();

create table public.emergency_funds (
  id                     uuid primary key default gen_random_uuid(),
  user_id                uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  savings_goal_id        uuid not null,
  target_months          numeric(4,1) not null default 6 check (target_months between 1 and 24),
  expense_basis          text not null default 'avg_3m' check (expense_basis in ('avg_3m','avg_6m','manual')),
  manual_monthly_expense numeric(19,4) check (manual_monthly_expense > 0),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (savings_goal_id, user_id) references public.savings_goals(id, user_id),
  check (expense_basis <> 'manual' or manual_monthly_expense is not null)
);
create unique index emergency_funds_user_uq on public.emergency_funds (user_id) where deleted_at is null;

call private.register_table('public.debts', 'user_id');
call private.register_table('public.debt_schedule', 'user_id');
call private.register_table('public.debt_charges', 'user_id');
call private.register_table('public.debt_payments', 'user_id');
call private.register_table('public.savings_goals', 'user_id');
call private.register_table('public.savings_contributions', 'user_id');
call private.register_table('public.emergency_funds', 'user_id');
call private.apply_owner_policies('public.debts');
call private.apply_owner_policies('public.debt_schedule');
call private.apply_owner_policies('public.debt_charges');
call private.apply_owner_policies('public.debt_payments');     -- direct writes blocked by guard trigger
call private.apply_owner_policies('public.savings_goals');
call private.apply_owner_policies('public.savings_contributions');
call private.apply_owner_policies('public.emergency_funds');

-- >>> 20261201000900_recurring_bills.sql
-- ============================================================================
-- ProMoney Management — 0900 recurring rules, bills, subscriptions,
-- reminders, notification log.
-- Occurrences are materialised in recurring_instances with a unique
-- (rule_id, scheduled_date) key so the hourly processor is idempotent.
-- ============================================================================

create type public.recurring_frequency as enum
  ('daily','weekly','biweekly','monthly','quarterly','annual','custom');

create table public.recurring_rules (
  id               uuid primary key default gen_random_uuid(),
  user_id          uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name             text not null check (char_length(name) between 1 and 80),
  rule_type        text not null default 'transaction' check (rule_type in
                     ('transaction','expected_income','bill','subscription','savings','reminder')),
  frequency        public.recurring_frequency not null,
  interval_count   smallint not null default 1 check (interval_count between 1 and 365),
  interval_unit    text check (interval_unit in ('day','week','month','year')),   -- custom only
  day_of_month     smallint check (day_of_month between 1 and 31),              -- 29-31 clamp to month end
  weekday          smallint check (weekday between 1 and 7),                     -- ISO weekday
  start_date       date not null,
  end_date         date,
  max_occurrences  int check (max_occurrences > 0),
  timezone         text not null default 'Asia/Karachi',
  auto_post        boolean not null default false,   -- true: create the transaction; false: remind + await confirmation
  -- transaction template
  kind             public.txn_kind,
  account_id       uuid,
  amount           numeric(19,4) check (amount > 0),
  currency_code    char(3) references public.currencies(code),
  category_id      uuid,
  merchant_id      uuid,
  description      text check (char_length(description) <= 200),
  payment_method   public.payment_method,
  -- lifecycle
  status           text not null default 'active' check (status in ('active','paused','cancelled','completed')),
  paused_until     date,
  next_occurrence  date,
  last_generated   date,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (account_id, user_id)  references public.accounts(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id),
  foreign key (merchant_id, user_id) references public.merchants(id, user_id),
  check (frequency <> 'custom' or interval_unit is not null),
  check (end_date is null or end_date >= start_date),
  check (kind is null or kind in ('income','expense')),
  check (rule_type = 'reminder' or (kind is not null and amount is not null and currency_code is not null)),
  check (not auto_post or account_id is not null)
);
create index recurring_rules_next_idx on public.recurring_rules (next_occurrence) where status = 'active' and deleted_at is null;

create table public.recurring_instances (
  id             uuid primary key default gen_random_uuid(),
  user_id        uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  rule_id        uuid not null,
  scheduled_date date not null,
  status         text not null default 'upcoming' check (status in ('upcoming','due','posted','paid','skipped','overdue','cancelled')),
  amount         numeric(19,4) check (amount > 0),   -- override for this occurrence (variable bills)
  transaction_id uuid,
  is_exception   boolean not null default false,
  notes          text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (rule_id, scheduled_date),
  foreign key (rule_id, user_id) references public.recurring_rules(id, user_id),
  foreign key (transaction_id, user_id) references public.transactions(id, user_id)
);
create index recurring_instances_due_idx on public.recurring_instances (user_id, scheduled_date) where status in ('upcoming','due','overdue');

alter table public.transactions
  add foreign key (recurring_rule_id, user_id) references public.recurring_rules(id, user_id);

-- ---------------------------------------------------------------------------
create table public.bills (
  id                uuid primary key default gen_random_uuid(),
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name              text not null check (char_length(name) between 1 and 80),
  bill_type         text not null default 'other' check (bill_type in
                      ('electricity','gas','water','rent','school_fee','insurance','internet','mobile','tv_cable',
                       'maintenance','tax','loan','other')),
  merchant_id       uuid,
  consumer_ref      text check (char_length(consumer_ref) <= 60),   -- utility consumer / reference number
  expected_amount   numeric(19,4) check (expected_amount > 0),      -- null = variable amount
  currency_code     char(3) not null references public.currencies(code),
  account_id        uuid,
  category_id       uuid,
  recurring_rule_id uuid not null unique,
  reminder_days     smallint[] not null default '{7,1}',
  status            text not null default 'active' check (status in ('active','paused','archived')),
  notes             text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (merchant_id, user_id) references public.merchants(id, user_id),
  foreign key (account_id, user_id) references public.accounts(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id),
  foreign key (recurring_rule_id, user_id) references public.recurring_rules(id, user_id)
);

create table public.subscriptions (
  id                uuid primary key default gen_random_uuid(),
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name              text not null check (char_length(name) between 1 and 80),
  service_category  text not null default 'other' check (service_category in
                      ('streaming','music','software','cloud','news','fitness','membership','gaming','education','other')),
  merchant_id       uuid,
  amount            numeric(19,4) not null check (amount > 0),
  currency_code     char(3) not null references public.currencies(code),
  account_id        uuid,
  category_id       uuid,
  recurring_rule_id uuid not null unique,
  trial_ends_on     date,
  reminder_days     smallint[] not null default '{7,1}',
  status            text not null default 'active' check (status in ('trial','active','paused','cancelled')),
  cancelled_at      timestamptz,
  website           text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (merchant_id, user_id) references public.merchants(id, user_id),
  foreign key (account_id, user_id) references public.accounts(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id),
  foreign key (recurring_rule_id, user_id) references public.recurring_rules(id, user_id)
);

create table public.subscription_price_history (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null references public.profiles(id) on delete cascade,
  subscription_id uuid not null,
  effective_date  date not null default current_date,
  old_amount      numeric(19,4) not null,
  new_amount      numeric(19,4) not null,
  currency_code   char(3) not null references public.currencies(code),
  source          text not null default 'manual' check (source in ('manual','detected')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (subscription_id, user_id) references public.subscriptions(id, user_id)
);

create or replace function private.tg_subscription_price_change()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if new.amount <> old.amount or new.currency_code <> old.currency_code then
    insert into public.subscription_price_history (user_id, subscription_id, old_amount, new_amount, currency_code)
    values (new.user_id, new.id, old.amount, new.amount, new.currency_code);
  end if;
  return null;
end $$;
create trigger tg_50_price_history after update on public.subscriptions
  for each row execute function private.tg_subscription_price_change();

-- ---------------------------------------------------------------------------
create table public.reminders (
  id                uuid primary key default gen_random_uuid(),
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  source_type       text not null check (source_type in
                      ('bill','subscription','card_payment','card_statement','debt_installment','emi','savings_goal','salary','custom')),
  source_id         uuid,
  title             text not null check (char_length(title) between 1 and 120),
  body              text check (char_length(body) <= 500),
  remind_at         timestamptz not null,
  recurring_rule_id uuid,
  channels          text[] not null default '{push,in_app}',
  deep_link         text,
  status            text not null default 'scheduled' check (status in ('scheduled','sent','dismissed','snoozed','cancelled')),
  snoozed_until     timestamptz,
  sent_at           timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (recurring_rule_id, user_id) references public.recurring_rules(id, user_id),
  check (channels <@ array['push','in_app','email']::text[])
);
create index reminders_dispatch_idx on public.reminders (remind_at) where status in ('scheduled','snoozed') and deleted_at is null;

-- Notification centre + delivery log (retained 30 days, purged by cron).
create table public.notification_log (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null references public.profiles(id) on delete cascade,
  device_id           uuid,
  reminder_id         uuid references public.reminders(id) on delete set null,
  notification_type   text not null,
  channel             text not null check (channel in ('push','in_app','email','web_push')),
  title               text not null,
  body                text,
  deep_link           text,
  data                jsonb,
  status              text not null default 'queued' check (status in ('queued','sent','delivered','failed','read')),
  provider_message_id text,
  error               text,
  sent_at             timestamptz,
  read_at             timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
create index notification_log_user_idx on public.notification_log (user_id, created_at desc);

call private.register_table('public.recurring_rules', 'user_id');
call private.register_table('public.recurring_instances', 'user_id');
call private.register_table('public.bills', 'user_id');
call private.register_table('public.subscriptions', 'user_id');
call private.register_table('public.subscription_price_history', 'user_id');
call private.register_table('public.reminders', 'user_id');
call private.register_table('public.notification_log', 'user_id', p_audit => false);
call private.apply_owner_policies('public.recurring_rules');
call private.apply_owner_policies('public.recurring_instances');
call private.apply_owner_policies('public.bills');
call private.apply_owner_policies('public.subscriptions');
call private.apply_owner_policies('public.subscription_price_history', 'user_id', false);
call private.apply_owner_policies('public.reminders');
call private.apply_owner_policies('public.notification_log', 'user_id', false);
create policy notification_log_mark_read on public.notification_log for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
revoke update on public.notification_log from authenticated;
grant update (read_at, status, version) on public.notification_log to authenticated;

-- >>> 20261201001000_household_sharing.sql
-- ============================================================================
-- ProMoney Management — 1000 household sharing
-- shared_expenses are COPIES of the facts a payer chooses to share (amount,
-- date, description, label). They may point at the payer's own private
-- transaction, but other members can never read that transaction: RLS on
-- public.transactions is owner-only.
-- ============================================================================

create table public.shared_expenses (
  id                    uuid primary key default gen_random_uuid(),
  household_id          uuid not null references public.households(id) on delete cascade,
  created_by            uuid not null default auth.uid() references public.profiles(id),
  paid_by               uuid not null references public.profiles(id),
  entry_type            text not null default 'expense' check (entry_type in ('expense','settlement','contribution')),
  description           text not null check (char_length(description) between 1 and 200),
  amount                numeric(19,4) not null check (amount > 0),
  currency_code         char(3) not null references public.currencies(code),
  expense_date          date not null,
  category_label        text check (char_length(category_label) <= 60),
  split_method          text not null default 'equal' check (split_method in ('equal','percentage','amount','assigned','pooled')),
  source_transaction_id uuid,
  notes                 text check (char_length(notes) <= 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  -- may only reference the creator's own transaction
  foreign key (source_transaction_id, created_by) references public.transactions(id, user_id)
);
create index shared_expenses_household_idx on public.shared_expenses (household_id, expense_date desc) where deleted_at is null;

create table public.shared_expense_splits (
  id                uuid primary key default gen_random_uuid(),
  household_id      uuid not null references public.households(id) on delete cascade,
  shared_expense_id uuid not null references public.shared_expenses(id) on delete cascade,
  user_id           uuid not null references public.profiles(id),
  share_amount      numeric(19,4) not null check (share_amount >= 0),
  share_percent     numeric(7,4) check (share_percent between 0 and 100),
  settled_amount    numeric(19,4) not null default 0 check (settled_amount >= 0),
  settled_at        timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  check (settled_amount <= share_amount)
);
create unique index shared_expense_splits_uq on public.shared_expense_splits (shared_expense_id, user_id) where deleted_at is null;

create table public.shared_budgets (
  id               uuid primary key default gen_random_uuid(),
  household_id     uuid not null references public.households(id) on delete cascade,
  created_by       uuid not null default auth.uid() references public.profiles(id),
  name             text not null check (char_length(name) between 1 and 80),
  period           public.budget_period not null default 'monthly',
  start_date       date not null,
  end_date         date,
  currency_code    char(3) not null references public.currencies(code),
  limit_amount     numeric(19,4) not null check (limit_amount > 0),
  category_labels  text[] not null default '{}',     -- empty = all shared expenses
  rollover_enabled boolean not null default false,
  alert_thresholds smallint[] not null default '{50,80,100}',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  check (period <> 'custom' or (end_date is not null and end_date >= start_date))
);

-- ---------------------------------------------------------------------------
create or replace function private.is_active_member(p_household uuid, p_user uuid)
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.household_members
                  where household_id = p_household and user_id = p_user
                    and status = 'active' and deleted_at is null)
$$;

create or replace function private.can_edit_shared_expense(p_expense uuid)
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.shared_expenses e
     where e.id = p_expense
       and (private.has_household_role(e.household_id, array['admin']::public.household_role[])
            or (e.created_by = auth.uid()
                and private.has_household_role(e.household_id, array['admin','member']::public.household_role[]))))
$$;

create or replace function private.tg_validate_shared_expense()
returns trigger language plpgsql set search_path = '' as $$
begin
  if not private.is_active_member(new.household_id, new.paid_by) then
    raise exception using errcode = 'PM422', message = 'payer_not_household_member';
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.shared_expenses
  for each row execute function private.tg_validate_shared_expense();

create or replace function private.tg_validate_split()
returns trigger language plpgsql set search_path = '' as $$
begin
  if (select household_id from public.shared_expenses where id = new.shared_expense_id) <> new.household_id then
    raise exception using errcode = 'PM422', message = 'split_household_mismatch';
  end if;
  if not private.is_active_member(new.household_id, new.user_id) then
    raise exception using errcode = 'PM422', message = 'split_user_not_member';
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.shared_expense_splits
  for each row execute function private.tg_validate_split();

-- Deferred (commit-time) check: active splits must add up to the expense amount.
create or replace function private.tg_check_split_total()
returns trigger language plpgsql set search_path = '' as $$
declare v_expense uuid; v_amount numeric; v_sum numeric; v_n int;
begin
  v_expense := coalesce(new.shared_expense_id, old.shared_expense_id);
  select amount into v_amount from public.shared_expenses where id = v_expense and deleted_at is null;
  if v_amount is null then return null; end if;
  select coalesce(sum(share_amount), 0), count(*) into v_sum, v_n
    from public.shared_expense_splits where shared_expense_id = v_expense and deleted_at is null;
  if v_n > 0 and v_sum <> v_amount then
    raise exception using errcode = 'PM422', message = 'split_total_mismatch',
      detail = format('expense=%s splits=%s', v_amount, v_sum);
  end if;
  return null;
end $$;
create constraint trigger tg_98_split_total after insert or update on public.shared_expense_splits
  deferrable initially deferred for each row execute function private.tg_check_split_total();

call private.register_table('public.shared_expenses', 'household_id');
call private.register_table('public.shared_expense_splits', 'household_id');
call private.register_table('public.shared_budgets', 'household_id');

create policy shared_expenses_select on public.shared_expenses for select to authenticated
  using (private.is_household_member(household_id));
create policy shared_expenses_insert on public.shared_expenses for insert to authenticated
  with check (created_by = (select auth.uid())
              and private.has_household_role(household_id, array['admin','member']::public.household_role[]));
create policy shared_expenses_update on public.shared_expenses for update to authenticated
  using (private.can_edit_shared_expense(id)) with check (private.can_edit_shared_expense(id));

create policy shared_expense_splits_select on public.shared_expense_splits for select to authenticated
  using (private.is_household_member(household_id));
create policy shared_expense_splits_insert on public.shared_expense_splits for insert to authenticated
  with check (private.can_edit_shared_expense(shared_expense_id));
create policy shared_expense_splits_update on public.shared_expense_splits for update to authenticated
  using (private.can_edit_shared_expense(shared_expense_id) or user_id = (select auth.uid()))
  with check (private.can_edit_shared_expense(shared_expense_id) or user_id = (select auth.uid()));

create policy shared_budgets_select on public.shared_budgets for select to authenticated
  using (private.is_household_member(household_id));
create policy shared_budgets_admin_insert on public.shared_budgets for insert to authenticated
  with check (created_by = (select auth.uid())
              and private.has_household_role(household_id, array['admin']::public.household_role[]));
create policy shared_budgets_admin_update on public.shared_budgets for update to authenticated
  using (private.has_household_role(household_id, array['admin']::public.household_role[]))
  with check (private.has_household_role(household_id, array['admin']::public.household_role[]));

-- >>> 20261201001100_platform.sql
-- ============================================================================
-- ProMoney Management — 1100 platform
-- sync_queue (server idempotency journal), sync_metadata (per-device cursor),
-- sync_conflicts, user_data_exports, documents (vault), ai_insights,
-- webhooks, webhook_deliveries.
-- ============================================================================

-- Server-side journal of compound operations received from client sync queues.
-- (user_id, idempotency_key) is unique: a replayed operation returns the
-- stored response instead of writing twice. Purged after 30 days.
create table public.sync_queue (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null references public.profiles(id) on delete cascade,
  device_id       uuid,
  idempotency_key uuid not null,
  operation       text not null,
  request_hash    text,
  status          text not null default 'applied' check (status in ('applied','rejected')),
  response        jsonb,
  created_at      timestamptz not null default now(),
  unique (user_id, idempotency_key)
);
alter table public.sync_queue enable row level security;
create policy sync_queue_owner_select on public.sync_queue for select to authenticated
  using (user_id = (select auth.uid()));

create table public.sync_metadata (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  device_id           uuid not null,
  last_pull_seq       bigint not null default 0,
  last_pull_at        timestamptz,
  last_push_at        timestamptz,
  last_full_resync_at timestamptz,
  pending_ops         int not null default 0,      -- reported by the client
  last_error          text,
  client_schema       int not null default 1,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (user_id, device_id),
  foreign key (device_id, user_id) references public.user_devices(id, user_id)
);
call private.register_table('public.sync_metadata', 'user_id', p_audit => false, p_sync => false);
call private.apply_owner_policies('public.sync_metadata');

-- Conflicts that could not be merged automatically (docs/architecture/offline-sync-design.md §6).
create table public.sync_conflicts (
  id                 uuid primary key default gen_random_uuid(),
  user_id            uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  device_id          uuid,
  table_name         text not null,
  row_id             uuid not null,
  base_version       int not null,
  server_version     int not null,
  client_payload     jsonb not null,
  server_payload     jsonb not null,
  conflicting_fields text[] not null,
  reason             text not null check (reason in ('financial_field_conflict','stale_edit_over_24h','deleted_on_server','other')),
  resolution         text not null default 'pending' check (resolution in ('pending','kept_server','kept_client','merged')),
  resolved_at        timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
create index sync_conflicts_pending_idx on public.sync_conflicts (user_id) where resolution = 'pending';
call private.register_table('public.sync_conflicts', 'user_id');
call private.apply_owner_policies('public.sync_conflicts');

-- ---------------------------------------------------------------------------
create table public.user_data_exports (
  id           uuid primary key default gen_random_uuid(),
  user_id      uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  export_type  text not null check (export_type in ('full_json','full_pdf','encrypted_backup','report')),
  format       text not null check (format in ('json','pdf','zip','xlsx','csv')),
  params       jsonb not null default '{}',
  status       text not null default 'requested' check (status in ('requested','processing','ready','failed','expired')),
  storage_path text,
  file_size    bigint,
  sha256       text,
  started_at   timestamptz,
  completed_at timestamptz,
  expires_at   timestamptz,
  error        text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
create index user_data_exports_queue_idx on public.user_data_exports (status, created_at) where status in ('requested','processing');
call private.register_table('public.user_data_exports', 'user_id');
call private.apply_owner_policies('public.user_data_exports', 'user_id', false);
create policy user_data_exports_request on public.user_data_exports for insert to authenticated
  with check (user_id = (select auth.uid()) and status = 'requested');

-- ---------------------------------------------------------------------------
create table public.documents (
  id                 uuid primary key default gen_random_uuid(),
  user_id            uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  title              text not null check (char_length(title) between 1 and 120),
  doc_type           text not null default 'other' check (doc_type in
                       ('id_document','tax','insurance','property','vehicle','bank','loan','warranty','receipt','education','medical','other')),
  storage_bucket     text not null default 'documents' check (storage_bucket = 'documents'),
  storage_path       text not null,
  mime_type          text not null,
  size_bytes         int not null check (size_bytes between 1 and 26214400),
  sha256             text check (sha256 ~ '^[0-9a-f]{64}$'),
  tags               text[] not null default '{}',
  issued_on          date,
  expires_on         date,
  linked_entity_type text,
  linked_entity_id   uuid,
  notes              text check (char_length(notes) <= 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  check (split_part(storage_path, '/', 1) = user_id::text)
);
create index documents_user_idx on public.documents (user_id, created_at desc) where deleted_at is null;
call private.register_table('public.documents', 'user_id');
call private.apply_owner_policies('public.documents');

-- ---------------------------------------------------------------------------
-- AI output. ALWAYS labelled; never rendered as a balance (PRD §9.O).
create table public.ai_insights (
  id           uuid primary key default gen_random_uuid(),
  user_id      uuid not null references public.profiles(id) on delete cascade,
  insight_type text not null check (insight_type in
                 ('spending_trend','unusual_spending','budget_recommendation','savings_opportunity',
                  'debt_projection','cash_flow_warning','monthly_summary','subscription_analysis')),
  label        text not null check (label in ('estimate','insight')),
  severity     text not null default 'info' check (severity in ('info','warning','critical')),
  period_start date,
  period_end   date,
  title        text not null,
  body         text not null,
  data         jsonb not null default '{}',
  generator    text not null check (generator in ('rules','statistics','llm')),
  model        text,
  input_hash   text,
  generated_at timestamptz not null default now(),
  expires_at   timestamptz,
  dismissed_at timestamptz,
  feedback     text check (feedback in ('helpful','not_helpful')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
create index ai_insights_user_idx on public.ai_insights (user_id, generated_at desc) where dismissed_at is null;
call private.register_table('public.ai_insights', 'user_id', p_audit => false);
call private.apply_owner_policies('public.ai_insights', 'user_id', false);
create policy ai_insights_feedback on public.ai_insights for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
revoke update on public.ai_insights from authenticated;
grant update (dismissed_at, feedback, version) on public.ai_insights to authenticated;

-- ---------------------------------------------------------------------------
create table public.webhooks (
  id                   uuid primary key default gen_random_uuid(),
  user_id              uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  url                  text not null check (url ~ '^https://[^/\s]+' and char_length(url) <= 500),
  description          text check (char_length(description) <= 200),
  events               text[] not null check (array_length(events, 1) > 0 and events <@ array[
                         'transaction.created','budget.exceeded','bill.due','debt.reminder']::text[]),
  secret_vault_id      uuid,          -- Supabase Vault secret id; provisioned by v1/webhooks, never readable by clients
  active               boolean not null default true,
  consecutive_failures int not null default 0,
  disabled_reason      text,
  last_success_at      timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
call private.register_table('public.webhooks', 'user_id', p_sync => false);   -- column-restricted; fetched directly
call private.apply_owner_policies('public.webhooks');
revoke insert, update on public.webhooks from authenticated;
grant insert (id, user_id, url, description, events, active) on public.webhooks to authenticated;
grant update (url, description, events, active, deleted_at, version) on public.webhooks to authenticated;
revoke select on public.webhooks from authenticated;
grant select (id, user_id, url, description, events, active, consecutive_failures, disabled_reason,
              last_success_at, created_at, updated_at, deleted_at, version) on public.webhooks to authenticated;

create table public.webhook_deliveries (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null references public.profiles(id) on delete cascade,
  webhook_id      uuid not null references public.webhooks(id) on delete cascade,
  event_id        uuid not null,
  event_type      text not null,
  payload         jsonb not null,
  attempt         smallint not null default 1 check (attempt between 1 and 3),
  status          text not null default 'pending' check (status in ('pending','succeeded','failed','abandoned')),
  response_status int,
  duration_ms     int,
  error           text,
  next_attempt_at timestamptz,
  delivered_at    timestamptz,
  created_at      timestamptz not null default now(),
  unique (webhook_id, event_id, attempt)
);
create index webhook_deliveries_retry_idx on public.webhook_deliveries (next_attempt_at) where status = 'failed';
alter table public.webhook_deliveries enable row level security;
create policy webhook_deliveries_owner_select on public.webhook_deliveries for select to authenticated
  using (user_id = (select auth.uid()));

-- ---------------------------------------------------------------------------
-- Retention housekeeping (scheduled daily by 1400_scheduled_jobs where pg_cron exists).
create or replace function private.purge_expired_data()
returns void language plpgsql security definer set search_path = '' as $$
begin
  delete from public.notification_log where created_at < now() - interval '30 days';
  delete from public.sync_queue      where created_at < now() - interval '30 days';
  delete from public.audit_logs      where created_at < now() - interval '2 years';
  update public.household_invitations set status = 'expired'
   where status = 'pending' and expires_at < now();
  update public.user_data_exports set status = 'expired'
   where status = 'ready' and expires_at < now();
end $$;


-- >>> 20261201001200_finance_engine.sql
-- ============================================================================
-- ProMoney Management — 1200 finance engine
-- Server-side implementation of shared/financial-specs/calculation-spec.md.
-- Every function here has a twin in shared/financial-specs/reference (TS) and
-- both are checked against shared/financial-specs/vectors/*.json.
-- ============================================================================

-- §7 Amortisation (reducing balance EMI or flat markup). Exact arithmetic:
-- the annual rate (max 4 dp) is scaled to an integer so (1+r)^n is computed
-- with exact integer powers; the only rounding is half-even to p_places.
create or replace function private.amortization_schedule(
  p_principal numeric, p_annual_rate numeric, p_months int, p_first_due date,
  p_places int, p_method text default 'reducing_balance')
returns table (seq_no int, due_date date, opening_balance numeric, installment numeric,
               interest numeric, principal numeric, closing_balance numeric)
language plpgsql immutable set search_path = '' as $$
declare
  r4   numeric := p_annual_rate * 10000;        -- rate in 1/10000 of a percent
  base numeric := 12000000;                     -- 1200 (months*percent) * 10000
  a numeric := 1; b numeric := 1;
  v_emi numeric; v_bal numeric := p_principal; v_int numeric; v_prin numeric;
  v_markup numeric; v_markup_each numeric; v_prin_each numeric; v_markup_left numeric;
  i int;
begin
  if p_months < 1 or p_principal <= 0 or p_annual_rate < 0 then
    raise exception using errcode = 'PM422', message = 'invalid_amortization_input';
  end if;
  if r4 <> trunc(r4) then
    raise exception using errcode = 'PM422', message = 'rate_precision_exceeded', detail = 'max 4 decimal places';
  end if;

  if p_method = 'flat' then
    v_markup      := private.div_round_half_even(p_principal * p_annual_rate * p_months, 1200, p_places);
    v_markup_each := private.div_round_half_even(v_markup, p_months, p_places);
    v_prin_each   := private.div_round_half_even(p_principal, p_months, p_places);
    v_markup_left := v_markup;
    for i in 1..p_months loop
      if i = p_months then v_prin := v_bal; v_int := v_markup_left;
      else v_prin := v_prin_each; v_int := v_markup_each; end if;
      seq_no := i; due_date := private.add_months_clamped(p_first_due, i - 1);
      opening_balance := v_bal; interest := v_int; principal := v_prin;
      installment := v_prin + v_int; closing_balance := v_bal - v_prin;
      return next;
      v_bal := v_bal - v_prin; v_markup_left := v_markup_left - v_int;
    end loop;
    return;
  elsif p_method <> 'reducing_balance' then
    raise exception using errcode = 'PM422', message = 'unknown_amortization_method';
  end if;

  if r4 = 0 then
    v_emi := private.div_round_half_even(p_principal, p_months, p_places);
  else
    for i in 1..p_months loop a := a * (base + r4); b := b * base; end loop;
    v_emi := private.div_round_half_even(p_principal * r4 * a, base * (a - b), p_places);
  end if;

  for i in 1..p_months loop
    v_int := private.div_round_half_even(v_bal * r4, base, p_places);
    if i = p_months then v_prin := v_bal;
    else v_prin := least(v_emi - v_int, v_bal); end if;
    seq_no := i; due_date := private.add_months_clamped(p_first_due, i - 1);
    opening_balance := v_bal; interest := v_int; principal := v_prin;
    installment := v_prin + v_int; closing_balance := v_bal - v_prin;
    return next;
    v_bal := v_bal - v_prin;
  end loop;
end $$;

-- §6.3 Simple interest, Actual/365 fixed, accrued on outstanding principal
-- between principal-changing events; one exact rounding at the end.
create or replace function private.simple_interest_accrued(p_debt uuid, p_as_of date)
returns numeric language plpgsql stable set search_path = '' as $$
declare
  d record; p record; v_bal numeric; v_from date; v_num numeric := 0; v_places int;
begin
  select dt.principal, dt.start_date, dt.annual_rate, dt.currency_code into d
    from public.debts dt where dt.id = p_debt;
  if d is null or d.annual_rate = 0 or p_as_of <= d.start_date then return 0; end if;
  select minor_units into v_places from public.currencies where code = d.currency_code;
  v_bal := d.principal; v_from := d.start_date;
  for p in select payment_date, principal_portion from public.debt_payments
            where debt_id = p_debt and deleted_at is null and payment_date <= p_as_of
            order by payment_date, created_at loop
    if p.payment_date > v_from then
      v_num := v_num + v_bal * d.annual_rate * (p.payment_date - v_from);
      v_from := p.payment_date;
    end if;
    v_bal := v_bal - p.principal_portion;
  end loop;
  v_num := v_num + v_bal * d.annual_rate * (p_as_of - v_from);
  return private.div_round_half_even(v_num, 36500, v_places);   -- rate% /100 * days/365
end $$;

-- Interest owed to date (before payments) for any interest method.
create or replace function private.debt_interest_to_date(p_debt uuid, p_as_of date)
returns numeric language sql stable set search_path = '' as $$
  select case d.interest_method
           when 'none'   then 0::numeric
           when 'simple' then private.simple_interest_accrued(d.id, p_as_of)
           else coalesce((select sum(s.interest_due) from public.debt_schedule s
                           where s.debt_id = d.id and s.deleted_at is null and s.due_date <= p_as_of), 0)
         end
    from public.debts d where d.id = p_debt
$$;

-- ---------------------------------------------------------------------------
-- Views (security_invoker: the caller's RLS applies)
-- ---------------------------------------------------------------------------

-- §3.1 Account balance = opening + Σ signed posted transactions dated on/after
-- the opening date (earlier rows are history already inside the opening balance).
create view public.account_balances with (security_invoker = true) as
select a.id as account_id, a.user_id, a.name, a.type, a.currency_code, a.is_liability,
       a.include_in_net_worth, a.archived_at,
       a.opening_balance
         + coalesce(sum(t.signed_amount) filter (where t.status = 'posted'), 0) as balance,
       coalesce(sum(t.account_amount) filter (where t.status = 'pending' and t.signed_amount < 0), 0) as pending_outflows,
       max(t.txn_date) as last_txn_date
  from public.accounts a
  left join public.transactions t
         on t.account_id = a.id and t.deleted_at is null and t.txn_date >= a.opening_date
 where a.deleted_at is null
 group by a.id;

-- §4 Credit card position.
create view public.credit_card_summary with (security_invoker = true) as
select cc.id as card_id, cc.user_id, cc.account_id, cc.bank_name, cc.card_name, cc.last4,
       ab.currency_code, cc.credit_limit,
       greatest(-ab.balance, 0) as outstanding,
       greatest(ab.balance, 0)  as credit_balance,
       ab.pending_outflows      as pending_charges,
       cc.credit_limit - greatest(-ab.balance, 0)
         - case when cc.include_pending_in_available then ab.pending_outflows else 0 end as available_credit,
       case when cc.credit_limit > 0
            then round(greatest(-ab.balance, 0) * 100 / cc.credit_limit, 2) end as utilization_pct
  from public.credit_cards cc
  join public.account_balances ab on ab.account_id = cc.account_id
 where cc.deleted_at is null;

-- §6 Debt position.
create view public.debt_balances with (security_invoker = true) as
select d.id as debt_id, d.user_id, d.direction, d.counterparty_name, d.currency_code, d.principal,
       d.principal - coalesce(p.principal_paid, 0)                                   as principal_outstanding,
       private.debt_interest_to_date(d.id, current_date)                             as interest_to_date,
       coalesce(p.interest_paid, 0)                                                  as interest_paid,
       greatest(private.debt_interest_to_date(d.id, current_date) - coalesce(p.interest_paid, 0), 0) as interest_outstanding,
       coalesce(c.charges_total, 0) - coalesce(p.charges_paid, 0)                    as charges_outstanding,
       (d.principal - coalesce(p.principal_paid, 0))
         + greatest(private.debt_interest_to_date(d.id, current_date) - coalesce(p.interest_paid, 0), 0)
         + coalesce(c.charges_total, 0) - coalesce(p.charges_paid, 0)                as total_outstanding,
       d.status
  from public.debts d
  left join lateral (select sum(principal_portion) principal_paid, sum(interest_portion) interest_paid,
                            sum(charges_portion) charges_paid
                       from public.debt_payments where debt_id = d.id and deleted_at is null) p on true
  left join lateral (select sum(amount) charges_total from public.debt_charges
                      where debt_id = d.id and deleted_at is null) c on true
 where d.deleted_at is null;

-- ---------------------------------------------------------------------------
-- Reporting functions (security invoker)
-- ---------------------------------------------------------------------------

-- §3.2 Cash flow. Transfers, adjustments and debt principal are excluded.
-- Refunds reduce expenses. Grouped by account currency (no conversion here).
create or replace function public.cash_flow_summary(p_from date, p_to date)
returns table (currency_code char(3), income numeric, expenses numeric, refunds numeric,
               net_expenses numeric, net_cash_flow numeric)
language sql stable set search_path = '' as $$
  select a.currency_code,
         coalesce(sum(t.account_amount) filter (where t.kind = 'income'), 0),
         coalesce(sum(t.account_amount) filter (where t.kind = 'expense'), 0),
         coalesce(sum(t.account_amount) filter (where t.kind = 'refund'), 0),
         coalesce(sum(t.account_amount) filter (where t.kind = 'expense'), 0)
           - coalesce(sum(t.account_amount) filter (where t.kind = 'refund'), 0),
         coalesce(sum(t.account_amount) filter (where t.kind = 'income'), 0)
           - coalesce(sum(t.account_amount) filter (where t.kind = 'expense'), 0)
           + coalesce(sum(t.account_amount) filter (where t.kind = 'refund'), 0)
    from public.transactions t
    join public.accounts a on a.id = t.account_id
   where t.user_id = auth.uid() and t.deleted_at is null and t.status = 'posted'
     and t.txn_date between p_from and p_to
     and t.kind in ('income','expense','refund')
   group by a.currency_code
$$;

-- §3.3 Net worth in a reporting currency as of a date. Each component is
-- converted with the historical rate for p_as_of and rounded half-even to the
-- reporting currency; components without a known rate are listed, not guessed.
create or replace function public.net_worth(p_currency char(3), p_as_of date default current_date)
returns table (assets numeric, liabilities numeric, net_worth numeric, missing_rates text[], stale_rates boolean)
language plpgsql stable set search_path = '' as $$
declare
  v_places int; r record; fx record;
  v_assets numeric := 0; v_liab numeric := 0; v_missing text[] := '{}'; v_stale boolean := false; v_conv numeric;
begin
  select minor_units into v_places from public.currencies where code = p_currency;
  for r in
    -- accounts
    select a.currency_code as cur,
           a.opening_balance + coalesce(sum(t.signed_amount), 0) as amt
      from public.accounts a
      left join public.transactions t on t.account_id = a.id and t.deleted_at is null
            and t.status = 'posted' and t.txn_date >= a.opening_date and t.txn_date <= p_as_of
     where a.user_id = auth.uid() and a.deleted_at is null and a.include_in_net_worth
     group by a.id
    union all
    -- personal debts: lent = receivable (+), borrowed = payable (-)
    select d.currency_code,
           case when d.direction = 'lent' then 1 else -1 end
             * (d.principal - coalesce((select sum(principal_portion) from public.debt_payments
                                         where debt_id = d.id and deleted_at is null and payment_date <= p_as_of), 0))
      from public.debts d
     where d.user_id = auth.uid() and d.deleted_at is null and d.status = 'active'
  loop
    select * into fx from public.fx_rate(r.cur, p_currency, p_as_of);
    if fx.rate is null then
      v_missing := array_append(v_missing, r.cur::text);
      continue;
    end if;
    v_stale := v_stale or fx.is_stale;
    v_conv := private.round_half_even(r.amt * fx.rate, v_places);
    if v_conv >= 0 then v_assets := v_assets + v_conv; else v_liab := v_liab - v_conv; end if;
  end loop;
  return query select v_assets, v_liab, v_assets - v_liab,
                      (select array_agg(distinct m) from unnest(v_missing) m), v_stale;
end $$;

-- ---------------------------------------------------------------------------
-- Compound-operation RPCs (security invoker; RLS applies). Client supplies all
-- ids so offline-created rows keep their identity; replays are no-ops.
-- ---------------------------------------------------------------------------

-- Transfer between own accounts. purpose 'card_payment' = paying a credit card
-- bill: reduces bank balance and card outstanding, creates NO expense.
create or replace function public.create_transfer(
  p_id uuid, p_from_account uuid, p_to_account uuid, p_from_amount numeric, p_date date,
  p_to_amount numeric default null, p_purpose public.transfer_purpose default 'transfer',
  p_description text default null, p_fee_amount numeric default 0,
  p_out_txn_id uuid default null, p_in_txn_id uuid default null, p_fee_txn_id uuid default null,
  p_notes text default null)
returns jsonb language plpgsql set search_path = '' as $$
declare
  f record; t record; v_to numeric; v_out uuid; v_in uuid; v_fee uuid; v_fee_cat uuid;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.transfers where id = p_id) then
    return jsonb_build_object('transfer_id', p_id, 'replayed', true);
  end if;

  select id, type, currency_code into f from public.accounts where id = p_from_account and user_id = auth.uid() and deleted_at is null;
  select id, type, currency_code into t from public.accounts where id = p_to_account   and user_id = auth.uid() and deleted_at is null;
  if f.id is null or t.id is null then raise exception using errcode = 'PM404', message = 'account_not_found'; end if;

  if f.currency_code = t.currency_code then
    v_to := coalesce(p_to_amount, p_from_amount);
    if v_to <> p_from_amount then
      raise exception using errcode = 'PM422', message = 'same_currency_amount_mismatch';
    end if;
  else
    if p_to_amount is null then raise exception using errcode = 'PM422', message = 'fx_to_amount_required'; end if;
    v_to := p_to_amount;
  end if;
  if p_purpose = 'card_payment' and t.type <> 'credit_card' then
    raise exception using errcode = 'PM422', message = 'card_payment_target_not_card';
  end if;

  v_out := coalesce(p_out_txn_id, gen_random_uuid());
  v_in  := coalesce(p_in_txn_id,  gen_random_uuid());

  perform private.begin_internal_op();
  insert into public.transfers (id, user_id, from_account_id, to_account_id, from_amount, to_amount, fx_rate,
                                fee_amount, purpose, transfer_date, description, notes)
  values (p_id, auth.uid(), p_from_account, p_to_account, p_from_amount, v_to,
          case when f.currency_code <> t.currency_code then round(v_to / p_from_amount, 10) end,
          coalesce(p_fee_amount, 0), p_purpose, p_date, p_description, p_notes);
  insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date, description, transfer_id)
  values (v_out, auth.uid(), p_from_account, 'transfer_out', p_from_amount, f.currency_code, p_from_amount, p_date, p_description, p_id);
  insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date, description, transfer_id)
  values (v_in, auth.uid(), p_to_account, 'transfer_in', v_to, t.currency_code, v_to, p_date, p_description, p_id);
  if coalesce(p_fee_amount, 0) > 0 then
    select id into v_fee_cat from public.categories where user_id = auth.uid() and system_key = 'expense.financial.bank_fees';
    v_fee := coalesce(p_fee_txn_id, gen_random_uuid());
    insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date,
                                     description, category_id, transfer_id)
    values (v_fee, auth.uid(), p_from_account, 'expense', p_fee_amount, f.currency_code, p_fee_amount, p_date,
            coalesce(p_description, 'Transfer fee'), v_fee_cat, p_id);
  end if;
  perform private.end_internal_op();

  return jsonb_build_object('transfer_id', p_id, 'out_transaction_id', v_out, 'in_transaction_id', v_in,
                            'fee_transaction_id', v_fee, 'replayed', false);
end $$;

create or replace function public.delete_transfer(p_id uuid, p_version int)
returns void language plpgsql set search_path = '' as $$
begin
  perform private.begin_internal_op();
  update public.transfers set deleted_at = now(), version = p_version
   where id = p_id and user_id = auth.uid() and deleted_at is null;
  if not found then
    perform private.end_internal_op();
    raise exception using errcode = 'PM404', message = 'transfer_not_found';
  end if;
  update public.transactions set deleted_at = now()
   where transfer_id = p_id and user_id = auth.uid() and deleted_at is null;
  perform private.end_internal_op();
end $$;

-- Debt repayment / collection with interest-first (default) or principal-first
-- allocation (calculation-spec §6.4). Portions may be supplied explicitly.
create or replace function public.record_debt_payment(
  p_payment_id uuid, p_debt_id uuid, p_amount numeric, p_payment_date date,
  p_account_id uuid default null,
  p_principal numeric default null, p_interest numeric default null, p_charges numeric default null,
  p_is_early_settlement boolean default false, p_notes text default null,
  p_principal_txn_id uuid default null, p_interest_txn_id uuid default null, p_charges_txn_id uuid default null)
returns jsonb language plpgsql set search_path = '' as $$
declare
  d record; a record; v_paid record; v_places int;
  v_prin_out numeric; v_int_out numeric; v_chg_out numeric; v_rest numeric;
  v_p numeric; v_i numeric; v_c numeric; v_cat uuid; v_cat_key text;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.debt_payments where id = p_payment_id) then
    return jsonb_build_object('payment_id', p_payment_id, 'replayed', true);
  end if;

  select * into d from public.debts where id = p_debt_id and user_id = auth.uid() and deleted_at is null for update;
  if d.id is null then raise exception using errcode = 'PM404', message = 'debt_not_found'; end if;
  if d.status <> 'active' then raise exception using errcode = 'PM409', message = 'debt_not_active'; end if;
  select minor_units into v_places from public.currencies where code = d.currency_code;
  if p_amount <= 0 or p_amount <> private.round_half_even(p_amount, v_places) then
    raise exception using errcode = 'PM422', message = 'invalid_amount';
  end if;

  select coalesce(sum(principal_portion), 0) pp, coalesce(sum(interest_portion), 0) ip, coalesce(sum(charges_portion), 0) cp
    into v_paid from public.debt_payments where debt_id = d.id and deleted_at is null;
  v_prin_out := d.principal - v_paid.pp;
  v_int_out  := greatest(private.debt_interest_to_date(d.id, p_payment_date) - v_paid.ip, 0);
  v_chg_out  := coalesce((select sum(amount) from public.debt_charges where debt_id = d.id and deleted_at is null), 0) - v_paid.cp;

  if p_principal is null and p_interest is null and p_charges is null then
    v_rest := p_amount;
    if d.allocation_order = 'interest_first' then
      v_c := least(v_rest, v_chg_out);  v_rest := v_rest - v_c;
      v_i := least(v_rest, v_int_out);  v_rest := v_rest - v_i;
      v_p := least(v_rest, v_prin_out); v_rest := v_rest - v_p;
    else
      v_p := least(v_rest, v_prin_out); v_rest := v_rest - v_p;
      v_i := least(v_rest, v_int_out);  v_rest := v_rest - v_i;
      v_c := least(v_rest, v_chg_out);  v_rest := v_rest - v_c;
    end if;
    if v_rest > 0 then
      raise exception using errcode = 'PM422', message = 'payment_exceeds_outstanding',
        detail = format('excess=%s', v_rest);
    end if;
  else
    v_p := coalesce(p_principal, 0); v_i := coalesce(p_interest, 0); v_c := coalesce(p_charges, 0);
    if v_p + v_i + v_c <> p_amount then
      raise exception using errcode = 'PM422', message = 'portions_do_not_sum_to_amount';
    end if;
    if v_p > v_prin_out then
      raise exception using errcode = 'PM422', message = 'principal_exceeds_outstanding';
    end if;
  end if;

  if p_account_id is not null then
    select id, currency_code into a from public.accounts
     where id = p_account_id and user_id = auth.uid() and deleted_at is null;
    if a.id is null then raise exception using errcode = 'PM404', message = 'account_not_found'; end if;
    if a.currency_code <> d.currency_code then
      raise exception using errcode = 'PM422', message = 'debt_account_currency_mismatch';
    end if;
  end if;

  perform private.begin_internal_op();
  insert into public.debt_payments (id, user_id, debt_id, payment_date, amount, principal_portion, interest_portion,
                                    charges_portion, account_id, is_early_settlement, notes)
  values (p_payment_id, auth.uid(), d.id, p_payment_date, p_amount, v_p, v_i, v_c, p_account_id, p_is_early_settlement, p_notes);

  if p_account_id is not null then
    if v_p > 0 then
      insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date,
                                       description, debt_id, debt_payment_id)
      values (coalesce(p_principal_txn_id, gen_random_uuid()), auth.uid(), p_account_id,
              case when d.direction = 'borrowed' then 'debt_out' else 'debt_in' end::public.txn_kind,
              v_p, d.currency_code, v_p, p_payment_date,
              format('%s principal — %s', case when d.direction = 'borrowed' then 'Loan repayment' else 'Loan collection' end,
                     d.counterparty_name), d.id, p_payment_id);
    end if;
    if v_i + v_c > 0 then
      v_cat_key := case when d.direction = 'borrowed' then 'expense.financial.loan_interest' else 'income.interest' end;
      select id into v_cat from public.categories where user_id = auth.uid() and system_key = v_cat_key;
    end if;
    if v_i > 0 then
      insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date,
                                       description, category_id, debt_id, debt_payment_id)
      values (coalesce(p_interest_txn_id, gen_random_uuid()), auth.uid(), p_account_id,
              case when d.direction = 'borrowed' then 'expense' else 'income' end::public.txn_kind,
              v_i, d.currency_code, v_i, p_payment_date, format('Interest — %s', d.counterparty_name), v_cat, d.id, p_payment_id);
    end if;
    if v_c > 0 then
      insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date,
                                       description, category_id, debt_id, debt_payment_id)
      values (coalesce(p_charges_txn_id, gen_random_uuid()), auth.uid(), p_account_id,
              case when d.direction = 'borrowed' then 'expense' else 'income' end::public.txn_kind,
              v_c, d.currency_code, v_c, p_payment_date, format('Charges — %s', d.counterparty_name), v_cat, d.id, p_payment_id);
    end if;
  end if;

  if v_prin_out - v_p = 0 and v_int_out - v_i <= 0 and v_chg_out - v_c <= 0 then
    update public.debts set status = 'settled', settled_at = now() where id = d.id;
  end if;
  perform private.end_internal_op();

  return jsonb_build_object('payment_id', p_payment_id, 'principal_portion', v_p, 'interest_portion', v_i,
                            'charges_portion', v_c, 'principal_outstanding', v_prin_out - v_p, 'replayed', false);
end $$;

-- Generates the installment schedule for reducing_balance / flat debts.
create or replace function public.generate_debt_schedule(p_debt_id uuid)
returns int language plpgsql set search_path = '' as $$
declare d record; v_places int; v_n int;
begin
  select * into d from public.debts where id = p_debt_id and user_id = auth.uid() and deleted_at is null for update;
  if d.id is null then raise exception using errcode = 'PM404', message = 'debt_not_found'; end if;
  if d.interest_method not in ('reducing_balance','flat') then
    raise exception using errcode = 'PM422', message = 'debt_has_no_schedule';
  end if;
  if exists (select 1 from public.debt_payments where debt_id = d.id and deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'debt_has_payments';
  end if;
  select minor_units into v_places from public.currencies where code = d.currency_code;
  update public.debt_schedule set deleted_at = now() where debt_id = d.id and deleted_at is null;
  insert into public.debt_schedule (user_id, debt_id, seq_no, due_date, principal_due, interest_due)
  select auth.uid(), d.id, s.seq_no, s.due_date, s.principal, s.interest
    from private.amortization_schedule(d.principal, d.annual_rate, d.tenure_months, d.first_due_date,
                                       v_places, d.interest_method) s;
  get diagnostics v_n = row_count;
  return v_n;
end $$;

-- ---------------------------------------------------------------------------
-- Sync pull (docs/architecture/offline-sync-design.md §4). One cursor per
-- scope: the user's own scope (p_scope null) or a household id.
-- ---------------------------------------------------------------------------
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
    'server_time', now());
end $$;

-- >>> 20261201001300_storage.sql
-- ============================================================================
-- ProMoney Management — 1300 storage buckets & policies
-- Object keys are always "<user_id>/<...>" so ownership is checkable by path.
-- Private buckets are read through signed URLs (1 hour expiry).
-- Users never hard-delete receipts/documents directly: the row is
-- soft-deleted and the purge job removes the object after 30 days.
-- ============================================================================

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('receipts',  'receipts',  false, 10485760, array['image/jpeg','image/png','image/webp','image/heic','application/pdf']),
  ('documents', 'documents', false, 26214400, array['image/jpeg','image/png','image/webp','image/heic','application/pdf',
                                                    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
                                                    'application/vnd.openxmlformats-officedocument.wordprocessingml.document']),
  ('avatars',   'avatars',   true,  5242880,  array['image/jpeg','image/png','image/webp']),
  ('exports',   'exports',   false, 104857600, null)
on conflict (id) do update set public = excluded.public, file_size_limit = excluded.file_size_limit,
                               allowed_mime_types = excluded.allowed_mime_types;

create policy "receipts: owner read"   on storage.objects for select to authenticated
  using (bucket_id = 'receipts'  and (storage.foldername(name))[1] = (select auth.uid()::text));
create policy "receipts: owner upload" on storage.objects for insert to authenticated
  with check (bucket_id = 'receipts' and (storage.foldername(name))[1] = (select auth.uid()::text));

create policy "documents: owner read"   on storage.objects for select to authenticated
  using (bucket_id = 'documents' and (storage.foldername(name))[1] = (select auth.uid()::text));
create policy "documents: owner upload" on storage.objects for insert to authenticated
  with check (bucket_id = 'documents' and (storage.foldername(name))[1] = (select auth.uid()::text));

create policy "avatars: owner upload" on storage.objects for insert to authenticated
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid()::text));
create policy "avatars: owner replace" on storage.objects for update to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid()::text))
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid()::text));

-- exports are written by the export worker (service role); owner can read.
create policy "exports: owner read" on storage.objects for select to authenticated
  using (bucket_id = 'exports' and (storage.foldername(name))[1] = (select auth.uid()::text));

-- >>> 20261201001500_hardening.sql
-- ============================================================================
-- ProMoney Management — 1500 privilege hardening (run last)
-- RLS is the primary control; these grants are defence in depth.
-- ============================================================================

-- anon (signed-out) gets nothing except public reference data.
revoke all on all tables in schema public from anon;
grant select on public.currencies, public.app_config to anon;

-- TRUNCATE/REFERENCES/TRIGGER bypass or sidestep RLS: never needed by clients.
revoke truncate, references, trigger on all tables in schema public from authenticated, anon;

-- No client hard-deletes anywhere: deletions are soft (deleted_at) so they sync
-- as tombstones and financial history is preserved.
revoke delete on all tables in schema public from authenticated;

-- Server-only writers.
revoke insert, update on public.audit_logs, public.sync_changes, public.sync_queue,
                         public.exchange_rates, public.currencies, public.app_config,
                         public.webhook_deliveries, public.user_sessions,
                         public.credit_card_transactions, public.budget_history,
                         public.subscription_price_history
  from authenticated;

-- Functions: nothing executable by anon / PUBLIC unless granted here.
revoke execute on all functions in schema public  from public, anon;
revoke execute on all functions in schema private from public, anon;
grant execute on function
  public.fx_rate(char, char, date, int),
  public.request_account_deletion(),
  public.cancel_account_deletion(),
  public.create_household_invitation(uuid, text, public.household_role),
  public.accept_household_invitation(text),
  public.cash_flow_summary(date, date),
  public.net_worth(char, date),
  public.create_transfer(uuid, uuid, uuid, numeric, date, numeric, public.transfer_purpose, text, numeric, uuid, uuid, uuid, text),
  public.delete_transfer(uuid, int),
  public.record_debt_payment(uuid, uuid, numeric, date, uuid, numeric, numeric, numeric, boolean, text, uuid, uuid, uuid),
  public.generate_debt_schedule(uuid),
  public.sync_pull(bigint, int, uuid)
to authenticated;

-- Helpers evaluated inside RLS policies / invoker functions / triggers.
grant execute on all functions in schema private to authenticated;
-- ...except maintenance routines.
revoke execute on function private.purge_expired_data() from authenticated;
revoke execute on function private.seed_default_categories(uuid) from authenticated;

grant select on public.account_balances, public.credit_card_summary, public.debt_balances to authenticated;
revoke all on public.account_balances, public.credit_card_summary, public.debt_balances from anon;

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
