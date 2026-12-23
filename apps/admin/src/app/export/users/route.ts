import { AdminError, rpc, type UserRow } from '@/lib/admin';
import { errorText, toCsv } from '@/lib/format';

export const dynamic = 'force-dynamic';

/** CSV of the users that match the list's filters (up to 10 000). Admins and owners only; logged. */
export async function GET(req: Request) {
  const q = new URL(req.url).searchParams;
  let data: { total: number; rows: UserRow[] };
  try {
    data = await rpc('admin_export_users', {
      p_search: q.get('q') || null, p_plan: q.get('plan') || null, p_filter: q.get('filter') || null, p_sort: q.get('sort') || null,
    });
  } catch (e) {
    return new Response(errorText(e instanceof AdminError || e instanceof Error ? e.message : String(e)), {
      status: 403, headers: { 'content-type': 'text/plain; charset=utf-8' },
    });
  }
  const csv = toCsv(
    ['id', 'email', 'name', 'plan', 'plan_status', 'plan_ends', 'joined', 'last_sign_in', 'email_confirmed', 'blocked_until',
     'setup_finished', 'admin_role', 'currency', 'deletion_scheduled_for'],
    data.rows.map((u) => [u.id, u.email, u.name, u.plan_name, u.plan_status, u.plan_expires_at, u.created_at, u.last_sign_in_at,
                          u.email_confirmed_at, u.banned_until, u.onboarded ? 'yes' : 'no', u.admin_role, u.currency,
                          u.deletion_scheduled_for]),
  );
  const day = new Date().toISOString().slice(0, 10);
  return new Response('\uFEFF' + csv, {
    headers: {
      'content-type': 'text/csv; charset=utf-8',
      'content-disposition': `attachment; filename="promoney-users-${day}.csv"`,
      'cache-control': 'no-store',
    },
  });
}
