-- Core accounting invariants (calculation-spec §3–§4, testing-strategy §6).
-- Expected values are hand-computed in the comments, not copied from output.
begin;
select plan(35);

select tests.create_user('alice@example.com') as alice \gset
insert into public.exchange_rates (base_currency, quote_currency, rate, rate_date) values ('USD', 'PKR', 280, '2026-01-01');

select tests.login_as(:'alice');
insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date) values
  ('a3000000-0000-0000-0000-000000000001', 'HBL Current', 'bank_current', 'PKR', 100000, '2026-01-01'),
  ('a3000000-0000-0000-0000-000000000002', 'Meezan Card', 'credit_card',  'PKR', 0,      '2026-01-01'),
  ('a3000000-0000-0000-0000-000000000003', 'USD Cash',    'cash',         'USD', 0,      '2026-01-01');
insert into public.credit_cards (id, account_id, bank_name, credit_limit, statement_day)
values ('cc000000-0000-0000-0000-000000000001', 'a3000000-0000-0000-0000-000000000002', 'Meezan Bank', 200000, 20);

-- Bank: 100000 + 250000 salary - 12345.67 groceries = 337654.33
insert into public.transactions (id, account_id, kind, amount, currency_code, txn_date, category_id) values
  ('73000000-0000-0000-0000-000000000001', 'a3000000-0000-0000-0000-000000000001', 'income',  250000,   'PKR', '2026-01-05', tests.category(:'alice','income.salary')),
  ('73000000-0000-0000-0000-000000000002', 'a3000000-0000-0000-0000-000000000001', 'expense', 12345.67, 'PKR', '2026-01-06', tests.category(:'alice','expense.food.groceries'));
select is((select balance from public.account_balances where account_id = 'a3000000-0000-0000-0000-000000000001'), 337654.33::numeric,
          'balance = opening + income - expense');

select throws_ok($$ insert into public.transactions (account_id, kind, amount, currency_code, txn_date)
                    values ('a3000000-0000-0000-0000-000000000001', 'expense', 1.234, 'PKR', '2026-01-06') $$,
                 'PM422', 'amount_precision_exceeded', 'amounts finer than ISO minor units are rejected, not rounded');
select throws_ok($$ insert into public.transactions (account_id, kind, amount, currency_code, txn_date, category_id)
                    values ('a3000000-0000-0000-0000-000000000001', 'income', 5, 'PKR', '2026-01-06', tests.category(auth.uid(),'expense.food.groceries')) $$,
                 'PM422', 'category_kind_mismatch', 'income cannot use an expense category');

-- Cross-currency transfer: 28000 PKR -> 100 USD. Bank 337654.33 - 28000 = 309654.33
select ok((public.create_transfer('7f000000-0000-0000-0000-000000000001', 'a3000000-0000-0000-0000-000000000001',
           'a3000000-0000-0000-0000-000000000003', 28000, '2026-01-07', 100) ->> 'replayed')::boolean = false, 'fx transfer created');
select results_eq($$ select account_id::text, balance from public.account_balances
                      where account_id in ('a3000000-0000-0000-0000-000000000001','a3000000-0000-0000-0000-000000000003') order by account_id $$,
                  $$ values ('a3000000-0000-0000-0000-000000000001', 309654.33::numeric), ('a3000000-0000-0000-0000-000000000003', 100::numeric) $$,
                  'transfer moves money between accounts in each account''s currency');
select is((select fx_rate from public.transfers where id = '7f000000-0000-0000-0000-000000000001'), 0.0035714286::numeric,
          'transfer stores the implied rate');
select ok((public.create_transfer('7f000000-0000-0000-0000-000000000001', 'a3000000-0000-0000-0000-000000000001',
           'a3000000-0000-0000-0000-000000000003', 28000, '2026-01-07', 100) ->> 'replayed')::boolean, 'replayed transfer is a no-op');
select is((select count(*)::int from public.transactions where transfer_id = '7f000000-0000-0000-0000-000000000001'), 2,
          'replay created no extra legs');

-- Credit card: purchase 50000 (one expense), payment 30000 (transfer), refund 5000.
insert into public.transactions (id, account_id, kind, amount, currency_code, txn_date, category_id, payment_method) values
  ('73000000-0000-0000-0000-000000000010', 'a3000000-0000-0000-0000-000000000002', 'expense', 50000, 'PKR', '2026-01-10',
   tests.category(:'alice','expense.shopping'), 'credit_card');
