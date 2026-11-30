# Development Backlog & Milestones

Estimates are in ideal engineer-weeks for one experienced full-stack engineer per platform; calendar time depends on team size. **Every milestone ends buildable and tested on each platform it touches.** "DoD" = definition of done, applied to every item: code reviewed, tests written and passing in CI, a11y states (loading/empty/error) present, en + ur strings, docs updated.

Legend: ✅ done in Phase 1 · 🟡 partially done · ⬜ not started

## Phase 1 — Foundation (this delivery)
| ID | Item | Status | Acceptance criteria |
|---|---|---|---|
| F-1 | PRD | ✅ | Approved by product owner |
| F-2 | Architecture, sync, auth, testing docs | ✅ | Approved |
| F-3 | Monorepo structure | ✅ | Matches `docs/architecture/repository-structure.md` |
| F-4 | Schema: 54 tables, RLS, indexes, triggers (15 migrations) | ✅ | Fresh-DB apply passes; pgTAP 123/123 |
| F-5 | Finance engine (SQL) + TS reference + vectors | ✅ | Parity 13/13 vectors; hand-derived vectors pass |
| F-6 | OpenAPI contract | ✅ | Refs resolve; reviewed |
| F-7 | Design tokens + generators + contrast gate | ✅ | 99/99 pairs AA |
| F-8 | UX specs (web wireframes, Android, iOS) | ✅ | Approved |
| F-9 | CI skeleton (backend + shared) | 🟡 | Workflow written; **runs once pushed to GitHub** (not yet executed on GitHub Actions) |
| F-10 | Supabase dev/staging/prod projects, auth providers, SMTP | ⬜ | Needs the user's accounts (see environments.md) |
| F-11 | Resolve open decisions D-01…D-12 | ⬜ | Signed off in `open-decisions.md` |

## Phase 2 — Core finance (accounts, transactions, transfers, budgets, dashboard)
| ID | Item | Platforms | Acceptance criteria |
|---|---|---|---|
| C-1 | App scaffolds: Next.js app, Android multi-module project, Xcode project + SPM packages, all building in CI | W A I | `pnpm build`, `./gradlew assembleDebug`, `xcodebuild build` green in CI |
| C-2 | Auth: email/password + verification, Google, Apple, password reset, sign-out, session restore; force-update check | W A I | E2E sign-up → verify → login on each platform against dev Supabase |
| C-3 | `@promoney/finance` (TS), `core:finance` (Kotlin), `FinanceKit` (Swift) | W A I | All shared vectors pass on all three |
| C-4 | Onboarding wizard | W A I | New user reaches dashboard with ≥1 account; resumable |
| C-5 | Accounts CRUD, opening balance/date, archive | W A I | Balance equals `account_balances` view |
| C-6 | Transactions CRUD (income/expense/refund), filters, search, bulk | W A I | 10k rows scroll smoothly; filters match SQL counts |
| C-7 | Transfers & card payment UI (RPC) | W A I | Cash flow unchanged by transfers (E2E) |
| C-8 | Budgets (category, period, rollover, alerts) | W A I | Spent equals calc-spec §5 on fixture data |
| C-9 | Dashboard v1 (all P0 widgets, period filter, reporting currency) | W A I | Every number traceable to an RPC/view; empty states |
| C-10 | Local persistence (Room/SwiftData) read-through cache (online-first) | A I | App opens offline showing cached data |
| DB-8 | Run pgTAP suites via `supabase test db` on a local Supabase stack (helpers as a test-setup file) | B | Same 123 assertions pass on real Supabase images |
| DB-7 | Down-migration scripts + apply→down→apply CI test | B | CI green |
| SEC-3 | gitleaks + bundle secret scan in CI | B W | Fails on planted test secret |
| EF-1 | Edge Function framework: JWT verify, Zod, error envelope, rate limiter, CORS, `/v1` routing | B | Integration tests incl. 429 |

## Phase 3 — Liabilities & savings
CR-1 credit-card setup and summary · CR-2 statement generation job + reconciliation · CR-3 EMI plans (create from purchase, schedule, billing of markup, early settlement) · D-1 debts CRUD + `record_debt_payment` UI + schedules · D-2 payoff planner (snowball/avalanche, *Estimate*) · S-1 savings goals + contributions (optionally linked transfers) · S-2 emergency fund.
**Acceptance:** card EMI end-to-end test proves purchase counted once and markup posted per billed installment; payoff planner vectors pass on all engines.

## Phase 4 — Automation
R-1 recurring rules engine (server cron; idempotent instance generation; pause/skip/edit-future) · B-1 bills · B-2 subscriptions + price history · CAL-1 calendar · N-1 reminders + push (FCM, APNs, Web Push) with quiet hours & deep links.
**Acceptance:** with all devices off, a bill reminder still arrives (server-driven); duplicate cron runs create no duplicate instances.

## Phase 5 — Reports & export
RP-1 report SQL (all 12 reports) · RP-2 `v1/reports/*` PDF/XLSX/CSV renderer (en/ur, RTL PDF) · RP-3 charts on all platforms with table alternatives.
**Acceptance:** golden tests — parsed XLSX/CSV/PDF figures equal SQL figures for fixture data.

## Phase 6 — Offline sync
SY-1 outbox + push engine (Android, iOS, web) · SY-2 pull per scope + purge · SY-3 conflict UI (`sync_conflicts`) · SY-4 attachments upload queue · SY-5 background scheduling per platform.
**Acceptance:** the full sync test matrix (testing-strategy §5) passes on both mobile platforms.

## Phase 7 — Family & advanced
HH-1 household UI (invite email via Edge Function, roles, shared expenses, splits, settlements, shared budgets) · CUR-1 FX refresh job + rate history UI · OCR-1 on-device OCR + review (Android, iOS), web OCR (D-08) · AI-1 rules/statistics insights · AI-2 LLM monthly summary (opt-in) · NW-1 net-worth history · FC-1 cash-flow forecast · IMP-1 CSV/bank import with mapping and duplicate review · TOOLS-1 calculators · VAULT-1 document vault · WH-1 webhooks (SSRF-safe, HMAC).

## Phase 8 — Production
QA regression · external pen-test · accessibility audit (WCAG 2.1 AA) · performance budgets · privacy policy/terms (legal review) · store assets and listings (en/ur) · Play data-safety form · Apple privacy manifest & nutrition labels · release checklists executed · monitoring (Sentry, uptime) · backup restore drill.

## Release checklists (summary; full versions in docs/deployment)
* **Web:** env vars set per environment in Vercel · no `service_role` in bundle · CSP/HSTS headers verified · Lighthouse budgets met · `apple-app-site-association` + `assetlinks.json` served.
* **Android:** `versionCode` bumped · R8 mapping uploaded · signed AAB from CI secret keystore · Play internal track smoke test · data-safety form matches the actual SDK list.
* **iOS:** build number bumped · `PrivacyInfo.xcprivacy` complete · Sign in with Apple works · TestFlight smoke test · review notes + demo account.
* **Backend:** migrations applied to staging first · `supabase db diff` clean · function secrets set · cron jobs listed (`cron.job`) · PITR enabled · restore drill done this quarter.
