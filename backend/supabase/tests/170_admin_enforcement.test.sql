-- Admin enforcement (migration 2600): a switched-off feature is refused by the database,
-- onboarding still works, admin tools (revenue, usage, notes, bulk, exports, sorting) behave.
begin;
select plan(53);
-- These requests come from the Android app (admin switches apply to Android only since 2700).
select set_config('request.headers', '{"x-pm-platform":"android"}', true);

select tests.create_user('owner@example.com', '{"display_name":"Owner"}') as owner \gset
select tests.create_user('support@example.com', '{"display_name":"Support"}') as support \gset
select tests.create_user('alice@example.com', '{"display_name":"Alice"}') as alice \gset
select tests.create_user('bob@example.com', '{"display_name":"Bob"}') as bob \gset
select tests.create_user('carol@example.com', '{"display_name":"Carol"}') as carol \gset

select ok(public.app_schema_version() >= 2600, 'schema version is 2600 or later');
select private.grant_platform_admin('owner@example.com', 'owner');
select private.grant_platform_admin('support@example.com', 'support');
select id as pro from private.app_plans where code = 'pro' \gset
update private.app_plans set price = 1500 where code = 'pro';

-- Everything on: a normal user can create a budget and a savings goal.
select tests.login_as(:'alice');
select lives_ok($$ insert into public.budgets (name, start_date, currency_code, total_limit)
                   values ('Food', '2026-12-01', 'PKR', 20000) $$, 'budget allowed while the feature is on');
select lives_ok($$ insert into public.savings_goals (name, currency_code, target_amount)
                   values ('Car', 'PKR', 500000) $$, 'goal allowed while the feature is on');
reset role;

-- Owner switches Budgets off for everyone.
select tests.login_as(:'owner');
select public.admin_set_feature_global('budgets', false);
reset role;

select tests.login_as(:'alice');
select throws_ok($$ insert into public.budgets (name, start_date, currency_code, total_limit)
                    values ('Fuel', '2026-12-01', 'PKR', 8000) $$,
                 'P0001', 'feature_disabled', 'a new budget is refused once Budgets is off');
select lives_ok($$ insert into public.budgets (id, name, start_date, currency_code, total_limit)
                   select id, name, start_date, currency_code, total_limit from public.budgets where name = 'Food'
                   on conflict (id) do nothing $$,
                'a replayed create of an existing budget is ignored, not refused');
select lives_ok($$ update public.budgets set name = 'Groceries' where name = 'Food' $$,
                'an existing budget can still be edited');
select is((select count(*)::int from public.budgets where deleted_at is null), 1, 'existing budget is still readable');
select lives_ok($$ update public.budgets set deleted_at = now() where name = 'Groceries' $$,
                'an existing budget can still be deleted');
select lives_ok($$ insert into public.savings_goals (name, currency_code, target_amount)
                   values ('House', 'PKR', 900000) $$, 'other features are not affected');
reset role;

-- A personal override switches it back on for one user only.
select tests.login_as(:'owner');
select public.admin_set_user_feature(:'bob', 'budgets', true, 'beta tester', null);
reset role;
select tests.login_as(:'bob');
select lives_ok($$ insert into public.budgets (name, start_date, currency_code, total_limit)
                   values ('Bob budget', '2026-12-01', 'PKR', 5000) $$, 'a user override wins over the global switch');
reset role;
select tests.login_as(:'alice');
select throws_ok($$ insert into public.budgets (name, start_date, currency_code, total_limit)
                    values ('Still no', '2026-12-01', 'PKR', 8000) $$,
                 'P0001', 'feature_disabled', 'other users still cannot');
reset role;

-- Plan-level switch: Pro has Savings goals off; a Pro user is refused, a free user is not.
select tests.login_as(:'owner');
select public.admin_set_plan_feature(:'pro'::uuid, 'goals', false);
select public.admin_set_user_plan(:'carol', :'pro'::uuid, 'active', now() + interval '30 days', 'paid');
reset role;
select tests.login_as(:'carol');
select throws_ok($$ insert into public.savings_goals (name, currency_code, target_amount)
                    values ('Trip', 'PKR', 100000) $$,
                 'P0001', 'feature_disabled', 'the plan decides when there is no override');
