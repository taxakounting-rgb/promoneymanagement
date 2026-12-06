# Android app (Kotlin + Jetpack Compose)

The full ProMoney app for Android: native Compose screens (no WebViews), offline-first, on the shared Supabase backend.

## What's in it
| Area | Screens |
|---|---|
| Entry | Welcome (3 slides) · Sign up (name, email, password) · Sign in · Forgot password (email link) · Set new password · 4-step onboarding · App lock (PIN + fingerprint/face) |
| Home | Dashboard: balance card (net worth, month income/expenses, budget %), quick actions, last 5 transactions, this month's cash flow (transfers excluded), health score, accounts, cards, budget, recent transactions, sync status, optional verify-email banner, update banner · Customize (show/hide/reorder cards) |
| Transactions | List (month paging, kind/account/category filters, search, totals) · Add income / expense / refund · Edit · Detail (receipt photo, #tags) · Delete · Transfer (from account screens) · Pay credit card · Duplicate warning · Foreign-currency amounts |
| Accounts | List (assets/liabilities, archived) · Add (cash, bank, wallet, card, loan…) · Detail with statement and running balance · Reconcile · Edit · Archive · Categories |
| Plan | Budgets (weekly/monthly/annual/custom, category limits, rollover, templates, 50/80/100% levels, archive/unarchive) · Credit cards + statements · EMI plans (convert purchase, schedule, settle early) · Debts & loans (borrowed/lent, schedule, payments interest-first, charges) · Payoff planner (Snowball vs Avalanche, Estimate) · Savings goals (archive/restore) · Emergency fund · Bills (pause, archive/restore) · Subscriptions (price history, cancel/reactivate) · Recurring (post now, skip, pause, cancel) · Financial calendar (month + week) |
| Stats | Income/Expenses × Weekly/Monthly/Yearly line chart from the local ledger, totals, matching transactions |
| More | Reports (12 reports, charts + tables) · Export PDF / XLSX / CSV · Smart insights (health-score breakdown, unusual spending, trends, cash-flow warning, budget suggestion) · Family sharing (household, email invites, roles, shared expenses) · Scan receipt (ML Kit on-device OCR → review → form, never auto-saved) · Notifications · Settings (Midnight theme: dark / light / system, animations, tags) · Security (PIN, biometrics, devices, sessions) · Profile · Data & privacy (export, delete with 30-day window or immediately) · About (Privacy Policy, Terms & Conditions) |

## Look and feel
* **Design:**
  * Default palette "ProMoney Blue": #F0F4FF background, white 20 dp cards, #1A56DB primary.
  * Bottom bar: Home · Stats · + · Plan · More.
  * 44 dp icon tiles, a press-scale effect, and 220 ms fade/slide screen transitions.
  * Shared pieces live in `ui/components/Design.kt` and `ui/shell/BottomBar.kt`.
* **Theme:** Midnight only (`core/theme/Palettes.kt`), in dark (default), light or system mode; every text and money colour is tested for WCAG AA contrast (`PalettesTest`).
* **Splash:** `ui/lock/Splash.kt` replays the supplied HTML splash animation (WebP layers in `res/drawable-nodpi`).
* **Auto-refresh:** `data/DataBus.kt` bumps after saves and data-changing syncs; `rememberLoad` reloads on it, so no screen needs a manual refresh. Background sync runs every 60 s in the foreground; conflicts surface on Home.
* **Statement order:** Room v2 adds `transactions.createdAt`; rows sort by date, entry time, id (`core` `Statement`).
* **Motion:** screen transitions, card enter (only when a screen opens, never while scrolling), amount count-up, progress fill and list re-ordering. It turns off with the in-app switch or the system "Remove animations" setting.
* **Logo:** the wallet logo. Adaptive launcher icon = white background + PNG foreground and monochrome (themed icons) layers in `res/mipmap-<density>/`; the in-app `LogoMark` uses `res/drawable-nodpi/logo_mark.webp`. Sources: `shared/design-assets/logo-wallet.png` (transparent) and `play-store-icon-512.png`.
* **Font:** Plus Jakarta Sans (amounts use tabular figures), bundled in `res/font` (SIL OFL 1.1, texts in `assets/licenses`).

## Architecture
* `core/`: pure Kotlin, no Android SDK. Validation, exact money (BigDecimal, half-even), amortisation (identical to SQL on all 723 fixture rows), health score, debt maths, payoff planner, budgets, recurrence, receipt parser, insights, CSV/XLSX writers, outbox rules.
* `app/`:
  * Compose + Material 3 + Hilt + Navigation (deep links `promoney://…`).
  * Data layer:
    * **Room** cache: accounts, categories, transactions, plus the outbox. Money is stored as exact text, never as REAL.
    * **SyncEngine** (WorkManager) implements `docs/architecture/sync-state-machine.md`: idempotent push, v3 backoff, three-way merge, and money conflicts parked for the user. It pulls the commit-ordered `sync_pull` feed.
    * Online repositories for everything else.
  * Reminders run on-device via WorkManager, so they work without a push server. All are on by default (each can be turned off in Settings) and respect quiet hours.
  * Session tokens are kept in `EncryptedSharedPreferences` (Keystore).
  * The PIN is stored as a PBKDF2 hash, with the shared lockout policy.

## Build and test
```bash
cp local.properties.example local.properties   # sdk.dir + PUBLIC Supabase URL/anon key
```
```bash
./gradlew -p core test                         # 38 domain tests (JDK only)
```
```bash
./gradlew :app:testDebugUnitTest               # row-contract (4) + Robolectric sync-engine (5) tests, all passing
```
```bash
./gradlew :app:assembleDebug :app:lintDebug    # debug APK in app/build/outputs/apk/debug
```
Row fixtures come from the migrated database: `testing/fixtures/gen-row-fixtures.sh` (needs PostgreSQL + pgTAP, like `test-local.sh`).

## Not done yet
* Firebase push (FCM) needs your `google-services.json`. Reminders already work on the device without it.
* Edge Functions for exchange-rate refresh, email, AI narrative and server PDF are still to be written. The app's own exports work offline.
* Play Store listing, signing key and store assets.
