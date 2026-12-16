#!/usr/bin/env bash
# Creates realistic data in a freshly migrated test DB through the same RLS paths
# the apps use, then dumps the rows exactly as PostgREST would serialise them
# (to_jsonb). The Android RowContractTest decodes every file into its DTO, so a
# column rename or type change in a migration breaks the build, not the app.
#   PGHOST/PGUSER/PGPASSWORD as for test-local.sh. Output: apps/android/app/src/test/resources/rows/*.json
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
db="${PM_TEST_DB:-promoney_test}"
out="$root/apps/android/app/src/test/resources/rows"
"$root/backend/supabase/scripts/test-local.sh" --migrate-only >/dev/null
psql -X -q -v ON_ERROR_STOP=1 -d "$db" -f "$root/backend/supabase/tests/_helpers.sql" >/dev/null
psql -X -q -v ON_ERROR_STOP=1 -d "$db" >/dev/null <<'SQL'
begin;
set search_path = public, extensions;
select tests.create_user('fixture@example.com', '{"display_name":"Fixture User"}') as u \gset
select tests.create_user('member@example.com', '{"display_name":"Member"}') as m \gset
select tests.login_as(:'u');
select public.complete_onboarding('PKR', 'HBL Current', 'bank_current', 150000.50, 90000);
insert into public.accounts (id, name, type, currency_code, opening_balance) values
  ('a0000000-0000-0000-0000-00000000000c', 'Meezan Visa', 'credit_card', 'PKR', -10000),
  ('a0000000-0000-0000-0000-00000000000d', 'USD Wallet', 'digital_wallet', 'USD', 250.75);
insert into public.credit_cards (id, account_id, bank_name, card_name, last4, credit_limit, statement_day, payment_due_days, interest_rate_apr)
  values ('c0000000-0000-0000-0000-000000000001', 'a0000000-0000-0000-0000-00000000000c', 'Meezan', 'Visa Gold', '4321', 200000, 5, 20, 36);
insert into public.transactions (id, account_id, kind, amount, currency_code, txn_date, description, category_id, payment_method)
  values ('70000000-0000-0000-0000-000000000001', (select id from public.accounts where name = 'HBL Current'), 'expense', 1250.50, 'PKR', current_date,
          'Imtiaz groceries', tests.category(:'u', 'expense.food.groceries'), 'debit_card'),
         ('70000000-0000-0000-0000-000000000002', 'a0000000-0000-0000-0000-00000000000c', 'expense', 24000, 'PKR', current_date, 'Laptop', null, 'credit_card');
select public.create_transfer('71000000-0000-0000-0000-000000000001', (select id from public.accounts where name = 'HBL Current'),
  'a0000000-0000-0000-0000-00000000000c', 5000, current_date, null, 'card_payment', 'Card bill');
insert into public.card_installment_plans (id, card_id, purchase_transaction_id, principal, rate_method, annual_rate, tenure_months, monthly_installment, total_markup, first_due_date)
  values ('e0000000-0000-0000-0000-000000000001', 'c0000000-0000-0000-0000-000000000001', '70000000-0000-0000-0000-000000000002', 24000, 'reducing_balance', 0, 6, 4000, 0, current_date + 30);
insert into public.card_installments (plan_id, seq_no, due_date, principal_component, markup_component)
  values ('e0000000-0000-0000-0000-000000000001', 1, current_date + 30, 4000, 0);
insert into public.budget_categories (budget_id, category_id, limit_amount)
  values ((select id from public.budgets limit 1), tests.category(:'u', 'expense.food'), 30000);
insert into public.debts (id, direction, debt_type, counterparty_name, currency_code, principal, start_date, interest_method, annual_rate, tenure_months, first_due_date)
  values ('d0000000-0000-0000-0000-000000000001', 'borrowed', 'bank_loan', 'Bank Alfalah', 'PKR', 120000, current_date - 60, 'reducing_balance', 12, 12, current_date - 30);
select public.generate_debt_schedule('d0000000-0000-0000-0000-000000000001');
select public.record_debt_payment(gen_random_uuid(), 'd0000000-0000-0000-0000-000000000001', 10661.85, current_date - 30,
  (select id from public.accounts where name = 'HBL Current'));
insert into public.savings_goals (id, name, goal_type, currency_code, target_amount, opening_amount, target_date, monthly_target)
  values ('50000000-0000-0000-0000-000000000001', 'Umrah', 'hajj_umrah', 'PKR', 600000, 50000, current_date + 365, 25000),
         ('50000000-0000-0000-0000-000000000002', 'Emergency fund', 'emergency', 'PKR', 540000, 100000, null, null);
