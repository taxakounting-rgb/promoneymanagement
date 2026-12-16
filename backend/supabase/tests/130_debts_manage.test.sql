-- Add, edit and delete debts, payments and charges; edit committees (migration 2200).
begin;
select plan(30);

select tests.create_user('alice@example.com') as alice \gset
select tests.create_user('mallory@example.com') as mallory \gset

select ok(public.app_schema_version() >= 2200, 'schema version is 2200 or later');

select tests.login_as(:'alice');
insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date)
values ('a1300000-0000-0000-0000-000000000001', 'Meezan', 'bank_current', 'PKR', 100000, '2026-01-01');
insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date)
values ('a1300000-0000-0000-0000-000000000002', 'USD wallet', 'digital_wallet', 'USD', 100, '2026-01-01');

-- Borrow 50,000 from Ali into Meezan.
select public.create_debt('d1300000-0000-0000-0000-000000000001', 'borrowed', 'friend', 'Ali', null, 'PKR', 50000,
                          '2026-02-01', '2026-12-31', 'none', null, null, null, 'a1300000-0000-0000-0000-000000000001', null, true);
select is((select balance from public.account_balances where account_id = 'a1300000-0000-0000-0000-000000000001'), 150000.0000::numeric,
          'borrowed money goes into the account');
select is(public.create_debt('d1300000-0000-0000-0000-000000000001', 'borrowed', 'friend', 'Ali', null, 'PKR', 50000,
                          '2026-02-01', null, 'none', null, null, null, 'a1300000-0000-0000-0000-000000000001', null, true),
          'd1300000-0000-0000-0000-000000000001'::uuid, 'creating again is a harmless replay');
select is((select balance from public.account_balances where account_id = 'a1300000-0000-0000-0000-000000000001'), 150000.0000::numeric,
          'the replay does not add money twice');
select throws_ok($$ select public.create_debt(gen_random_uuid(), 'borrowed', 'friend', 'X', null, 'PKR', 100, '2026-02-01', null,
                    'none', null, null, null, 'a1300000-0000-0000-0000-000000000002', null, true) $$,
                 'PM422', 'debt_account_currency_mismatch', 'account currency must match');
select throws_ok($$ select public.create_debt(gen_random_uuid(), 'borrowed', 'bank_loan', 'Bank', null, 'PKR', 100000, '2026-02-01', null,
                    'reducing_balance', 18, null, null, null) $$, 'PM422', 'invalid_debt', 'installment loans need the number of months');
select throws_ok($$ select public.create_debt(gen_random_uuid(), 'borrowed', 'friend', 'X', null, 'PKR', 100, '2026-02-01', '2026-01-01',
                    'none', null, null, null, null) $$, 'PM422', 'invalid_debt', 'the due date cannot be before the start');
select throws_ok($$ select public.create_debt(gen_random_uuid(), 'borrowed', 'friend', 'X', null, 'PKR', 0, '2026-02-01', null,
                    'none', null, null, null, null) $$, 'PM422', 'invalid_amount', 'the amount must be positive');

-- Edit before any payment: the amount and the account entry follow.
select public.update_debt('d1300000-0000-0000-0000-000000000001', 'family', 'Ali Khan', null, 60000, '2026-02-01', null, 'none',
                          null, null, null, 'a1300000-0000-0000-0000-000000000001', 'cousin');
select is((select principal from public.debts where id = 'd1300000-0000-0000-0000-000000000001'), 60000.0000::numeric, 'principal edited');
select is((select balance from public.account_balances where account_id = 'a1300000-0000-0000-0000-000000000001'), 160000.0000::numeric,
          'the account entry follows the new amount');
select is((select count(*)::int from public.transactions where debt_id = 'd1300000-0000-0000-0000-000000000001' and deleted_at is null), 1,
          'still one account entry');
select is((select description from public.transactions where debt_id = 'd1300000-0000-0000-0000-000000000001' and deleted_at is null),
          'Borrowed from Ali Khan', 'the entry uses the new name');

-- Pay 10,000, then the amount is locked but the name is not.
select public.record_debt_payment('e1300000-0000-0000-0000-000000000001', 'd1300000-0000-0000-0000-000000000001', 10000, '2026-03-01',
                                  'a1300000-0000-0000-0000-000000000001');
select throws_ok($$ select public.update_debt('d1300000-0000-0000-0000-000000000001', 'family', 'Ali Khan', null, 70000, '2026-02-01', null,
                    'none', null, null, null, 'a1300000-0000-0000-0000-000000000001') $$, 'PM409', 'debt_has_payments',
                 'the amount cannot change after a payment');
select lives_ok($$ select public.update_debt('d1300000-0000-0000-0000-000000000001', 'family', 'Ali Bhai', 'ali@example.com', 60000, '2026-02-01',
                   '2027-01-31', 'none', null, null, null, 'a1300000-0000-0000-0000-000000000001', null) $$, 'details can still change');
select is((select counterparty_name from public.debts where id = 'd1300000-0000-0000-0000-000000000001'), 'Ali Bhai', 'name edited');

