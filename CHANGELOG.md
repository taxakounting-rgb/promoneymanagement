# Changelog
All notable changes follow [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/).

## [Unreleased] — Android app (full feature set)
### Fixed — Android app 0.6.1 (versionCode 9)
- **PDF export:**
  - Word wrapping cannot loop on a very narrow column.
  - A single cell with extremely long text is cut with "…" instead of running over the page footer.
- **Smoother toggles:** the sliding pill in segmented controls (Income/Expenses and similar) now moves in the layout phase, with no recomposition per frame. The Stats tab state uses primitive int state.
- **Faster builds:** Gradle parallel execution is on (`org.gradle.parallel=true`).

### Changed — Android app 0.6.0 (versionCode 8)
- **Welcome screen:**
  - Layout: it is designed for a 360 x 720 dp phone and scales with the screen, so small phones, large phones and tablets show the same proportions. The font-size setting is capped at 1.1x on this screen.
  - Coins and cards: they float on a smooth sine wave read only in the draw phase, with no per-frame recomposition (fixes the coin stutter).
  - Opening animation: staggered entry (cards rise in, coins pop, then headline, subtitle and button).
  - Get Started animation (1 s): the button folds into a circle, the cards lift away and the coins scatter, then the circle expands into the sign-up background (`ui/lock/Welcome.kt`).
- **Bottom bar:** the "+" button now sits inside the bar (48 dp gradient circle). The raised button and the empty space around it are gone.
- **Display size:** app-wide font scale is capped at 1.3x so layouts do not break at the largest font sizes.
- **PDF reports look like a bank statement:**
  - Header and footer: a branded header (logo, report title, generated date and time) and a footer with the disclaimer, "Developed by AuraXperts" and "Page X of Y".
  - Statement summary: Money in, Money out and Net boxes.
  - Table: a repeated shaded header row, zebra rows, and descriptions and account names that wrap instead of being cut. Amounts are right-aligned with thousands separators, negatives are red, and dates show as dd MMM yyyy.
  - Layout: smaller, simpler type, and landscape for wide tables.

### Added — Android app 0.6.0
- **"Developed by AuraXperts" signature:** a small one-colour AuraXperts wordmark (white in dark mode, black in light mode) at the bottom of the splash, the More page and About (`ui/components/Signature.kt`, `res/drawable-nodpi/auraxperts_signature.webp`; source logo in `shared/design-assets/auraxperts-logo.png`). About now scrolls.

### Fixed — Android app 0.5.1 (versionCode 7)
- **Home budget showed "—" for 1–2 s when coming back from another page.** Home's last figures (budget, net worth, cards, health) and profile now stay in memory for the whole app run under a fixed key (`rememberStableLoad`), scoped to the signed-in account, so Home shows them at once even when it is rebuilt. The reload runs the five server calls side by side instead of one after another.

### Changed — Android app 0.5.0 (versionCode 6)
- **Amounts show 2 decimals:** edit forms (transactions, refunds, bills, subscriptions, savings, cards, budgets, debts, receipt scan) and every report/export cell now show `1500.00` instead of the stored `1500.0000`. Values with real extra precision (for example FX rates) are kept as they are.
- **No more refresh spinner after every change:** after a save or a sync the screens swap the new data in silently; the spinner only shows for a manual pull-to-refresh. Returning to the app starts a sync but no longer reloads every screen.
- **Home budget no longer disappears:** the budget, net worth, cards and health cards keep their last value while they reload or if a reload fails (offline).
- **Quick actions:** Transfer replaced by Accounts on Home. The New transaction screen is Expense / Income only (card payments still use transfers from the account and card screens).
- **Export:** "All accounts" statement (date, account, description, category, type, currency, amount); new **Download** button saves the file to Downloads/ProMoney (Android 10+, file picker on older phones) next to **Share**.
- **Account deletion:** new **Delete immediately** option (type DELETE to confirm) next to the 30-day scheduled deletion. Backed by the new `public.delete_account_now()` (migration `20261201001800`), which only acts on `auth.uid()`, hands shared households (and shared budgets) to the next member, moves the user's share of other members' expenses to the payer, and cascades everything else. `private.tg_row_meta` now lets only that trusted server operation change `created_by`. New pgTAP file `090_delete_account_now.test.sql` (14/14); all 10 files pass.
- **Notifications on by default**; the Settings "Data" section was removed (Categories stays in Profile and More).
- **About:** shows the version name only; the server row was removed. Links to the new in-app **Privacy Policy** and **Terms & Conditions** (also in Profile and on the sign-up screen). The texts need a legal review before a store release.
- **First launch:** right after the splash the app asks once for notifications (Android 13+) and camera (receipt scan).
- **Email verification:** More shows "Not verified" under the email; Profile shows a "Verify your email" card at the top until the email is verified.
- **Smoother and faster:** the splash plays in about 2.2 s (tap to skip); cards animate in only when a screen opens, not while scrolling, so lists scroll without stutter.

### Changed — Android app 0.4.1 (versionCode 5)
- **Logo colours everywhere:** the Midnight theme now uses the wallet logo's blues (navy #00188D, royal #0144EF, bright #0897FF, cyan #00ABFC) instead of indigo/violet. This covers the dark and light schemes, the balance/plan/button gradients, the welcome cards, the scan line, shadows and icon tiles. Every colour still passes WCAG AA.
- **App icon and logo:** the launcher icon is the wallet logo on white (with a themed-icon layer). The in-app logo, the hero-card mark and the notification icon use the same logo; the old shield mark was removed.
- **Splash:** the soft bubbles in the top-right and bottom-left corners were removed.
- **Profile:** the Accounts / Transactions / Tracking-since strip was removed. The avatar on the header is now a white disc, so it stays readable in dark mode.

