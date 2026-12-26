-- Migration 2700: faster sign-up and indexes, admin switches apply to the Android app only.
begin;
select plan(20);

select ok(public.app_schema_version() >= 2700, 'schema version is 2700 or later');

-- Which app sent the request
select set_config('request.headers', '', true);
select is(private.request_platform(), null, 'no headers: platform unknown');
select set_config('request.headers', '{"x-pm-platform":"Android"}', true);
select is(private.request_platform(), 'android', 'Android header is read (any letter case)');
select set_config('request.headers', '{"x-pm-platform":"ios"}', true);
select is(private.request_platform(), 'ios', 'iOS header is read');
select set_config('request.headers', 'not json', true);
select is(private.request_platform(), null, 'a broken header value is ignored');

select tests.create_user('owner@example.com', '{"display_name":"Owner"}') as owner \gset
select tests.create_user('webby@example.com', '{"display_name":"Web user"}') as webby \gset
select private.grant_platform_admin('owner@example.com', 'owner');

-- Default categories are created the same way as before
select is((select count(*)::int from public.categories where user_id = :'webby' and deleted_at is null),
          (select count(*)::int from public.categories where user_id = :'owner' and deleted_at is null),
          'every new user gets the same default categories');
select ok((select count(*) from public.categories where user_id = :'webby' and system_key like 'expense.%.%') > 0,
          'default subcategories exist');
select is((select count(*)::int from public.categories where user_id = :'webby' and system_key like '%.%.%' and parent_id is null), 0,
          'every default subcategory is linked to its parent');
select is((select count(*)::int from public.categories c join public.categories p on p.id = c.parent_id
            where c.user_id = :'webby' and p.system_key <> split_part(c.system_key, '.', 1) || '.' || split_part(c.system_key, '.', 2)), 0,
          'each subcategory sits under the right parent');

-- Time zone check still works
select throws_ok(format($$ update public.profiles set timezone = 'Mars/Olympus' where id = %L $$, :'webby'),
                 'PM422', 'invalid_timezone', 'an unknown time zone is refused');
select lives_ok(format($$ update public.profiles set timezone = 'Asia/Tokyo' where id = %L $$, :'webby'),
                'a valid time zone is accepted');
select lives_ok(format($$ update public.profiles set display_name = 'Web' where id = %L $$, :'webby'),
                'saving a profile without changing the time zone works');

-- Owner switches Budgets off for everyone
select tests.login_as(:'owner');
select public.admin_set_feature_global('budgets', false);
reset role;

select tests.login_as(:'webby');
select set_config('request.headers', '', true);
select lives_ok($$ insert into public.budgets (name, start_date, currency_code, total_limit)
                   values ('Web budget', '2026-12-01', 'PKR', 5000) $$,
                'web and iOS (no Android header) are not affected by the switch');
select set_config('request.headers', '{"x-pm-platform":"ios"}', true);
select lives_ok($$ insert into public.budgets (name, start_date, currency_code, total_limit)
                   values ('iOS budget', '2026-12-01', 'PKR', 5000) $$,
                'the iOS app is not affected by the switch');
select set_config('request.headers', '{"x-pm-platform":"android"}', true);
select throws_ok($$ insert into public.budgets (name, start_date, currency_code, total_limit)
                    values ('Android budget', '2026-12-01', 'PKR', 5000) $$,
                 'P0001', 'feature_disabled', 'the Android app is refused while Budgets is off');
select set_config('request.headers', '', true);
reset role;

-- Sign-ups closed: only Android sign-ups are refused
update private.app_settings set value = 'false'::jsonb where key = 'signups_open';
select lives_ok($$ select tests.create_user('web-late@example.com') $$, 'a web or iOS sign-up still works');
select throws_ok($$ select tests.create_user('android-late@example.com', '{"platform":"android"}') $$,
                 '42501', 'signups_closed', 'an Android sign-up is refused');
update private.app_settings set value = 'true'::jsonb where key = 'signups_open';

-- Indexes
select ok(to_regclass('public.transactions_user_category_date_idx') is not null, 'transactions by user, category and date');
select ok(to_regclass('public.bills_user_id_idx') is not null and to_regclass('public.savings_goals_user_id_idx') is not null
          and to_regclass('public.recurring_rules_user_id_idx') is not null and to_regclass('public.subscriptions_user_id_idx') is not null,
          'per-user indexes on bills, goals, recurring rules and subscriptions');
select is((select count(*)::int
             from pg_constraint c join pg_attribute a on a.attrelid = c.conrelid and a.attnum = c.conkey[1]
             join pg_class cl on cl.oid = c.confrelid
            where c.contype = 'f' and c.connamespace = 'public'::regnamespace and cl.relname <> 'currencies'
              and not exists (select 1 from pg_index i where i.indrelid = c.conrelid and i.indkey[0] = c.conkey[1])), 0,
          'every foreign key (except currency codes) has an index');

select * from finish();
rollback;
