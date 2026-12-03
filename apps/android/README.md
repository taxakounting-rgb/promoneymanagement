# Android app (Kotlin + Jetpack Compose)

The full ProMoney app for Android: native Compose screens (no WebViews), offline-first, on the shared Supabase backend.

## What's in it
| Area | Screens |
|---|---|
| Entry | Welcome (3 slides) · Sign up (name, email, password) · Sign in · Forgot password (email link) · Set new password · 4-step onboarding · App lock (PIN + fingerprint/face) |
| Home | Dashboard: net worth, this month's cash flow (transfers excluded), health score, accounts, cards, budget, recent transactions, sync status, optional verify-email banner |
| Transactions | List (month paging, kind/account/category filters, search, totals) · Add income / expense / refund · Edit · Detail · Delete · Transfer · Pay credit card · Duplicate warning · Foreign-currency amounts |
| Accounts | List (assets/liabilities, archived) · Add (cash, bank, wallet, card, loan…) · Detail with statement and running balance · Reconcile · Edit · Archive · Categories |
| Plan | Budgets (weekly/monthly/annual/custom, category limits, rollover, templates, 50/80/100% levels) · Credit cards + statements · EMI plans (convert purchase, schedule, settle early) · Debts & loans (borrowed/lent, schedule, payments interest-first, charges) · Payoff planner (Snowball vs Avalanche, Estimate) · Savings goals · Emergency fund · Bills · Subscriptions (price history) · Recurring (post now, skip, pause, cancel) · Financial calendar (month + week) |
| More | Reports (12 reports, charts + tables) · Export PDF / XLSX / CSV · Smart insights (health-score breakdown, unusual spending, trends, cash-flow warning, budget suggestion) · Family sharing (household, email invites, roles, shared expenses) · Document vault (private, 1 h links) · Scan receipt (ML Kit on-device OCR → review → form, never auto-saved) · Notifications · Settings · Security (PIN, biometrics, devices, sessions) · Profile · Data & privacy (export, delete with 30-day window) · Sync status · About |

## Architecture
* `core/`: pure Kotlin, no Android SDK. Validation, exact money (BigDecimal, half-even), amortisation (identical to SQL on all 723 fixture rows), health score, debt maths, payoff planner, budgets, recurrence, receipt parser, insights, CSV/XLSX writers, outbox rules.
* `app/`:
  * Compose + Material 3 + Hilt + Navigation (deep links `promoney://…`).
  * Data layer:
    * **Room** cache: accounts, categories, transactions, plus the outbox. Money is stored as exact text, never as REAL.
    * **SyncEngine** (WorkManager) implements `docs/architecture/sync-state-machine.md`: idempotent push, v3 backoff, three-way merge, and money conflicts parked for the user. It pulls the commit-ordered `sync_pull` feed.
    * Online repositories for everything else.
  * Reminders run on-device via WorkManager, so they work without a push server. All are off by default and respect quiet hours.
  * Session tokens are kept in `EncryptedSharedPreferences` (Keystore).
  * The PIN is stored as a PBKDF2 hash, with the shared lockout policy.

## Build and test
```bash
cp local.properties.example local.properties   # sdk.dir + PUBLIC Supabase URL/anon key
```
```bash
./gradlew -p core test                         # 29 domain tests (JDK only)
```
```bash
./gradlew :app:testDebugUnitTest               # row-contract tests (real DB rows, passing) + Robolectric sync-engine tests (not yet run — see testing-strategy)
```
```bash
./gradlew :app:assembleDebug :app:lintDebug    # debug APK in app/build/outputs/apk/debug
```
Row fixtures come from the migrated database: `testing/fixtures/gen-row-fixtures.sh` (needs PostgreSQL + pgTAP, like `test-local.sh`).

## Not done yet
* Firebase push (FCM) needs your `google-services.json`. Reminders already work on the device without it.
* Bundled Inter / JetBrains Mono fonts (MOB-FONTS). System fonts are used for now.
* Edge Functions for exchange-rate refresh, email, AI narrative and server PDF are still to be written. The app's own exports work offline.
* Play Store listing, signing key and store assets.