### Changed — Android app 0.4.0 (versionCode 4)
- **Splash:** the animated splash from the supplied `splash_1.html` now plays at app start (`ui/lock/Splash.kt`). The wallet body, pages, ring, clasp click, shine, wordmark wipe, tagline and progress bar use the same timings, about 3.5 s; tap to skip. In dark mode it is drawn on black with a light wordmark gradient. The image layers were extracted from the HTML as lossless WebP (`res/drawable-nodpi/splash_*.webp`). The system splash is now a plain black window, so there is no double logo.
- **One theme, Midnight:** the other palettes and the palette picker were removed. Settings › Appearance and Profile offer Dark / Light / System, and Dark is the default.
- **Receipt scan animation:** the photo sits in a scanner frame with breathing corner brackets and a sweeping indigo/cyan line. Step text ("Finding the merchant", "Reading the date"…) cycles with bouncing dots. A green check pops in when the scan is done, and the review form slides in. Scanning shows for at least 1.8 s; the animation is static when animations are off.
- **Transactions look like a bank statement:**
  - columns: Date | Details | Amount (Dr/Cr) | Balance;
  - a summary block above the rows: opening balance, money in, money out, closing balance;
  - a month switcher and an account filter.
  The running balance is shown for one account or several accounts that share a currency; pending rows do not move it. The account screen uses the same statement. (`core` `Statement`)
- **Exact order:** rows are ordered by date, then by entry time (`created_at`), then by id. Same-day rows no longer jump around. Room migration 1→2 adds `transactions.createdAt`, and the sync cursor is reset once so existing rows get it.
- **No manual refresh needed:** every screen reloads itself after any save, after a sync that brought changes, and when the app returns to the foreground (`DataBus`). The app syncs every 60 s while it is open. Loaded screens are cached, so going back shows data at once.
- **Budgets:**
  - overview card: what's left across all budgets, plus counts of budgets on track, near the limit and over;
  - budget cards: amount left, status, days left, and "you can spend about X a day";
  - budget detail:
    - previous/next period navigation;
    - edit name, overall limit, rollover and alert levels;
    - tap a category limit to edit or remove it;
    - the transactions counted in the period;
  - rollover is now applied: the unspent part of the last period is added to each limit (overspending is not carried);
  - the new-budget form has a currency picker, alert presets (50/80/100, 75/90/100, 80/95/100), removable category rows with no duplicates, and clear validation messages.
  (`core` `Budgets.shift/carryOver/daysLeft/perDay`)
- **Profile:**
  - a header with avatar, name, email and verified badge;
  - stats: accounts, transactions, tracking since;
  - edit name, country (full list) and time zone;
  - appearance and main currency;
  - change password (checks the current password first);
  - send an email-verification link;
  - links to notifications, categories, tags, security, export, and data & privacy;
  - sign out.
### Removed — Android app 0.4.0
- **Document Vault** (screen, route and client calls).
- **Sync tab** from More. Sync still runs in the background. If a change ever needs a decision, a banner on Home opens "Review changes".
### Fixed — Android app 0.4.0
- **Name shows as "Profile":** after you opened a screen and came back, the More tab sometimes showed the placeholder instead of your name. The last known name is now cached and shown while loading or offline.
- More › Accounts now reads "Bank, cash and wallet balances" instead of the old foreign-currency text.

### Changed — Android app 0.3.0 (versionCode 3): redesign
- **New look ("ProMoney Blue"):** the new default palette. The light background is #F0F4FF with white cards and #1A56DB as the primary colour, plus a navy dark mode. The 8 older palettes are still in Settings › Appearance. Light is now the default; dark and "system" are still available.
- **Font:** Plus Jakarta Sans everywhere, including amounts with tabular figures (SIL OFL 1.1). It replaces Inter and JetBrains Mono.
- **Bottom navigation:** Home · Stats · **+** · Plan · More (72 dp). The centre button is a 56 dp gradient button that opens Add Transaction straight away; there is no in-between sheet any more.
- **Splash / welcome:** a blue gradient with a card illustration and a "Get Started" button.
- **Home:**
  - a greeting with initials;
  - a gradient balance card showing net worth, this month's income and expenses (compact K/M) and budget used %;
  - quick actions to real features (Transfer, Goals, Budgets, Bills);
  - the last 5 transactions with "See all".
  The optional cards (budget, health, accounts, cards) and "Customize home" are kept.
- **Statistics screen (new):** an Income/Expenses toggle and a Weekly/Monthly/Yearly toggle. It shows a smooth line chart with a tooltip on the highest point, totals, and the matching transactions. The figures come from the local ledger; transfers are excluded and refunds reduce expenses (`core` `StatsSeries`).
- **Add Transaction:**
  - Expense / Income / Transfer toggle;
  - a large amount field;
  - a 4-column category grid with icons (single choice; the rest under "More");
  - a gradient "Save Transaction" button.
  After saving, a "Transaction saved successfully" toast appears and the app returns to Home.
- **Plan and More:** grouped white cards with 44×44 rounded icon tiles; a gradient Plan header; a profile card on More.
- **Design system:**
  - 20 dp cards with a soft shadow;
  - a press-scale effect on tappable items;
  - screens fade and slide up in 220 ms;
  - category icons and colours matched by name.
  No emojis anywhere, including notifications.
- **Logo:** a blue gradient and a white shield "P" mark. The launcher, splash and web icons were regenerated.
### Fixed — Android app 0.3.0
- `SyncEngineTest` now runs and passes (5/5). Robolectric downloads from a Maven mirror, the test uses an in-memory PKCE cache, and array upsert bodies are read correctly.
- The Light-theme warning colour on the new palette was below 4.5:1 contrast; it was darkened to #A14A07.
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
