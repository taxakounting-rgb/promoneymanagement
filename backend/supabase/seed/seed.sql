-- DEV/LOCAL ONLY. Sample exchange rates so multi-currency screens work before the
-- FX refresh job is configured. Never run against production (rates are illustrative).
insert into public.exchange_rates (base_currency, quote_currency, rate, rate_date, source) values
  ('USD', 'PKR', 280.0000000000, current_date, 'dev-seed'),
  ('USD', 'AED',   3.6725000000, current_date, 'dev-seed'),
  ('USD', 'SAR',   3.7500000000, current_date, 'dev-seed'),
  ('USD', 'GBP',   0.7900000000, current_date, 'dev-seed'),
  ('USD', 'EUR',   0.9200000000, current_date, 'dev-seed')
on conflict do nothing;
