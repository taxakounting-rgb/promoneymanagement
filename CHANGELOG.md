# Changelog
All notable changes follow [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/).

## [Unreleased] — Android app (full feature set)
### Changed — Speed, admin switches for Android only, Android 0.9.2 (versionCode 22), database 2700
- **Faster sign-up.** Creating the default categories looked up each parent category without an index, so every sign-up read every user's categories. Measured on a local copy with 2,000 users and 82,000 categories: one sign-up took 176–200 ms before and 6–9 ms after; 2,000 sign-ups took 352.7 s before and 10.8 s after. The time zone check now runs only when the time zone is set or changed.
- **Indexes.** Every per-user table and every foreign key now has an index (72 new indexes), plus transactions by user, category and date for category reports. Lists of bills, savings goals and recurring rules went from a full table scan (1.2–1.5 ms at 2,000 users, growing with every user) to an index scan (0.04 ms).
- **Admin switches apply to the Android app only.** Feature on/off and closed sign-ups no longer affect the iOS and web apps. Android 0.9.2 marks its requests with the header `x-pm-platform: android` and its sign-ups with `platform: android`. Android 0.9.1 and older do not mark their requests, so the database does not refuse them (0.9.1 still hides switched-off screens).
- **Android: fewer requests.** Savings goals, budgets and the Budgets, Savings and Subscriptions reports now load in two requests instead of one per goal, budget or subscription.
- **Admin panel: one round trip per page.** The sign-in check verifies the token locally when the Supabase project uses asymmetric JWT keys, and each page starts its data requests at the same time as the admin check. Measured with a simulated 150 ms round trip: pages took 373–555 ms before and 209–234 ms after, and Supabase Auth calls per page went from 6–11 to 0.
- No existing column, function argument or result field was changed.
### Added — Feature switches enforced by the database, admin panel tools, Android 0.9.1 (versionCode 21), database 2600
- **Switching a feature off now really stops it.** Migration `20261201002600_admin_enforcement.sql` (schema version 2600) adds a check on the database tables of 11 features: budgets, bills, subscriptions, savings goals, emergency fund, debts, credit cards, EMI plans, committees and family sharing. While a feature is off for a user (for everyone, for their plan, or for them alone), new entries are refused with `feature_disabled`, from any app version. Existing entries can still be opened, edited and deleted. A personal override that switches it on wins. Scheduled jobs are not affected. A create that the app sends again with the same id is still ignored as a duplicate, not refused. Onboarding still finishes when Budgets is off: the optional first budget is skipped.
  - Calendar, payoff planner, receipt scan, insights, reports, exports and app lock are screens inside the app: app 0.9.1 hides them, while older apps keep showing them.
- **Faster admin lists:** the users list, dashboard and exports read each user's plan with one query instead of one call per user. With 5,000 users, the users list takes about 17 ms and the dashboard about 23 ms in the local database.
- **Admin panel:**
  - **Revenue page:** paid revenue by month (3, 6, 12 or 24 months), by plan and by payment method, refunds, monthly recurring revenue, paying and trial users, plans ending in 30 days, plans expired in the last 30 days, and pending payments.
  - **Users:**
    - Bulk actions on the ticked users: change plan, move to the default plan, switch a feature on or off, block, unblock, mark email confirmed, sign out everywhere. Each user is handled separately, so one failure does not stop the others. Up to 500 users at a time.
    - Sorting: newest, oldest, last sign-in, email, name.
    - New filters: on a paid plan, active in 7 days, not seen in 30 days, setup not finished.
    - **Download CSV** of the filtered list (admins and owners only; logged).
  - **User page:** support notes, the phones and app versions the user has used, record counts for every feature, and a link to the full activity log for that user.
  - **Features page:** shows whether each switch is enforced by the database or only hidden by the app, how many users have data in it, and how many personal overrides force it on or off.
  - **Dashboard:** active today and in 30 days, paying users, email not confirmed, setup not finished, the newest users, and warnings when maintenance mode is on, sign-ups are closed or features are switched off.
  - **Payments:** Download CSV and a link to the revenue report. **Activity log:** search by admin or user email.
  - CSV cells that start like a formula are written as text, so spreadsheet apps do not run them.
  - The menu shows a small dot while a page loads.
