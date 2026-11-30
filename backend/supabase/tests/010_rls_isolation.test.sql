-- Per-user isolation: no read/write across users, no hard deletes, anon locked out,
-- server-only tables not writable, storage paths enforced.
begin;
select plan(16);

select tests.create_user('alice@example.com') as alice \gset
select tests.create_user('bob@example.com') as bob \gset

select tests.login_as(:'alice');
insert into public.accounts (id, name, type, currency_code, opening_balance)
values ('a0000000-0000-0000-0000-000000000001', 'Alice Bank', 'bank_current', 'PKR', 1000);
insert into public.transactions (id, account_id, kind, amount, currency_code, txn_date, category_id)
values ('70000000-0000-0000-0000-000000000001', 'a0000000-0000-0000-0000-000000000001', 'expense', 100, 'PKR', '2026-01-02',
        tests.category(:'alice', 'expense.food.groceries'));
reset role;

select tests.login_as(:'bob');
select is((select count(*)::int from public.accounts where user_id = :'alice'), 0, 'bob cannot see alice accounts');
select is((select count(*)::int from public.transactions), 0, 'bob cannot see alice transactions');
select is((select count(*)::int from public.account_balances), 0, 'balance view respects RLS');
select is((select count(*)::int from public.audit_logs where user_id = :'alice'), 0, 'bob cannot read alice audit log');

select is_empty($$ update public.transactions set notes = 'pwned' where id = '70000000-0000-0000-0000-000000000001' returning id $$,
                'bob cannot update alice transaction');
select throws_ok($$ insert into public.transactions (account_id, kind, amount, currency_code, txn_date)
                    values ('a0000000-0000-0000-0000-000000000001', 'income', 5, 'PKR', '2026-01-02') $$,
                 'PM404', 'account_not_found', 'bob cannot post into alice account');
select throws_ok(format($$ insert into public.accounts (user_id, name, type, currency_code) values (%L, 'x', 'cash', 'PKR') $$, :'alice'),
                 '42501', null, 'bob cannot create rows owned by alice');
select throws_ok(format($$ select public.sync_pull(0, 100, %L) $$, :'alice'),
                 'PM403', 'scope_not_accessible', 'bob cannot pull alice sync scope');
select throws_ok(format($$ insert into storage.objects (bucket_id, name) values ('receipts', %L) $$, :'alice' || '/r.jpg'),
                 '42501', null, 'bob cannot upload into alice receipt folder');
reset role;

select tests.login_as(:'alice');
select throws_ok($$ delete from public.transactions where id = '70000000-0000-0000-0000-000000000001' $$,
                 '42501', null, 'hard delete is not permitted (soft delete only)');
select throws_ok($$ insert into public.audit_logs (action) values ('INSERT') $$, '42501', null, 'audit log is not client-writable');
select throws_ok($$ update public.profiles set deletion_scheduled_for = now() $$, '42501', null,
                 'deletion bookkeeping is not directly writable');
select throws_ok($$ insert into public.exchange_rates (base_currency, quote_currency, rate, rate_date) values ('USD','PKR',1,'2026-01-01') $$,
                 '42501', null, 'exchange rates are not client-writable');
select lives_ok(format($$ insert into storage.objects (bucket_id, name) values ('receipts', %L) $$, :'alice' || '/r.jpg'),
                'alice can upload into her own folder');
reset role;

select tests.login_anon();
select throws_ok($$ select count(*) from public.transactions $$, '42501', null, 'anon cannot query transactions');
select lives_ok($$ select count(*) from public.currencies $$, 'anon can read currencies');
reset role;

select * from finish();
rollback;
