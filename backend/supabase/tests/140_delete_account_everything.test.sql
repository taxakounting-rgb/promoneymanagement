-- Deleting an account erases everything of the user, including the rows the
-- cascade does not reach (audit history, sync log, files); the 30-day deletion
-- really happens once its date has passed (migration 2300).
begin;
select plan(16);

select tests.create_user('alice@example.com') as alice \gset
select tests.create_user('bob@example.com') as bob \gset
select tests.create_user('dave@example.com') as dave \gset

select ok(public.app_schema_version() >= 2300, 'schema version is 2300 or later');

-- Alice: an account, transactions, a debt with a payment, a committee, a household shared with Bob.
select tests.login_as(:'alice');
insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date)
values ('a1400000-0000-0000-0000-000000000001', 'Alice bank', 'bank_current', 'PKR', 50000, '2026-01-01');
insert into public.transactions (account_id, kind, amount, currency_code, txn_date, description)
values ('a1400000-0000-0000-0000-000000000001', 'expense', 700, 'PKR', '2026-02-01', 'Lunch');
update public.accounts set name = 'Alice main bank' where id = 'a1400000-0000-0000-0000-000000000001';
select public.create_debt('d1400000-0000-0000-0000-000000000001', 'borrowed', 'friend', 'Ali', null, 'PKR', 10000, '2026-02-01', null,
                          'none', null, null, null, 'a1400000-0000-0000-0000-000000000001', null, true);
select public.record_debt_payment(gen_random_uuid(), 'd1400000-0000-0000-0000-000000000001', 2000, '2026-03-01', 'a1400000-0000-0000-0000-000000000001');
select public.create_committee('c1400000-0000-0000-0000-000000000001', 'BC', 'PKR', 1000, 5, 'monthly', '2026-01-05', 2);
insert into public.households (id, name) values ('41400000-0000-0000-0000-000000000001', 'Home');
select public.create_household_invitation('41400000-0000-0000-0000-000000000001', 'bob@example.com', 'member') as tok \gset
reset role;
select tests.login_as(:'bob');
select public.accept_household_invitation(:'tok');
insert into public.accounts (id, name, type, currency_code) values ('a1400000-0000-0000-0000-000000000002', 'Bob cash', 'cash', 'PKR');
reset role;

-- A receipt photo in Alice's folder.
insert into storage.objects (bucket_id, name) values ('receipts', :'alice' || '/r1.jpg');
set constraints all immediate;
set constraints all deferred;
select ok((select count(*) from public.audit_logs where user_id = :'alice') > 0, 'Alice has audit history before deleting');
select ok((select count(*) from public.sync_changes where scope_id = :'alice') > 0, 'and a sync log');

-- Owners may delete their own files, not other people's.
select tests.login_as(:'bob');
select is((select count(*)::int from storage.objects where bucket_id = 'receipts'), 0, 'Bob cannot see Alice''s receipt');
delete from storage.objects where name = :'alice' || '/r1.jpg';
reset role;
select is((select count(*)::int from storage.objects where name = :'alice' || '/r1.jpg'), 1, 'so he cannot delete it');

select tests.login_as(:'alice');
select lives_ok($$ select public.delete_account_now() $$, 'Alice deletes her account now');
set constraints all immediate;
set constraints all deferred;
reset role;

select is((select count(*)::int from auth.users where id = :'alice'), 0, 'login removed');
select is((select count(*)::int from public.accounts where user_id = :'alice') + (select count(*)::int from public.transactions where user_id = :'alice')
          + (select count(*)::int from public.debts where user_id = :'alice') + (select count(*)::int from public.committees where user_id = :'alice'),
          0, 'accounts, transactions, debts and committees removed');
select is((select count(*)::int from public.audit_logs where user_id = :'alice'), 0, 'her audit history (copies of her records) is removed');
select is((select count(*)::int from public.audit_logs where actor_id = :'alice'), 0, 'her id is cleared from other members'' history');
select is((select count(*)::int from public.sync_changes where scope_id = :'alice'), 0, 'her sync log is removed');
select is((select count(*)::int from storage.objects where (storage.foldername(name))[1] = :'alice'), 0, 'her files are removed');
select is((select count(*)::int from public.accounts where user_id = :'bob'), 1, 'Bob''s data is untouched');

-- Dave asked for deletion in 30 days; the date has passed.
select tests.login_as(:'dave');
select public.request_account_deletion();
select is(public.process_due_account_deletions(), false, 'nothing happens before the date');
reset role;
update public.profiles set deletion_scheduled_for = now() - interval '1 day' where id = :'dave';
select tests.login_as(:'dave');
select is(public.process_due_account_deletions(), true, 'after the date the account is erased');
reset role;
select is((select count(*)::int from auth.users where id = :'dave'), 0, 'Dave is gone');

select * from finish();
rollback;
