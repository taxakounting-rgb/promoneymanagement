# ProMoney Management — Product Requirements Document

**Version:** 1.1 — updated for brief v3.0 (Phase 1, for approval) · **Product:** ProMoney Management ("ProMoney") · **Category:** Personal finance management · **Platforms:** Web (PWA), Android, iOS · **Initial market:** Pakistan (PKR default) with international support · **Language:** English only (i18n-ready; Urdu deferred, D-21)

## 0. What changed in v3.0
| Area | v3.0 decision |
|---|---|
| Language | English only. Strings stay externalised on every platform so a language can be added later (D-21) |
| Signup | **Direct**: full name + email + password (8+) → signed in → 4-step onboarding. No phone, no SMS/OTP, no CAPTCHA, no confirmation gate. Optional dismissible verification banner (D-16) |
| Password reset | Emailed link only |
| Onboarding | 4 steps: currency (PKR pre-selected) → first account (cash/bank/wallet) → monthly budget (skippable) → done/dashboard |
| Infrastructure | Free tiers: Supabase, Vercel, Resend, Cloudinary, Open Exchange Rates, Groq (Gemini fallback), FCM/APNs/Web Push, GitHub Actions — see [setup.md](../setup.md) and [scaling.md](../scaling.md) |
| Design | Indigo-violet-cyan, dark-first; Inter for UI, JetBrains Mono for figures |

## 1. Problem and vision
People in Pakistan and the diaspora juggle cash, several bank accounts, JazzCash/Easypaisa wallets, credit cards with EMI plans, informal family loans, committees, utility bills and remittances in several currencies. Existing apps either ignore informal debt and EMI, double-count credit-card payments, or require bank connections that aren't available locally.

**Vision:** one private, trustworthy ledger of a person's whole financial life, the same on web, Android and iOS, online or offline, in PKR or any currency, with numbers people can verify by hand.

## 2. Goals and success metrics (first 12 months after launch)
| Goal | Metric | Target |
|---|---|---|
| Trustworthy numbers | Calculation defects reported / confirmed | 0 confirmed P1 calculation defects |
| Habit | D30 retention of activated users | ≥ 35 % |
| Activation | New users who finish onboarding + record ≥ 5 transactions in week 1 | ≥ 50 % |
| Cross-device | Users active on ≥ 2 platforms | ≥ 20 % |
| Reliability | Sync-related data-loss incidents | 0 |
| Accessibility | WCAG 2.1 AA audit | Pass before GA |

## 3. Personas
| Persona | Needs | Key modules |
|---|---|---|
| **Salaried employee** (Ali, 29, Lahore) | Salary day, bills, card EMI, saving for a car | Dashboard, bills, cards/EMI, savings |
| **Freelancer** (Sana, 26, Karachi) | USD income via Payoneer, PKR spending, irregular cash flow, tax summary | Multi-currency, forecast, tax summary |
| **Family manager** (Ayesha, 41) | Household budget, shared expenses with spouse, school fees | Households, shared budgets, bills |
| **Small business owner** (Bilal, 35) | Separate business income, lending to suppliers and relatives | Accounts, debts (lent), reports |
| **Student** (Hamza, 20) | Pocket money, simple budgets, quick setup | Budgets, 1-minute onboarding |
| **Expat** (Faisal, 33, Dubai) | AED salary, PKR remittances to family, debts back home | Multi-currency transfers, debts |
| **Debt-burdened user** (Rubina, 38) | See all debts, plan payoff, avoid late fees | Debts, snowball/avalanche, reminders |

## 4. Scope
### 4.1 Core accounting (MVP, must be correct before anything else)
Accounts, transactions (income, expense, refund, transfer), categories, merchants, tags, budgets, credit cards and EMI, personal debts, savings goals and emergency fund, bills and subscriptions, recurring rules, calendar, reports with PDF/XLSX/CSV export, multi-currency, sync, households.

### 4.2 Advanced features (clearly separated in UI and code as *tools*, *estimates* or *insights*)
Net-worth tracker, health score, FI/retirement planner, tax summary, document vault, transaction templates, CSV/bank-statement import, reconciliation, split bills, cash-flow forecast, calculators (emergency fund, savings target, loan, card payoff), subscription price tracking, smart assistant, encrypted backup.

### 4.3 Out of scope (v1)
Automatic bank or credit-bureau connections (no authorised Pakistani aggregator integration exists. Any future integration requires explicit consent and a licensed partner); investment trading; bill payment execution; business accounting (invoicing, payroll); cryptocurrency price tracking.

## 5. Functional requirements
Priority: **P0** = launch blocker · **P1** = launch · **P2** = fast follow. IDs are referenced by the backlog.