-- Correct the payment to 15,000.
select public.update_debt_payment('e1300000-0000-0000-0000-000000000001', 'e1300000-0000-0000-0000-000000000002', 15000, '2026-03-02',
                                  'a1300000-0000-0000-0000-000000000001');
select is((select principal_outstanding from public.debt_balances where debt_id = 'd1300000-0000-0000-0000-000000000001'), 45000.0000::numeric,
          'the corrected payment replaces the old one');
select is((select balance from public.account_balances where account_id = 'a1300000-0000-0000-0000-000000000001'), 145000.0000::numeric,
          'and the account shows only the corrected payment');

-- Pay the rest: settled. Undo the last payment: active again.
select public.record_debt_payment('e1300000-0000-0000-0000-000000000003', 'd1300000-0000-0000-0000-000000000001', 45000, '2026-04-01',
                                  'a1300000-0000-0000-0000-000000000001');
select is((select status from public.debts where id = 'd1300000-0000-0000-0000-000000000001'), 'settled', 'fully paid debt is settled');
select public.delete_debt_payment('e1300000-0000-0000-0000-000000000003');
select is((select status from public.debts where id = 'd1300000-0000-0000-0000-000000000001'), 'active', 'undoing a payment reopens it');
select is((select balance from public.account_balances where account_id = 'a1300000-0000-0000-0000-000000000001'), 145000.0000::numeric,
          'undoing a payment gives the account its money back');

-- Charges: edit and delete; a charge already paid cannot be removed.
insert into public.debt_charges (id, debt_id, amount, charge_date, description)
values ('f1300000-0000-0000-0000-000000000001', 'd1300000-0000-0000-0000-000000000001', 500, '2026-04-05', 'Late fee');
select public.update_debt_charge('f1300000-0000-0000-0000-000000000001', 700, '2026-04-05', 'Late fee April');
select is((select charges_outstanding from public.debt_balances where debt_id = 'd1300000-0000-0000-0000-000000000001'), 700.0000::numeric,
          'charge edited');
select public.record_debt_payment('e1300000-0000-0000-0000-000000000004', 'd1300000-0000-0000-0000-000000000001', 700, '2026-04-06', null);
select throws_ok($$ select public.delete_debt_charge('f1300000-0000-0000-0000-000000000001') $$, 'PM409', 'debt_charge_paid',
                 'a paid charge cannot be removed');

-- Installment loan: edit the months before paying rebuilds the schedule.
select public.create_debt('d1300000-0000-0000-0000-000000000002', 'borrowed', 'bank_loan', 'HBL', null, 'PKR', 120000, '2026-01-01', null,
                          'reducing_balance', 18, 12, '2026-02-01', null);
select is((select count(*)::int from public.debt_schedule where debt_id = 'd1300000-0000-0000-0000-000000000002' and deleted_at is null), 12,
          'schedule made with the loan');
select public.update_debt('d1300000-0000-0000-0000-000000000002', 'bank_loan', 'HBL', null, 120000, '2026-01-01', null, 'reducing_balance',
                          18, 24, '2026-02-01', null);
select is((select count(*)::int from public.debt_schedule where debt_id = 'd1300000-0000-0000-0000-000000000002' and deleted_at is null), 24,
          'schedule rebuilt for 24 months');

-- Mallory cannot touch Alice's debt.
reset role;
select tests.login_as(:'mallory');
select throws_ok($$ select public.delete_debt('d1300000-0000-0000-0000-000000000001') $$, 'PM404', 'debt_not_found',
                 'another user cannot delete the debt');

-- Delete the first debt: every account entry goes with it.
reset role;
select tests.login_as(:'alice');
select public.delete_debt('d1300000-0000-0000-0000-000000000001');
select is((select balance from public.account_balances where account_id = 'a1300000-0000-0000-0000-000000000001'), 100000.0000::numeric,
          'deleting the debt removes all its account entries');
select is((select count(*)::int from public.debt_balances), 1, 'only the loan is left');

-- Edit a committee.
select public.create_committee('c1300000-0000-0000-0000-000000000001', 'Office', 'PKR', 5000, 10, 'monthly', '2026-01-05', 3);
select public.record_committee_payment(gen_random_uuid(), 'c1300000-0000-0000-0000-000000000001', 'contribution', 4,
                                       'a1300000-0000-0000-0000-000000000001', 5000, '2026-04-05');
select throws_ok($$ select public.update_committee('c1300000-0000-0000-0000-000000000001', 'Office', 5000, 3, 'monthly', '2026-01-05', 2) $$,
                 'PM422', 'invalid_committee', 'members cannot drop below a round already paid');
select public.update_committee('c1300000-0000-0000-0000-000000000001', 'Office BC', 6000, 12, 'monthly', '2026-01-05', 5, 'Sana', false, null);
select is((select (members_count, my_payout_round, installment_amount)::text from public.committees
            where id = 'c1300000-0000-0000-0000-000000000001'), '(12,5,6000.0000)', 'committee edited');
select is((select a.name from public.accounts a join public.committees c on c.account_id = a.id
            where c.id = 'c1300000-0000-0000-0000-000000000001'), 'Committee: Office BC', 'its account is renamed');

reset role;
select * from finish();
rollback;