select public.create_transfer('7f000000-0000-0000-0000-000000000002', 'a3000000-0000-0000-0000-000000000001',
       'a3000000-0000-0000-0000-000000000002', 30000, '2026-01-15', p_purpose => 'card_payment');
insert into public.transactions (id, account_id, kind, amount, currency_code, txn_date, refund_of_id) values
  ('73000000-0000-0000-0000-000000000011', 'a3000000-0000-0000-0000-000000000002', 'refund', 5000, 'PKR', '2026-01-12',
   '73000000-0000-0000-0000-000000000010');

select is((select outstanding from public.credit_card_summary), 15000::numeric, 'card outstanding = purchases - payments - refunds');
select is((select available_credit from public.credit_card_summary), 185000::numeric, 'available credit = limit - outstanding');
select is((select balance from public.account_balances where account_id = 'a3000000-0000-0000-0000-000000000001'), 279654.33::numeric,
          'card payment reduces bank balance');
select is((select count(*)::int from public.transactions where kind = 'expense' and deleted_at is null), 2,
          'card payment created no expense (only groceries + card purchase)');
select is((select category_id from public.transactions where id = '73000000-0000-0000-0000-000000000011'),
          tests.category(:'alice','expense.shopping'), 'refund inherits original category');
select results_eq($$ select entry_type, count(*)::int from public.credit_card_transactions where deleted_at is null group by 1 order by 1 $$,
                  $$ values ('payment', 1), ('purchase', 1), ('refund', 1) $$,
                  'card index has each ledger row exactly once');

select throws_ok($$ insert into public.transactions (account_id, kind, amount, currency_code, txn_date, refund_of_id)
                    values ('a3000000-0000-0000-0000-000000000002', 'refund', 45000.01, 'PKR', '2026-01-13', '73000000-0000-0000-0000-000000000010') $$,
                 'PM422', null, 'refunds cannot exceed the original amount');
select throws_ok($$ insert into public.transactions (account_id, kind, amount, currency_code, account_amount, txn_date, refund_of_id)
                    values ('a3000000-0000-0000-0000-000000000002', 'refund', 10, 'USD', 2800, '2026-01-13', '73000000-0000-0000-0000-000000000010') $$,
                 'PM422', 'refund_currency_mismatch', 'refund must be in the original currency');
select throws_ok($$ select public.create_transfer(gen_random_uuid(), 'a3000000-0000-0000-0000-000000000002',
                    'a3000000-0000-0000-0000-000000000001', 10, '2026-01-15', p_purpose => 'card_payment') $$,
                 'PM422', 'card_payment_target_not_card', 'card payment must target a credit card');
select throws_ok($$ insert into public.transactions (account_id, kind, amount, currency_code, txn_date, transfer_id)
                    values ('a3000000-0000-0000-0000-000000000001', 'transfer_out', 10, 'PKR', '2026-01-15', '7f000000-0000-0000-0000-000000000001') $$,
                 'PM403', 'use_compound_operation_api', 'transfer legs cannot be inserted directly');
select throws_ok($$ update public.transactions set amount = 1 where transfer_id = '7f000000-0000-0000-0000-000000000002' $$,
                 'PM403', 'use_compound_operation_api', 'transfer legs cannot be edited directly');
select throws_ok($$ update public.transactions set deleted_at = now() where id = '73000000-0000-0000-0000-000000000010' $$,
                 'PM409', 'expense_has_refunds', 'expense with refunds cannot be deleted first');

-- FX expense: 10 USD charged to the PKR account at 2800 PKR. Bank 279654.33 - 2800 = 276854.33
insert into public.transactions (id, account_id, kind, amount, currency_code, account_amount, txn_date, category_id) values
  ('73000000-0000-0000-0000-000000000020', 'a3000000-0000-0000-0000-000000000001', 'expense', 10, 'USD', 2800, '2026-01-16',
   tests.category(:'alice','expense.subscriptions'));
select results_eq($$ select amount, currency_code::text, account_amount, fx_rate from public.transactions where id = '73000000-0000-0000-0000-000000000020' $$,
                  $$ values (10::numeric, 'USD', 2800::numeric, 280::numeric) $$, 'original amount and currency preserved alongside converted amount');
-- Dated before the account opening date: history, already inside the opening balance.
insert into public.transactions (account_id, kind, amount, currency_code, txn_date, category_id) values
  ('a3000000-0000-0000-0000-000000000001', 'expense', 999, 'PKR', '2025-12-31', tests.category(:'alice','expense.other'));
