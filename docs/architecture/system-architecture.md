# System Architecture

> v3.0: English only, direct signup, free-tier providers (Groq, Cloudinary, Resend). Overview: [../architecture.md](../architecture.md). As built in Phase 1, Android is `apps/android/core` (pure Kotlin) + `apps/android/app` (Compose), and iOS is `apps/ios/ProMoneyCore` (SPM) + `apps/ios/ProMoney` (SwiftUI); the finer module split below is the target as features grow.

**Status:** v1.0 for approval · Related: [offline-sync-design](offline-sync-design.md), [auth-design](../security/auth-design.md), [calculation-spec](../../shared/financial-specs/calculation-spec.md), [ERD](../database/erd.md), [OpenAPI](../../shared/api-contracts/openapi.yaml)

## 1. Context
```mermaid
flowchart LR
  subgraph Clients
    W[Web app<br/>Next.js PWA]
    A[Android app<br/>Kotlin + Compose]
    I[iOS app<br/>Swift + SwiftUI]
  end
  subgraph Supabase["Supabase project (per environment)"]
    AUTH[Auth<br/>email+password · Google · Apple<br/>no SMS · no confirmation gate]
    REST[PostgREST<br/>/rest/v1 + RPC]
    RT[Realtime]
    EF[Edge Functions<br/>/functions/v1/v1/*]
    PG[(PostgreSQL<br/>RLS · triggers · finance engine)]
    ST[(Storage<br/>receipts · documents · avatars · exports)]
    CRON[pg_cron + pg_net]
    VAULT[Vault]
  end
  subgraph Third["Third parties (server-side only)"]
    FX[Open Exchange Rates]
    LLM[Groq Llama 3.1 70B / Gemini<br/>aggregates only]
    FCM[Firebase Cloud Messaging]
    APNS[Apple Push Notification service]
    WP[Web Push / VAPID]
    SMTP[Resend<br/>SMTP + API]
    CLD[Cloudinary<br/>receipts · avatars]
  end
  W & A & I -->|JWT + anon key, TLS| AUTH
  W & A & I --> REST
  W & A & I --> EF
  W & A & I -->|signed URLs| ST
  W -.->|optional live refresh| RT
  REST --> PG
  EF --> PG
  EF --> ST
  CRON -->|scheduled HTTP| EF
  EF --> FX & LLM & FCM & APNS & WP & SMTP & CLD
  AUTH --> SMTP
  EF --> VAULT
```

## 2. Architectural principles
1. **The database is the source of financial truth.** Ledger invariants such as single-row money movement, refund caps, transfer and debt legs, precision checks and version checks are enforced by PostgreSQL constraints and triggers. No client, Edge Function or future integration can bypass them. Clients duplicate validation for UX only.
2. **One ledger, derived views.** Balances, card outstanding, debt positions and reports are computed from `transactions` (+ debt tables), never stored as mutable totals. Snapshots (statements, budget history) are explicitly labelled snapshots.
3. **Authorization at the row.** RLS on every table plus composite foreign keys. Edge Functions use the caller's JWT unless they need privileged work, which is then isolated and audited.
4. **Offline-first clients, server-scheduled time.** Devices queue changes and sync when they can. Anything that must happen *at a time* (reminders, recurring postings, statements, alerts) runs in server cron, never relying on mobile background execution.
5. **Same rules, four engines, one test suite.** The calculation spec is implemented in SQL, TypeScript, Kotlin and Swift, and all four must pass the shared JSON vectors.
6. **Native where it matters.** Native Android and iOS apps with platform navigation, storage, biometrics and OCR. No WebView shells.
7. **Privacy by default.** Private by default, households see only explicitly shared copies, AI is opt-in and aggregate-only, and data is minimised.

