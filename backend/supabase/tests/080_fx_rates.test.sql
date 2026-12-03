-- FX lookups: direct, inverse, USD triangulation, staleness, and NO RATE at all
-- (regression: fx_rate used to recurse forever when a USD leg had no stored rate).
begin;
select plan(9);

select tests.create_user('fx@example.com') as u \gset
select tests.login_as(:'u');
insert into public.accounts (name, type, currency_code, opening_balance) values
  ('Cash PKR', 'cash', 'PKR', 1000), ('Wallet USD', 'digital_wallet', 'USD', 10), ('Wallet AED', 'digital_wallet', 'AED', 100);

-- No rates stored yet: every lookup returns nothing instead of erroring.
select is_empty($$ select * from public.fx_rate('USD', 'PKR') $$, 'USD→PKR with no rates: empty, no recursion');
select is_empty($$ select * from public.fx_rate('PKR', 'USD') $$, 'PKR→USD with no rates: empty');
select is_empty($$ select * from public.fx_rate('AED', 'PKR') $$, 'AED→PKR (triangulated) with no rates: empty');
select results_eq($$ select net_worth, missing_rates from public.net_worth('PKR') $$,
                  $$ values (1000.0000::numeric, array['AED','USD']::text[]) $$,
                  'net worth counts PKR only and lists missing currencies instead of failing');
reset role;

insert into public.exchange_rates (base_currency, quote_currency, rate, rate_date, source)
values ('USD', 'PKR', 280.5, current_date, 'test'), ('USD', 'AED', 3.6725, current_date - 10, 'test');
select tests.login_as(:'u');
select is((select rate from public.fx_rate('USD', 'PKR')), 280.5::numeric, 'direct rate');
select is((select rate from public.fx_rate('PKR', 'USD')), round(1 / 280.5::numeric, 10), 'inverse rate');
select is((select rate from public.fx_rate('AED', 'PKR')), round(round(1 / 3.6725::numeric, 10) * 280.5, 10), 'AED→PKR via USD');
select is((select is_stale from public.fx_rate('AED', 'PKR')), true, 'a 10-day-old leg marks the result stale');
select is((select missing_rates from public.net_worth('PKR')), null::text[], 'no missing rates once rates exist');
reset role;

select * from finish();
rollback;
