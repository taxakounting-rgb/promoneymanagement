# Web UI/UX — Design System & Key-Screen Wireframes

> **Brief v3.0 overrides:** English only (Urdu/RTL notes below are deferred, D-21) · direct signup = full name + email + password, no phone/OTP/CAPTCHA, optional dismissible verification banner · 4-step onboarding (currency → first account → monthly budget, skippable → done) · indigo-violet-cyan tokens (`shared/design-tokens`).

**Status:** v1.0 for approval · Tokens: [`shared/design-tokens/tokens.json`](../../shared/design-tokens/tokens.json) → `dist/tokens.css` (generated; build fails if any of the 99 declared contrast pairs drop below WCAG AA).

## 1. Design principles
1. **Numbers first, calm chrome.** Amounts use tabular numerals, right-aligned in tables, and are never truncated. Colour reinforces meaning but is never the only signal (sign, icon and label always accompany it).
2. **Actual vs estimate is unmistakable.** Actual figures use solid text. Estimates and insights use the `estimate` violet, a dotted underline and an "Estimate" chip, and they never sit in balance positions.
3. **One primary action per screen.** "Add transaction" is always reachable: the FAB on mobile web, the header button on desktop, and keyboard shortcut `N`.
4. **i18n-ready.** v3 ships English only; every string lives in the dictionary, so another language can be added without touching components.

## 2. Tokens in use
| Token group | Values (dark) | Usage rules |
|---|---|---|
| Canvas / surfaces | `bg.canvas #0A0F1E`, `bg.surface1 #111827`, `bg.surface2 #1A2235` | Cards on surface1; nested/inputs on surface2 |
| Text | `text.primary #F8FAFC`, `text.secondary #CBD5E1`, `text.muted #94A3B8` | The spec's `#64748B` muted fails 4.5:1 on dark surfaces; it is kept only for **disabled** text and **borders of controls** (≥ 3:1) |
| Semantic | `income.text #4ADE80` / fill `#22C55E`; `expense.text #F87171` / fill `#EF4444`; `warning.text #FBBF24`; `info.text #60A5FA`; `transfer #A78BFA`; `estimate #C084FC` | `*.text` for numbers and labels (AA body text); `*.primary` for icons, chart fills, badges (≥ 3:1) |
| Radius | sm 6 · md 10 · **lg 16 (cards)** · xl 24 · pill | |
| Spacing | 4-pt scale (`--pm-space-1..16`) | Card padding 16 (mobile) / 24 (desktop) |
| Motion | 200–300 ms, `cubic-bezier(0.4,0,0.2,1)`; 0 ms under `prefers-reduced-motion` | No animated count-ups of balances under reduced motion |
| Type | Inter (UI), JetBrains Mono (amounts, account numbers — tabular); scale display 32 / headline 24 / title 18 / body 16 / small 14 / caption 12; `amountHero` 36 tabular | `font-variant-numeric: tabular-nums` on every amount |

Themes are Dark (default), Light, System and High-contrast, set through `data-theme` / `data-contrast` on `<html>`. The choice is persisted in `user_settings.theme` and applied server-side to avoid a flash.

### 2.1 Amount formatting
`formatMoney(dec, currency, locale, {display: 'default' | 'minor'})` follows these rules:
* Uses `currencies.display_decimals`, except that it **always shows the exact value when the fractional part is non-zero**. PKR 1,250 shows as "Rs 1,250" and PKR 1,250.50 as "Rs 1,250.50".
* Digit grouping is locale-aware, with an optional South-Asian lakh/crore grouping (`12,50,000`) for PKR and INR.
* Negative amounts use a leading minus and the `expense` colour; liabilities show as "owed" rather than as negatives in card and debt widgets.
* In RTL, the number and currency are wrapped in `<bdi dir="ltr">`.

## 3. Components (shadcn/ui-based)
AppShell (sidebar + topbar / bottom nav) · AmountText · AmountInput (decimal keypad, currency suffix, paste-sanitising, precision-aware) · AccountPicker · CategoryPicker (searchable, icons, recent) · DateRangePicker with presets · DataTable (TanStack Table: column visibility, sort, filters, sticky header, virtualised rows, bulk select) · KPI Card · ChartCard (Recharts + "View as table" toggle) · ProgressBar/Gauge (with text value) · Badge (Estimate, Pending, Overdue, Shared) · EmptyState (illustration + CTA) · Skeleton · ErrorBoundary card (retry, report) · ConfirmDialog (destructive confirmations name the object) · Toast (success / undo for soft deletes) · SyncStatusPill · Sheet/Drawer forms on mobile.

