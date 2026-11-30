-- Exact rounding helpers and amortisation (calculation-spec §2, §7).
-- The full vector set is cross-checked against the TypeScript reference by
-- testing/cross-engine/amortization-parity.mjs.
begin;
select plan(14);

select is(private.round_half_even(2.5, 0),    2::numeric,     'half-even: 2.5 -> 2');
select is(private.round_half_even(3.5, 0),    4::numeric,     'half-even: 3.5 -> 4');
select is(private.round_half_even(-2.5, 0),  -2::numeric,     'half-even: -2.5 -> -2');
select is(private.round_half_even(0.125, 2),  0.12::numeric,  'half-even: 0.125 -> 0.12');
select is(private.round_half_even(0.135, 2),  0.14::numeric,  'half-even: 0.135 -> 0.14');
select is(private.round_half_even(1.0049, 2), 1.00::numeric,  'below half rounds down');
select is(private.div_round_half_even(2, 3, 2), 0.67::numeric, '2/3 -> 0.67');
select is(private.div_round_half_even(-1, 3, 3), -0.333::numeric, '-1/3 -> -0.333 (KWD precision)');
select is(private.add_months_clamped('2026-01-31', 1), '2026-02-28'::date, 'month-end clamps (non-leap)');
select is(private.add_months_clamped('2028-01-31', 1), '2028-02-29'::date, 'month-end clamps (leap)');
select is(private.add_months_clamped('2026-01-31', 2), '2026-03-31'::date, 'computed from anchor, no drift');

-- Flat: 60,000 at 10% flat for 12 months: markup 6,000; installment 5,500.
select results_eq($$ select count(*)::int, min(installment), max(installment), sum(interest), sum(principal)
                      from private.amortization_schedule(60000, 10, 12, '2026-01-15', 2, 'flat') $$,
                  $$ values (12, 5500::numeric, 5500::numeric, 6000::numeric, 60000::numeric) $$, 'flat markup schedule');
-- Flat with residue: 100,000 at 7.5% for 7 months: principal 14285.71 x6, last 14285.74.
select results_eq($$ select principal from private.amortization_schedule(100000, 7.5, 7, '2026-01-15', 2, 'flat') where seq_no in (1, 7) order by seq_no $$,
                  $$ values (14285.71::numeric), (14285.74::numeric) $$, 'last installment absorbs rounding residue');
select is((select sum(principal) from private.amortization_schedule(250000, 0, 6, '2026-01-15', 0, 'reducing_balance')),
          250000::numeric, 'zero-rate (0% EMI) splits principal exactly');

select * from finish();
rollback;
