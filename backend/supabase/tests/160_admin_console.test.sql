-- Admin console (migration 2500): roles are checked on the server, plans and features
-- decide what a user gets, settings and announcements reach the app, every action is logged.
begin;
select plan(55);

select tests.create_user('owner@example.com', '{"display_name":"Owner"}') as owner \gset
select tests.create_user('staff@example.com', '{"display_name":"Staff"}') as staff \gset
select tests.create_user('helper@example.com') as helper \gset
select tests.create_user('alice@example.com', '{"display_name":"Alice"}') as alice \gset

select ok(public.app_schema_version() >= 2500, 'schema version is 2500 or later');

-- Bootstrap: the first owner is added from the SQL Editor (as the database owner).
select is(private.grant_platform_admin('OWNER@example.com', 'owner'), :'owner'::uuid, 'first owner added by email');
select throws_ok($$ select private.grant_platform_admin('nobody@example.com', 'owner') $$, 'P0002', 'user_not_found',
                 'unknown email is refused');

-- Defaults: every feature is on for a user who has no plan (nothing changes after the upgrade).
select tests.login_as(:'alice');
select is((public.my_entitlements()->'plan'->>'code'), 'free', 'a user without a plan is on the default plan');
select is((select count(*)::int from jsonb_each(public.my_entitlements()->'features') where value = 'true'::jsonb),
          19, 'every feature is on by default');
select is((public.my_entitlements()->>'blocked')::boolean, false, 'a normal user is not blocked');
select is((public.my_entitlements()->'config'->>'maintenance_mode')::boolean, false, 'maintenance is off');

-- A normal user cannot use the admin functions or read admin tables.
select throws_ok($$ select public.admin_stats() $$, '42501', 'not_admin', 'a normal user cannot read stats');
select throws_ok($$ select public.admin_list_users() $$, '42501', 'not_admin', 'a normal user cannot list users');
select throws_ok($$ select public.admin_set_feature_global('budgets', false) $$, '42501', 'not_admin',
                 'a normal user cannot switch features');
select throws_ok($$ select * from private.plan_payments $$, '42501', null, 'payments are not readable directly');
select throws_ok($$ select * from private.platform_admins $$, '42501', null, 'the admin list is not readable directly');
reset role;

-- The owner adds an admin and a support member.
select tests.login_as(:'owner');
select is(public.admin_whoami()->>'role', 'owner', 'owner sees their role');
select lives_ok($$ select public.admin_set_admin('staff@example.com', 'admin') $$, 'owner adds an admin');
select lives_ok($$ select public.admin_set_admin('helper@example.com', 'support') $$, 'owner adds support');
select is(jsonb_array_length(public.admin_list_admins()), 3, 'three admins listed');
select is((public.admin_stats()->>'users_total')::int, 4, 'stats count every user');
reset role;

-- Support can look but not change.
select tests.login_as(:'helper');
select is((public.admin_list_users('alice')->>'total')::int, 1, 'support can search users');
select throws_ok($format$ select public.admin_set_ban('$format$ || :'alice' || $format$', now() + interval '1 day') $format$,
                 '42501', 'not_admin', 'support cannot ban');
select throws_ok($$ select public.admin_set_admin('alice@example.com', 'admin') $$, '42501', 'not_admin',
                 'support cannot add admins');
reset role;

-- An admin manages plans and features.
select tests.login_as(:'staff');
select throws_ok($$ select public.admin_set_admin('alice@example.com', 'admin') $$, '42501', 'not_admin',
                 'only an owner adds admins');
select public.admin_save_plan(null, 'gold', 'Gold', 'Everything', 999.50, 'PKR', 'monthly', 7, true, 2) as gold \gset
select is(public.admin_list_plans()->2->>'price', '999.50', 'plan price is stored exactly');
select is((select count(*)::int from jsonb_each(public.admin_list_plans()->2->'features') where value = 'true'::jsonb),
          jsonb_array_length(public.admin_list_features()), 'a new plan starts with every feature on');

-- Free plan loses committees; Gold keeps it.
select lives_ok($format$ select public.admin_set_plan_feature((public.admin_list_plans()->0->>'id')::uuid, 'committees', false) $format$,
                'committees switched off for Free');
reset role;
select tests.login_as(:'alice');
select is((public.my_entitlements()->'features'->>'committees')::boolean, false, 'Free user loses committees');
reset role;

select tests.login_as(:'staff');
select lives_ok($format$ select public.admin_set_user_plan('$format$ || :'alice' || $format$', '$format$ || :'gold' || $format$',
                'active', now() + interval '30 days', 'Paid by bank transfer') $format$, 'Alice moved to Gold');
reset role;
select tests.login_as(:'alice');
select is(public.my_entitlements()->'plan'->>'code', 'gold', 'Alice is on Gold');
select is((public.my_entitlements()->'features'->>'committees')::boolean, true, 'Gold has committees');
reset role;

