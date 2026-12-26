# Setup Guide — Free-Tier Services

Everything ProMoney needs to run starts on **free plans with no credit card**, except the two app-store accounts (Apple USD 99/year, Google Play USD 25 once), which are only needed to *publish* the mobile apps.

> **Golden rules.** Only *public* values (Supabase URL + anon key, VAPID public key) go into app config. Every secret goes into **Supabase function secrets / Vault**, **Vercel env vars** or **GitHub Actions secrets**, never into Git. `.env.example` is a template with no values.

| # | Service | Free tier used for | Needed from |
|---|---|---|---|
| 1 | [Supabase](#1-supabase-database-auth-storage-realtime-edge-functions) | Postgres 500 MB, Auth (50k MAU), Storage 1 GB, Realtime, Edge Functions (500k/month), pg_cron | Phase 1 |
| 2 | [Vercel](#2-vercel-web-hosting) (Hobby) | Web hosting, HTTPS, preview deploys, 100 GB bandwidth | Phase 1 |
| 3 | [Resend](#3-resend-email) | 3,000 emails/month: password-reset links, optional verification links, reminders | Phase 1 |
| 4 | [Cloudinary](#4-cloudinary-images) | 25 GB storage + 25 GB CDN: receipts, avatars, vault images | Phase 6 |
| 5 | [Open Exchange Rates](#5-open-exchange-rates-fx) | 1,000 calls/month: daily FX refresh | Phase 7 |
| 6 | [Groq](#6-groq-or-google-gemini-ai-insights) (or Gemini) | Monthly AI narrative from aggregates only (not used by the Android app since 0.7.0, which computes its monthly summary on the phone) | Phase 7 |
| 7 | [FCM / APNs / Web Push](#7-push-notifications) | Push notifications (always free) | Phase 4 |
| 8 | [Android](#8-android-app) | Build + Play internal track | Phase 1 / 8 |
| 9 | [iOS](#9-ios-app) | Build + TestFlight | Phase 1 / 8 |
| 10 | [GitHub](#10-github-repository-ci) | Repo, Actions (2,000 min/month on private repos; unlimited on public), Dependabot | Phase 1 |

---

## 1. Supabase (database, auth, storage, realtime, edge functions)
Create **one project per environment**: `promoney-dev`, `promoney-staging`, `promoney-prod` (supabase.com → New project, region closest to users, e.g. Mumbai `ap-south-1` for Pakistan).

### 1.1 Database
Option A, no tools: Dashboard → **SQL Editor** → paste all of [`backend/supabase/setup/supabase-setup.sql`](../backend/supabase/setup/supabase-setup.sql) → **Run** (once per project). It is generated from the migrations by `node backend/supabase/scripts/build-setup-sql.mjs` (CI fails if it is stale).

**Upgrading a project set up with an older version** (for example when the app shows "Server update needed", or Family code / Committees say the server needs an update): Dashboard → **SQL Editor** → paste all of [`backend/supabase/setup/supabase-upgrade.sql`](../backend/supabase/setup/supabase-upgrade.sql) → **Run**. It holds the migrations from 1600 onward, every one safe to run again, so running it on an up-to-date project changes nothing. The app checks `public.app_schema_version()` (currently 2000) at start.

Option B, Supabase CLI (recommended once you have more than one environment):
```bash
npm i -g supabase
```
```bash
supabase login && supabase link --project-ref <project-ref> --workdir backend
```
```bash
supabase db push --workdir backend
```
The cron migration (`…1400_scheduled_jobs.sql`) needs `pg_cron` + `pg_net` (Dashboard → Database → Extensions) and the Vault secrets below; it skips itself cleanly when they are missing.

### 1.2 Auth — direct signup (v3)
Dashboard → **Authentication**:
| Setting | Value | Why |
|---|---|---|
| Sign In / Providers → Email → **Confirm email** | **OFF** | v3: signup signs the user in immediately; verification is an optional banner |
| Email → Minimum password length | **8** | v3 rule (matches all three apps and the shared vectors) |
| Phone provider | **OFF** | No phone number / SMS OTP anywhere |
| Attack Protection → CAPTCHA | **OFF** | v3: no CAPTCHA at signup (rate limits still apply) |
| Attack Protection → Leaked password protection | ON (Pro plan only; skip on free) | Defence in depth |
| Sessions → JWT expiry | 3600 s | 1 h access token |
| Sessions → Refresh token rotation | ON, reuse interval 10 s | Rotation on use |
| Sessions → Time-box user sessions | 30 days | 30-day refresh lifetime |
| URL Configuration → Site URL | `https://app.<your-domain>` (or the Vercel URL) | Email links |
| URL Configuration → Redirect URLs | `https://app.<domain>/auth/callback`, `http://localhost:3000/auth/callback`, `promoney://auth-callback` | Web + mobile deep links |
| Emails → Templates → Magic link | Subject "Verify your ProMoney email", body = [`backend/supabase/templates/magic_link.html`](../backend/supabase/templates/magic_link.html) | Used only by the optional "Verify email" banner; the default text says "Your sign-in link", which confuses users |
| Emails → Templates → Reset password | Subject "Reset your ProMoney password", body = [`recovery.html`](../backend/supabase/templates/recovery.html) (keeps the **link** `{{ .ConfirmationURL }}`, never `{{ .Token }}`) | Reset by link, never by code |
| Emails → Templates → Change email address | Subject "Confirm your new ProMoney email", body = [`email_change.html`](../backend/supabase/templates/email_change.html) | Branded |
| Emails → Templates → Confirm signup | Subject "Confirm your ProMoney account", body = [`confirmation.html`](../backend/supabase/templates/confirmation.html) | Unused while Confirm email is off |
| Providers → Google / Apple | Optional; add client IDs when ready (Apple is required for App Store if any social login is offered) | One-tap sign-in |

### 1.3 Storage
Created by the migrations: private buckets with per-user folder policies (`receipts`, `documents`, `exports`) plus a public `avatars` bucket (5 MB limit, images only). Clients get **signed URLs valid for 1 hour**. Images go to Cloudinary (§4) to save the 1 GB quota.

### 1.4 Secrets (never in Git)
```bash
supabase secrets set --workdir backend OXR_APP_ID=... GROQ_API_KEY=... RESEND_API_KEY=... CLOUDINARY_URL=cloudinary://<key>:<secret>@<cloud> FCM_SERVICE_ACCOUNT_JSON='...' APNS_KEY_P8='...' APNS_KEY_ID=... APNS_TEAM_ID=... VAPID_PRIVATE_KEY=...
```
For pg_cron → Edge Function calls, store the service-role key in **Vault** (Dashboard → Project Settings → Vault) as `cron_service_key` and the project URL as `project_url`.

### 1.5 Realtime
Dashboard → Database → Publications → `supabase_realtime`: enable `sync_changes` (the commit-ordered change log every client follows). Clients then pull exact rows through `sync_pull`.

### 1.6 Edge Functions
```bash
supabase functions deploy --workdir backend
```
Functions live in `backend/supabase/functions/`; their contract is [`shared/api-contracts/openapi.yaml`](../shared/api-contracts/openapi.yaml). (Phase 1 ships the contract; implementations start in Phase 4.)

## 2. Vercel (web hosting)
1. vercel.com → Add New → Project → import the GitHub repo → **Root Directory: `apps/web`** (framework is pinned to Next.js in `apps/web/vercel.json`).
2. Environment variables (Production / Preview / Development):
   `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY`, `NEXT_PUBLIC_APP_URL` (e.g. `https://app.<domain>`), later `NEXT_PUBLIC_VAPID_PUBLIC_KEY`.
3. Every pull request gets a preview deployment; merges to `main` deploy production. HSTS and security headers come from `apps/web/next.config.mjs`.

### 2.1 Admin panel (second Vercel project)
1. In the Supabase SQL Editor, run `backend/supabase/setup/supabase-upgrade.sql` (adds schema version 2700).
2. Make your own ProMoney account the first owner:
   `select private.grant_platform_admin('you@example.com', 'owner');`
3. Vercel → Add New → Project → the same repo → **Root Directory: `apps/admin`**.
   Environment variables: `NEXT_PUBLIC_SUPABASE_URL` and `NEXT_PUBLIC_SUPABASE_ANON_KEY` (the same public values as the web app). Never add the service-role key.
4. Speed: in Vercel → Settings → Functions, set the Function Region to the region of the Supabase project (Supabase Mumbai `ap-south-1` → Vercel Mumbai `bom1`). In Supabase → Project Settings → JWT Keys, use the asymmetric signing keys so the panel can check sign-ins without calling Supabase Auth on every page.
5. Open the new URL, sign in with that account, and add other admins from **Admins**. Details: [apps/admin/README.md](../apps/admin/README.md).

## 3. Resend (email)
1. resend.com → add and verify your sending domain (SPF + DKIM DNS records).
2. Create an API key (sending access only).
3. Supabase → Authentication → **Emails → SMTP Settings** → enable custom SMTP: host `smtp.resend.com`, port `465`, user `resend`, password = the API key, **Sender email** `no-reply@your-domain`, **Sender name** `ProMoney`. Until this is set, auth emails come from "Supabase Auth <noreply@mail.app.supabase.io>"; Supabase's built-in mailer is also rate-limited to a few emails per hour, so custom SMTP is required for real users.
4. `supabase secrets set RESEND_API_KEY=...` for reminder / monthly-summary emails sent by `/v1/send-email`.

## 4. Cloudinary (images)
1. cloudinary.com → free account → Settings → **Upload presets**: create `promoney_receipts` (*signed*, folder `receipts/`, incoming transformation `c_limit,w_1600,q_auto:good,f_auto`, delivery type **authenticated**) and `promoney_avatars` (*signed*, folder `avatars/`, max file size 5 MB, delivery **upload** = public).
2. `supabase secrets set CLOUDINARY_URL=cloudinary://<api_key>:<api_secret>@<cloud_name>`. Uploads are signed **server-side** by an Edge Function; the API secret never reaches a client.
3. Receipts are delivered with signed, expiring URLs; only `transaction_attachments` rows owned by the user (RLS) reveal their public IDs.

## 5. Open Exchange Rates (FX)
1. openexchangerates.org → Free plan → copy the **App ID**.
2. `supabase secrets set OXR_APP_ID=...`. `/v1/currency-refresh` runs once a day via pg_cron (≈ 31 calls/month of the 1,000 allowed) and stores a row per currency per day in `exchange_rates`; history is kept so past transactions convert at their own date's rate. If a refresh fails, the last rate stays in use and the apps show a staleness warning (> 3 days).

## 6. Groq (or Google Gemini) — AI insights
1. console.groq.com → API Keys → create key. (Alternative: aistudio.google.com → Gemini API key.)
2. `supabase secrets set GROQ_API_KEY=...` (and/or `GEMINI_API_KEY=...`).
3. Only users who opt in (`user_settings.ai_insights_opt_in`) get a narrative, built from **aggregates only** (category totals, month-over-month deltas, savings rate), never raw transactions, merchant names, notes or personal data. Every AI output is labelled "Estimate" / "Insight".

## 7. Push notifications
* **Android — FCM:** console.firebase.google.com → add project → add Android app `com.promoney.app` → download `google-services.json` into `apps/android/app/` (git-ignored) → Project settings → Service accounts → generate key → `supabase secrets set FCM_SERVICE_ACCOUNT_JSON='…'`.
* **iOS — APNs:** developer.apple.com → Keys → new key with APNs → `.p8` file + Key ID + Team ID → Supabase secrets `APNS_KEY_P8`, `APNS_KEY_ID`, `APNS_TEAM_ID`.
* **Web — VAPID:** `npx web-push generate-vapid-keys` → public key in Vercel (`NEXT_PUBLIC_VAPID_PUBLIC_KEY`), private key in Supabase secrets (`VAPID_PRIVATE_KEY`).

## 8. Android app
Requirements: JDK 17+, Android Studio (Ladybug or newer) or the Android SDK command-line tools (compileSdk 35).
```bash
cp apps/android/local.properties.example apps/android/local.properties   # then fill sdk.dir + PUBLIC Supabase values
```
```bash
cd apps/android && ./gradlew -p core test          # domain rules — needs only a JDK
```
```bash
cd apps/android && ./gradlew :app:assembleDebug     # APK in app/build/outputs/apk/debug
```
Release (CI, on tag `android-v*`): add GitHub secrets `ANDROID_KEYSTORE_BASE64` (`base64 -w0 upload.jks`), `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` and repository variables `SUPABASE_URL`, `SUPABASE_ANON_KEY`. Play internal-track upload is added once the Play Console app exists (service-account JSON secret).

## 9. iOS app
Requirements: macOS 14+, Xcode 16+, [XcodeGen](https://github.com/yonaskolb/XcodeGen).
```bash
cd apps/ios && cp Config/Secrets.xcconfig.example Config/Secrets.xcconfig   # then fill PUBLIC Supabase values
```
```bash
cd apps/ios && swift test --package-path ProMoneyCore                     # domain rules (macOS or Linux)
```
```bash
cd apps/ios && brew install xcodegen && xcodegen generate && open ProMoney.xcodeproj
```
TestFlight (later): App Store Connect API key (`.p8`, Key ID, Issuer ID) as GitHub secrets, or Xcode Cloud (25 free compute hours/month).

## 10. GitHub repository & CI
* Workflows: `backend.yml` (migrations + pgTAP + parity + setup-SQL check + gitleaks), `web.yml` (typecheck, tests, build), `android.yml` (core tests, debug APK + lint, signed AAB on tags), `ios.yml` (ProMoneyCore on Linux + macOS, simulator build).
* Settings → Branches → protect `main`: require a pull request and all checks above to pass.
* Dependabot is configured in `.github/dependabot.yml` (npm, Gradle, Swift, Actions).
* Commit messages follow Conventional Commits (`feat(web): …`, `fix(db): …`).

## 11. Local development (backend)
```bash
export PGHOST=localhost PGPORT=5432 PGUSER=postgres   # superuser on a PostgreSQL 15+ server with pgTAP
```
```bash
backend/supabase/scripts/test-local.sh                # fresh DB → shim → all migrations → pgTAP
```
Or the full local stack (Docker): `supabase start --workdir backend`.

## 12. Verifying direct signup after setup
1. Open the web app → **Create account** → name, email, 8+ character password → you land on **Step 1 of 4** immediately (no inbox step).
2. Finish the wizard → the dashboard shows the optional "Verify your email" banner; **Dismiss** hides it, **Send verification link** emails a link that marks the address verified.
3. Sign out → **Forgot password?** → the email contains a **link** (not a code) → set a new password.
If step 1 shows "this server still requires email confirmation", §1.2 *Confirm email* is still ON.
