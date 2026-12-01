-- v3 direct signup + onboarding wizard:
--   * a new auth user (no phone, no confirmation) gets profile + settings + categories
--   * complete_onboarding commits currency, first account and optional budget atomically
--   * validation, idempotency, RLS isolation, and the subcategories view.
begin;
select plan(27);

-- Signup with only name + email (+ password, held by Supabase Auth). No phone, no email confirmation.
select tests.create_user('dana@example.com', '{"display_name":"Dana Khan"}'::jsonb) as dana \gset
select tests.create_user('eve@example.com') as eve \gset

select is((select display_name from public.profiles where id = :'dana'), 'Dana Khan', 'signup creates profile with name');
select is((select phone from public.profiles where id = :'dana'), null, 'no phone number is required at signup');
select is((select default_currency::text from public.profiles where id = :'dana'), 'PKR', 'PKR is the default currency');
select ok((select count(*) from public.categories where user_id = :'dana') > 10, 'default categories are seeded');
select is((select onboarding_completed_at from public.profiles where id = :'dana'), null, 'onboarding starts incomplete');

select tests.login_as(:'dana');

-- Validation (nothing is written when a step is invalid)
select throws_ok($$ select public.complete_onboarding('XXX', 'Wallet', 'cash', 0) $$,
                 'PM422', 'unsupported_currency', 'unknown currency rejected');
select throws_ok($$ select public.complete_onboarding('PKR', 'Visa', 'credit_card', 0) $$,
                 'PM422', 'onboarding_account_type_not_allowed', 'liability accounts are not created by the wizard');
select throws_ok($$ select public.complete_onboarding('PKR', '  ', 'cash', 0) $$,
                 'PM422', 'invalid_account_name', 'blank account name rejected');
select throws_ok($$ select public.complete_onboarding('PKR', 'Wallet', 'cash', -1) $$,
                 'PM422', 'invalid_amount', 'negative opening balance rejected');
select throws_ok($$ select public.complete_onboarding('USD', 'Wallet', 'cash', 10.123) $$,
                 'PM422', 'amount_precision_exceeded', 'finer than ISO minor units rejected (never silently rounded)');
select throws_ok($$ select public.complete_onboarding('PKR', 'Wallet', 'cash', 10, 0) $$,
                 'PM422', 'invalid_amount', 'zero budget rejected (skip the step instead)');
select is((select count(*)::int from public.accounts), 0, 'failed attempts wrote nothing');

-- Happy path: USD, bank account with 1,250.50, budget 900
select is((public.complete_onboarding('usd', ' HBL Current ', 'bank_current', 1250.50, 900) ->> 'already_completed'),
          'false', 'onboarding completes');
select is((select default_currency::text from public.profiles where id = :'dana'), 'USD', 'default currency saved');
select is((select reporting_currency::text from public.user_settings where user_id = :'dana'), 'USD', 'reporting currency follows');
select results_eq($$ select name, type::text, currency_code::text, opening_balance from public.accounts $$,
                  $$ values ('HBL Current', 'bank_current', 'USD', 1250.5000::numeric(19,4)) $$, 'first account created exactly');
select results_eq($$ select period::text, total_limit, extract(day from start_date)::int from public.budgets $$,
                  $$ values ('monthly', 900.0000::numeric(19,4), 1) $$, 'monthly budget anchored to the 1st');

-- Idempotent retry
select is((public.complete_onboarding('PKR', 'Other', 'cash', 5) ->> 'already_completed'), 'true', 'second call is a no-op');
select is((select count(*)::int from public.accounts), 1, 'retry did not duplicate the account');
reset role;

-- Isolation: eve cannot see dana's onboarding results; subcategories respect RLS
select tests.login_as(:'eve');
select is((select count(*)::int from public.accounts), 0, 'other users cannot see the new account');
select is((select count(*)::int from public.subcategories where user_id = :'dana'), 0, 'subcategories view respects RLS');
select ok((select count(*) from public.subcategories) > 0
          and not exists (select 1 from public.subcategories where category_id is null),
          'subcategories view lists only child categories');
reset role;

-- Optional email verification: password session cannot self-verify; an email-link session can.
select tests.login_as(:'dana');
select is((select email_verified_at from public.profiles where id = :'dana'), null, 'email starts unverified (and the app is fully usable)');
select throws_ok($$ select public.mark_email_verified() $$, 'PM403', 'email_link_session_required',
                 'a password session cannot mark the email verified');
select throws_ok($$ update public.profiles set email_verified_at = now() $$, '42501', null,
                 'clients cannot write email_verified_at directly');
select set_config('request.jwt.claims', jsonb_build_object('sub', :'dana', 'role', 'authenticated',
       'amr', jsonb_build_array(jsonb_build_object('method', 'otp', 'timestamp', extract(epoch from now())::bigint)))::text, true);
select isnt(public.mark_email_verified(), null, 'a session from the emailed link marks the email verified');
select set_config('request.jwt.claims', jsonb_build_object('sub', :'dana', 'role', 'authenticated',
       'amr', jsonb_build_array(jsonb_build_object('method', 'otp', 'timestamp', extract(epoch from now() - interval '1 hour')::bigint)))::text, true);
select throws_ok($$ select public.mark_email_verified() $$, 'PM403', 'email_link_session_required',
                 'an old link session does not count');
reset role;

select * from finish();
rollback;
