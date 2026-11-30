import type { Dictionary } from '@/lib/i18n/dictionaries';
import type { Txn } from '@/lib/data';
import type { CurrencyMeta } from '@/lib/money/format';
import { Money } from './Money';

const INFLOW = new Set(['income', 'refund', 'transfer_in', 'adjustment_in', 'debt_in']);

/** One ledger row. Amounts are in the account's currency; transfers are neutral. */
export function TxnRow({ txn, t, accountName, categoryLabel, meta, actions }: {
  txn: Txn; t: Dictionary; accountName: string; categoryLabel?: string; meta: CurrencyMeta; actions?: React.ReactNode;
}) {
  const isTransfer = txn.kind === 'transfer_in' || txn.kind === 'transfer_out';
  const value = isTransfer || INFLOW.has(txn.kind) ? txn.account_amount : `-${txn.account_amount}`;
  const tone = isTransfer ? 'transfer' : INFLOW.has(txn.kind) ? 'income' : 'expense';
  const kindLabel = isTransfer ? t.txn.transferLabel : txn.kind === 'refund' ? t.txn.refund : categoryLabel;
  return (
    <li className="flex items-center justify-between gap-3 py-2">
      <div className="min-w-0">
        <p className="truncate">{txn.description || kindLabel || '—'}</p>
        <p className="text-xs text-muted">
          <span className="amount">{txn.txn_date}</span> · {accountName}{kindLabel && txn.description ? ` · ${kindLabel}` : ''}
          {txn.status === 'pending' ? ` · ${t.txn.pending}` : ''}
          {txn.currency_code !== meta.code ? <> · <span className="amount">{txn.amount} {txn.currency_code}</span></> : null}
        </p>
      </div>
      <div className="flex shrink-0 items-center gap-2">
        <Money value={value} meta={meta} signed={!isTransfer} tone={tone} />
        {actions}
      </div>
    </li>
  );
}