insert into public.savings_contributions (goal_id, kind, amount, contribution_date) values ('50000000-0000-0000-0000-000000000001', 'contribution', 25000, current_date);
insert into public.emergency_funds (savings_goal_id, target_months, expense_basis) values ('50000000-0000-0000-0000-000000000002', 6, 'avg_3m');
insert into public.recurring_rules (id, name, rule_type, frequency, start_date, kind, account_id, amount, currency_code, next_occurrence)
  values ('60000000-0000-0000-0000-000000000001', 'LESCO', 'bill', 'monthly', current_date + 10, 'expense', (select id from public.accounts where name = 'HBL Current'), 8500, 'PKR', current_date + 10),
         ('60000000-0000-0000-0000-000000000002', 'Netflix', 'subscription', 'monthly', current_date + 3, 'expense', 'a0000000-0000-0000-0000-00000000000c', 1100, 'PKR', current_date + 3);
insert into public.bills (name, bill_type, expected_amount, currency_code, recurring_rule_id, reminder_days, consumer_ref)
  values ('LESCO', 'electricity', 8500, 'PKR', '60000000-0000-0000-0000-000000000001', '{7,1}', '04 11234 5678900');
insert into public.subscriptions (id, name, service_category, amount, currency_code, recurring_rule_id, website)
  values ('5b000000-0000-0000-0000-000000000001', 'Netflix', 'streaming', 1100, 'PKR', '60000000-0000-0000-0000-000000000002', 'netflix.com');
update public.subscriptions set amount = 1450, version = 1 where id = '5b000000-0000-0000-0000-000000000001';
insert into public.households (id, name, base_currency) values ('f0000000-0000-0000-0000-000000000001', 'Khan family', 'PKR');
select public.create_household_invitation('f0000000-0000-0000-0000-000000000001', 'member@example.com', 'member');
insert into public.shared_expenses (household_id, paid_by, description, amount, currency_code, expense_date)
  values ('f0000000-0000-0000-0000-000000000001', :'u', 'Groceries', 9000, 'PKR', current_date);
insert into public.documents (title, doc_type, storage_bucket, storage_path, mime_type, size_bytes)
  values ('CNIC', 'id_document', 'documents', :'u' || '/cnic.pdf', 'application/pdf', 120394);
insert into public.user_devices (id, platform, device_name, model, app_version) values (gen_random_uuid(), 'android', 'Pixel 8', 'Pixel 8', '0.2.0');
insert into public.user_data_exports (export_type, format) values ('full_json', 'zip');
reset role;
-- Server-written rows (statements, notifications) are inserted as the service would.
insert into public.card_statements (user_id, card_id, period_start, statement_date, due_date, opening_balance, purchases, payments, closing_balance, minimum_due, status)
  values (:'u', 'c0000000-0000-0000-0000-000000000001', current_date - 30, current_date - 1, current_date + 19, 10000, 24000, 5000, 29000, 1450, 'issued');
insert into public.notification_log (user_id, notification_type, channel, title, body, deep_link)
  values (:'u', 'bill_due_7d', 'push', 'LESCO due in 7 days', 'PKR 8,500', 'promoney://bills/x');
commit;
SQL
dump() {   # file, SQL returning one json value; runs as the fixture user (RLS applies)
  psql -X -q -t -A -v ON_ERROR_STOP=1 -d "$db" -c "set search_path = public, extensions;
    select tests.login_as((select id from auth.users where email = 'fixture@example.com'));
    $2" | tail -n 1 > "$out/$1.json"
}
uid="(select auth.uid())"
for t in profiles user_settings currencies accounts categories transactions budgets budget_categories credit_cards card_statements \
         card_installment_plans card_installments debts debt_schedule debt_payments savings_goals savings_contributions emergency_funds \
         recurring_rules bills subscriptions subscription_price_history households household_members household_invitations shared_expenses \
         documents notification_log user_devices user_data_exports account_balances credit_card_summary debt_balances; do
  dump "$t" "select coalesce(jsonb_agg(to_jsonb(t)), '[]') from public.$t t"
done
dump cash_flow_summary "select coalesce(jsonb_agg(to_jsonb(t)), '[]') from public.cash_flow_summary(date_trunc('month', current_date)::date, current_date) t"
dump net_worth "select coalesce(jsonb_agg(to_jsonb(t)), '[]') from public.net_worth('PKR') t"
dump sync_pull "select public.sync_pull(0, 500)"
echo "wrote $(ls "$out" | wc -l) fixtures to $out"
