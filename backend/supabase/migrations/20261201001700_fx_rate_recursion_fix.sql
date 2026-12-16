-- ============================================================================
-- ProMoney Management — 1700 fix: fx_rate infinite recursion
-- The USD triangulation called fx_rate(p_from,'USD') / fx_rate('USD',p_to) with
-- the guard in a WHERE clause, which is evaluated AFTER the set-returning call.
-- With no stored rate, fx_rate('USD','PKR') therefore called itself forever
-- ("stack depth limit exceeded"), breaking net_worth for any user holding a
-- foreign-currency account before the first daily rate refresh.
-- Now: direct → inverse → triangulate only when neither side is USD; no rate
-- returns an empty result (net_worth reports it in missing_rates).
-- Signature, privileges and results for every case that worked are unchanged.
-- ============================================================================
create or replace function public.fx_rate(p_from char(3), p_to char(3), p_on date default current_date,
                                          p_max_age_days int default 3)
returns table (rate numeric, rate_date date, is_stale boolean)
language plpgsql stable set search_path = '' as $$
declare
  r1 record; r2 record;
begin
  if p_from = p_to then
    return query select 1::numeric, p_on, false; return;
  end if;

  select e.rate, e.rate_date into r1 from public.exchange_rates e
   where e.base_currency = p_from and e.quote_currency = p_to and e.rate_date <= p_on
   order by e.rate_date desc, e.fetched_at desc limit 1;
  if found then
    return query select r1.rate, r1.rate_date, (p_on - r1.rate_date) > p_max_age_days; return;
  end if;

  select e.rate, e.rate_date into r1 from public.exchange_rates e
   where e.base_currency = p_to and e.quote_currency = p_from and e.rate_date <= p_on
   order by e.rate_date desc, e.fetched_at desc limit 1;
  if found then
    return query select round(1 / r1.rate, 10), r1.rate_date, (p_on - r1.rate_date) > p_max_age_days; return;
  end if;

  -- Triangulate through USD only when neither leg is USD itself (each leg is then
  -- a direct/inverse lookup, so the recursion depth is at most 1).
  if p_from <> 'USD' and p_to <> 'USD' then
    select x.rate, x.rate_date into r1 from public.fx_rate(p_from, 'USD', p_on, p_max_age_days) x;
    select x.rate, x.rate_date into r2 from public.fx_rate('USD', p_to, p_on, p_max_age_days) x;
    if r1.rate is not null and r2.rate is not null then
      return query select round(r1.rate * r2.rate, 10), least(r1.rate_date, r2.rate_date),
                          (p_on - least(r1.rate_date, r2.rate_date)) > p_max_age_days;
    end if;
  end if;
  return;  -- no rate known: empty result, caller must handle (net_worth → missing_rates)
end $$;

revoke execute on function public.fx_rate(char, char, date, int) from public, anon;
grant  execute on function public.fx_rate(char, char, date, int) to authenticated;
