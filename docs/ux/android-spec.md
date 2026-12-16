# Android UI/UX Specification

> **Brief v3.0 overrides:** English only (Urdu/RTL notes below are deferred, D-21) · direct signup = full name + email + password, no phone/OTP/CAPTCHA, optional dismissible verification banner · 4-step onboarding (currency → first account → monthly budget, skippable → done) · indigo-violet-cyan tokens (`shared/design-tokens`).

**Status:** v1.0 for approval · Stack: Kotlin, Jetpack Compose, Material 3, Navigation Compose, Hilt · Min SDK 26, target/compile SDK 35 · Tokens: `shared/design-tokens/dist/ProMoneyTokens.kt` (generated).

## 1. Platform conventions we follow
* Material 3 components with a custom `ProMoneyTheme` (`darkColorScheme` mapped from tokens; Material You dynamic colour is **off**, to protect financial semantics).
* Predictive back (Android 14+); edge-to-edge with proper insets; system back closes sheets before screens.
* `NavigationBar` (bottom) on compact widths, `NavigationRail` on medium, `PermanentNavigationDrawer` + list-detail (`ListDetailPaneScaffold`) on expanded widths (tablets, foldables).
* Font scale up to 200 %, TalkBack semantics (`contentDescription`, `semantics { heading() }`, custom actions for swipe gestures), 48 dp touch targets (≥ the 44 px spec).
* `android:supportsRtl="true"` is kept for future locales; v3 ships English only. Amounts use `TextDirection.Ltr` and tabular monospaced digits.
* Respects `Settings.Global.ANIMATOR_DURATION_SCALE == 0` (reduced motion): crossfades replace slides, and there are no count-ups.

## 2. Information architecture
Bottom bar: **Home · Transactions · (+) · Plan · More**
* **Plan** = Budgets, Savings, Emergency fund, Debts, Committees, Bills & subscriptions, Recurring, Calendar (tabs/chips at top).
* **More** = Accounts, Credit cards, Reports, Household, Insights, Documents, Notifications, Settings, Security, Profile, Help, About.
* The centre **(+)** opens a modal bottom sheet: Expense · Income · Transfer · Scan receipt · From template.

## 3. Screen inventory (46)
| Group | Screens |
|---|---|
| Entry | Splash (SplashScreen API, no artificial delay) · Sign up (full name, email, password — the first screen on a new install) · Login · Forgot password (email link) · Set new password (from the link) · Onboarding wizard (4 steps) · App lock (PIN / biometric) · Force update |
| Home | Dashboard (customisable cards, pull-to-refresh) |
| Transactions | List (sticky date headers, filters bottom sheet, search, multi-select) · Add income · Add expense · Transfer · Transaction detail (FX breakdown, attachments, audit trail) · Duplicate review |
| Accounts | Accounts · Account detail (statement, reconcile) |
| Budgets | Budgets · Budget detail (planned vs actual, history) |
| Cards | Cards · Card detail · Card statement · EMI plans · EMI detail (schedule, settle early) · Pay card bill |
| Debts | Debts (I owe / Owed to me) · Debt detail · Debt schedule · Record payment · Payoff planner |
| Savings | Savings goals · Savings detail · Emergency fund |
| Bills | Bills · Bill detail · Subscriptions (price history) · Recurring transactions |
| Committees | Committees (BC / ROSCA) list with this month's installments and overdue count · New committee (installment, members, frequency, first round, my turn, rounds already paid, pot already received) · Committee detail (pot, progress, my turn, rounds Paid / Overdue / Due next / Upcoming, Pay round, Received pot, undo, mark completed, delete) |
| Calendar | Financial calendar: month summary (out, in, overdue, next), filters by type (incl. Committees), Month / Week / List views, swipe between months, Today, "Paid" on bills and subscriptions |
| Reports | Reports (income/expense/net worth/cash flow charts) · Export report (PDF/XLSX/CSV → share sheet / Downloads via SAF) |
| Household | Family sharing · Household settings (members, roles, invites) |
| Insights | Smart insights (disclaimer, opt-in) |
| Documents | Document vault · Camera / OCR capture · OCR review |
| System | Notifications · Settings (theme, language, currency, notifications, quiet hours, sync now + last synced) · Security (PIN, biometrics, sessions, devices, activity log) · Profile · Data & privacy (export, delete) · About · Help |

