# Changelog
All notable changes follow [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/).

## [Unreleased] — Android app (full feature set)
### Added — Android app 0.2.0 (versionCode 2)
- **Colour themes:** 8 palettes (Indigo, Emerald, Ocean, Rose, Violet, Amber, Teal, Midnight), each in dark and light, with a live preview in Settings › Appearance. `core` `PalettesTest` checks every text/money colour against WCAG AA on every surface.
- **Animations:** screen transitions, cards fade/slide in, amounts count up, progress bars fill, list items animate. One switch turns them off; they are also off when the phone's "Remove animations" is on.
- **New logo:** a "P" with a coin on an indigo→violet gradient. Adaptive launcher icon (with a themed/monochrome layer), splash icon, an animated in-app logo (welcome, sign-in, About), and regenerated web icons plus `shared/design-assets/logo.svg`.
- **Unarchive / restore:** archived budgets (list section and detail button), archived savings goals, archived bills (bills can now be archived) and cancelled subscriptions (Reactivate also resumes renewals).
- **Customizable dashboard:** show, hide and reorder cards (`core` `DashboardLayout`, saved per device).
- **Tags:** add `#tags` to any transaction, manage them under Settings › Manage tags, and see the total spent per tag.
- **Receipt viewer:** the receipt photo is shown on the transaction (tap for full size) and can be removed.
- **Update check:** reads `app_config` — a banner when a newer version exists, a blocking screen below `min_supported_version`.
- Bundled fonts: Inter (text) and JetBrains Mono (amounts), SIL OFL 1.1.
### Fixed — Android app 0.2.0
- Sign-in/sign-up screens were always dark (hard-coded colours), even in light mode.
- A receipt scanned while offline was silently dropped. It is now kept on the device and uploaded once the transaction syncs.
- Paused or archived bills, and paused or cancelled subscriptions, still appeared in the calendar and still sent due reminders.
- Security › Devices never updated "last seen" or the app version after the first sign-in.
- Light theme: income green on the violet and midnight palettes was below 4.5:1 contrast.
### Added
- Android:
  - all modules of the brief, as native Compose screens: dashboard, transactions, transfers and card payments, accounts and reconciliation, budgets, credit cards and statements, EMI plans, debts and payoff planner, savings goals, emergency fund, bills, subscriptions, recurring, calendar, reports with PDF/XLSX/CSV export, receipt OCR (ML Kit, review before save), smart insights with health-score breakdown, family sharing, document vault, notifications, settings, security (PIN + biometrics, devices, sessions), profile, data & privacy, sync status, categories, welcome slides;
  - offline-first ledger: Room cache + outbox + `SyncEngine` (sync_pull feed, idempotent push, v3 backoff, three-way merge, money conflicts parked), WorkManager sync and on-device reminders;
  - `core`: amortisation identical to SQL on all 723 fixture rows, health score, debt maths, payoff planner, budgets, recurrence, receipt parser, insights, CSV + dependency-free XLSX, outbox rules (29 tests).
- `testing/fixtures/gen-row-fixtures.sh` + `RowContractTest`: every Android model decodes real rows dumped from the migrated database.
- Robolectric `SyncEngineTest` (offline write → exactly one push, backoff, money conflict parked, merge, pull never overwrites pending edits).
- CI runs Android unit tests; `amortization-rows.json` freshness check.
### Fixed
- **`fx_rate` infinite recursion** (migration `20261201001700`): with no stored rate, `fx_rate('USD','PKR')` called itself until "stack depth limit exceeded", so net worth failed for anyone holding a foreign-currency account before the first rate refresh. New pgTAP suite `080_fx_rates` (fails without the fix, passes with it).
### Changed
- iOS paused (Android first).

## [0.2.0] — Brief v3.0: direct signup, native onboarding, free-tier stack
### Added
- **Direct signup everywhere:** full name + email + password (8+) → signed in → 4-step onboarding (currency → first account → monthly budget, skippable → done) on web, Android and iOS. No phone, SMS/OTP, CAPTCHA or confirmation gate.
- `20261201001600_v3_onboarding.sql`: `complete_onboarding()` (atomic, idempotent, RLS-respecting), optional `mark_email_verified()` with a JWT `amr` check + `profiles.email_verified_at`, `subcategories` view.
- pgTAP `070_onboarding` (27 assertions; 150 in total).
- Web: `/onboarding` wizard, onboarding gate on app routes, dismissible verification banner, `testing/e2e` browser test against a stubbed Supabase API (runs in CI).
- Android: Gradle project (wrapper 8.14.3, version catalog); `core` pure-Kotlin module (signup validation, exact money, onboarding state machine, PIN lockout policy) with 14 JUnit 5 tests; Compose `app` with Hilt, supabase-kt, encrypted session storage, signup/login/reset/onboarding/home.
- iOS: `ProMoneyCore` Swift package (same rules + XCTest) and a SwiftUI app (XcodeGen) with Keychain sessions, signup/login/reset/onboarding/home.
- `shared/validation-specs/signup-vectors.json`, run by the web, Android and iOS test suites.
- Docs: `setup.md` (free services), `scaling.md`, `architecture.md`, `database.md`, `security.md`, `api.md`, `architecture/sync-state-machine.md`; decisions D-16…D-21.
- OpenAPI 1.1: onboarding RPCs and the v3 `/v1` Edge Functions (currency-refresh, send-notification, send-email, ai-insights, generate-pdf, generate-excel, process-webhook).
- CI: `android.yml`, `ios.yml`, web E2E job, setup-SQL freshness check; Dependabot.
- `backend/supabase/scripts/build-setup-sql.mjs` (regenerates the one-paste setup SQL; byte-identical to the previous hand-made file).
### Changed
- English only: Urdu dictionary, language toggle and RTL styles removed from the web app (strings remain externalised).
- Design tokens v3: indigo-violet-cyan, dark-first; Inter + JetBrains Mono (figures); emerald income, rose expense.
- Supabase Auth config: `enable_confirmations = false`, minimum password length 8.
- Web auth cookies are now httpOnly + Secure (production) + SameSite=Lax.
- Providers: Groq/Gemini instead of OpenAI, Cloudinary for images, Resend for email, Postgres-backed rate limiting instead of Upstash, no SMS provider.

## [0.1.0] — Web app v0.1
### Added
- `apps/web`: Next.js 15 PWA — auth (sign up / in / reset, email callback), dashboard, accounts (incl. credit cards),
  transactions (income, expense, transfer / card payment), settings; English + Urdu RTL; dark/light; installable on Android.
- `backend/supabase/setup/supabase-setup.sql`: one-paste database setup for a new Supabase project.
- `.github/workflows/web.yml`: typecheck, tests, build.
### Fixed
- `private.purge_expired_data()` moved to the platform migration so the hardening migration no longer depends on the cron migration.

## Phase 1: Foundation
### Added
- Product, architecture, sync, auth, testing, UX (web/Android/iOS) specifications and backlog.
- 15 Supabase migrations: 54 tables, RLS on all, composite ownership FKs, soft delete, versioning, audit log,
  commit-ordered sync change log, finance engine (exact half-even rounding, amortisation, simple interest,
  balances, cash flow, net worth, transfers, debt payments), storage buckets/policies, cron jobs, privilege hardening.
- pgTAP suites (123 assertions) and a plain-Postgres Supabase shim for CI.
- TypeScript reference finance engine with shared JSON vectors; SQL ⇄ TS parity check.
- Design tokens with generators for CSS, Compose and SwiftUI and a WCAG contrast gate.
- OpenAPI 3.1 contract.
