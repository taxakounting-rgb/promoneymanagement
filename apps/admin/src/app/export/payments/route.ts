import { AdminError, rpc, type Payment } from '@/lib/admin';
import { errorText, toCsv } from '@/lib/format';

export const dynamic = 'force-dynamic';

/** CSV of recorded payments (up to 10 000, newest first). Admins and owners only; logged. */
export async function GET(req: Request) {
  const q = new URL(req.url).searchParams.get('q');
  let rows: Payment[];
  try {
    rows = await rpc('admin_export_payments', { p_search: q || null });
  } catch (e) {
    return new Response(errorText(e instanceof AdminError || e instanceof Error ? e.message : String(e)), {
      status: 403, headers: { 'content-type': 'text/plain; charset=utf-8' },
    });
  }
  const csv = toCsv(
    ['id', 'email', 'plan', 'amount', 'currency', 'method', 'status', 'reference', 'paid_at', 'covers_from', 'covers_until', 'note'],
    rows.map((p) => [p.id, p.email, p.plan, p.amount, p.currency, p.method, p.status, p.reference, p.paid_at,
                     p.period_start, p.period_end, p.note]),
  );
  const day = new Date().toISOString().slice(0, 10);
  return new Response('\uFEFF' + csv, {
    headers: {
      'content-type': 'text/csv; charset=utf-8',
      'content-disposition': `attachment; filename="promoney-payments-${day}.csv"`,
      'cache-control': 'no-store',
    },
  });
}