### 5.1 Onboarding and accounts (ONB, ACC)
| ID | Requirement | Pri |
|---|---|---|
| ONB-1 | Direct sign-up with full name + email + password (8+ chars), signed in immediately; optional dismissible email-verification banner; Google and Apple (Apple required on iOS when social login is offered). No phone number, SMS OTP or CAPTCHA | P0 |
| ONB-2 | 4-step wizard: default currency (PKR pre-selected) → first account (cash, bank or wallet) with current balance → monthly budget (skippable) → done → dashboard. Committed atomically (`complete_onboarding`) | P0 |
| ACC-1 | Account types: cash, bank current, bank savings, digital wallet (JazzCash, Easypaisa, SadaPay, NayaPay…), credit card, investment, loan, other asset/liability; currency per account | P0 |
| ACC-2 | Opening balance + opening date; transactions before the opening date don't change the balance (calc-spec §3.2) | P0 |
| ACC-3 | Archive (soft delete); archived accounts keep history and are hidden from pickers | P0 |
| ACC-4 | Reconciliation: enter the statement balance → show the difference → match items → post a confirmed adjustment | P1 |
| ACC-5 | Store only the last 4 digits of account and card numbers | P0 |

### 5.2 Transactions (TXN)
| ID | Requirement | Pri |
|---|---|---|
| TXN-1 | Add income/expense in ≤ 3 taps from anywhere (FAB / keyboard shortcut `N`) with amount keypad, account, category, date, note | P0 |
| TXN-2 | Transfers between own accounts incl. cross-currency with both amounts; optional fee; never income/expense | P0 |
| TXN-3 | Refunds linked to the original expense; capped at the original; same currency | P0 |
| TXN-4 | Split across categories, accounts or people | P1 |
| TXN-5 | Tags, merchant, payment method, notes, receipt attachments | P0 |
| TXN-6 | Duplicate detection (calc-spec §3.8) with user confirmation | P1 |
| TXN-7 | Global fuzzy search across description, merchant, notes, tags, amount | P1 |
| TXN-8 | Filters: date presets/custom, account, category, kind, tag, merchant, amount range, status; sort; pagination / infinite scroll; bulk recategorise/tag/delete | P0 |
| TXN-9 | Templates for one-tap entry | P2 |
| TXN-10 | Pending vs posted status for card authorisations | P1 |

### 5.3 Dashboard (DSH)
P0: net worth, consolidated available balance (in reporting currency, missing rates listed), income/expense/net cash flow for the selected period, card outstanding and available credit, debt outstanding, budget utilisation, savings progress, upcoming bills (7 days), upcoming installments, recent 10 transactions, 6-month income vs expense trend, and the health score with its breakdown.
Filters: Today, This week, This month, Last month, This year, Custom. P1: show/hide and reorder widgets (drag-and-drop on web/tablet), saved per device; reporting-currency selector.
**Every dashboard number comes from the ledger. Nothing is hard-coded.** Empty states show guidance, never fake numbers.

### 5.4 Budgets (BUD)
Weekly, monthly, annual and custom periods; category budgets (parent includes children); optional overall cap; rollover toggle; templates; alerts at 50/80/100 % (configurable); planned vs actual chart; history. Household shared budgets (P1).

### 5.5 Credit cards and EMI (CRD)
Multiple cards; limit, statement day, due days, APR, fees, minimum-payment rule; outstanding, available credit, utilisation; statements with bank-balance reconciliation; payment reminders (7 days and 1 day before due, plus overdue); EMI plans (reducing balance or flat, tenure, processing fee) with schedule, billing of installments, and early settlement. **A bill payment is a transfer and never an expense** (calc-spec §4).

### 5.6 Debts and loans (DBT)
Borrowed and lent; personal/family/friend/bank/employer; interest-free, simple, or installment (reducing/flat); schedule generation; partial and early repayment; interest-first or principal-first allocation; counterparty contact; snowball vs avalanche comparison and debt-free date (labelled *Estimate*).

### 5.7 Savings (SAV)
Multiple goals with type, target, date, priority; contributions and withdrawals (optionally real transfers); progress, monthly target, projected completion (*Estimate*); emergency fund with target months × average expenses.

### 5.8 Bills, subscriptions, recurring (BIL, REC)
Bills (utilities, rent, school fees, insurance, internet, mobile, …) with variable or fixed amounts and consumer reference; subscriptions with price history; recurring rules (daily, weekly, biweekly, monthly, quarterly, annual, custom) with pause, skip one, edit this-and-future or all, end date, next-occurrence preview; auto-post or remind-then-confirm; mark as paid creates the expense.

### 5.9 Calendar (CAL)
Month/week/list views of salary, bills, card statement and due dates, loan/EMI installments, renewals and custom reminders, with filters. Tapping an item opens its source.

### 5.10 Reports (RPT)
Income, expense (by category/merchant/payment method), cash flow, net-worth history, account statements, cards, debts (summary + schedule), budgets, savings, subscriptions, household, and annual tax summary. Every report exports to **PDF, XLSX and CSV**, and the exported figures **must equal the on-screen and stored figures** (verified by test).

### 5.11 Households (HH)
Create, invite with a 6-digit join code (shared on WhatsApp; email invitations remain in the backend), roles admin/member/viewer, shared expenses (equal / percentage / amount / assigned / pooled), settlements, contributions, shared budgets, household reports, leave/remove. **Personal accounts and transactions are never visible to other members** (verified by the `020_households` test).

