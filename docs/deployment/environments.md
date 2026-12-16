# Environments, Credentials & Deployment

> Step-by-step instructions for every free service are in **[../setup.md](../setup.md)**; this page is the inventory and deployment policy.

## 1. What the project owner must provide
Nothing below can be created from this repository. Each item needs an account owned by the business. Secrets go only into the stores listed, **never into Git**.

| # | Service | Needed for | Phase | Where the secret goes |
|---|---|---|---|---|
| 1 | **GitHub** repository (private) | Code, CI/CD | 1 | — |
| 2 | **Supabase** — 3 projects (dev, staging, prod; prod on Pro plan for PITR) | Backend | 1–2 | Project URL + anon key → app env; service-role key → GitHub Actions secret `SUPABASE_SERVICE_ROLE_KEY_*`, Supabase Vault `cron_service_key`; DB password → `SUPABASE_DB_PASSWORD_*`; access token → `SUPABASE_ACCESS_TOKEN` |
| 3 | **Resend** (free: 3,000/month) + verified sending domain | Password-reset links, optional verification links, invites, reminders | 1 | Supabase Auth SMTP settings + `RESEND_API_KEY` function secret |
| 4 | **Google Cloud** OAuth clients (web, Android with SHA-256 of signing key, iOS) | Google sign-in | 2 | Supabase Auth provider settings |
| 5 | **Apple Developer Program** (USD 99/yr) — App ID, Services ID, Sign in with Apple key, APNs key | iOS build/distribution, Apple sign-in, push | 2 | App Store Connect API key → GitHub secrets; APNs `.p8` → Supabase function secret |
| 6 | **Google Play Console** (USD 25 one-time) + upload keystore | Android distribution | 2 | Keystore (base64) + passwords → GitHub secrets |
| 7 | **Firebase** project (FCM) + service account | Android push (and optionally iOS via FCM) | 4 | Service-account JSON → Supabase function secret |
| 8 | **Vercel** team + project | Web hosting, previews | 2 | Env vars per environment in Vercel |
| 9 | **Domain** (e.g. `promoney.pk`) + DNS access | Web, Universal/App Links, email | 2 | DNS |
| 10 | **Open Exchange Rates** (or Fixer) API key | Daily FX rates | 7 (earlier if multi-currency ships early) | Supabase function secret |
| 11 | **Groq** API key (free tier; Gemini key as fallback) | Monthly AI narrative (opt-in, aggregates only) | 7 | Supabase function secret |
| 12 | **Cloudinary** (free: 25 GB) | Receipt images, avatars, vault images | 6 | `CLOUDINARY_URL` function secret |
| 13 | **Sentry** (or similar) | Error monitoring | 2 | DSN per app (public), auth token → CI secret |
| 14 | **Uptime monitor** (Better Stack / UptimeRobot) | Availability alerts | 8 | — |
| 15 | **macOS build capacity** (GitHub macOS runners or Xcode Cloud) | iOS CI builds | 2 | — |

## 2. Environment matrix
| | development | staging | production |
|---|---|---|---|
| Supabase | local `supabase start` or `promoney-dev` | `promoney-staging` | `promoney-prod` |
| Branch / trigger | any branch, PR previews | merge to `main` | release tag `vX.Y.Z` (manual approval) |
| Web URL | Vercel preview | `staging.<domain>` | `app.<domain>` |
| Android id | `com.promoney.dev` | `com.promoney.staging` | `com.promoney` |
| iOS bundle | `pk.promoney.dev` | `pk.promoney.staging` | `pk.promoney` |
| Data | synthetic seed | synthetic | real |

## 3. Backend deployment (Supabase CLI)
```bash
supabase link --project-ref <ref> --workdir backend
```
```bash
supabase db push --workdir backend            # applies backend/supabase/migrations in order
```
```bash
supabase functions deploy --workdir backend   # Phase 2+
```
```bash
supabase secrets set --workdir backend GROQ_API_KEY=... OXR_APP_ID=... RESEND_API_KEY=... CLOUDINARY_URL=...
```
Vault secrets used by cron (run once per project in the SQL editor, values pasted by the owner):
```sql
select vault.create_secret('https://<ref>.supabase.co', 'project_url');
select vault.create_secret('<service-role-key>', 'cron_service_key');
```
Order of operations: staging first → smoke tests → production. Migrations are forward-only; emergency rollbacks use the reviewed scripts in `backend/database/rollback/` (Phase 2).

## 4. Web (Vercel)
Root directory `apps/web`; build `npm run build`. Env: `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY`, `NEXT_PUBLIC_SENTRY_DSN`, `NEXT_PUBLIC_VAPID_PUBLIC_KEY`. **Never** set a service-role key in Vercel. Previews per PR point at `promoney-dev`.

## 5. Android
Debug APK on every PR (`./gradlew assembleDebug`). Release AAB on tag (`./gradlew bundleRelease`), signed with the upload keystore decoded from secrets, then uploaded to the Play **internal testing** track (Gradle Play Publisher or `r0adkll/upload-google-play`). `versionCode` comes from the CI run number; `versionName` from the tag.

## 6. iOS
Xcode project generated from `apps/ios/project.yml` with XcodeGen (never committed). CI (`ios.yml`): `swift test` for ProMoneyCore on Linux and macOS, then `xcodegen generate` + `xcodebuild … -destination 'generic/platform=iOS Simulator' build`. Release: fastlane `match` (certificates in a private repo) or App Store Connect API-key signing → `gym` → `pilot` to TestFlight. Build number = CI run number.

## 7. What this Phase 1 session could and could not verify
* ✅ Migrations, RLS and finance engine against PostgreSQL 16 with a Supabase-compatible shim; TS reference engine; token contrast.
* ✅ (v3 session) 150/150 pgTAP assertions incl. onboarding + optional verification; web typecheck/tests/build; the web signup → onboarding wizard driven in Chromium against a stubbed Supabase API; Android `core` 14 JUnit tests through the Gradle wrapper.
* ❌ Not verified: anything on a real Supabase project (no credentials), pg_cron jobs, Edge Functions (not yet written), the Android `:app` module (Google Maven is unreachable from the authoring sandbox, so no Android SDK), and anything Swift (no Swift toolchain or macOS). The `android.yml` and `ios.yml` workflows are the first compile of those parts.
