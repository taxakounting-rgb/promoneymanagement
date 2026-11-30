import { formatMoney, isNegative, type CurrencyMeta } from '@/lib/money/format';

/** Renders an exact decimal string as money. tone: colour by sign, or force a tone. */
export function Money({ value, meta, signed, tone = 'auto', className = '' }: {
  value: string; meta: CurrencyMeta; signed?: boolean; tone?: 'auto' | 'income' | 'expense' | 'neutral' | 'transfer'; className?: string;
}) {
  const t = tone === 'auto' ? (isNegative(value) ? 'expense' : 'neutral') : tone;
  const color = { income: 'text-income', expense: 'text-expense', neutral: 'text-fg', transfer: 'text-transfer' }[t];
  return <span className={`amount ${color} ${className}`}>{formatMoney(value, meta, { signed })}</span>;
}
