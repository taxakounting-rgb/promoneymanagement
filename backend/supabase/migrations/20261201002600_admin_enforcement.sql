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
