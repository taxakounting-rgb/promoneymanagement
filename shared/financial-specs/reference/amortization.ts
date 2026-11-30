// Amortisation schedules — twin of private.amortization_schedule (SQL).
// calculation-spec §7.
import { type Dec, add, cmp, dec, divRoundHalfEven, min, mul, sub } from './decimal.ts';
import { addMonthsClamped } from './dates.ts';

export type Method = 'reducing_balance' | 'flat';
export type Row = {
  seqNo: number; dueDate: string;
  openingBalance: Dec; installment: Dec; interest: Dec; principal: Dec; closingBalance: Dec;
};

export function amortizationSchedule(
  principal: string, annualRatePct: string, months: number, firstDue: string,
  places: number, method: Method = 'reducing_balance',
): Row[] {
  const P = dec(principal);
  const R = dec(annualRatePct);
  if (months < 1 || P.c <= 0n || R.c < 0n) throw new Error('invalid_amortization_input');
  if (R.s > 4 && R.c % 10n ** BigInt(R.s - 4) !== 0n) throw new Error('rate_precision_exceeded');

  const rows: Row[] = [];
  let bal = P;
  const push = (i: number, intr: Dec, prin: Dec) => {
    rows.push({
      seqNo: i, dueDate: addMonthsClamped(firstDue, i - 1), openingBalance: bal,
      installment: add(prin, intr), interest: intr, principal: prin, closingBalance: sub(bal, prin),
    });
    bal = sub(bal, prin);
  };

  if (method === 'flat') {
    const markup = divRoundHalfEven(mul(mul(P, R), dec(BigInt(months))), dec('1200'), places);
    const markupEach = divRoundHalfEven(markup, dec(BigInt(months)), places);
    const prinEach = divRoundHalfEven(P, dec(BigInt(months)), places);
    let markupLeft = markup;
    for (let i = 1; i <= months; i++) {
      const last = i === months;
      const intr = last ? markupLeft : markupEach;
      push(i, intr, last ? bal : prinEach);
      markupLeft = sub(markupLeft, intr);
    }
    return rows;
  }

  // Rate as an integer in 1/10000 of a percent; r = r4 / 12,000,000 per month.
  const r4 = (R.c * 10n ** 4n) / 10n ** BigInt(R.s);   // exact: precision checked above
  const base = 12_000_000n;
  let emi: Dec;
  if (r4 === 0n) {
    emi = divRoundHalfEven(P, dec(BigInt(months)), places);
  } else {
    const a = (base + r4) ** BigInt(months);
    const b = base ** BigInt(months);
    emi = divRoundHalfEven(mul(P, dec(r4 * a)), dec(base * (a - b)), places);
  }
  for (let i = 1; i <= months; i++) {
    const intr = divRoundHalfEven(mul(bal, dec(r4)), dec(base), places);
    const prin = i === months ? bal : min(sub(emi, intr), bal);
    if (cmp(prin, dec('0')) < 0) throw new Error('negative_amortization');
    push(i, intr, prin);
  }
  return rows;
}