Accessibility: Radix primitives (focus trap, ARIA), visible 2 px `focus.ring` outline with offset, every icon button has `aria-label`, charts get `role="img"` + summary text + a data-table alternative, tables use proper `<th scope>`, and forms show errors inline with `aria-describedby`. Touch targets are ≥ 44 px.

## 4. Navigation
* **Desktop (≥ 1024 px):** left sidebar (collapsible to icons) grouped as **Overview** (Dashboard, Transactions, Calendar, Reports) · **Money** (Accounts, Credit cards, Budgets, Savings, Emergency fund, Debts & loans, Bills & subscriptions, Recurring) · **Together** (Household) · **Tools** (Insights, Documents, Calculators, Import) · **You** (Notifications, Profile, Settings, Security, Data & privacy). Top bar: global search (`/`), period picker, reporting currency, sync pill, notifications, avatar.
* **Tablet (768–1023 px):** icon rail + top bar.
* **Mobile web (< 768 px):** bottom nav with Home · Transactions · **(+)** · Budgets · More, plus a top bar with search and notifications.
* In RTL the sidebar docks right, chevrons and progress directions mirror, and the charts' time axis runs right-to-left (per Urdu convention, confirmed in usability testing).

## 5. Page inventory (29 routes)
| # | Route | Page | States beyond "loaded" |
|---|---|---|---|
| 1 | `/` | Landing (public, SSR, SEO) | — |
| 2 | `/signup`, `/verify` | Registration + email verification | invalid, sent, expired link |
| 3 | `/login` | Login (email + password, Google, Apple) | error, locked/rate-limited |
| 4 | `/forgot-password`, `/reset` | Password recovery | sent, expired |
| 5 | `/onboarding` | 5-step wizard | resume where left |
| 6 | `/dashboard` | Dashboard | skeleton, empty (new user), partial (missing FX rate) |
| 7 | `/transactions` | List + filters + bulk actions | empty, no results, error |
| 8 | `/transactions/new`, `/transactions/[id]` | Add / edit (sheet on mobile) | validation, duplicate warning, conflict |
| 9 | `/accounts` | Accounts | empty |
| 10 | `/accounts/[id]` | Account detail, statement, reconcile | reconciling |
| 11 | `/budgets` | Budgets | empty, over budget |
| 12 | `/cards` | Credit cards | empty |
| 13 | `/cards/[id]` | Card detail (statements, purchases, payments) | overdue |
| 14 | `/cards/[id]/emi` | EMI plans & schedules | settled |
| 15 | `/debts` | Debts & loans (borrowed / lent tabs, payoff planner) | empty |
| 16 | `/savings` | Savings goals | achieved |
| 17 | `/savings/emergency-fund` | Emergency fund | not set up |
| 18 | `/bills` | Bills & subscriptions | overdue |
| 19 | `/recurring` | Recurring rules | paused |
| 20 | `/reports` | Reports & exports | generating, failed |
| 21 | `/calendar` | Financial calendar | empty day |
| 22 | `/household` | Household management | no household, invitations |
| 23 | `/insights` | Smart insights (+ disclaimer) | opted out, not enough data |
| 24 | `/documents` | Document vault | upload progress |
| 25 | `/notifications` | Notification centre | empty |
| 26 | `/profile` | Profile | |
| 27 | `/settings` | App settings (theme, language, currency, notifications, sync) | |
| 28 | `/security` | Sessions, devices, PIN/biometrics guidance, activity log | revoking |
| 29 | `/privacy` | Data export & account deletion | deletion pending (countdown + cancel) |