## 4. Key interactions
### 4.1 Quick add (target: ≤ 3 taps, < 5 s)
(+) → Expense → numeric keypad sheet (amount, with the decimal separator localised) → last-used account and suggested category pre-filled → **Save**. Optional fields expand inline. The keyboard type is `KeyboardType.Decimal` with an input filter that enforces currency precision.

### 4.2 Lists
`LazyColumn` with stable keys (transaction id). Swipe end-to-start = delete (soft, with Undo snackbar for 5 s); swipe start-to-end = duplicate as new. Both swipes are also available as TalkBack custom actions and in a long-press menu. Pull-to-refresh triggers sync.

### 4.3 Receipt capture & OCR
CameraX preview with an edge-detection overlay, plus an option to pick from the gallery (Photo Picker, no storage permission). ML Kit Text Recognition v2 runs **on-device**. A parser extracts the merchant (first strong line or a known merchant), total (largest amount near "TOTAL/کل/Grand total"), date (multiple formats incl. dd/MM/yyyy), tax (GST/Sales tax lines) and currency. The **OCR review screen** shows each field with a confidence chip (High ≥ 0.85 / Check < 0.85, highlighted), and the user must tap **Confirm** before the transaction is created. The image is compressed to ≤ 1600 px JPEG q80 and uploaded only if "Keep receipt" is on.

### 4.4 Security
* App lock on cold start and after the background timeout: BiometricPrompt (`BIOMETRIC_STRONG`), with the PIN as fallback.
* PIN pad: 4–6 digits, shuffled-layout option, haptic feedback. 5 failures → 30 s countdown, then doubling. 10 failures → wipe dialog ("For your security, data on this device has been removed. Sign in again."). Screenshots are allowed (owner decision in 0.7.0); the app lock still protects the app when it is reopened.

### 4.5 Notifications
Channels: Bills & payments · Budgets · Cards & loans · Savings · Insights · Security · Sync (each user-controllable in system settings, mirrored in app settings). The POST_NOTIFICATIONS permission is requested in context (when the first reminder is enabled). FCM data messages carry a `deep_link` (`promoney://cards/{id}`) handled by Navigation Compose `navDeepLink`.

### 4.6 Sync UX
A small status chip in the top app bar: ✓ Synced · ⟳ Syncing · ☁̸ Offline (3 pending) · ⚠ Needs attention. Tapping it opens Sync details (pending items, conflicts to resolve, last synced, Sync now).

### 4.7 Updates
Play In-App Updates: `IMMEDIATE` when below `app_config.min_supported_version`, `FLEXIBLE` when below `latest_version`. Play In-App Review is prompted after a positive moment (a budget month completed under limit), at most twice a year.

## 5. Architecture per screen (MVVM + Clean)
```
Composable (stateless UI) ⇄ ScreenViewModel (StateFlow<UiState>, onEvent())
    → UseCases (core:finance rules, validation)
    → Repository (Room = source of truth; Flow) ⇄ SyncEngine (outbox, WorkManager)
                                               ⇄ SupabaseDataSource (network)
```
`UiState` is a sealed type (Loading / Empty / Content / Error), so every screen has the four states. Previews exist for each state in light, dark, RTL and font-scale-2.0.

## 6. Exports
Default: request from the `v1/reports/{report}` Edge Function (identical numbers across platforms) → download → share via `Intent.ACTION_SEND` or save via the Storage Access Framework. The brief named iText and Apache POI for on-device generation. iText 7 is **AGPL** (commercial licence otherwise), so on-device PDFs would use Android's `PdfDocument` and XLSX would use a lightweight writer (fastexcel, Apache-2.0) — only if offline export is required (D-12).

## 7. Testing hooks
Every interactive composable has a `testTag`. Compose UI tests run on API 26, 30 and 35 emulators in CI, and screenshot tests (Roborazzi) cover en/ur × light/dark.