- **Android 0.9.1** (on top of 0.8.6; every 0.8.6 feature is unchanged) brings back the 0.9.0 panel support and adds to it:
  - Feature locks in Plan and More, also for links and notifications; Export only offers the allowed file types; App lock follows the plan.
  - Announcements on Home, the maintenance screen, the plan on the profile card, the note for a blocked account, and the sign-ups-closed message.
  - New: when the server refuses a switched-off feature, the app says "This feature is not available on your plan right now" and reloads the switches, so the screen locks at once.
  - New: **Add account** hides the Credit card type while Credit cards is switched off.
  - Works with database 2500 or later.
- Tests: 53 new pgTAP assertions (`170_admin_enforcement`), 6 admin unit tests, 24 browser checks against a local server, and 33 Android app unit tests.
### Added — Admin panel, database 2500
- **Admin panel** (`apps/admin`, a separate Next.js site; deploy as a second Vercel project). Sign in with a ProMoney account that has admin access. Pages:
  - **Dashboard:** users, sign-ups per day (30 days), active in 7 days, plans ending soon, blocked users, payments this month.
  - **Users:** search and filters (blocked, email not confirmed, admins, deletion scheduled, plan ending, plan expired). On a user: rename, confirm email, send a password-reset email, set a new password (signs them out everywhere), sign out everywhere, give a plan with an end date, switch single features on or off for that user, record payments, see their financial data (only after typing a reason; every view is logged), block for 1/7/30 days or until unblocked, delete the account.
  - **Plans:** create and edit plans (price, billing period, trial days), pick the default plan. **Features:** switch any of 19 features off for everyone, or choose which plans include it.
  - **Subscriptions** and **Payments** (cash, bank transfer, JazzCash, Easypaisa, card, Google Play; totals by currency; card numbers are refused). A payment can put the user on its plan until the last paid day.
  - **Announcements** for everyone, one plan or one user, with start and end dates. **App settings:** maintenance mode and message, sign-ups open, support email, minimum and latest app version. **Admins** (owner, admin, support) and an **Activity log** of every admin change.
  - Security: only the public anon key is used, never the service-role key. Admin data lives in the `private` schema; every action goes through a `public.admin_*` function that checks the role and writes the log. Session cookie is httpOnly.
- **Database:** migration `20261201002500_admin_console.sql` (schema version 2500): plans, features, per-user overrides, subscriptions, payments, announcements, settings, admins and audit log, plus `my_entitlements()`, `app_public_config()` and `mark_announcement_read()` for the apps. Bootstrap the first owner with `select private.grant_platform_admin('you@example.com', 'owner');`. 55 new pgTAP assertions.
- At this release the Android app stayed at 0.8.6, so feature on/off, announcements, maintenance mode and the plan name had no effect in the app (see 0.9.1 above).
### Added / Fixed — Android app 0.8.6 (versionCode 19), database 2400
- **Sign up with an email that already has an account** now says "An account with this email already exists. Sign in instead." instead of "Something went wrong", however Supabase answers (`user_already_exists`, `email_exists`, or the stand-in user with no identities that it returns when "Confirm email" is on). When Supabase cannot send an email (SMTP settings), the app says "We could not send the email right now" instead of "Something went wrong".
- **Lock screen: no Unlock button.** A PIN saved by an older version (length not known yet) is checked as soon as 6 digits are typed, or when typing pauses with 4 or 5 digits; a small spinner shows while it is checked. Every check counts as a try, as before.
- **Emergency fund: Edit and Delete** in the top bar. Edit changes the months to cover and how monthly expenses are measured (3-month average, 6-month average or a manual amount); the target follows. Delete removes the fund and its history after confirmation (no money moves).
- **Subscriptions show Payment history** (date, account, amount for the last year) instead of Price history.
- **Goal screen:** the needless "Open" button on the goal card is gone; **Edit** moved to the top bar, so Add money and Withdraw fit on one line.
- **Buttons stay on one line** everywhere two or three share a row (Record repayment, Convert to EMI, Edit budget…): the label shrinks a little instead of wrapping.
- **Delete a credit card** from its screen (with confirmation): the card, its purchases, payments, statements and EMI plans are removed; bills and subscriptions charged to it are unlinked.
- **Convert to EMI with no purchases** says "No purchases on this card yet" with an **Add purchase** button, instead of an empty picker.
- **Data & privacy → Clear all data:** start fresh with the same account (type CLEAR to confirm). Accounts, transactions, transfers, budgets, cards, EMI plans, debts, goals, emergency fund, bills, subscriptions, reminders, committees, documents, receipt photos and exports are erased, with their audit copies and sync log; categories go back to the defaults; onboarding starts again. The sign-in, profile, settings and family groups stay (a family expense keeps its amount but loses the link to the erased entry). The user's other phones drop their copies on their next sync.
  - Database: migration `20261201002400_clear_my_data.sql` (schema version 2400): `public.clear_my_data()`, `profiles.data_cleared_at`, and `sync_pull()` reports it. 17 new pgTAP assertions; the end-to-end walk clears data against the local server and checks a second phone catches up.