reset role;
select tests.login_as(:'alice');
select lives_ok($$ insert into public.savings_goals (name, currency_code, target_amount)
                   values ('Trip', 'PKR', 100000) $$, 'users on another plan are not affected');
reset role;

-- Bills: a bill rule (recurring_rules) is refused too, but a plain recurring transaction is not.
select tests.login_as(:'owner');
select public.admin_set_feature_global('bills', false);
reset role;
select tests.login_as(:'alice');
select throws_ok($$ insert into public.recurring_rules (name, rule_type, frequency, start_date)
                    values ('Electricity', 'reminder', 'monthly', '2026-12-10') $$,
                 'P0001', 'feature_disabled', 'a bill reminder rule is refused while Bills is off');
select lives_ok($$ insert into public.recurring_rules (name, rule_type, frequency, start_date, kind, amount, currency_code)
                   values ('Pocket money', 'transaction', 'monthly', '2026-12-10', 'expense', 100, 'PKR') $$,
                'a plain recurring transaction is not a bill');
reset role;

-- Scheduled jobs and the SQL Editor (no signed-in user) are never blocked.
select set_config('request.jwt.claims', '', true);
select lives_ok($$ insert into public.budgets (user_id, name, start_date, currency_code, total_limit)
                   values ('$$ || :'alice' || $$', 'Job budget', '2026-12-01', 'PKR', 100) $$,
                'inserts without a signed-in user are not gated');

-- Onboarding with a monthly budget still completes while Budgets is off (the budget is skipped).
select tests.create_user('dana@example.com', '{"display_name":"Dana"}') as dana \gset
select tests.login_as(:'dana');
select is((public.complete_onboarding('PKR', 'Wallet', 'cash', 1000, 30000) ->> 'already_completed'), 'false',
          'onboarding completes while Budgets is off');
select is((select count(*)::int from public.budgets), 0, 'the onboarding budget was skipped, not failed');
select is((select count(*)::int from public.accounts), 1, 'the first account was still created');
reset role;

-- Back on: everything works again.
select tests.login_as(:'owner');
select public.admin_set_feature_global('budgets', true);
reset role;
select tests.login_as(:'alice');
select lives_ok($$ insert into public.budgets (name, start_date, currency_code, total_limit)
                   values ('Fuel', '2026-12-01', 'PKR', 8000) $$, 'switching the feature back on allows new rows again');
reset role;

-- Users list: sorting, new filters, export needs admin.
select tests.login_as(:'owner');
select is((public.admin_list_users(p_sort := 'email', p_limit := 1)->'rows'->0->>'email'), 'alice@example.com',
          'sort by email');
select is((public.admin_list_users(p_sort := 'oldest', p_limit := 1)->'rows'->0->>'email'), 'owner@example.com',
          'sort oldest first');
select is((public.admin_list_users(p_filter := 'paid')->>'total')::int, 1, 'paid filter finds the Pro user');
select is((public.admin_list_users(p_filter := 'paid')->'rows'->0->>'email'), 'carol@example.com', 'it is Carol');
select is((public.admin_list_users(p_filter := 'admins')->>'total')::int, 2, 'admins filter');
select is((public.admin_export_users()->>'total')::int, 6, 'export returns every user');
reset role;
select is((select count(*)::int from private.admin_audit_log where action = 'export_users'), 1, 'export is logged');
select tests.login_as(:'owner');

-- Stats: paying users, plan counts, recent sign-ups.
select is((public.admin_stats()->>'paying')::int, 1, 'one paying user');
select is((public.admin_stats()->>'users_total')::int, 6, 'six users');
select is(jsonb_array_length(public.admin_stats()->'recent_signups'), 5, 'five most recent sign-ups');
select is(jsonb_array_length(public.admin_stats()->'signups_by_day'), 30, 'thirty days of sign-ups');