## 6. Key-screen wireframes
### 6.1 Dashboard (desktop, dark, LTR)
```
┌───────────────┬──────────────────────────────────────────────────────────────────────────────┐
│ ◉ ProMoney    │ 🔍 Search transactions…        [This month ▾] [PKR ▾]  ● Synced   🔔3   (A) │
│               ├──────────────────────────────────────────────────────────────────────────────┤
│ OVERVIEW      │  Good evening, Ali                                         [+ Add transaction]│
│ ▣ Dashboard   │ ┌──────────────────────┐┌──────────────────────┐┌──────────────────────┐      │
│ ≡ Transactions│ │ NET WORTH            ││ CASH FLOW · Nov      ││ HEALTH SCORE   ⓘ     │      │
│ ▦ Calendar    │ │ Rs 289,854           ││ In   Rs 250,000  ▲   ││      78  Good        │      │
│ ◔ Reports     │ │ ▲ 3.2% vs Oct        ││ Out  Rs 60,146   ▼   ││ ███████░░ view why › │      │
│ MONEY         │ │ Assets 305k Liab 15k ││ Net +Rs 189,854      ││                      │      │
│ ▤ Accounts    │ └──────────────────────┘└──────────────────────┘└──────────────────────┘      │
│ ▭ Cards       │ ┌────────────── Income vs expenses · 6 months ───────┐┌── Budgets ───────────┐ │
│ ◎ Budgets     │ │  ▇▅  ▇▆  ▇▅  ▇▇  ▇▅  ▇▆      [View as table]       ││ Groceries ███████░ 82%│ │
│ ⛁ Savings     │ │  Jun Jul Aug Sep Oct Nov                           ││ Fuel      ████░░░ 55% │ │
│ ⚖ Debts       │ └────────────────────────────────────────────────────┘│ Dining  ██████████104%⚠│ │
│ 🧾 Bills       │ ┌── Upcoming (7 days) ────────────┐┌── Credit cards ──┐└──────────────────────┘ │
│ ↻ Recurring   │ │ Tue 2  K-Electric   Rs 14,320 ⏰ ││ Meezan ••4412    │┌── Recent ────────────┐ │
│ TOGETHER      │ │ Thu 4  Card due     Rs 15,000    ││ Owed  Rs 15,000  ││ −Rs 4,500 Imtiaz  ⋯  │ │
│ ⌂ Household   │ │ Sat 6  EMI 3/12     Rs 10,662    ││ Avail Rs 184,000 ││ +Rs 250k  Salary  ⋯  │ │
│ TOOLS         │ └─────────────────────────────────┘│ Util 7.5% ▁       ││ ⇄ Rs 30k  Card pmt ⋯ │ │
│ ✦ Insights    │ ┌── ✦ Insight  ·  Estimate ─────────────────────────────────────────────────┐ │
│ ▢ Documents   │ │ Dining is 2.1× your 3-month average. Projected month-end spend Rs 18,400.  │ │
│ ⚙ Settings    │ │ Automated suggestion · not financial advice                     [Dismiss]   │ │
└───────────────┴──────────────────────────────────────────────────────────────────────────────┘
```
* Widgets are cards you can **drag to reorder** (dnd-kit, keyboard-accessible: Space to lift, arrows to move) and **show/hide** via "Customise". The layout is stored in `user_devices.dashboard_layout`.
* Net worth, cash flow and card figures are the values computed in the `030_ledger_invariants` test scenario (net expenses 60,145.67 after the 5,000 refund; the health score and budget bars are illustrative). **Production renders only ledger-derived values.**
* **Empty state (new user):** a checklist card ("Add your first account · Record a transaction · Set a budget") replaces the KPI cards; charts show "Not enough data yet".
* **Missing FX rate:** net worth shows a ⚠ "1 account excluded – no USD→PKR rate for today" link, never a guessed total.