- 4 new unit tests for the signup errors.

### Added — branded auth emails (no app change)
- ProMoney email templates in `backend/supabase/templates/` (verify email, reset password, change email, confirm signup), registered in `config.toml` and documented in `docs/setup.md` §1.2. The "Verify email" message no longer says "Your sign-in link".
- The sender name ("ProMoney" instead of "Supabase Auth") comes from custom SMTP in the Supabase Dashboard (`docs/setup.md` §3); a commented `[auth.email.smtp]` sample reads the password from the environment.

### Added / Changed — Android app 0.8.5 (versionCode 18), no server change
- **Choose a 4- or 6-digit PIN.** Setting or changing the PIN is now a full screen with the app's keypad: pick 4 digits or 6 digits, type the PIN, then type it again. Each step moves on by itself after the last digit (no OK button). Security shows the length ("Change PIN (4 digits)").
- **New lock screen** in the app's style: logo, "Welcome back", one dot per digit, round keys, fingerprint key beside 0 (when fingerprint unlock is on) and delete beside it.
  - The app opens as soon as the last digit is typed: 4 digits for a 4-digit PIN, 6 for a 6-digit PIN. There is no OK key any more.
  - A PIN saved by an older version has no known length: an **Unlock** button appears under the keypad once 4 digits are typed, and the length is remembered after the first correct entry.
  - A wrong PIN shakes the dots, vibrates and shows how many tries are left.
  - **Forgot PIN?** signs this phone out (after confirmation) so you can sign in with your password and set a new PIN.
  - Checking the PIN runs off the main thread, so the keypad never freezes.

### Fixed — Android app 0.8.4 (versionCode 17), database 2300 (no server change)
- **A new account still showed the previous account's data.** Two gaps in 0.8.3:
  - **Sign up** went straight to onboarding without checking whose data was on the phone. Signing up now always clears the phone first (data, settings, PIN).
  - Data left by an older version records no owner. 0.8.3 kept it whenever a change was still waiting to be sent ("Cash · pending") and then recorded the new account as its owner. Now the server is asked whether the phone's accounts belong to the signed-in user; if they do not, everything is wiped, waiting changes included (they could never be sent under another account). If the server cannot be reached, nothing is synced until it can be checked.
  - The owner recorded by 0.8.3 is not trusted: every phone is checked once again.
  - Sync never runs before this check, so one account's waiting changes are never sent under another.
- 4 new sync tests replace the unknown-owner test; the end-to-end walk now switches between two accounts on one phone against the local server.

### Fixed — Android app 0.8.3 (versionCode 16), database 2300 (no server change)
- **Another account no longer sees the previous account's data.** The phone's data now belongs to one account: when a different account signs in (or signs up) on the same phone, the previous account's data, settings and PIN are wiped first and the new account's data is downloaded. A sync that was still running when someone signed out can no longer write the old account's data back after the wipe. Screens' remembered figures are cleared at the same time.
- **Signed out when the session ends anywhere:** if the account is deleted on another phone, or the session is revoked or expires, the app clears this phone and opens Login instead of showing the old figures.
- **Delete account (30 days) signs you out** right away (sign in before the date to cancel). **Delete now** already signed out.
- 3 new sync tests (account change wipes, unknown-owner data, wipe during a running sync).

