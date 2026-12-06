-- Immediate account deletion: erases only the caller, keeps shared households
-- working for the members who stay, and refuses anonymous callers.
begin;
select plan(14);

select tests.create_user('alice@example.com') as alice \gset
select tests.create_user('bob@example.com') as bob \gset
select tests.create_user('carol@example.com') as carol \gset

-- Alice: private data, a household shared with Bob, and a household of her own.
select tests.login_as(:'alice');
insert into public.accounts (id, name, type, currency_code) values ('a9000000-0000-0000-0000-000000000001', 'Alice wallet', 'cash', 'PKR');
insert into public.transactions (id, account_id, kind, amount, currency_code, txn_date, description)
values ('79000000-0000-0000-0000-000000000001', 'a9000000-0000-0000-0000-000000000001', 'expense', 1200, 'PKR', '2026-02-01', 'Lunch');
insert into public.households (id, name) values ('49000000-0000-0000-0000-000000000001', 'Shared home');
insert into public.households (id, name) values ('49000000-0000-0000-0000-000000000002', 'Alice alone');
select public.create_household_invitation('49000000-0000-0000-0000-000000000001', 'bob@example.com', 'member') as bob_token \gset
select public.create_household_invitation('49000000-0000-0000-0000-000000000001', 'carol@example.com', 'member') as carol_token \gset
reset role;

select tests.login_as(:'bob');
select public.accept_household_invitation(:'bob_token');
insert into public.accounts (id, name, type, currency_code) values ('a9000000-0000-0000-0000-000000000002', 'Bob bank', 'bank_current', 'PKR');
reset role;

-- Alice pays rent (split with Bob); Bob pays electricity (split with Alice); Alice sets a shared budget.
select tests.login_as(:'alice');
insert into public.shared_expenses (id, household_id, paid_by, description, amount, currency_code, expense_date)
values ('5e900000-0000-0000-0000-000000000001', '49000000-0000-0000-0000-000000000001', :'alice', 'Rent', 1000, 'PKR', '2026-02-01');
insert into public.shared_expense_splits (household_id, shared_expense_id, user_id, share_amount) values
  ('49000000-0000-0000-0000-000000000001', '5e900000-0000-0000-0000-000000000001', :'alice', 500),
  ('49000000-0000-0000-0000-000000000001', '5e900000-0000-0000-0000-000000000001', :'bob',   500);
insert into public.shared_budgets (id, household_id, name, start_date, currency_code, limit_amount)
values ('5b900000-0000-0000-0000-000000000001', '49000000-0000-0000-0000-000000000001', 'Groceries', '2026-02-01', 'PKR', 20000);
reset role;
select tests.login_as(:'bob');
insert into public.shared_expenses (id, household_id, paid_by, description, amount, currency_code, expense_date)
values ('5e900000-0000-0000-0000-000000000002', '49000000-0000-0000-0000-000000000001', :'bob', 'Electricity', 300, 'PKR', '2026-02-02');
insert into public.shared_expense_splits (household_id, shared_expense_id, user_id, share_amount) values
  ('49000000-0000-0000-0000-000000000001', '5e900000-0000-0000-0000-000000000002', :'alice', 120),
  ('49000000-0000-0000-0000-000000000001', '5e900000-0000-0000-0000-000000000002', :'bob',   180);
set constraints all immediate;
set constraints all deferred;
reset role;

-- Anonymous callers cannot use it at all.
select tests.login_anon();
select throws_ok($$ select public.delete_account_now() $$, '42501', null, 'anon cannot call delete_account_now');
reset role;

-- Alice deletes her account immediately.
select tests.login_as(:'alice');
select lives_ok($$ select public.delete_account_now() $$, 'signed-in user can delete their own account now');
set constraints all immediate;
set constraints all deferred;
reset role;

select is((select count(*)::int from auth.users where id = :'alice'), 0, 'auth user removed');
select is((select count(*)::int from public.profiles where id = :'alice'), 0, 'profile removed');
select is((select count(*)::int from public.accounts where user_id = :'alice'), 0, 'personal accounts removed');
select is((select count(*)::int from public.transactions where user_id = :'alice'), 0, 'personal transactions removed');
select is((select count(*)::int from public.households where id = '49000000-0000-0000-0000-000000000002'), 0,
          'household with nobody else left is deleted');
select is((select created_by from public.households where id = '49000000-0000-0000-0000-000000000001'), :'bob'::uuid,
          'shared household handed to the remaining member');
select is((select role::text from public.household_members where household_id = '49000000-0000-0000-0000-000000000001' and user_id = :'bob'),
          'admin', 'remaining member becomes admin');
select is((select count(*)::int from public.shared_expenses where id = '5e900000-0000-0000-0000-000000000001'), 0,
          'expense paid by the deleted user is removed');
select is((select share_amount from public.shared_expense_splits where shared_expense_id = '5e900000-0000-0000-0000-000000000002' and user_id = :'bob'),
          300.0000::numeric, 'deleted user''s share moves to the payer, so the expense still adds up');
select is((select created_by from public.shared_budgets where id = '5b900000-0000-0000-0000-000000000001'), :'bob'::uuid,
          'shared budget kept and handed over');
select is((select count(*)::int from public.household_invitations where invited_by = :'alice'), 0, 'pending invitations withdrawn');
select is((select count(*)::int from public.accounts where user_id = :'bob'), 1, 'other users'' data untouched');

select * from finish();
rollback;
