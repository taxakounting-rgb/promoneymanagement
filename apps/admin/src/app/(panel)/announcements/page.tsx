import { rpc, whoami, type Announcement, type Plan } from '@/lib/admin';
import { can, dateTime, dayInput, errorText, isFuture } from '@/lib/format';
import { deleteAnnouncement, saveAnnouncement } from '@/app/actions';
import { ActionForm } from '@/components/ActionForm';
import { Empty, ErrorBox, Field, PageHead, Section, StatusBadge } from '@/components/ui';

export const metadata = { title: 'Announcements - ProMoney Admin' };

function Fields({ a, plans }: { a?: Announcement; plans: Plan[] }) {
  const k = a?.id ?? 'new';
  return (
    <>
      {a && <input type="hidden" name="id" value={a.id} />}
      <Field label="Title" htmlFor={`t-${k}`}><input id={`t-${k}`} name="title" defaultValue={a?.title ?? ''} required maxLength={120} className="input" /></Field>
      <Field label="Message" htmlFor={`b-${k}`}><textarea id={`b-${k}`} name="body" defaultValue={a?.body ?? ''} maxLength={1000} rows={3} className="input py-2" /></Field>
      <div className="grid gap-3 sm:grid-cols-3">
        <Field label="Style" htmlFor={`l-${k}`}>
          <select id={`l-${k}`} name="level" defaultValue={a?.level ?? 'info'} className="input">
            <option value="info">Info</option><option value="success">Good news</option><option value="warning">Warning</option>
          </select>
        </Field>
        <Field label="Show to" htmlFor={`au-${k}`}>
          <select id={`au-${k}`} name="audience" defaultValue={a?.audience ?? 'all'} className="input">
            <option value="all">Everyone</option><option value="plan">Users on a plan</option><option value="user">One user</option>
          </select>
        </Field>
        <Field label="Plan (if 'Users on a plan')" htmlFor={`p-${k}`}>
          <select id={`p-${k}`} name="plan" defaultValue={a?.plan_id ?? ''} className="input">
            <option value="">-</option>{plans.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
          </select>
        </Field>
        <Field label="User id (if 'One user')" htmlFor={`u-${k}`} hint="Copy it from the user page">
          <input id={`u-${k}`} name="user" defaultValue={a?.user_id ?? ''} className="input font-mono text-xs" />
        </Field>
        <Field label="Starts" htmlFor={`s-${k}`} hint="Empty means now"><input id={`s-${k}`} name="starts" type="date" defaultValue={dayInput(a?.starts_at ?? null)} className="input" /></Field>
        <Field label="Ends" htmlFor={`e-${k}`} hint="Empty means no end"><input id={`e-${k}`} name="ends" type="date" defaultValue={dayInput(a?.ends_at ?? null)} className="input" /></Field>
      </div>
      <label className="flex items-center gap-2 text-sm text-fg2">
        <input type="checkbox" name="is_active" defaultChecked={a?.is_active ?? true} className="h-4 w-4" /> Active
      </label>
    </>
  );
}

export default async function AnnouncementsPage() {
  const meP = whoami();   // starts now, alongside the page data
  let list: Announcement[], plans: Plan[];
  try {
    [list, plans] = await Promise.all([rpc<Announcement[]>('admin_list_announcements'), rpc<Plan[]>('admin_list_plans')]);
  } catch (e) {
    return <ErrorBox message={errorText((e as Error).message)} />;
  }
  const me = (await meP)!;
  const isAdmin = can(me.role, 'admin');
  const live = (a: Announcement) => a.is_active && !isFuture(a.starts_at) && (!a.ends_at || isFuture(a.ends_at));
  return (
    <>
      <PageHead title="Announcements" sub="Messages shown on the app's Home screen. Each user can dismiss one after reading it." />
      {isAdmin && (
        <Section title="New announcement"><ActionForm action={saveAnnouncement} submit="Publish"><Fields plans={plans} /></ActionForm></Section>
      )}
      {list.length === 0 ? <Empty>No announcements yet.</Empty> : list.map((a) => (
        <Section key={a.id} title={a.title}
                 sub={`${a.audience === 'all' ? 'Everyone' : a.audience === 'plan' ? `Plan: ${a.plan ?? '-'}` : `User: ${a.user_email ?? '-'}`} - from ${dateTime(a.starts_at)}${a.ends_at ? ` to ${dateTime(a.ends_at)}` : ''} - read by ${a.reads}`}>
          <div className="flex flex-wrap gap-2">
            {live(a) ? <span className="badge-good">Live</span> : <span className="badge-muted">Not showing</span>}
            <StatusBadge status={a.level} />
          </div>
          {a.body && <p className="whitespace-pre-line text-sm text-fg2">{a.body}</p>}
          {isAdmin && (
            <details>
              <summary className="cursor-pointer text-sm font-medium text-[#9DB8FF]">Edit</summary>
              <div className="mt-3 space-y-3">
                <ActionForm action={saveAnnouncement} submit="Save"><Fields a={a} plans={plans} /></ActionForm>
                <ActionForm action={deleteAnnouncement} submit="Delete" tone="danger" confirm="Delete this announcement?">
                  <input type="hidden" name="id" value={a.id} />
                </ActionForm>
              </div>
            </details>
          )}
        </Section>
      ))}
    </>
  );
}