### Fixed — Android app 0.8.2 (versionCode 15), database 2300
- **Deleting an account now erases everything.** Before, the login, profile and all records were removed, but the user's audit history (which keeps copies of every record they changed), their sync log and their files (receipt photos, documents, avatar, exports) stayed on the server.
  - `private.erase_user()` removes those too; in other household members' history the user's id is cleared. Files are removed by the app through the Storage API (owners may now delete their own files), and by the server where the project allows it.
  - **Delete account (30 days)** now really happens: when the user opens the app after the date the account is erased and the app opens Login; the daily job erases it too where scheduled jobs are set up.
  - On the phone: local data, saved session, settings, app PIN, pending receipt photos and cached files are cleared.
  - Database: migration `20261201002300_delete_account_everything.sql` (schema version 2300), 16 new pgTAP assertions.

### Added / Fixed — Android app 0.8.1 (versionCode 14), database 2200
- **Delete account now:** the account was deleted on the server but the app showed "Something went wrong" and stayed on Settings. Functions that return nothing answer with an empty body, which the app failed to read; that is now treated as success. After deleting, the saved session and this phone's data are always cleared and the app opens the Login page.
- **Debts & loans:**
  - **Edit debt** (top bar): name, type, email, due date and notes can always change; amount, start date, interest, months and account can change until the first payment (the schedule is rebuilt to match).
  - **Delete debt** (with confirmation): its payments, charges, schedule and every entry it made in your accounts are removed.
  - Tap a payment to **Edit** (correct amount, date, account) or **Delete** it; a settled debt becomes active again. Charges are listed and can be edited or deleted.
  - New debts are saved in one server step. When an account is chosen, **Add this money to the account balance** (borrowed) or **Take this money out** (lent) records it in that account; editing or deleting the debt keeps it in step.
  - **Write off** / **Mark as forgiven** and **Reopen**. The currency is picked from a list (a typed code that does not exist was refused with "Something went wrong").
  - The installment schedule shows Paid, Partly paid, Overdue and Due from the payments made.
  - Rule-breaking values (dates, rate above 100 %, months outside 1-480) now get a clear message instead of "Something went wrong".
- **Committees:** **Edit** (name, organizer, installment, members, frequency, first round, your turn, notes). Undo of a round and Delete committee no longer show "Something went wrong" (same empty-answer fix). A round can be paid on any date from the day the committee was added, as the server allows. Currency is picked from a list.
- **Payoff planner:** the monthly amount can be cleared and typed freely (it used to snap back), with quick buttons (Minimum, x1.25, x1.5, x2). Shows total owed, the payoff order, which plan saves the most interest, and debt-free month. Switch between currencies when you owe in more than one. A clear message when the amount is below the minimums or would take more than 50 years.
- **Smoother start:** the sync and reminder jobs on opening the app run off the main thread and start 2 s after the first screen; the launch animation is shorter (1.2 s); the first screen waits at most 1.2 s for the onboarding check.
- Database: migration `20261201002200_debts_manage.sql` (`create_debt`, `update_debt`, `delete_debt`, `delete_debt_payment`, `update_debt_payment`, `update_debt_charge`, `delete_debt_charge`, `update_committee`; schema version 2200), 30 new pgTAP assertions. `supabase-upgrade.sql` includes it.

### Added / Fixed — Android app 0.8.0 (versionCode 13), database 2000
- **Committees (BC / ROSCA):** new in Plan, next to EMI Plans.
  - Add a committee with its installment, number of members, how often (weekly, every 2 weeks, monthly), first round date, your turn, and the organizer. A committee you joined earlier can be added mid-way: rounds you already paid and the pot (if already received) are recorded without moving money today.
  - Committee page: pot, progress bar, your turn and its date, paid in so far, left to pay, and whether the committee owes you or you still owe. Every round shows Paid, Overdue, Due next or Upcoming.
  - **Pay round** moves the installment from your bank, cash or wallet account into the committee's own account; **Received pot** moves the pot out of it. These are transfers, so income and expense figures stay correct, and the committee account's balance is your position. Any payment can be undone. **Mark completed**, **Reopen** and **Delete** (money goes back to the accounts it came from).
  - Unpaid rounds and your pot date appear in the Financial calendar (new Committees filter), and a reminder comes 2 days before, the day before and on the due date.
  - Database: migration `20261201002000_committees.sql` (tables `committees`, `committee_payments`, functions `create_committee`, `record_committee_payment`, `delete_committee_payment`, `delete_committee`), 22 new pgTAP assertions.