### 6.2 Add transaction (mobile web sheet / desktop dialog)
```
┌──────────────────────────────────────┐
│  ✕   New transaction                  │
│  [ Expense | Income | Transfer ]      │  ← segmented; Refund appears from an expense's ⋯ menu
│                                       │
│            Rs  4,500                  │  ← AmountInput, autofocus, numeric keypad
│                         PKR ▾         │  ← changing currency reveals "Amount in account currency"
│  Account      HBL Current        ›    │
│  Category     🛒 Groceries        ›    │  ← suggested from merchant rules ("Suggested" chip)
│  Date         Today, 30 Nov      ›    │
│  Merchant     Imtiaz Super Market ›   │
│  Note         ______________________  │
│  Tags         #family  + add          │
│  📎 Receipt   [Scan] [Upload]         │
│  ⚠ Possible duplicate: Rs 4,500 at    │  ← only when detected; [It's new] [View]
│    Imtiaz yesterday                   │
│ [        Save expense        ]        │  ← disabled until valid; ⌘↵ shortcut
└──────────────────────────────────────┘
```
Validation (Zod mirrors the DB rules): amount > 0 and ≤ currency precision; account active; category kind matches; for cross-currency, the converted amount is required (pre-filled from today's rate, labelled "rate from 30 Nov").

### 6.3 Transactions
```
┌ Transactions ─────────────────────────────────────────────────────────────── [+ Add] [⤓ Export] ┐
│ 🔍 Search…   [Nov 2026 ▾] [All accounts ▾] [Category ▾] [Type ▾] [Tags ▾] [More filters]  Clear │
├───┬────────────┬──────────────────────────────┬────────────────┬──────────────┬────────────────┤
│ ☐ │ Date ▾     │ Description                  │ Category       │ Account      │        Amount  │
├───┼────────────┼──────────────────────────────┼────────────────┼──────────────┼────────────────┤
│ ☐ │ 30 Nov     │ Imtiaz Super Market 📎        │ 🛒 Groceries    │ HBL Current  │   −Rs 4,500    │
│ ☐ │ 15 Nov     │ ⇄ Card payment · Meezan ••4412│ Transfer       │ HBL → Meezan │    Rs 30,000   │
│ ☐ │ 12 Nov     │ ↩ Refund · Daraz              │ 🛍 Shopping     │ Meezan ••4412│   +Rs 5,000    │
│ ☐ │ 05 Nov     │ Salary — Acme Pvt Ltd         │ 💼 Salary       │ HBL Current  │ +Rs 250,000    │
├───┴────────────┴──────────────────────────────┴────────────────┴──────────────┴────────────────┤
│ 4 of 128 · Income Rs 250,000 · Expenses Rs 60,146 · Transfers excluded       ‹ 1 2 3 … ›      │
└────────────────────────────────────────────────────────────────────────────────────────────────┘
```
Transfers render in the neutral `transfer` colour without a +/− sign, and footer totals explicitly exclude them. Bulk bar: Recategorise · Tag · Delete (soft, with Undo).

### 6.4 Credit card detail
```
┌ Meezan Visa Platinum ••4412 ───────────────────────────────────────────── [Pay bill] [⋯] ┐
│ Outstanding Rs 15,000   Available Rs 184,000   Limit Rs 200,000   Utilisation 7.5% ▁▁    │
│ Pending Rs 1,000 (reduces available, not owed yet)                                       │
│ Statement 20 Nov · Due 10 Dec (in 10 days) · Minimum Rs 750   [Reconcile with bank: ___] │
│ [ Activity | Statements | EMI plans (1) | Settings ]                                     │
│ EMI · Samsung TV  Rs 89,999 · 6 × Rs 16,799.81 (flat 24%) · 3 of 6 billed  [Settle early] │
└──────────────────────────────────────────────────────────────────────────────────────────┘
```
"Pay bill" opens a transfer form preset to `card_payment`, with options: statement balance / minimum due / custom. The helper text reads **"This won't be counted as an expense — the purchases already were."**

### 6.5 Debts planner
Tabs: **I owe · Owed to me · Payoff plan**. The plan compares **Snowball vs Avalanche** in a two-column card: debt-free month, total interest and payoff order. The section is labelled with an *Estimate* chip, with an "Extra per month" slider (step = currency minor unit × 100).

### 6.6 Urdu / RTL example (dashboard KPI) — deferred (v3: English only)
```
┌──────────────────────┐
│            کل مالیت │   ← Nastaliq, right-aligned, 1.6× line height
│      Rs 289,854      │   ← number wrapped in <bdi dir="ltr">, stays LTR
│   ▲ 3.2%  پچھلے ماہ │
└──────────────────────┘
```

## 7. Responsive behaviour
Breakpoints: 360 (min) · 768 · 1024 · 1280 · 1536. At 360 px there's no horizontal page scroll. Tables collapse to stacked row cards with a "Columns" sheet, KPI cards wrap in one column, and charts keep a 16:10 aspect ratio with tick thinning. Playwright visual tests run at 360, 768, 1280 in en and ur.

## 8. PWA & notifications
The manifest declares standalone display, theme colour `#0A0F1E`, and maskable icons. The service worker caches the shell with stale-while-revalidate for static assets, and API calls are network-first with an offline banner. Web Push (VAPID) permission is requested **only after** the user enables a reminder (never on first load). Notification clicks deep-link to the exact page. Install prompt: a custom "Install ProMoney" card after the 3rd session.
