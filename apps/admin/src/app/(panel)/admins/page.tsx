import Link from 'next/link';
import { rpc, whoami, type AdminRow } from '@/lib/admin';
import { can, date, errorText } from '@/lib/format';
import { setAdmin } from '@/app/actions';
import { ActionForm } from '@/components/ActionForm';
import { ErrorBox, Field, PageHead, Section } from '@/components/ui';

export const metadata = { title: 'Admins - ProMoney Admin' };

const ROLES: [string, string][] = [
  ['support', 'Support: can view users and plans, send reset emails and sign users out'],
  ['admin', 'Admin: everything except managing admins'],
  ['owner', 'Owner: everything, including adding and removing admins'],
];

export default async function AdminsPage() {
  const meP = whoami();   // starts now, alongside the page data
  let admins: AdminRow[];
  try {
    admins = await rpc<AdminRow[]>('admin_list_admins');
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const me = (await meP)!;
  const isOwner = can(me.role, 'owner');
  return (
    <>
      <PageHead title="Admins" sub="People who can sign in to this panel. They use their normal ProMoney account." />
      <Section title="Roles">
        <ul className="space-y-1 text-sm text-fg2">{ROLES.map(([r, d]) => <li key={r}>{d}</li>)}</ul>
      </Section>
      <div className="card overflow-x-auto p-0 md:p-0">
        <table className="table min-w-[640px]">
          <thead><tr><th>Admin</th><th>Role</th><th>Since</th>{isOwner && <th>Change</th>}</tr></thead>
          <tbody>
            {admins.map((a) => (
              <tr key={a.user_id}>
                <td><Link className="text-fg hover:underline" href={`/users/${a.user_id}`}>{a.email}</Link>
                  <p className="text-xs text-muted">{a.name ?? ''}{a.user_id === me.user_id ? ' (you)' : ''}</p></td>
                <td><span className="badge-info capitalize">{a.role}</span></td>
                <td className="num">{date(a.created_at)}</td>
                {isOwner && (
                  <td>
                    {a.user_id === me.user_id ? <span className="text-xs text-muted">You cannot change your own role</span> : (
                      <ActionForm action={setAdmin} submit="Save" tone="ghost" inline compact>
                        <input type="hidden" name="email" value={a.email} />
                        <select name="role" defaultValue={a.role} aria-label={`Role for ${a.email}`} className="input w-auto">
                          <option value="support">Support</option><option value="admin">Admin</option><option value="owner">Owner</option>
                          <option value="remove">Remove access</option>
                        </select>
                      </ActionForm>
                    )}
                  </td>
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {isOwner && (
        <Section title="Add an admin" sub="The person must already have a ProMoney account with this email.">
          <ActionForm action={setAdmin} submit="Add admin" inline>
            <div className="min-w-[240px] flex-1">
              <Field label="Email" htmlFor="new-email"><input id="new-email" name="email" type="email" required className="input" /></Field>
            </div>
            <div>
              <Field label="Role" htmlFor="new-role">
                <select id="new-role" name="role" defaultValue="support" className="input w-auto">
                  <option value="support">Support</option><option value="admin">Admin</option><option value="owner">Owner</option>
                </select>
              </Field>
            </div>
          </ActionForm>
        </Section>
      )}
    </>
  );
}
