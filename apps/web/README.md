# ProMoney — Web app (Next.js PWA)

Works in any browser and installs on Android/iPhone like an app ("Install app" / "Add to Home Screen").

## What works (v0.1)
**Direct sign-up** (full name + email + password, 8+ chars → signed in immediately) · **4-step onboarding**
(currency → first account → monthly budget, skippable → done) · optional, dismissible "verify your email" banner ·
sign in · password reset by emailed link · Dashboard (net worth, this month's cash flow, accounts,
credit cards, recent transactions — all calculated by the database) · Accounts (cash, bank, wallet, credit card with
limit, loans) · Transactions (expense, income, transfer; paying a credit card is a transfer, never an expense) ·
English · Dark (default) / light / system theme in the indigo-violet-cyan palette · Reporting currency · Installable PWA with offline page.

Not yet: budgets, cards/EMI screens, debts, savings, bills, reports/exports, households, OCR (see docs/planning/backlog.md).

## Setup
1. **Supabase:** Dashboard → SQL Editor → paste `backend/supabase/setup/supabase-setup.sql` → Run (once per project).
2. **Supabase → Authentication:** turn **Confirm email OFF** and set the minimum password length to **8** (v3 direct signup). Under URL Configuration, set Site URL = your Vercel URL and add `https://<your-app>.vercel.app/auth/callback` to Redirect URLs. Full guide: [docs/setup.md](../../docs/setup.md).
3. **Vercel → Settings → Build and Deployment → Root Directory:** `apps/web`.
4. **Vercel → Environment Variables:** `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY` (the publishable key). Never add the service-role / secret key.

## Develop
```bash
cp ../../.env.example .env.local   # fill the two NEXT_PUBLIC_SUPABASE_* values
```
```bash
npm install && npm run dev
```
```bash
npm run typecheck && npm test && npm run build
```
```bash
../../testing/e2e/run-onboarding-e2e.sh   # browser test of signup → wizard against a stubbed Supabase API
```
`npm run sync-shared` copies `shared/design-tokens/dist/tokens.css` and the shared decimal module into this app
(so Vercel can build with Root Directory = `apps/web`). CI fails if they drift.

Money is never a JS number: amounts are selected as `::text` and handled as exact decimal strings.
