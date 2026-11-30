// Financial Health Score — calculation-spec §9. Exact rationals throughout;
// one half-even rounding at the very end. All inputs are monthly averages
// over the trailing 3 full months unless stated.
import { type Dec, type Rat, dec, rat, ratOf, radd, rclamp, rcmp, rdiv, rmul, rround, rsub, toFixed } from './decimal.ts';

export type HealthInputs = {
  avgMonthlyIncome: string;
  avgMonthlyNetExpenses: string;      // expenses − refunds
  avgMonthlyDebtPayments: string;     // loan principal+interest repayments + card minimum dues
  budgetsEvaluated: number;           // category budgets in the last closed period
  budgetsWithinLimit: number;
  emergencyFundBalance: string;
  emergencyFundTargetMonths: string;  // default '6'
  cardOutstandingTotal: string;
  cardLimitTotal: string;             // 0 = no cards
  billsDue6m: number;
  billsPaidOnTime6m: number;
};

export type Component = { key: string; max: number; available: boolean; points: string | null; detail: string };
export type HealthScore = { score: number | null; grade: string | null; availablePoints: number; components: Component[] };

const Z = ratOf(0n), ONE = ratOf(1n);
const r = (s: string) => rat(dec(s));
const linear = (x: Rat, full: Rat, zero: Rat): Rat =>       // 1 at <= full, 0 at >= zero, linear between
  rclamp(rdiv(rsub(zero, x), rsub(zero, full)), Z, ONE);

export function healthScore(i: HealthInputs): HealthScore {
  const income = r(i.avgMonthlyIncome), exp = r(i.avgMonthlyNetExpenses), debt = r(i.avgMonthlyDebtPayments);
  const parts: { key: string; max: number; frac: Rat | null; detail: string }[] = [];

  // 1. Savings rate (25): full at >= 20%.
  if (rcmp(income, Z) > 0) {
    const s = rdiv(rsub(income, exp), income);
    parts.push({ key: 'savings_rate', max: 25, frac: rclamp(rdiv(s, ratOf(1n, 5n)), Z, ONE), detail: `rate=${toFixed(rround(rmul(s, ratOf(100n)), 1))}%` });
  } else if (rcmp(exp, Z) > 0) {
    parts.push({ key: 'savings_rate', max: 25, frac: Z, detail: 'no income' });
  } else parts.push({ key: 'savings_rate', max: 25, frac: null, detail: 'no data' });

  // 2. Budget adherence (20).
  parts.push(i.budgetsEvaluated > 0
    ? { key: 'budget_adherence', max: 20, frac: ratOf(BigInt(i.budgetsWithinLimit), BigInt(i.budgetsEvaluated)), detail: `${i.budgetsWithinLimit}/${i.budgetsEvaluated}` }
    : { key: 'budget_adherence', max: 20, frac: null, detail: 'no budgets' });

  // 3. Debt-to-income (20): full at <= 10%, zero at >= 50%.
  if (rcmp(income, Z) > 0) {
    const dti = rdiv(debt, income);
    parts.push({ key: 'debt_to_income', max: 20, frac: linear(dti, ratOf(1n, 10n), ratOf(1n, 2n)), detail: `dti=${toFixed(rround(rmul(dti, ratOf(100n)), 1))}%` });
  } else if (rcmp(debt, Z) > 0) {
    parts.push({ key: 'debt_to_income', max: 20, frac: Z, detail: 'debt with no income' });
  } else parts.push({ key: 'debt_to_income', max: 20, frac: null, detail: 'no data' });

  // 4. Emergency fund (15): months covered / target months.
  if (rcmp(exp, Z) > 0) {
    const months = rdiv(r(i.emergencyFundBalance), exp);
    parts.push({ key: 'emergency_fund', max: 15, frac: rclamp(rdiv(months, r(i.emergencyFundTargetMonths)), Z, ONE), detail: `months=${toFixed(rround(months, 1))}` });
  } else parts.push({ key: 'emergency_fund', max: 15, frac: null, detail: 'no expenses' });

  // 5. Credit utilisation (10): full at <= 30%, zero at >= 90%.
  if (rcmp(r(i.cardLimitTotal), Z) > 0) {
    const u = rdiv(r(i.cardOutstandingTotal), r(i.cardLimitTotal));
    parts.push({ key: 'credit_utilization', max: 10, frac: linear(u, ratOf(3n, 10n), ratOf(9n, 10n)), detail: `util=${toFixed(rround(rmul(u, ratOf(100n)), 1))}%` });
  } else parts.push({ key: 'credit_utilization', max: 10, frac: null, detail: 'no cards' });

  // 6. Bill payment consistency (10).
  parts.push(i.billsDue6m > 0
    ? { key: 'bill_consistency', max: 10, frac: ratOf(BigInt(i.billsPaidOnTime6m), BigInt(i.billsDue6m)), detail: `${i.billsPaidOnTime6m}/${i.billsDue6m}` }
    : { key: 'bill_consistency', max: 10, frac: null, detail: 'no bills' });

  let earned = Z; let available = 0;
  const components: Component[] = parts.map((p) => {
    if (p.frac === null) return { key: p.key, max: p.max, available: false, points: null, detail: p.detail };
    const pts = rmul(p.frac, ratOf(BigInt(p.max)));
    earned = radd(earned, pts); available += p.max;
    return { key: p.key, max: p.max, available: true, points: toFixed(rround(pts, 1)), detail: p.detail };
  });

  if (available < 50) return { score: null, grade: null, availablePoints: available, components };
  const scoreDec: Dec = rround(rdiv(rmul(earned, ratOf(100n)), ratOf(BigInt(available))), 0);
  const score = Number(scoreDec.c);
  const grade = score >= 80 ? 'excellent' : score >= 60 ? 'good' : score >= 40 ? 'fair' : 'needs_attention';
  return { score, grade, availablePoints: available, components };
}
