# ProMoney Admin

A separate web panel for running ProMoney: users, plans and subscriptions, features, payments,
announcements, app settings, admins and an activity log.

> Database 2600 refuses new entries for 11 switched-off features (budgets, bills, subscriptions,
> goals, emergency fund, debts, credit cards, EMI, committees, family) from any app version.
> Android 0.9.1 also hides locked screens and shows announcements, maintenance mode and the plan.
> Older apps (0.8.6) show a general error when a switched-off feature is refused.

## How it is secured

- It signs in with a normal ProMoney account (email and password). The session is kept in an
  httpOnly cookie on the server; the browser never sees the token.
- It uses only the **public** project URL and anon key. The service-role key is not used anywhere.
- Every screen calls `public.admin_*` database functions. Each one checks the caller's role in
  `private.platform_admins` and writes `private.admin_audit_log`. The admin tables live in the
  `private` schema, which the API does not expose, so an app user cannot read or change them.
- Roles: **owner** (everything, including admins), **admin** (everything except admins),
  **support** (read only, plus "send reset email", "sign out everywhere" and support notes).
  CSV downloads and bulk changes (other than sign out) need admin or owner, and are logged.
- A user's money data is shown only after the admin types a reason. Every view is logged.
- Payment references that look like card numbers are refused by the database.
- Pages send `X-Robots-Tag: noindex` and `Referrer-Policy: no-referrer`.

## Set up (once)

1. Run the upgrade SQL (`backend/supabase/setup/supabase-upgrade.sql`) in the Supabase SQL Editor.
2. Make yourself the first owner. In the SQL Editor run, with the email of your ProMoney account:

   ```sql
   select private.grant_platform_admin('you@example.com', 'owner');
   ```

3. Deploy this folder as a **second** Vercel project:
   - Root Directory: `apps/admin`
   - Environment variables: `NEXT_PUBLIC_SUPABASE_URL` and `NEXT_PUBLIC_SUPABASE_ANON_KEY`
     (the same public values as the web app). Optional: `NEXT_PUBLIC_RESET_REDIRECT`.
4. Open the Vercel URL and sign in. Add other admins from the Admins page.

## Run locally

```bash
cd apps/admin
cp .env.example .env.local   # fill in the two public values
npm install
npm run dev                  # http://localhost:3100
```

Checks: `npm run typecheck`, `npm test`, `npm run build`.

## What each page does

| Page | What you can do |
|---|---|
| Dashboard | Users, sign-ups (30 days), active users, plans ending, payments this month |
| Users | Search, filter (blocked, unconfirmed, admins, deleting, plan ending, expired) |
| User | Rename, confirm email, send reset email, set a new password, sign out everywhere, set plan and end date, per-user feature on/off, record payments, view financial data (with reason), block/unblock, delete account |
| Subscriptions | Users with an assigned plan; ending in 7 days, ended, on trial |
| Payments | All recorded payments, totals by currency, change status |
| Plans | Create and edit plans (price, billing, trial days), choose the default plan |
| Features | Switch a feature off for everyone, or choose which plans include it |
| Announcements | Messages on the app's Home screen, for everyone, a plan or one user |
| App settings | Maintenance mode and message, sign-ups open, support email, app minimum and latest versions |
| Admins | Add, change or remove admins (owner only) |
| Activity log | Every admin change and every financial-data view |

Money is handled as decimal strings end to end; amounts are stored as `numeric(19,4)`.
