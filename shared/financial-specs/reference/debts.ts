// Personal-debt calculations — twins of private.simple_interest_accrued and the
// allocation logic in public.record_debt_payment. calculation-spec §6.
import { type Dec, cmp, dec, divRoundHalfEven, min, sub } from './decimal.ts';
import { daysBetween } from './dates.ts';

export type Payment = { date: string; principalPortion: string };

/** Simple interest, Actual/365 fixed, on outstanding principal; one rounding at the end. */
export function simpleInterestAccrued(
  principal: string, annualRatePct: string, startDate: string, asOf: string,
  payments: Payment[], places: number,
): Dec {
  const rate = dec(annualRatePct);
  if (rate.c === 0n || daysBetween(startDate, asOf) <= 0) return dec('0');
  let bal = dec(principal);
  let from = startDate;
  // numerator in units of (amount × rate% × days); denominator 36500
  let num = 0n; let scale = 0;
  const addTerm = (b: Dec, days: number) => {
    const termC = b.c * rate.c * BigInt(days);
    const termS = b.s + rate.s;
    if (termS > scale) { num *= 10n ** BigInt(termS - scale); scale = termS; }
    num += termC * 10n ** BigInt(scale - termS);
  };
  const sorted = payments.filter((p) => daysBetween(p.date, asOf) >= 0)
    .sort((x, y) => daysBetween(y.date, x.date));
  for (const p of sorted) {
    const days = daysBetween(from, p.date);
    if (days > 0) { addTerm(bal, days); from = p.date; }
    bal = sub(bal, dec(p.principalPortion));
  }
  addTerm(bal, daysBetween(from, asOf));
  return divRoundHalfEven({ c: num, s: scale }, dec('36500'), places);
}

export type Outstanding = { principal: string; interest: string; charges: string };
export type Allocation = { principal: Dec; interest: Dec; charges: Dec };

/** Splits a payment. interest_first: charges → interest → principal. principal_first: principal → interest → charges. */
export function allocatePayment(amount: string, out: Outstanding,
                                order: 'interest_first' | 'principal_first'): Allocation {
  let rest = dec(amount);
  const take = (cap: string) => { const t = min(rest, dec(cap)); rest = sub(rest, t); return t; };
  let a: Allocation;
  if (order === 'interest_first') {
    const charges = take(out.charges); const interest = take(out.interest); const principal = take(out.principal);
    a = { principal, interest, charges };
  } else {
    const principal = take(out.principal); const interest = take(out.interest); const charges = take(out.charges);
    a = { principal, interest, charges };
  }
  if (cmp(rest, dec('0')) > 0) throw new Error('payment_exceeds_outstanding');
  return a;
}
