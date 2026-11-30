-- Personal debts & loans (calculation-spec §6). Hand-computed expectations:
--   simple 12%, 100,000 from 2026-01-01; payment 2026-04-11 (100 days)
--   interest = 100000*12*100/36500 = 3287.6712.. -> 3287.67 ; principal = 10000 - 3287.67 = 6712.33
begin;
select plan(17);

select tests.create_user('alice@example.com') as alice \gset
select tests.login_as(:'alice');
insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date)
values ('a4000000-0000-0000-0000-000000000001', 'Bank', 'bank_current', 'PKR', 500000, '2026-01-01');
insert into public.debts (id, direction, counterparty_name, currency_code, principal, start_date, interest_method, annual_rate)
values ('de000000-0000-0000-0000-000000000001', 'borrowed', 'Uncle Tariq', 'PKR', 100000, '2026-01-01', 'simple', 12);

select results_eq($$ select (r->>'interest_portion')::numeric, (r->>'principal_portion')::numeric, (r->>'principal_outstanding')::numeric
                      from (select public.record_debt_payment('d0000000-0000-0000-0000-000000000001'::uuid, 'de000000-0000-0000-0000-000000000001',
                            10000, '2026-04-11', 'a4000000-0000-0000-0000-000000000001') r) x $$,
                  $$ values (3287.67::numeric, 6712.33::numeric, 93287.67::numeric) $$,
                  'interest-first allocation with Actual/365 simple interest');
select results_eq($$ select kind::text, amount from public.transactions where debt_payment_id = 'd0000000-0000-0000-0000-000000000001' order by kind $$,
                  $$ values ('debt_out', 6712.33::numeric), ('expense', 3287.67::numeric) $$,
                  'principal is a debt_out leg; only interest is an expense');
select is((select category_id from public.transactions where debt_payment_id = 'd0000000-0000-0000-0000-000000000001' and kind = 'expense'),
          tests.category(:'alice', 'expense.financial.loan_interest'), 'interest categorised as loan interest');
select ok((public.record_debt_payment('d0000000-0000-0000-0000-000000000001'::uuid, 'de000000-0000-0000-0000-000000000001',
           10000, '2026-04-11', 'a4000000-0000-0000-0000-000000000001') ->> 'replayed')::boolean, 'payment replay is a no-op');
select is((select count(*)::int from public.debt_payments), 1, 'replay wrote nothing');

-- 2026-07-20 is 100 days later: (100000*12*100 + 93287.67*12*100)/36500 = 6354.663.. -> 6354.66 total interest
reset role;
select is(private.simple_interest_accrued('de000000-0000-0000-0000-000000000001', '2026-07-20'), 6354.66::numeric,
          'simple interest accrues on the reduced principal after a repayment');
select tests.login_as(:'alice');
select lives_ok($$ select public.record_debt_payment(gen_random_uuid(), 'de000000-0000-0000-0000-000000000001', 1000, '2026-07-20',
                   'a4000000-0000-0000-0000-000000000001', p_principal => 500, p_interest => 500) $$, 'explicit allocation accepted');
select throws_ok($$ select public.record_debt_payment(gen_random_uuid(), 'de000000-0000-0000-0000-000000000001', 1000, '2026-07-20',
                    null, p_principal => 600, p_interest => 300) $$, 'PM422', 'portions_do_not_sum_to_amount', 'portions must sum to amount');
select throws_ok($$ select public.record_debt_payment(gen_random_uuid(), 'de000000-0000-0000-0000-000000000001', 1000000, '2026-07-21') $$,
                 'PM422', 'payment_exceeds_outstanding', 'cannot overpay a debt');
select is((select principal_outstanding from public.debt_balances where debt_id = 'de000000-0000-0000-0000-000000000001'), 92787.67::numeric,
          'principal outstanding after two payments');
select results_eq($$ select expenses, income from public.cash_flow_summary('2026-04-01', '2026-07-31') $$,
                  $$ values (3787.67::numeric, 0::numeric) $$, 'cash flow counts interest only (3287.67 + 500)');
select is((select balance from public.account_balances where account_id = 'a4000000-0000-0000-0000-000000000001'), 489000::numeric,
          'bank reduced by full payments (500000 - 10000 - 1000)');
select throws_ok($$ insert into public.debt_payments (debt_id, payment_date, amount, principal_portion)
                    values ('de000000-0000-0000-0000-000000000001', '2026-08-01', 1, 1) $$,
                 'PM403', 'use_compound_operation_api', 'debt payments are not directly writable');

-- Lent money: collection is not income, and settles the debt.
insert into public.debts (id, direction, counterparty_name, currency_code, principal, start_date)
values ('de000000-0000-0000-0000-000000000002', 'lent', 'Friend', 'PKR', 50000, '2026-01-15');
select public.record_debt_payment(gen_random_uuid(), 'de000000-0000-0000-0000-000000000002', 50000, '2026-02-01', 'a4000000-0000-0000-0000-000000000001');
select results_eq($$ select (select status from public.debts where id = 'de000000-0000-0000-0000-000000000002'),
                            (select income from public.cash_flow_summary('2026-02-01', '2026-02-28')) $$,
                  $$ values ('settled', null::numeric) $$, 'full collection settles the debt and is not income');

-- Installment loan: 120,000 at 12% for 12 months. EMI = 120000*0.01*1.01^12/(1.01^12-1) = 10661.85
insert into public.debts (id, direction, counterparty_name, currency_code, principal, start_date, interest_method, annual_rate,
                          tenure_months, first_due_date)
values ('de000000-0000-0000-0000-000000000003', 'borrowed', 'Bank Alfalah', 'PKR', 120000, '2026-01-28', 'reducing_balance', 12, 12, '2026-02-28');
select is(public.generate_debt_schedule('de000000-0000-0000-0000-000000000003'), 12, 'schedule has 12 installments');
select results_eq($$ select principal_due, interest_due, total_due from public.debt_schedule
                      where debt_id = 'de000000-0000-0000-0000-000000000003' and seq_no = 1 $$,
                  $$ values (9461.85::numeric, 1200.00::numeric, 10661.85::numeric) $$, 'first installment = EMI split into interest and principal');
select results_eq($$ select sum(principal_due), max(due_date) from public.debt_schedule where debt_id = 'de000000-0000-0000-0000-000000000003' $$,
                  $$ values (120000::numeric, '2027-01-28'::date) $$, 'principal sums exactly to the loan; last due date correct');
reset role;

select * from finish();
rollback;
