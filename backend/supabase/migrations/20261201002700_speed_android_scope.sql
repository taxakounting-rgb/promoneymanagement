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
