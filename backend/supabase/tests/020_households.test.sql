-- Family sharing: roles, invitations, and above all PRIVACY — household
-- membership must never expose a member's private transactions.
begin;
select plan(16);

select tests.create_user('alice@example.com') as alice \gset
select tests.create_user('bob@example.com') as bob \gset
select tests.create_user('carol@example.com') as carol \gset
select tests.create_user('mallory@example.com') as mallory \gset

-- Alice: private account + transaction, and a household.
select tests.login_as(:'alice');
insert into public.accounts (id, name, type, currency_code) values ('a1000000-0000-0000-0000-000000000001', 'Alice private', 'bank_current', 'PKR');
insert into public.transactions (id, account_id, kind, amount, currency_code, txn_date, description)
values ('71000000-0000-0000-0000-000000000001', 'a1000000-0000-0000-0000-000000000001', 'expense', 4500, 'PKR', '2026-01-03', 'Groceries — private note');
insert into public.households (id, name) values ('40000000-0000-0000-0000-000000000001', 'Khan family');
select is((select role::text from public.household_members where household_id = '40000000-0000-0000-0000-000000000001' and user_id = :'alice'),
          'admin', 'creator becomes admin');
select public.create_household_invitation('40000000-0000-0000-0000-000000000001', 'bob@example.com', 'member') as bob_token \gset
select public.create_household_invitation('40000000-0000-0000-0000-000000000001', 'carol@example.com', 'viewer') as carol_token \gset
select is((select count(*)::int from public.household_invitations where token_hash in (:'bob_token', :'carol_token')), 0,
          'plaintext invitation tokens are never stored');
reset role;

select tests.login_as(:'mallory');
select throws_ok(format($$ select public.accept_household_invitation(%L) $$, :'bob_token'),
                 'PM403', 'invitation_email_mismatch', 'another user cannot accept someone else''s invitation');
select throws_ok($$ select public.create_household_invitation('40000000-0000-0000-0000-000000000001', 'm@x.io', 'admin') $$,
                 'PM403', 'household_permission_denied', 'non-member cannot invite');
reset role;

select tests.login_as(:'bob');
select is(public.accept_household_invitation(:'bob_token'), '40000000-0000-0000-0000-000000000001'::uuid, 'bob accepts invitation');
reset role;
select tests.login_as(:'carol');
select lives_ok(format($$ select public.accept_household_invitation(%L) $$, :'carol_token'), 'carol accepts as viewer');
reset role;

-- Alice shares the grocery bill (a copy of the facts, linked to her private txn).
select tests.login_as(:'alice');
insert into public.shared_expenses (id, household_id, paid_by, description, amount, currency_code, expense_date, source_transaction_id)
values ('5e000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', :'alice', 'Groceries', 4500, 'PKR',
        '2026-01-03', '71000000-0000-0000-0000-000000000001');
insert into public.shared_expense_splits (household_id, shared_expense_id, user_id, share_amount) values
  ('40000000-0000-0000-0000-000000000001', '5e000000-0000-0000-0000-000000000001', :'alice', 2250),
  ('40000000-0000-0000-0000-000000000001', '5e000000-0000-0000-0000-000000000001', :'bob',   2250);
set constraints all immediate;
set constraints all deferred;
reset role;

select tests.login_as(:'bob');
select is((select count(*)::int from public.shared_expenses), 1, 'member sees shared expense');
select is((select count(*)::int from public.transactions where id = '71000000-0000-0000-0000-000000000001'), 0,
          'member cannot read the payer''s private source transaction');
select is((select count(*)::int from public.accounts), 0, 'member cannot see other members'' accounts');
select throws_ok($$ insert into public.shared_expenses (household_id, paid_by, description, amount, currency_code, expense_date, source_transaction_id)
                    values ('40000000-0000-0000-0000-000000000001', auth.uid(), 'x', 1, 'PKR', '2026-01-03', '71000000-0000-0000-0000-000000000001') $$,
                 '23503', null, 'member cannot link someone else''s transaction as source');
select lives_ok($$ insert into public.shared_expenses (household_id, paid_by, description, amount, currency_code, expense_date)
                   values ('40000000-0000-0000-0000-000000000001', auth.uid(), 'Electricity', 9000, 'PKR', '2026-01-05') $$,
                'member can add a shared expense');
select throws_ok($$ update public.household_members set role = 'admin' where user_id = auth.uid() $$,
                 'PM403', 'household_permission_denied', 'member cannot promote themself');
reset role;

select tests.login_as(:'carol');
select throws_ok($$ insert into public.shared_expenses (household_id, paid_by, description, amount, currency_code, expense_date)
                    values ('40000000-0000-0000-0000-000000000001', auth.uid(), 'x', 1, 'PKR', '2026-01-05') $$,
                 '42501', null, 'viewer cannot add shared expenses');
reset role;

select tests.login_as(:'alice');
select throws_ok($$ update public.household_members set status = 'left' where user_id = auth.uid() $$,
                 'PM409', 'last_admin_cannot_leave', 'last admin cannot leave');
insert into public.shared_expenses (id, household_id, paid_by, description, amount, currency_code, expense_date)
values ('5e000000-0000-0000-0000-000000000002', '40000000-0000-0000-0000-000000000001', :'alice', 'Rent', 60000, 'PKR', '2026-01-01');
insert into public.shared_expense_splits (household_id, shared_expense_id, user_id, share_amount)
values ('40000000-0000-0000-0000-000000000001', '5e000000-0000-0000-0000-000000000002', :'bob', 100);
select throws_ok($$ set constraints all immediate $$, 'PM422', 'split_total_mismatch', 'splits must add up to the expense');
-- Removal revokes access.
update public.household_members set status = 'removed' where user_id = :'bob';
reset role;
select tests.login_as(:'bob');
select is((select count(*)::int from public.shared_expenses), 0, 'removed member loses access to household data');
reset role;

select * from finish();
rollback;
