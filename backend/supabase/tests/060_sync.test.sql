-- Sync pull protocol (offline-sync-design §4): ordered cursor, tombstones,
-- per-scope isolation, household scope without private rows, paging.
begin;
select plan(12);

select tests.create_user('alice@example.com') as alice \gset
select tests.create_user('bob@example.com') as bob \gset
set constraints all immediate;   -- fire the commit-time sync triggers now
set constraints all deferred;

select tests.login_as(:'alice');
select (public.sync_pull(0, 1000) ->> 'next_cursor')::bigint as c0 \gset
select ok((select count(*) from jsonb_array_elements(public.sync_pull(0, 1000) -> 'changes') e
            where e ->> 'table' = 'categories') = 41, 'initial pull delivers signup data (categories)');

insert into public.accounts (id, name, type, currency_code) values ('a6000000-0000-0000-0000-000000000001', 'Wallet', 'cash', 'PKR');
set constraints all immediate; set constraints all deferred;
select results_eq(format($$ select e->>'table', (e->'row'->>'version')::int
                             from jsonb_array_elements(public.sync_pull(%s, 100) -> 'changes') e $$, :c0),
                  $$ values ('accounts', 1) $$, 'pull after cursor returns only the new change');
select (public.sync_pull(:c0, 100) ->> 'next_cursor')::bigint as c1 \gset
select ok(:c1 > :c0, 'cursor advances');
select is(jsonb_array_length(public.sync_pull(:c1, 100) -> 'changes'), 0, 'nothing new after the latest cursor');

update public.accounts set name = 'Pocket cash', version = 1 where id = 'a6000000-0000-0000-0000-000000000001';
update public.accounts set deleted_at = now(), version = 2 where id = 'a6000000-0000-0000-0000-000000000001';
set constraints all immediate; set constraints all deferred;
select results_eq(format($$ select (e->'row'->>'version')::int, (e->'row'->>'deleted_at') is not null
                             from jsonb_array_elements(public.sync_pull(%s, 100) -> 'changes') e $$, :c1),
                  $$ values (3, true) $$, 'multiple edits collapse to the latest row; deletion arrives as a tombstone');
select ok((select (s.seq) from public.sync_changes s where s.row_id = 'a6000000-0000-0000-0000-000000000001') > :c1,
          'edited row gets a newer sequence number');
select is((public.sync_pull(0, 5) ->> 'has_more')::boolean, true, 'paging: has_more when limit is reached');
select is(jsonb_array_length(public.sync_pull(0, 5) -> 'changes'), 5, 'paging: page size respected');

-- Household scope
insert into public.accounts (id, name, type, currency_code) values ('a6000000-0000-0000-0000-000000000002', 'Private', 'bank_current', 'PKR');
insert into public.transactions (account_id, kind, amount, currency_code, txn_date)
values ('a6000000-0000-0000-0000-000000000002', 'income', 1000, 'PKR', '2026-01-02');
insert into public.households (id, name) values ('40000000-0000-0000-0000-000000000006', 'Flat 6');
select public.create_household_invitation('40000000-0000-0000-0000-000000000006', 'bob@example.com') as tok \gset
reset role;
select tests.login_as(:'bob');
select public.accept_household_invitation(:'tok');
reset role;
select tests.login_as(:'alice');
insert into public.shared_expenses (household_id, paid_by, description, amount, currency_code, expense_date)
values ('40000000-0000-0000-0000-000000000006', :'alice', 'Internet', 6000, 'PKR', '2026-01-05');
set constraints all immediate; set constraints all deferred;
reset role;

select tests.login_as(:'bob');
select results_eq($$ select e->>'table' from jsonb_array_elements(
                        public.sync_pull(0, 100, '40000000-0000-0000-0000-000000000006') -> 'changes') e order by 1 $$,
                  $$ values ('household_invitations'), ('household_members'), ('household_members'), ('households'), ('shared_expenses') $$,
                  'household scope delivers shared rows only');
select is((select count(*)::int from jsonb_array_elements(public.sync_pull(0, 1000) -> 'changes') e
            where e->>'table' in ('transactions','accounts')), 0, 'bob''s own scope contains none of alice''s rows');
select ok(public.sync_pull(0, 1) -> 'households' ? '40000000-0000-0000-0000-000000000006', 'pull lists household scopes to follow');
reset role;
select tests.login_as(:'alice');
select ok(not exists (select 1 from public.sync_changes where scope_id = :'alice' and table_name = 'shared_expenses'),
          'shared rows are not in the private scope');
reset role;

select * from finish();
rollback;
