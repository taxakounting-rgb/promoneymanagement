// Exact decimal arithmetic for money. NEVER use JS `number` for amounts.
//
// A Dec is c / 10^s with c a bigint, so add/sub/mul are exact. Division is
// only ever done through divRoundHalfEven, which decides banker's rounding
// from an exact integer quotient and remainder — identical to
// private.div_round_half_even in SQL (calculation-spec §2).

export type Dec = { readonly c: bigint; readonly s: number };

const TEN = 10n;
const pow10 = (n: number): bigint => TEN ** BigInt(n);

export function dec(v: string | bigint | Dec): Dec {
  if (typeof v === 'bigint') return { c: v, s: 0 };
  if (typeof v !== 'string') return v;
  const m = /^(-)?(\d+)(?:\.(\d+))?$/.exec(v.trim());
  if (!m) throw new Error(`invalid decimal: ${v}`);
  const frac = m[3] ?? '';
  const c = BigInt(m[2] + frac) * (m[1] ? -1n : 1n);
  return { c, s: frac.length };
}

function align(a: Dec, b: Dec): [bigint, bigint, number] {
  const s = Math.max(a.s, b.s);
  return [a.c * pow10(s - a.s), b.c * pow10(s - b.s), s];
}

export const add = (a: Dec, b: Dec): Dec => { const [x, y, s] = align(a, b); return { c: x + y, s }; };
export const sub = (a: Dec, b: Dec): Dec => { const [x, y, s] = align(a, b); return { c: x - y, s }; };
export const mul = (a: Dec, b: Dec): Dec => ({ c: a.c * b.c, s: a.s + b.s });
export const neg = (a: Dec): Dec => ({ c: -a.c, s: a.s });
export const cmp = (a: Dec, b: Dec): number => { const [x, y] = align(a, b); return x < y ? -1 : x > y ? 1 : 0; };
export const min = (a: Dec, b: Dec): Dec => (cmp(a, b) <= 0 ? a : b);
export const isZero = (a: Dec): boolean => a.c === 0n;

/** Exact integer division with banker's rounding: round(num/den, places). */
export function divRoundHalfEvenInt(num: bigint, den: bigint): bigint {
  if (den === 0n) throw new Error('division_by_zero');
  const negative = (num < 0n) !== (den < 0n);
  const n = num < 0n ? -num : num;
  const d = den < 0n ? -den : den;
  let q = n / d;
  const r = n - q * d;
  if (2n * r > d || (2n * r === d && q % 2n === 1n)) q += 1n;
  return negative ? -q : q;
}

export function divRoundHalfEven(num: Dec, den: Dec, places: number): Dec {
  // (num.c/10^num.s) / (den.c/10^den.s) * 10^places
  const N = num.c * pow10(den.s + places);
  const D = den.c * pow10(num.s);
  return { c: divRoundHalfEvenInt(N, D), s: places };
}

export const roundHalfEven = (a: Dec, places: number): Dec => divRoundHalfEven(a, dec('1'), places);

/** Canonical string with exactly `places` decimals (default: the Dec's own scale). */
export function toFixed(a: Dec, places = a.s): string {
  const r = places < a.s ? roundHalfEven(a, places) : { c: a.c * pow10(places - a.s), s: places };
  const negative = r.c < 0n;
  const digits = (negative ? -r.c : r.c).toString().padStart(places + 1, '0');
  const body = places === 0 ? digits : `${digits.slice(0, -places)}.${digits.slice(-places)}`;
  return (negative ? '-' : '') + body;
}

/** Exact rational, used where intermediate results must not be rounded (health score). */
export type Rat = { readonly n: bigint; readonly d: bigint };
export const rat = (a: Dec): Rat => ({ n: a.c, d: pow10(a.s) });
export const ratOf = (n: bigint, d = 1n): Rat => (d < 0n ? { n: -n, d: -d } : { n, d });
export const radd = (a: Rat, b: Rat): Rat => ({ n: a.n * b.d + b.n * a.d, d: a.d * b.d });
export const rsub = (a: Rat, b: Rat): Rat => ({ n: a.n * b.d - b.n * a.d, d: a.d * b.d });
export const rmul = (a: Rat, b: Rat): Rat => ({ n: a.n * b.n, d: a.d * b.d });
export const rdiv = (a: Rat, b: Rat): Rat => ratOf(a.n * b.d, a.d * b.n);
export const rcmp = (a: Rat, b: Rat): number => { const x = a.n * b.d, y = b.n * a.d; return x < y ? -1 : x > y ? 1 : 0; };
export const rclamp = (a: Rat, lo: Rat, hi: Rat): Rat => (rcmp(a, lo) < 0 ? lo : rcmp(a, hi) > 0 ? hi : a);
export const rround = (a: Rat, places: number): Dec => ({ c: divRoundHalfEvenInt(a.n * pow10(places), a.d), s: places });
