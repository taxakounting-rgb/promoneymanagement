-- "Clear all data" erases the user's own money records but keeps the account,
-- the settings and family groups; onboarding starts again (migration 2400).
begin;
select plan(17);

select tests.create_user('alice@example.com') as alice \gset
select tests.create_user('bob@example.com') as bob \gset

select ok(public.app_schema_version() >= 2400, 'schema version is 2400 or later');

-- Alice: accounts, a card with a purchase, transactions, a transfer, a budget, a debt with a payment,
-- a committee, a goal, an emergency fund, and a family group with Bob holding an expense linked to her entry.
select tests.login_as(:'alice');
insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date) values
  ('a1500000-0000-0000-0000-000000000001', 'Alice bank', 'bank_current', 'PKR', 50000, '2026-01-01'),
  ('a1500000-0000-0000-0000-000000000002', 'Alice card', 'credit_card', 'PKR', 0, '2026-01-01'),
  ('a1500000-0000-0000-0000-000000000003', 'Alice cash', 'cash', 'PKR', 0, '2026-01-01');
insert into public.credit_cards (id, account_id, bank_name, credit_limit, statement_day)
values ('c1500000-0000-0000-0000-000000000001', 'a1500000-0000-0000-0000-000000000002', 'Meezan Bank', 200000, 20);
insert into public.transactions (id, account_id, kind, amount, currency_code, txn_date, description, category_id) values
  ('71500000-0000-0000-0000-000000000001', 'a1500000-0000-0000-0000-000000000001', 'expense', 700, 'PKR', '2026-02-01', 'Lunch',
   tests.category(:'alice', 'expense.food.groceries')),
  ('71500000-0000-0000-0000-000000000002', 'a1500000-0000-0000-0000-000000000002', 'expense', 9000, 'PKR', '2026-02-02', 'Phone', null);
select public.create_transfer(gen_random_uuid(), 'a1500000-0000-0000-0000-000000000001', 'a1500000-0000-0000-0000-000000000003', 1000, '2026-02-03');
insert into public.budgets (name, period, start_date, currency_code, total_limit) values ('Monthly budget', 'monthly', '2026-02-01', 'PKR', 30000);
select public.create_debt('d1500000-0000-0000-0000-000000000001', 'borrowed', 'friend', 'Ali', null, 'PKR', 10000, '2026-02-01', null,
                          'none', null, null, null, 'a1500000-0000-0000-0000-000000000001', null, true);
select public.record_debt_payment(gen_random_uuid(), 'd1500000-0000-0000-0000-000000000001', 2000, '2026-03-01', 'a1500000-0000-0000-0000-000000000001');
select public.create_committee('c1500000-0000-0000-0000-000000000002', 'BC', 'PKR', 1000, 5, 'monthly', '2026-01-05', 2);
insert into public.savings_goals (id, name, goal_type, currency_code, target_amount) values
  ('51500000-0000-0000-0000-000000000001', 'Emergency fund', 'emergency', 'PKR', 60000);
insert into public.savings_contributions (goal_id, kind, amount, contribution_date) values
  ('51500000-0000-0000-0000-000000000001', 'contribution', 5000, '2026-02-05');
insert into public.emergency_funds (savings_goal_id, target_months) values ('51500000-0000-0000-0000-000000000001', 6);
update public.user_settings set reporting_currency = 'USD';
insert into public.households (id, name) values ('41500000-0000-0000-0000-000000000001', 'Home');
select public.create_household_invitation('41500000-0000-0000-0000-000000000001', 'bob@example.com', 'member') as tok \gset
insert into public.shared_expenses (id, household_id, paid_by, description, amount, currency_code, expense_date, source_transaction_id)
values ('5e150000-0000-0000-0000-000000000001', '41500000-0000-0000-0000-000000000001', :'alice', 'Lunch', 700, 'PKR',
        '2026-02-01', '71500000-0000-0000-0000-000000000001');
update public.profiles set onboarding_completed_at = now();
reset role;
select tests.login_as(:'bob');
select public.accept_household_invitation(:'tok');
insert into public.accounts (id, name, type, currency_code) values ('a1500000-0000-0000-0000-000000000009', 'Bob cash', 'cash', 'PKR');
reset role;
set constraints all immediate;
set constraints all deferred;

select tests.login_anon();
select throws_ok($$ select public.clear_my_data() $$, '42501', null, 'signed-out callers cannot clear anything');
reset role;

select tests.login_as(:'alice');
select lives_ok($$ select public.clear_my_data() $$, 'Alice clears her data');
set constraints all immediate;
set constraints all deferred;
reset role;

select is((select count(*)::int from auth.users where id = :'alice'), 1, 'her sign-in stays');
select is((select count(*)::int from public.accounts where user_id = :'alice'), 0, 'accounts removed (card account too)');
select is((select count(*)::int from public.transactions where user_id = :'alice') + (select count(*)::int from public.transfers where user_id = :'alice'),
          0, 'transactions and transfers removed');
select is((select count(*)::int from public.credit_cards where user_id = :'alice'), 0, 'cards removed');
select is((select count(*)::int from public.debts where user_id = :'alice') + (select count(*)::int from public.debt_payments where user_id = :'alice')
          + (select count(*)::int from public.committees where user_id = :'alice'), 0, 'debts, payments and committees removed');
select is((select count(*)::int from public.budgets where user_id = :'alice') + (select count(*)::int from public.savings_goals where user_id = :'alice')
          + (select count(*)::int from public.emergency_funds where user_id = :'alice'), 0, 'budgets, goals and the emergency fund removed');
select ok((select count(*) from public.categories where user_id = :'alice' and deleted_at is null) > 10, 'default categories are back');
select is((select reporting_currency from public.user_settings where user_id = :'alice'), 'USD', 'settings are kept');
select ok((select onboarding_completed_at is null and data_cleared_at is not null from public.profiles where id = :'alice'),
          'onboarding starts again and the clear is recorded');
select is((select count(*)::int from public.audit_logs where user_id = :'alice' and table_name in ('accounts','transactions','debts')),
          0, 'audit copies of the erased records are removed');
select is((select count(*)::int from public.shared_expenses where id = '5e150000-0000-0000-0000-000000000001' and source_transaction_id is null),
          1, 'the family expense stays for the others, without the link');
select is((select count(*)::int from public.household_members where user_id = :'alice' and status = 'active'), 1, 'she is still in her family group');
select is((select count(*)::int from public.accounts where user_id = :'bob'), 1, 'Bob''s data is untouched');

select tests.login_as(:'alice');
select ok((public.sync_pull(0, 500) ->> 'data_cleared_at') is not null, 'sync_pull tells her other phones to start fresh');
reset role;

select * from finish();
rollback;
