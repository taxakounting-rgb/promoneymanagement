-- Committees (ROSCA / BC) and the schema version (migration 2000).
begin;
select plan(22);

select tests.create_user('alice@example.com') as alice \gset
select tests.create_user('mallory@example.com') as mallory \gset

select ok(public.app_schema_version() >= 2000, 'schema version is reported');

select tests.login_as(:'alice');
insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date)
values ('a1100000-0000-0000-0000-000000000001', 'Meezan', 'bank_current', 'PKR', 100000, '2026-01-01');
insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date)
values ('a1100000-0000-0000-0000-000000000002', 'USD wallet', 'digital_wallet', 'USD', 100, '2026-01-01');

-- 10 members x 5,000 monthly, my turn is round 3, starting 2026-01-05.
select public.create_committee('c1100000-0000-0000-0000-000000000001', 'Office committee', 'PKR', 5000, 10, 'monthly',
                               '2026-01-05', 3, 'Sana', false) as cid \gset
select is((select count(*)::int from public.committees), 1, 'committee created');
select is((select a.type::text from public.accounts a join public.committees c on c.account_id = a.id), 'other_asset', 'it gets its own account');
select is(public.create_committee('c1100000-0000-0000-0000-000000000001', 'Office committee', 'PKR', 5000, 10, 'monthly',
                                  '2026-01-05', 3), 'c1100000-0000-0000-0000-000000000001'::uuid, 'creating again is a harmless replay');
select is((select count(*)::int from public.committees), 1, 'still one committee');
select is(public.committee_round_date('2026-01-31', 'monthly', 2), '2026-02-28'::date, 'month ends are clamped');
select is(public.committee_round_date('2026-01-05', 'fortnightly', 3), '2026-02-02'::date, 'fortnightly rounds');

-- Pay round 1 from Meezan.
select public.record_committee_payment('e1100000-0000-0000-0000-000000000001', 'c1100000-0000-0000-0000-000000000001', 'contribution', 1,
                                       'a1100000-0000-0000-0000-000000000001', 5000, '2026-01-05');
select is((select balance from public.account_balances where account_id = 'a1100000-0000-0000-0000-000000000001'), 95000.0000::numeric,
          'installment leaves the bank account');
select is((select ab.balance from public.account_balances ab join public.committees c on c.account_id = ab.account_id), 5000.0000::numeric,
          'and goes into the committee account');
select is((select count(*)::int from public.transactions where kind in ('income','expense')), 0, 'no income or expense is recorded');
select throws_ok($$ select public.record_committee_payment(gen_random_uuid(), 'c1100000-0000-0000-0000-000000000001', 'contribution', 1,
                    'a1100000-0000-0000-0000-000000000001', 5000, '2026-01-06') $$, 'PM409', 'committee_round_already_paid',
                 'a round cannot be paid twice');
select throws_ok($$ select public.record_committee_payment(gen_random_uuid(), 'c1100000-0000-0000-0000-000000000001', 'contribution', 2,
                    'a1100000-0000-0000-0000-000000000002', 5000, '2026-02-05') $$, 'PM422', 'committee_currency_mismatch',
                 'paying from an account in another currency is refused');
select throws_ok($$ select public.record_committee_payment(gen_random_uuid(), 'c1100000-0000-0000-0000-000000000001', 'contribution', 11,
                    'a1100000-0000-0000-0000-000000000001', 5000, '2026-02-05') $$, 'PM422', 'invalid_committee',
                 'round must be within the members count');

-- Receive the pot (50,000).
select public.record_committee_payment('e1100000-0000-0000-0000-000000000002', 'c1100000-0000-0000-0000-000000000001', 'payout', 3,
                                       'a1100000-0000-0000-0000-000000000001', 50000, '2026-03-05');
select is((select ab.balance from public.account_balances ab join public.committees c on c.account_id = ab.account_id), -45000.0000::numeric,
          'after the pot the committee account shows what is still owed');
select throws_ok($$ select public.record_committee_payment(gen_random_uuid(), 'c1100000-0000-0000-0000-000000000001', 'payout', 3,
                    'a1100000-0000-0000-0000-000000000001', 50000, '2026-03-06') $$, 'PM409', 'committee_payout_already_received',
                 'the pot is received only once');

-- Undo the pot.
select public.delete_committee_payment('e1100000-0000-0000-0000-000000000002');
select is((select balance from public.account_balances where account_id = 'a1100000-0000-0000-0000-000000000001'), 95000.0000::numeric,
          'undoing the pot removes its transfer');

-- Started mid-way: 4 rounds already paid, pot already received.
select public.create_committee('c1100000-0000-0000-0000-000000000002', 'Family BC', 'PKR', 2000, 6, 'monthly',
                               '2025-10-01', 2, null, true, 4, true);
select is((select opening_balance from public.accounts a join public.committees c on c.account_id = a.id
            where c.id = 'c1100000-0000-0000-0000-000000000002'), -4000.0000::numeric, 'opening position = 4 x 2,000 paid - 12,000 received');
select is((select count(*)::int from public.committee_payments where committee_id = 'c1100000-0000-0000-0000-000000000002'), 5,
          'earlier rounds and the pot are listed');

-- Another user sees nothing and cannot pay into it.
reset role;
select tests.login_as(:'mallory');
select is((select count(*)::int from public.committees), 0, 'committees are private');
select throws_ok($$ select public.record_committee_payment(gen_random_uuid(), 'c1100000-0000-0000-0000-000000000001', 'contribution', 2,
                    'a1100000-0000-0000-0000-000000000001', 5000, '2026-02-05') $$, 'PM404', 'committee_not_found',
                 'another user cannot pay into it');

-- Delete the first committee: its transfers and account go too.
reset role;
select tests.login_as(:'alice');
select public.delete_committee('c1100000-0000-0000-0000-000000000001');
select is((select balance from public.account_balances where account_id = 'a1100000-0000-0000-0000-000000000001'), 100000.0000::numeric,
          'deleting the committee gives the bank account its money back');
select is((select count(*)::int from public.committees where deleted_at is null), 1, 'only the other committee is left');

reset role;
select * from finish();
rollback;