## 3. Components
### 3.1 Backend (Supabase)
| Component | Responsibility | Implemented in Phase 1? |
|---|---|---|
| PostgreSQL schema (54 tables) | Ledger, cards, EMI, debts, savings, budgets, recurring, bills, households, platform | ✅ 15 migrations, applied and tested |
| Finance engine (SQL) | Rounding, amortisation, interest, balances, cash flow, net worth, transfers, debt payments | ✅ core functions + RPCs (pgTAP + cross-engine parity) |
| RLS + grants | Owner isolation, household roles, server-only tables | ✅ tested |
| Sync | `sync_changes` (commit-ordered), `sync_pull`, version checks, idempotent RPCs | ✅ server side |
| Storage policies | Per-user prefixes, private buckets | ✅ (tested against shim) |
| Cron jobs | FX refresh, recurring, reminders, budget alerts, statements, exports, purge | ⚙️ migration written, applies only where pg_cron/pg_net exist — **not yet verified on a Supabase project** |
| Edge Functions (`v1/*`) | Devices, sessions, invites, OCR (web), imports, reports, insights, webhooks, jobs | 📄 contract only (OpenAPI); built from Phase 2 |

### 3.2 Web (`apps/web`)
Next.js 14+ App Router, TypeScript strict, Tailwind + shadcn/ui, TanStack Query, React Hook Form + Zod, next-intl-ready English dictionary (v3: English only), Recharts, Workbox PWA.
* **Rendering:** authenticated pages are server components that read through a cookie-bound Supabase client (`@supabase/ssr`). Interactive tables, forms and charts are client components backed by TanStack Query.
* **Money:** the shared `Dec` module (`shared/financial-specs/reference/decimal.ts`) is imported via a workspace package `@promoney/finance`. Response JSON is parsed losslessly.
* **Offline:** a service-worker cache for the app shell; an IndexedDB outbox (encrypted, §9 of the sync design).
* **Exports:** PDF/XLSX/CSV are produced by the `v1/reports/*` Edge Function, so every platform downloads byte-identical files built from the same SQL.

### 3.3 Android (`apps/android`)
Kotlin, Jetpack Compose (Material 3), MVVM + Clean Architecture, Hilt, Coroutines/Flow, Room (+ SQLCipher), DataStore, WorkManager, BiometricPrompt, Keystore/EncryptedSharedPreferences, CameraX + ML Kit Text Recognition v2, FCM, Play In-App Updates.
```
:app                      navigation host, DI graph, deep links
:core:designsystem        tokens (generated ProMoneyTokens.kt), components, typography
:core:finance             BigDecimal port of the calculation spec + vector tests
:core:database            Room entities/DAOs, migrations, SQLCipher
:core:network             Supabase client, lossless decimal serializers, error mapping
:core:sync                outbox, pull/push engine, WorkManager workers, conflict handling
:core:security            PIN, biometrics, Keystore, lockout/wipe
:feature:<name>           dashboard, transactions, accounts, budgets, cards, debts, savings, bills, recurring,
                          calendar, reports, household, insights, documents, notifications, settings, onboarding
```
Dependency rule: `feature → core:*`. Features never depend on each other, and `core:finance` has no Android dependencies, so it can be unit-tested on the JVM.

### 3.4 iOS (`apps/ios`)
Swift 5.10+/6, SwiftUI, MVVM with `@Observable`, async/await, SwiftData (iOS 17+), Supabase Swift SDK, BackgroundTasks, Keychain, LocalAuthentication, VisionKit/Vision OCR, APNs, Swift Package Manager.
```
ProMoney (app target)        App, scenes, navigation, deep links, BG task registration
Packages/
  DesignSystem               generated ProMoneyTokens.swift, components
  FinanceKit                 Decimal port of the calculation spec + vector tests (no UIKit/SwiftUI)
  Persistence                SwiftData models, outbox, migrations
  Networking                 Supabase client, lossless Decimal decoding, error mapping
  Sync                       pull/push engine, conflict handling
  Security                   PIN, biometrics, Keychain, lockout/wipe
  Features/*                 one package per feature (Dashboard, Transactions, …)
```

### 3.5 Shared assets (`shared/`)
| Path | Consumers |
|---|---|
| `financial-specs/calculation-spec.md` + `vectors/*.json` | All engines' test suites |
| `financial-specs/reference/*.ts` | Web app, Edge Functions (Deno imports the same files), cross-engine tests |
| `api-contracts/openapi.yaml` | Typed clients (openapi-typescript for web; hand-written thin clients on mobile) |
| `design-tokens/tokens.json` → `dist/` | Web CSS variables, Compose, SwiftUI (contrast-checked at build) |