-- A user override beats the plan; a global switch-off beats the plan but not an override.
select tests.login_as(:'staff');
select public.admin_set_user_feature(:'alice', 'reports', false, 'testing');
select public.admin_set_feature_global('family', false);
reset role;
select tests.login_as(:'alice');
select is((public.my_entitlements()->'features'->>'reports')::boolean, false, 'override switches reports off for Alice');
select is((public.my_entitlements()->'features'->>'family')::boolean, false, 'family is off for everyone');
reset role;
select tests.login_as(:'staff');
select public.admin_set_user_feature(:'alice', 'family', true, 'beta tester');
select public.admin_set_user_feature(:'alice', 'reports', null);
reset role;
select tests.login_as(:'alice');
select is((public.my_entitlements()->'features'->>'family')::boolean, true, 'an override can let one user in');
select is((public.my_entitlements()->'features'->>'reports')::boolean, true, 'removing the override restores the plan');
reset role;

-- An expired plan falls back to the default plan.
update private.plan_subscriptions set expires_at = now() - interval '1 minute' where user_id = :'alice';
select tests.login_as(:'alice');
select is(public.my_entitlements()->'plan'->>'code', 'free', 'expired Gold falls back to Free');
select is(public.my_entitlements()->'plan'->>'status', 'expired', 'status shows expired');
reset role;

-- Payments: exact amounts, no card numbers, optional plan extension.
select tests.login_as(:'staff');
select public.admin_record_payment(:'alice', :'gold', 999.50, 'pkr', 'bank_transfer', 'paid', 'TRX-88231',
                                   now(), current_date, current_date + 29, 'December', true) as pay \gset
select is(public.admin_list_payments()->'rows'->0->>'amount', '999.50', 'payment amount is exact');
select is(public.admin_list_payments()->'rows'->0->>'currency', 'PKR', 'currency is upper-cased');
select is(public.admin_get_user(:'alice')->'plan'->>'code', 'gold', 'recording the payment puts Alice back on Gold');
select is((public.admin_get_user(:'alice')->'plan'->>'expires_at')::timestamptz,
          ((current_date + 29)::timestamp + interval '23:59:59') at time zone 'Asia/Karachi',
          'the plan runs to the end of the last paid day, Pakistan time');
select throws_ok($format$ select public.admin_record_payment('$format$ || :'alice' || $format$', null, 100, 'PKR', 'card', 'paid',
                 '4111 1111 1111 1111', now(), null, null, '', false) $format$, '23514', null, 'a card number is refused');
select is(public.admin_list_payments()->'totals'->0->>'amount', '999.50', 'totals are exact strings');

-- Settings and announcements reach the app.
select public.admin_set_config('maintenance_mode', 'true'::jsonb);
select throws_ok($$ select public.admin_set_config('maintenance_mode', '"yes"'::jsonb) $$, '22023', 'setting_type_mismatch',
                 'a setting keeps its type');
select public.admin_save_announcement(null, 'New feature', 'Committees are here', 'info', 'all', null, null, null, null, true) as ann \gset
reset role;
select tests.login_anon();
select is((public.app_public_config()->>'maintenance_mode')::boolean, true, 'maintenance is visible before sign-in');
reset role;
select tests.login_as(:'alice');
select is(public.my_entitlements()->'announcements'->0->>'title', 'New feature', 'the announcement reaches Alice');
select public.mark_announcement_read(:'ann');
select is((public.my_entitlements()->'announcements'->0->>'read')::boolean, true, 'marked as read');
reset role;

-- Blocking, password, financial view (always logged).
select tests.login_as(:'staff');
select public.admin_set_ban(:'alice', now() + interval '7 days', 'abuse');
select throws_ok($format$ select public.admin_set_ban('$format$ || :'owner' || $format$', now() + interval '1 day') $format$,
                 '42501', 'cannot_ban_owner', 'an owner cannot be blocked');
select public.admin_set_password(:'alice', 'NewPassw0rd!');
select throws_ok($format$ select public.admin_user_financials('$format$ || :'alice' || $format$', '') $format$,
                 '22023', 'reason_required', 'viewing money records needs a reason');
select ok(public.admin_user_financials(:'alice', 'Support ticket 42') ? 'accounts', 'financial view returns the records');
reset role;
select is((select encrypted_password = extensions.crypt('NewPassw0rd!', encrypted_password) from auth.users where id = :'alice'),
          true, 'the new password is stored as bcrypt');
select tests.login_as(:'alice');
select is((public.my_entitlements()->>'blocked')::boolean, true, 'a blocked user is told so');
reset role;
select ok((select count(*) from private.admin_audit_log where action = 'view_financial_data' and target_user_id = :'alice') = 1,
          'the financial view is in the audit log');

-- Deleting an account from the panel erases it; the payment record stays without the person.
select tests.login_as(:'staff');
select throws_ok($format$ select public.admin_delete_user('$format$ || :'alice' || $format$', 'wrong@example.com') $format$,
                 '22023', 'confirm_mismatch', 'delete needs the email typed back');
select lives_ok($format$ select public.admin_delete_user('$format$ || :'alice' || $format$', 'ALICE@example.com') $format$,
                'admin deletes the account');
select is(public.admin_list_payments()->'rows'->0->>'amount', '999.50', 'the payment record is kept');
reset role;
select is((select count(*)::int from auth.users where id = :'alice'), 0, 'the account is gone');

-- Sign-ups can be closed.
update private.app_settings set value = 'false'::jsonb where key = 'signups_open';
select throws_ok($$ select tests.create_user('late@example.com', '{"platform":"android"}') $$, '42501', 'signups_closed', 'closed sign-ups refuse new Android users');

select * from finish();
rollback;