### 5.12 Receipts and OCR (OCR)
Camera or gallery; on-device OCR (ML Kit v2 on Android, Vision on iOS); on the web, in-browser OCR by default, with cloud OCR only on explicit opt-in (D-08). Extracts merchant, amount, date, tax and currency with per-field confidence. A **mandatory review screen** comes before anything is saved (enforced in the DB: an unreviewed OCR result can't be attached to a transaction). Images are compressed (≤ 1600 px, JPEG q80) and uploaded only if the user keeps the receipt.

### 5.13 Multi-currency (CUR)
All active ISO 4217 currencies (160 seeded; metals, funds and test codes excluded). Per-account currency; transactions in any currency with both amounts stored; daily rates (Open Exchange Rates) with history; reporting currency; conversion breakdown on transaction detail; staleness warning; no guessing when a rate is missing.

### 5.14 Notifications (NTF)
Bill due (7d/1d/overdue), budget 80/100 %, card due, loan installment due, unusual spending, savings milestones (25/50/75/100 %), sync error, security (new device, PIN lockout), monthly summary ready. Per-category toggles, quiet hours, in-app centre (30 days), deep links on every platform.

### 5.15 Smart assistant (AI)
Spending trends, unusual spending, budget recommendations, savings opportunities, debt projections, cash-flow warnings, monthly narrative summary. Rules + statistics on-server; the LLM narrative is **opt-in** and receives aggregated, anonymised totals only. Every item is labelled **Estimate** or **Insight**, is never shown in a balance position, and carries this disclaimer:
> "These are automated suggestions based on your data. ProMoney is not a licensed financial advisor. Consult a qualified professional before making financial decisions."

### 5.16 Security and privacy (SEC, PRV)
App PIN + biometrics, session/device management, new-device alerts, audit/activity log, data export (JSON + PDF ≤ 72 h), account deletion with a 30-day recovery window, encrypted backup ZIP, consent management. Details: [auth-design](../security/auth-design.md).

## 6. Non-functional requirements
| Area | Requirement |
|---|---|
| Correctness | No floating-point money anywhere; half-even rounding; spec-conformant on all platforms |
| Offline | Record and edit offline; zero loss and zero duplicates on sync |
| Performance | Cold start < 2 s (mid-range Android), dashboard p95 < 800 ms, list scroll 60 fps with 10k rows |
| Accessibility | WCAG 2.1 AA; 44 × 44 targets; Dynamic Type / font scale 200 %; screen-reader labels incl. charts (data tables as alternatives); reduced motion |
| Localisation | English only in v3; all strings externalised (i18n-ready). Locale-aware digit grouping (lakh/crore optional setting for PKR) |
| Compatibility | Android 8.0+ (API 26), target API 35; iOS 17+ (SwiftData); last 2 versions of evergreen browsers, Safari 16.4+ |
| Compliance | GDPR-aligned rights; Pakistan personal-data-protection obligations (current legal status of the federal data protection bill to be confirmed by counsel before launch — we design to its principles either way); app-store privacy declarations |
| Observability | Error tracking (Sentry, with PII scrubbing), uptime monitor, structured logs with request ids |

## 7. Compliance and legal
* Privacy policy and terms linked in onboarding, settings and store listings. They disclose: data collected, processors (Supabase, Vercel, Cloudinary, Resend, Firebase/FCM, Apple/APNs, Groq or Google Gemini (opt-in, aggregates only), Open Exchange Rates, Google Cloud Vision (web OCR, per-receipt consent), Sentry), retention, and user rights.
* Retention: transactions indefinitely (user-owned history), audit 2 years, notifications 30 days, deleted accounts erased after 30 days, exports fulfilled ≤ 72 h.
* Marketing communications require explicit opt-in (`profiles.marketing_consent` with a timestamp).
* App Store / Play: declared as a personal finance tracker, **not** a bank, lender, payment or investment service.
* A data processing agreement template and a record of processing activities are deliverables of Phase 8 (they need legal review — not something engineering can sign off).

## 8. Release plan
Phases 1–8 as in the brief; see [backlog](../planning/backlog.md) for milestones and acceptance criteria. Each phase ends with a buildable, tested increment on all platforms that the phase touches.

## 9. Risks
| Risk | Impact | Mitigation |
|---|---|---|
| Scope: three full native apps is a multi-quarter effort | Late or shallow delivery | Phase gates, shared specs and vectors, feature parity tracked per platform |
| Exchange-rate API cost or outage | Wrong or missing conversions | Stored history, stale flag, never guess |
| Mobile background limits | Late reminders | Server-scheduled pushes |
| App-store review (finance category) | Rejection | Clear "not a financial service" notes, Sign in with Apple, privacy manifest, test account |
| Required third-party accounts not provisioned | Blocked features | Credential checklist in `docs/deployment/environments.md` |
| iText (AGPL) licensing if PDFs are generated on device | Legal exposure | Server-side PDF generation (D-12) |
