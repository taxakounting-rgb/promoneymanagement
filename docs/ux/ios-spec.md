# iOS UI/UX Specification

> **Brief v3.0 overrides:** English only (Urdu/RTL notes below are deferred, D-21) · direct signup = full name + email + password, no phone/OTP/CAPTCHA, optional dismissible verification banner · 4-step onboarding (currency → first account → monthly budget, skippable → done) · indigo-violet-cyan tokens (`shared/design-tokens`).

**Status:** v1.0 for approval · Stack: Swift, SwiftUI, `@Observable` MVVM, SwiftData · Deployment target **iOS 17** (SwiftData) · iPhone + iPad · Tokens: `shared/design-tokens/dist/ProMoneyTokens.swift` (generated).

## 1. Platform conventions we follow
* `TabView` (iPhone) with tabs **Home · Transactions · Plan · Insights · More**. "Add" is a toolbar `+` button on Home and Transactions plus a floating button: iOS has no centre-FAB convention, so the tab bar stays pure.
* `NavigationStack` with typed `navigationDestination(for:)` routes; `NavigationSplitView` (sidebar + content + detail) on iPad and on iPhone Pro Max in landscape. All list/detail screens split on iPad.
* Sheets (`.presentationDetents([.medium, .large])`) for add/edit forms; `confirmationDialog` for destructive actions; `.alert` only for blocking errors.
* `.swipeActions` on rows (Delete in red, Duplicate, Mark paid), `.contextMenu` with previews, `.refreshable` for pull-to-sync, `.searchable` with scopes (All / Expenses / Income / Transfers).
* **SF Symbols** for every icon (e.g. `creditcard`, `banknote`, `arrow.left.arrow.right`, `calendar.badge.clock`, `chart.pie`), with `.symbolRenderingMode(.hierarchical)`.
* **Dynamic Type** through accessibility XXXL: amount hero text scales with `@ScaledMetric`, and layouts switch to vertical stacks at accessibility sizes (`ViewThatFits`).
* VoiceOver: amounts read as currency ("4,500 Pakistani rupees, expense"), charts get `accessibilityChartDescriptor` (Audio Graphs), rows combine children (`.accessibilityElement(children: .combine)`).
* Reduce Motion (`@Environment(\.accessibilityReduceMotion)`) disables matched-geometry and count-up effects; Increase Contrast maps to the high-contrast token palette.
* Language: English only in v3. SwiftUI string literals are `LocalizedStringKey`s, so Xcode String Catalogs can extract them when a language is added.

## 2. Screen inventory
Same functional set as Android ([android-spec §3](android-spec.md)), mapped to iOS idioms:

| Group | Screens (SwiftUI views) |
|---|---|
| Entry | Launch screen · Sign up (full name, email, password; Sign in with Apple / Google optional) · Sign in · Forgot password (email link) · Set new password (from the link) · Onboarding wizard (4 steps) · App lock (Face ID / Touch ID / PIN) · Force update |
| Home | Dashboard (`ScrollView` of cards; Edit mode to reorder/hide widgets) |
| Transactions | List (sectioned by day) · Add expense / income / transfer (sheet) · Detail (FX breakdown, receipt, history) · Duplicate review |
| Money | Accounts · Account detail & reconcile · Credit cards · Card detail · Card statement · EMI plans · EMI detail · Pay card |
| Plan | Budgets · Budget detail · Savings · Goal detail · Emergency fund · Debts · Debt detail · Debt schedule · Record payment · Payoff planner · Bills · Bill detail · Subscriptions · Recurring · Calendar |
| Insights | Smart insights (opt-in, disclaimer) · Reports (Swift Charts) · Export (PDF/XLSX/CSV via `ShareLink` / `fileExporter`) |
| More | Household · Household settings · Documents · Scan receipt (VisionKit `DataScannerViewController` / `VNDocumentCameraViewController`) · OCR review · Notifications · Settings · Security · Profile · Data & privacy · Help · About |

## 3. Key interactions
* **Quick add:** the `+` sheet opens with the amount field focused (`.keyboardType(.decimalPad)`) and an input formatter that enforces currency precision. The account and category chips are pre-filled from the last-used values and merchant rules. Save with the `return` key on hardware keyboards (`.keyboardShortcut(.defaultAction)`).
* **Receipt scanning:** VisionKit document camera (auto edge detection) or `PhotosPicker`. `VNRecognizeTextRequest` (`.accurate`, languages `en-US` + `ur-PK` where supported) runs **on-device**. The same parser rules as Android (shared test fixtures in `testing/fixtures/receipts/`). The **mandatory review screen** has per-field confidence badges, and nothing is saved until "Confirm".
* **App lock:** `LAContext.evaluatePolicy(.deviceOwnerAuthenticationWithBiometrics)` unlocks a Keychain item created with `SecAccessControlCreateWithFlags(.biometryCurrentSet)`. A biometric enrolment change invalidates it and requires the PIN. The PIN policy is identical to Android (5 → 30 s, doubling; 10 → wipe + session revoke). A privacy blur overlay shows in the app switcher (`scenePhase == .inactive`).
* **Notifications:** APNs via `UNUserNotificationCenter`. Categories with actions: *Mark paid*, *Snooze 1 day*, *View*. Time-sensitive interruption level for due-today bills (user-controllable). Deep links via `onOpenURL` for `promoney://…` and Universal Links (`https://app.promoney.pk/...`, `apple-app-site-association` served by the web app).
* **Background:** `BGAppRefreshTask` `com.promoney.sync` (best effort); foreground sync on `scenePhase` → `.active`; silent push for "changes available".
* **Updates & review:** the blocking update screen appears below `min_supported_version` (App Store link); a soft banner appears below `latest_version`. `requestReview` after a positive moment, max twice a year.

## 4. Architecture per screen
```
View (SwiftUI) ── observes ──> @Observable ScreenModel (state enum: loading/empty/content/error)
   → UseCases (FinanceKit: Decimal, rounding .bankers, spec vectors)
   → Repository (SwiftData ModelContext = source of truth) ⇄ SyncEngine (outbox, BGTasks)
                                                          ⇄ SupabaseClient (async/await)
```
Previews cover each state × light/dark × Dynamic Type XXXL.

## 5. Privacy manifest & capabilities
`PrivacyInfo.xcprivacy` declares: Financial Info, Contact Info (name, email), Identifiers (user id), Photos (only when the user picks a receipt) — all **linked to the user, not used for tracking**. Required-reason APIs: `UserDefaults` (CA92.1), file timestamps (C617.1), system boot time (35F9.1 if used by dependencies). Capabilities: Sign in with Apple, Push Notifications, Background Modes (remote notifications, background fetch), Associated Domains, Keychain Sharing (app group, for a future widget), Face ID usage string ("Unlock ProMoney with Face ID").

## 6. Exports
Like Android: server-rendered via `v1/reports/*` by default, saved with `fileExporter` / `ShareLink`. On-device fallback for offline use: `ImageRenderer`/`UIGraphicsPDFRenderer` for PDF and CSV via plain text; XLSX only server-side (D-12).

## 7. Testing hooks
`accessibilityIdentifier` on interactive views; XCTest + XCUITest on iPhone SE (3rd gen), iPhone 15 Pro Max and iPad Pro 12.9" simulators; snapshot tests (swift-snapshot-testing) en/ur × light/dark × Dynamic Type.