select is((select balance from public.account_balances where account_id = 'a3000000-0000-0000-0000-000000000001'), 276854.33::numeric,
          'fx expense hits balance in account currency; pre-opening rows do not');

-- Pending card charge reduces available credit, not the posted outstanding.
insert into public.transactions (account_id, kind, status, amount, currency_code, txn_date, category_id) values
  ('a3000000-0000-0000-0000-000000000002', 'expense', 'pending', 1000, 'PKR', '2026-01-20', tests.category(:'alice','expense.shopping'));
select results_eq($$ select outstanding, pending_charges, available_credit, utilization_pct from public.credit_card_summary $$,
                  $$ values (15000::numeric, 1000::numeric, 184000::numeric, 7.50::numeric) $$, 'pending charges affect only available credit');

-- Cash flow January: income 250000; expenses 12345.67 + 50000 + 2800 = 65145.67; refunds 5000;
-- net expenses 60145.67; net cash flow 189854.33. Transfers and pending excluded.
select results_eq($$ select currency_code::text, income, expenses, refunds, net_expenses, net_cash_flow
                      from public.cash_flow_summary('2026-01-01', '2026-01-31') $$,
                  $$ values ('PKR', 250000::numeric, 65145.67::numeric, 5000::numeric, 60145.67::numeric, 189854.33::numeric) $$,
                  'cash flow excludes transfers/card payments and nets refunds');
select results_eq($$ select expenses from public.cash_flow_summary('2025-12-01', '2025-12-31') $$, $$ values (999::numeric) $$,
                  'pre-opening expenses still count in their own period''s cash flow');

-- Net worth (PKR, 31 Jan): assets 276854.33 + 100 USD*280 = 304854.33; liabilities card 15000.
select results_eq($$ select assets, liabilities, net_worth, missing_rates, stale_rates from public.net_worth('PKR', '2026-01-31') $$,
                  $$ values (304854.33::numeric, 15000::numeric, 289854.33::numeric, null::text[], true) $$,
                  'net worth converts with historical rate and flags stale rate');

-- Optimistic concurrency.
select throws_ok($$ update public.transactions set notes = 'x', version = 7 where id = '73000000-0000-0000-0000-000000000002' $$,
                 'PM409', 'version_conflict', 'stale version is rejected');
update public.transactions set notes = 'weekly shop', version = 1 where id = '73000000-0000-0000-0000-000000000002';
select is((select version from public.transactions where id = '73000000-0000-0000-0000-000000000002'), 2, 'successful edit bumps version');
select throws_ok($$ update public.transactions set user_id = gen_random_uuid() where id = '73000000-0000-0000-0000-000000000002' $$,
                 null, null, 'ownership cannot be reassigned');

-- Soft delete + audit trail.
update public.transactions set deleted_at = now(), version = 2 where id = '73000000-0000-0000-0000-000000000002';
select is((select balance from public.account_balances where account_id = 'a3000000-0000-0000-0000-000000000001'), 289200::numeric,
          'soft-deleted expense no longer affects balance (276854.33 + 12345.67)');
select is((select count(*)::int from public.transactions where id = '73000000-0000-0000-0000-000000000002'), 1,
          'soft-deleted row is retained (tombstone)');
select results_eq($$ select action from public.audit_logs where record_id = '73000000-0000-0000-0000-000000000002' order by created_at, action $$,
                  $$ values ('INSERT'), ('SOFT_DELETE'), ('UPDATE') $$, 'every mutation is audited');

-- Deleting the card payment restores both balances.
select public.delete_transfer('7f000000-0000-0000-0000-000000000002', 1);
select results_eq($$ select (select balance from public.account_balances where account_id = 'a3000000-0000-0000-0000-000000000001'),
                            (select outstanding from public.credit_card_summary) $$,
                  $$ values (319200::numeric, 45000::numeric) $$, 'delete_transfer reverses both legs');
select is((select count(*)::int from public.transactions where transfer_id = '7f000000-0000-0000-0000-000000000002' and deleted_at is null), 0,
          'both legs tombstoned');
select throws_ok($$ insert into public.transfers (from_account_id, to_account_id, from_amount, to_amount, transfer_date)
                    values ('a3000000-0000-0000-0000-000000000001', 'a3000000-0000-0000-0000-000000000002', 1, 1, '2026-01-01') $$,
                 'PM403', 'use_compound_operation_api', 'transfers table is not directly writable');
reset role;

select * from finish();
rollback;
