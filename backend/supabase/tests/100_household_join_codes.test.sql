-- Family sharing with 6-digit codes, equal splits, balances and settle-up (migration 1900).
begin;
select plan(20);

select tests.create_user('alice@example.com', '{"display_name":"Alice"}') as alice \gset
select tests.create_user('bob@example.com', '{"display_name":"Bob"}') as bob \gset
select tests.create_user('carol@example.com', '{"display_name":"Carol"}') as carol \gset
select tests.create_user('mallory@example.com', '{"display_name":"Mallory"}') as mallory \gset

select tests.login_as(:'alice');
insert into public.households (id, name) values ('d1000000-0000-0000-0000-000000000001', 'Home');
select is((select display_name from public.household_members where user_id = :'alice'), 'Alice', 'creator gets their name on the member row');

select public.create_household_join_code('d1000000-0000-0000-0000-000000000001') ->> 'code' as code1 \gset
select ok(:'code1' ~ '^[0-9]{6}$', 'admin gets a 6-digit code');
select is((select count(*)::int from public.household_join_codes where household_id = 'd1000000-0000-0000-0000-000000000001' and revoked_at is null), 1,
          'admin can see the live code');
select public.create_household_join_code('d1000000-0000-0000-0000-000000000001') ->> 'code' as code \gset
select is((select count(*)::int from public.household_join_codes where household_id = 'd1000000-0000-0000-0000-000000000001' and revoked_at is null), 1,
          'a new code replaces the old one');

-- Bob joins with the code
reset role;
select tests.login_as(:'bob');
select is(public.join_household_with_code(:'code'), 'd1000000-0000-0000-0000-000000000001'::uuid, 'join with the code');
select is((select role::text from public.household_members where user_id = :'bob'), 'member', 'joins as member');
select is((select display_name from public.household_members where user_id = :'bob'), 'Bob', 'joiner name is filled in');
select is((select count(*)::int from public.household_join_codes), 0, 'members who are not admins cannot read codes');
select is(public.join_household_with_code(:'code1'), null, 'the replaced code no longer works');
select is(public.join_household_with_code(:'code'), 'd1000000-0000-0000-0000-000000000001'::uuid, 'joining again is harmless');

-- Carol joins with spaces in the code
reset role;
select tests.login_as(:'carol');
select is(public.join_household_with_code(substr(:'code', 1, 3) || ' ' || substr(:'code', 4)), 'd1000000-0000-0000-0000-000000000001'::uuid, 'spaces are ignored');

-- Mallory guesses: 10 wrong tries are allowed, then rate_limited
reset role;
select tests.login_as(:'mallory');
select throws_ok($$ select public.create_household_join_code('d1000000-0000-0000-0000-000000000001') $$,
                 'PM403', 'household_permission_denied', 'non-admins cannot create codes');
do $$ begin for i in 1..10 loop perform public.join_household_with_code('000000'); end loop; end $$;
select throws_ok($$ select public.join_household_with_code('111111') $$, 'PM429', 'rate_limited', 'guessing is rate limited');

-- Alice pays 1000 for three: 333.34 / 333.33 / 333.33 (leftover cent on the payer)
reset role;
select tests.login_as(:'alice');
select public.add_shared_expense('d1000000-0000-0000-0000-000000000001', 'Groceries', 1000, 'PKR', '2026-12-01') as e1 \gset
select is((select sum(share_amount) from public.shared_expense_splits where shared_expense_id = :'e1'), 1000::numeric, 'splits add up to the expense');
select is((select share_amount from public.shared_expense_splits where shared_expense_id = :'e1' and user_id = :'alice'), 333.34::numeric, 'leftover cent goes to the payer');
select is((select net from public.household_balances('d1000000-0000-0000-0000-000000000001') where user_id = :'alice'), 666.66::numeric,
          'payer is owed the others'' shares');
select is((select net from public.household_balances('d1000000-0000-0000-0000-000000000001') where user_id = :'bob'), -333.33::numeric,
          'bob owes his share');

-- Bob settles with Alice
reset role;
select tests.login_as(:'bob');
select lives_ok($$ select public.settle_household_debt('d1000000-0000-0000-0000-000000000001', (select user_id from public.household_members where display_name = 'Alice'), 333.33, 'PKR') $$,
                'bob pays alice back');
select is((select net from public.household_balances('d1000000-0000-0000-0000-000000000001') where user_id = :'bob'), 0::numeric, 'bob is settled');

-- Outsiders see nothing
reset role;
select tests.login_as(:'mallory');
select is((select count(*)::int from public.household_balances('d1000000-0000-0000-0000-000000000001')), 0, 'non-members see no balances');

select * from finish();
rollback;