-- Revenue: one paid and one refunded payment.
select public.admin_record_payment(:'carol', :'pro'::uuid, 1500, 'PKR', 'jazzcash', 'paid', 'TX1', now(), null, null, '', false);
select public.admin_record_payment(:'carol', :'pro'::uuid, 1500, 'PKR', 'cash', 'refunded', 'TX2', now(), null, null, '', false);
select is((public.admin_revenue(12)->'totals'->0->>'amount'), '1500.00', 'revenue counts paid payments only');
select is((public.admin_revenue(12)->'totals'->0->>'refunded'), '1500.00', 'refunds are shown separately');
select is((public.admin_revenue(12)->'mrr'->0->>'amount'), '1500.00', 'monthly recurring revenue from the Pro plan');
select is((public.admin_revenue(12)->>'paying_users')::int, 1, 'paying users');
select is(jsonb_array_length(public.admin_export_payments()), 2, 'payments export');

-- Feature usage.
select is((select (x->>'users_with_data')::int from jsonb_array_elements(public.admin_feature_usage()) x
            where x->>'key' = 'budgets'), 2, 'two users have budgets');
select is((select (x->>'overrides_on')::int from jsonb_array_elements(public.admin_feature_usage()) x
            where x->>'key' = 'budgets'), 1, 'one personal override switches Budgets on');
select is(jsonb_array_length(public.admin_feature_overrides('budgets')), 1, 'override list');

-- Notes and user detail.
select public.admin_add_user_note(:'alice', 'Called about a refund') as note \gset
select is(jsonb_array_length(public.admin_get_user(:'alice')->'notes'), 1, 'note is shown on the user');
select is((public.admin_get_user(:'alice')->'counts'->>'goals')::int, 3, 'user detail counts goals');
select ok(jsonb_typeof(public.admin_get_user(:'alice')->'devices') = 'array', 'user detail lists devices');
select throws_ok($$ select public.admin_add_user_note('$$ || :'alice' || $$', '   ') $$, '22023', 'note_empty',
                 'an empty note is refused');
reset role;

-- Support staff: may add notes and read revenue, may not export or bulk-ban, may not delete others' notes.
select tests.login_as(:'support');
select lives_ok($$ select public.admin_add_user_note('$$ || :'alice' || $$', 'Support note') $$, 'support can add a note');
select throws_ok($$ select public.admin_delete_user_note('$$ || :'note' || $$') $$, '42501', 'not_admin',
                 'support cannot delete someone else''s note');
select throws_ok($$ select public.admin_export_users() $$, '42501', 'not_admin', 'support cannot export users');
select throws_ok($$ select public.admin_bulk_action(array['$$ || :'alice' || $$'::uuid], 'ban',
                                                    '{"until":"2030-01-01T00:00:00Z"}') $$,
                 '42501', 'not_admin', 'support cannot bulk-block');
select lives_ok($$ select public.admin_revenue() $$, 'support can read revenue');
reset role;

-- Bulk: block two users (one is the owner, which fails on its own), then unblock.
select tests.login_as(:'owner');
select is((public.admin_bulk_action(array[:'alice'::uuid, :'bob'::uuid, :'owner'::uuid], 'ban',
                                    '{"until":"2030-01-01T00:00:00Z","reason":"test"}')->>'done')::int, 2,
          'bulk block handles each user on its own');
reset role;
select is((select count(*)::int from auth.users where banned_until > now()), 2, 'two users blocked');
select tests.login_as(:'owner');
select is(jsonb_array_length(public.admin_bulk_action(array[:'alice'::uuid, :'bob'::uuid], 'unban')->'failed'), 0,
          'bulk unblock');
select throws_ok($$ select public.admin_bulk_action(array[]::uuid[], 'unban') $$, '22023', 'no_users_selected',
                 'an empty selection is refused');
select is((public.admin_bulk_action(array[:'alice'::uuid, :'bob'::uuid], 'set_plan',
                                    jsonb_build_object('plan_id', :'pro'))->>'done')::int, 2, 'bulk plan change');
reset role;

select * from finish();
rollback;