- **Debts & loans "Something went wrong" fixed:** saving an interest-free debt sent no rate, which the database refuses; it now sends 0. Card edits and new credit-card accounts also send the default due days (20) and minimum payment (5 %) when left empty, for the same reason.
- **Family code / server out of date:** errors that mean "this function or table is not on the server" now say **Your ProMoney server needs an update** with what to do, instead of "Something went wrong". Home shows a **Server update needed** card when the Supabase project is older than the app. New `backend/supabase/setup/supabase-upgrade.sql` brings an existing project up to date in one paste (all its migrations are safe to run again; `20261201001900_household_join_codes.sql` was made re-runnable). The Family code window has **Try again**.
- **Smoother start:**
  - The first screen no longer waits for device registration, and waits for the onboarding check at most 1.5 s.
  - Sync and page loading run off the main thread.
  - Background jobs are scheduled off the main thread, and the "app opened" reminder check starts 10 s later.
  - Home's first sync waits until the first frames are drawn.
  - The launch animation is shorter (1.6 s).

### Changed — Android app 0.7.2 (versionCode 12)
- **No gap above the bottom bar:** on Home, Stats, Plan and More the space of the phone's own navigation bar was left twice (once by the bottom bar, once by the page), which showed as an empty band above the bar whose height changed from phone to phone (small with gesture navigation, large with 3-button navigation). The page now ends right at the bar on every phone, and the extra empty space at the end of these pages is smaller.

### Changed — Android app 0.7.1 (versionCode 11)
- **Fixed "The server refused this change (account_amount_mismatch)":** editing a transaction's amount now also sends the account-side amount, so the server accepts it. Edits already stuck with this error are repaired and sent again automatically on the next sync. In Review changes, a refused change now reads "This change could not be saved" with **Try again** / **Undo my change**.
- **Bills:** new **Edit bill** (name, type, amount, Pay from, category, how often, next due date) and **Delete bill** (with confirmation). The amount can be changed any time, or left empty when it changes every month. **Mark paid** moves the bill to its next due date (next month for a monthly bill) and says when that is.
- **Subscriptions:** new **Edit** (name, price, how often, next renewal, Charged to) and **Delete**.
- **Delete account:** an account added by mistake can be deleted from its page (with confirmation). Its transactions go with it (both sides of a transfer), and bills / subscriptions charged to it are unlinked. Archive is still there to keep the history.
- **Budgets:** **Edit** is now in the top bar and next to Archive / Delete on the budget page (name, overall limit, rollover, alert levels; category limits are edited by tapping them).
- **Financial calendar:**
  - Month summary: money going out and coming in, bills left to pay, overdue total and the next payment.
  - Filters: All, Bills, Subscriptions, Income, Cards, Loans and EMI.
  - Month / Week / List views; swipe the month to change it; **Today** button.
  - Day cells show red (to pay), green (income) and overdue dots, with a legend.
  - Each event shows "Due today", "in 3 days" or "Overdue", and bills / subscriptions have a **Paid** button that records the payment and moves to the next due date.
- **Faster pages:**
  - A page you opened before shows its last figures at once (even when opened fresh) and refreshes quietly; this memory is cleared on sign-out.
  - Server reads that waited for each other now run together: bills and subscriptions lists (one read for all schedules instead of one per item), budgets, savings goals, insights, calendar (loans and EMI schedules), security and data pages.
  - Screen and card entrance animations are shorter.
- **Cleanup:** removed the old "P" logo files (`shared/design-assets/logo-512.png`, `logo.svg`) that nothing used, and unused code (old e-mail invitation helpers, AI opt-in setter, an unused cash-flow call and others).

