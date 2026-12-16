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
