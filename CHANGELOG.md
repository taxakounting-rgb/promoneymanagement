# Changelog
All notable changes follow [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/).

## [Unreleased] — Brief v3.0: direct signup, native onboarding, free-tier stack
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