### Changed — Android app 0.7.0 (versionCode 10)
- **Bills and subscriptions are recorded automatically:**
  - On the due date the amount is added as an expense from the chosen account ("Pay from" on a bill, "Charged to" on a subscription). The app does this when it opens and in the daily background check; each due date has a fixed id, so two phones or a retry can never record it twice.
  - **Mark paid** records it in one tap when the amount and account are set, and moves the next due date on.
  - A paused bill starts again from today when it is turned back on (past dates are not back-filled).
- **Bill and subscription reminders:** one notification a day from 7 days before the due date, then "due tomorrow" and "due today", then up to 3 days overdue.
- **Edits apply at once:** editing a transaction on this phone no longer shows "1 change needs your decision (edited on two devices)". Your latest edit is saved to the server automatically (it retries with the server's latest version). The Home banner now only appears when a change truly could not be saved.
- **New transaction:** Expense / Income / **Transfer** again. Transfer (including card payment, to savings and cash withdrawal) is filled in on the same screen.
- **Bottom bar:** the "+" is raised a little above the bar again, centred exactly over the middle slot with a ring in the bar colour, on every screen width.
- **Statistics:** tap or slide on the chart to pick a day (Weekly), a week (Monthly) or a month (Yearly). A card shows that period's income, expenses and net, and its transactions.
- **PDF statements:** always A4 portrait. Wide tables use a slightly smaller font and wrap. The header title, column headings, summary boxes and footer are fitted inside the page margins, so nothing is cut at the left or right.
- **Smart insights work from your own records and are accurate:**
  - New "*Month* so far" summary (income, spending, what you kept and the share of income, biggest spending category).
  - New "payments due this week" (only unpaid bills, subscriptions and loan instalments).
  - Category trends now compare like with like: day 1 to today of this month against the same days of last month (before, a few days of this month were compared with the whole of last month).
  - The cash-flow warning uses the same calendar as reminders, so bills already paid, paused or cancelled are not counted, and expected income is counted as money in.
  - Subscriptions count only active and trial ones. All amounts are formatted (PKR 12,500.00), not raw numbers.
  - Insights now come first; the health score follows.
- **AI monthly summary removed:** it needed a server function that was never deployed. The new monthly summary is worked out on the phone; nothing is sent anywhere.
- **Security:** "Last synced" under Sign out is removed. Revoking a device removes it from the list immediately; revoked devices and sessions are no longer listed.
- **About:** the open-source libraries section is removed.
- **Screenshots are allowed** (the screen-capture block is removed).
- **Error messages:** pop-up messages show a readable sentence instead of a code such as "Failed: generic".

### Added — Android app 0.7.0
- **Family sharing, rebuilt:**
  - **Get code** (admins): a 6-digit code valid for 24 hours, shown large with **Share on WhatsApp** (WhatsApp or WhatsApp Business, otherwise the share sheet), **Share**, **Copy** and **New code** (the old code stops working). The email invitation is replaced by the code.
  - **Join with code:** a 6-digit number pad entry. Wrong or expired codes show a clear message; 10 wrong tries in an hour are blocked.
  - **Who owes whom:** balances per member and currency, settled in the fewest payments. **Settle up** records that you paid someone back.
  - Shared expenses: split equally (the leftover paisa goes to the payer) or pooled (household total only). Each entry shows who paid. The person who added it, or an admin, can delete it.
  - Members: names with "(you)" and roles. Admins can change a role or remove a member. Anyone can leave a household. Admins can rename it.
  - Backend: migration `20261201001900_household_join_codes.sql` adds `household_join_codes` (admin-only, one live code per household), rate-limited `join_household_with_code()`, `add_shared_expense()`, `household_balances()`, `settle_household_debt()`, and member display names. New pgTAP file `100_household_join_codes.test.sql` (20/20); all 11 files pass. **Run this migration (or the regenerated `setup/supabase-setup.sql`) on the hosted Supabase project before using family codes.**
- Tests: `FamilyMathTest` (4) for settle-up; a Statistics test for chart period dates. Totals: `core` 46/46, app 13/13.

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
