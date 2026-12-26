# ProMoney Management

Personal finance platform: **Android (Kotlin + Jetpack Compose)** and **Web (Next.js PWA)** on one **Supabase** backend (iOS paused — Android first), built entirely on **free-tier services**. English only. Default currency PKR; every ISO 4217 currency is supported.

> **Status:** the Android app covers every module of the brief (offline-first, exact money). It builds, lints, and passes its unit tests; it has not yet been run against a live Supabase project. Web v0.1 covers signup/onboarding/dashboard/accounts/transactions. Admin panel (`apps/admin`) controls users, plans, features, payments and announcements. Backend: 24 migrations, 329 pgTAP assertions.

## Start here
| I want to… | Go to |
|---|---|
| Set up Supabase, Vercel, Resend, Cloudinary, Groq, push, CI (all free) | [docs/setup.md](docs/setup.md) |
| Run the admin panel (users, plans, features, payments, announcements) | [apps/admin/README.md](apps/admin/README.md) |
| Understand the system | [docs/architecture.md](docs/architecture.md) |
| See the database | [docs/database.md](docs/database.md) · [ERD](docs/database/erd.md) |
| Review security | [docs/security.md](docs/security.md) |
| Call the API | [docs/api.md](docs/api.md) · [openapi.yaml](shared/api-contracts/openapi.yaml) |
| Know when to upgrade from free tiers | [docs/scaling.md](docs/scaling.md) |
| Approve decisions | [docs/planning/open-decisions.md](docs/planning/open-decisions.md) |

## Phase 1 deliverables (brief v3.0 §19)
| # | Deliverable | Location | Verified |
|---|---|---|---|
| 1 | Product requirements | [docs/product/PRD.md](docs/product/PRD.md) | review |
| 2 | System architecture + component diagram | [docs/architecture.md](docs/architecture.md), [detail](docs/architecture/system-architecture.md) | review |
| 3 | Repository structure | [docs/architecture/repository-structure.md](docs/architecture/repository-structure.md) | — |
| 4 | ERD (all tables) | [docs/database/erd.md](docs/database/erd.md), generated from the migrated DB | generated |
| 5 | PostgreSQL migrations with RLS | [backend/supabase/migrations](backend/supabase/migrations): 24 migrations, 58 tables + 1 view (+ 12 admin tables in the private schema) | ✅ 329/329 pgTAP assertions |
| 6 | OpenAPI spec (RPCs + all `/v1` Edge Functions) | [shared/api-contracts/openapi.yaml](shared/api-contracts/openapi.yaml) | ✅ Redocly lint valid |
| 7 | Financial calculation spec | [shared/financial-specs](shared/financial-specs) (+ vectors + TS reference) | ✅ SQL ⇄ TS identical on 723 rows |
| 8 | Design tokens (indigo-violet-cyan) | [shared/design-tokens](shared/design-tokens) → CSS / Kotlin / Swift | ✅ 111/111 WCAG AA pairs |
| 9 | Free-service setup guide | [docs/setup.md](docs/setup.md), [docs/scaling.md](docs/scaling.md) | review |
| 10 | Web signup → onboarding → dashboard | [apps/web](apps/web) | ✅ typecheck, tests, build; browser E2E vs stubbed API |
| 10b | Admin panel | [apps/admin](apps/admin) | ✅ typecheck, tests, build; browser E2E (46 checks) against a local database |
| 11 | Android app (all modules) | [apps/android](apps/android) | ✅ builds (debug + minified release), lint 0 errors, `core` 49/49, app unit tests 35/35 (row-contract, sync-engine, family settle-up, debt schedule status, signup errors, entitlements, platform header) (v0.9.2) |
| 12 | iOS signup + onboarding wizard | [apps/ios](apps/ios) | ⏸ paused (Android first); never compiled |
| 13 | Offline sync state machine | [docs/architecture/sync-state-machine.md](docs/architecture/sync-state-machine.md) | server side ✅ tested |
| 14 | Testing strategy + critical cases | [docs/testing/testing-strategy.md](docs/testing/testing-strategy.md) | — |
| 15 | Backlog with acceptance criteria | [docs/planning/backlog.md](docs/planning/backlog.md) | — |

## Signup (v3): one form, no extra steps
Full name + email + password (8+) → signed in → **Step 1 of 4: currency** (PKR pre-selected) → **2: first account** (cash / bank / wallet + balance) → **3: monthly budget** (skippable) → **4: done** → dashboard. No phone number, SMS code, CAPTCHA or email-confirmation gate. A dismissible banner offers optional email verification. Password reset is an emailed link. The wizard commits in one atomic, idempotent database call (`complete_onboarding`), the same on all three platforms.

## Run the checks
Requirements: Node 22+, PostgreSQL 15+ with pgTAP, JDK 17+.
```bash
export PGHOST=localhost PGPORT=5432 PGUSER=postgres   # superuser connection
```
```bash
backend/supabase/scripts/test-local.sh                 # fresh DB → shim → 23 migrations → pgTAP
```
```bash
backend/supabase/scripts/sync-commit-order-check.sh    # sync guarantee with two concurrent sessions
```
```bash
node testing/cross-engine/amortization-parity.mjs      # SQL vs TypeScript, every row of every vector
```
```bash
node --test shared/financial-specs/reference/reference.test.ts
```
```bash
node shared/design-tokens/build.mjs                    # contrast gate + regenerate platform tokens
```
```bash
cd apps/web && npm ci && npm run typecheck && npm test && npm run build
```
```bash
testing/e2e/run-onboarding-e2e.sh                      # web signup → wizard in Chromium (needs Playwright)
```
```bash
cd apps/android && ./gradlew -p core test :app:testDebugUnitTest :app:assembleDebug   # Android: domain, contract, sync tests + APK
```
```bash
swift test --package-path apps/ios/ProMoneyCore        # iOS domain rules (macOS or Linux)
```
CI runs all of these (`.github/workflows/{backend,web,android,ios}.yml`), plus the Android APK build and the iOS simulator build.

## Ground rules (enforced, not just documented)
* No floating point for money: NUMERIC(19,4) in SQL, exact decimals in TS, BigDecimal (HALF_EVEN) on Android, Decimal on iOS, decimal strings on the wire. Schema tests fail on any float column.
* No hard deletes; soft delete plus an audit log on every financial mutation.
* RLS on every table; composite `(id, user_id)` foreign keys make cross-user references impossible.
* Credit-card payments are transfers, never expenses; transfers never count as income/expense.
* No secrets in Git (`.env.example` only; gitleaks in CI). The service-role key never reaches a client. Web auth cookies are httpOnly + Secure.
* No WebViews: Android is Compose, iOS is SwiftUI.