## 4. Key flows
### 4.1 Add expense offline (mobile)
1. The user saves an expense. In **one local transaction**: insert the row (client UUID, `version = 1`, `pending_sync`) + an outbox `create` entry.
2. The UI updates immediately from the local DB (local balance views mirror the SQL definitions).
3. On connectivity, the sync engine `POST`s with `ignore-duplicates`. The server validates (precision, category kind, ownership) and the commit-time trigger records a `sync_changes` seq.
4. If the server **rejects** it (e.g. a precision or category rule changed), the entry moves to `failed`, and the transaction is flagged "Needs attention" with the server's reason. It is never dropped.
5. The next pull returns the canonical row and the local copy is replaced.

### 4.2 Pay a credit-card bill
The client calls `create_transfer(p_id, bank, card, amount, date, p_purpose => 'card_payment', p_out_txn_id, p_in_txn_id)`. One DB transaction creates the transfer + two legs. Bank balance ↓, card outstanding ↓, expenses unchanged. Replays return `replayed: true`.

### 4.3 Reminders
Cron (every 5 min) → `v1/jobs/dispatch-reminders` → selects due `reminders`, honours each user's quiet hours and per-category preferences, and sends via FCM/APNs/Web Push to non-revoked devices. It logs each send to `notification_log`, removes tokens that answer 410/`Unregistered`, and attaches a deep link (`promoney://bills/{id}`, `https://app.promoney.pk/bills/{id}`).

### 4.4 Monthly AI summary
Cron (1st of the month) → for opted-in users, build an **aggregate payload** (category totals, month-over-month deltas, budget utilisation, savings rate; no merchant names, notes or identifiers) → Groq (Gemini fallback) → store in `ai_insights` (`generator = 'llm'`, `label = 'insight'`) with the input hash. If the call fails, the rules-based summary is used. The call never blocks any user action.

## 5. Environments
| | dev | staging | production |
|---|---|---|---|
| Supabase project | `promoney-dev` (or local `supabase start`) | `promoney-staging` | `promoney-prod` (Pro plan: PITR backups) |
| Web | `localhost:3000` / Vercel preview per PR | `staging.promoney.pk` | `app.promoney.pk` |
| Android | debug APK, `com.promoney.dev` | Play internal testing, `com.promoney.staging` | Play production, `com.promoney` |
| iOS | Xcode debug, `pk.promoney.dev` | TestFlight, `pk.promoney.staging` | App Store, `pk.promoney` |
| Data | seed data only | anonymised synthetic data | real |

Domains and bundle ids are placeholders until the user confirms them (see `docs/deployment/environments.md`).

## 6. Quality attributes
| Attribute | Target | How |
|---|---|---|
| Correctness | 0 known calculation defects at release | Spec + 4-engine vectors + DB-level invariants |
| Security | No cross-user data access | RLS + composite FKs + pgTAP authorization suites in CI |
| Availability | 99.9 % (Supabase/Vercel SLAs) | Managed services, uptime monitor, status page |
| Performance | Dashboard p95 < 800 ms on 4G for 10k transactions; 10k-row initial sync < 30 s | Indexed queries, paged sync, server views |
| Accessibility | WCAG 2.1 AA | Token contrast gate (99/99 pairs pass), axe + Lighthouse CI, TalkBack/VoiceOver passes |
| Recoverability | RPO ≤ 5 min (PITR), RTO ≤ 4 h | Supabase PITR, documented restore drill, sync full-resync path |

## 7. Technology decisions
| Decision | Choice | Alternatives considered | Reason |
|---|---|---|---|
| Money in DB | NUMERIC(19,4) + exact division helper | integer minor units | Matches the brief; FX and interest need sub-minor intermediate precision |
| Ledger shape | Single-entry ledger with typed kinds and linked legs | Full double-entry | Simpler for users and clients while still making double counting impossible; can be projected to double-entry for exports |
| Card model | Card = account | Separate card ledger | Removes the classic "payment counted as expense" bug by construction |
| Sync cursor | Commit-time seq under a per-scope advisory lock | `updated_at` cursor; logical replication | `updated_at` can skip rows from long transactions; replication isn't available to clients |
| Conflict policy | Version check + field merge; financial conflicts to user | Pure LWW | Required: never silently destroy financial data |
| Exports | Server-rendered (Edge Function) | Per-platform libraries (iText/POI, PDFKit) | One implementation means identical numbers everywhere; mobile can still render offline summaries locally in v1.1 |
