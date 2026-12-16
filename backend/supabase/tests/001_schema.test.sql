-- Schema-wide invariants: required tables, RLS everywhere, no float money,
-- standard columns, privilege hardening, signup bootstrap.
begin;
select plan(13);

select tables_are('public', array[
  'profiles','user_settings','user_devices','user_sessions',
  'accounts','categories','merchants','tags','transactions','transaction_tags','transaction_attachments','transfers',
  'merchant_category_rules',
  'recurring_rules','recurring_instances',
  'budgets','budget_categories','budget_history',
  'credit_cards','credit_card_transactions','card_statements','card_installment_plans','card_installments',
  'debts','debt_payments','debt_schedule','debt_charges',
  'savings_goals','savings_contributions','emergency_funds',
  'bills','subscriptions','subscription_price_history','reminders','notification_log',
  'households','household_members','household_invitations','household_join_codes','committees','committee_payments','shared_expenses','shared_expense_splits','shared_budgets',
  'currencies','exchange_rates','app_config',
  'audit_logs','sync_queue','sync_metadata','sync_changes','sync_conflicts',
  'user_data_exports','documents','webhooks','webhook_deliveries','ai_insights'
], 'all specified tables exist (and nothing unexpected)');

select is_empty($$
  select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
   where n.nspname = 'public' and c.relkind = 'r' and not c.relrowsecurity
$$, 'RLS is enabled on every public table');

select is_empty($$
  select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
   where n.nspname = 'public' and c.relkind = 'r'
     and not exists (select 1 from pg_policies p where p.schemaname = 'public' and p.tablename = c.relname)
$$, 'every public table has at least one policy');

select is_empty($$
  select table_name || '.' || column_name from information_schema.columns
   where table_schema = 'public' and data_type in ('real','double precision','money')
$$, 'no floating-point or money-type columns');

select is_empty($$
  select c.table_name || '.' || c.column_name from information_schema.columns c
   join information_schema.tables t on t.table_schema = c.table_schema and t.table_name = c.table_name and t.table_type = 'BASE TABLE'
   where c.table_schema = 'public' and c.data_type = 'numeric'
     and c.column_name ~ '(amount|balance|principal|limit|fee|interest|markup|due|paid|purchases|payments|refunds|advances|billed|component|portion|expense)'
     and c.column_name !~ '(percent|days|month|rate)'
     and not (c.numeric_precision = 19 and c.numeric_scale = 4)
$$, 'monetary columns are NUMERIC(19,4)');

select is_empty($$
  select t.table_name from information_schema.tables t
   where t.table_schema = 'public' and t.table_type = 'BASE TABLE'
     and t.table_name not in ('currencies','exchange_rates','app_config','audit_logs','sync_changes','sync_queue','webhook_deliveries','household_join_codes')
     and (select count(*) from information_schema.columns c
           where c.table_schema = 'public' and c.table_name = t.table_name
             and c.column_name in ('id','created_at','updated_at','deleted_at','version')) <> 5
$$, 'user-data tables have id, created_at, updated_at, deleted_at, version');

select is_empty($$
  select table_name || ':' || privilege_type from information_schema.role_table_grants
   where table_schema = 'public' and grantee in ('authenticated','anon')
     and privilege_type in ('DELETE','TRUNCATE','TRIGGER','REFERENCES')
$$, 'clients have no DELETE/TRUNCATE/TRIGGER/REFERENCES privileges');

select is_empty($$
  select table_name from information_schema.role_table_grants
   where table_schema = 'public' and grantee = 'anon'
     and table_name not in ('currencies','app_config')
$$, 'anon can only read currencies and app_config');

select ok(not has_function_privilege('anon', 'public.create_transfer(uuid, uuid, uuid, numeric, date, numeric, public.transfer_purpose, text, numeric, uuid, uuid, uuid, text)', 'execute'),
          'anon cannot execute RPCs');

select is((select count(*)::int from public.currencies where code in ('PKR','USD','AED','GBP','EUR','SAR','CAD','AUD','INR')), 9,
          'required currencies present');
select is((select minor_units::int from public.currencies where code = 'KWD'), 3, 'KWD has 3 minor units');

select tests.create_user('signup@example.com', '{"display_name":"Ayesha","default_currency":"AED","language":"ur"}') as u \gset
select results_eq($$ select default_currency::text, language from public.profiles where id = '$$ || :'u' || $$' $$,
                  $$ values ('AED', 'ur') $$, 'signup creates profile from metadata');
select is((select count(*)::int from public.categories where user_id = :'u'), 41, 'signup seeds 41 default categories');

select * from finish();
rollback;
