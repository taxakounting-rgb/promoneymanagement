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
