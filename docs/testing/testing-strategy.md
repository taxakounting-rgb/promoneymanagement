# Testing Strategy

**Status:** v1.0 for approval. Backend and finance-engine layers are running today; app layers are specified for their phases.

## 1. Principles
1. **Test the invariant where it is enforced.** Money rules live in PostgreSQL, so they're tested there (pgTAP) with real RLS, not mocked.
2. **One spec, shared vectors, every engine.** `shared/financial-specs/vectors/*.json` are run by the SQL, TypeScript, Kotlin and Swift suites. Any disagreement fails CI.
3. **Expected values are derived by hand** (shown in test comments), never copied from program output.
4. **Authorization is tested from the attacker's seat:** another user, a household viewer, a removed member, anon.
5. Nothing is reported as passing unless the run's output says so.

## 2. Current status (verified in this repository)
| Suite | Command | Result (last run) |
|---|---|---|
| Migrations apply to a fresh DB (PG 16 + Supabase shim) | `backend/supabase/scripts/test-local.sh --migrate-only` | ✅ 15/15 migrations |
| pgTAP: schema conventions | `001_schema.test.sql` | ✅ 13/13 |
| pgTAP: RLS isolation | `010_rls_isolation.test.sql` | ✅ 16/16 |
| pgTAP: household privacy & roles | `020_households.test.sql` | ✅ 16/16 |
| pgTAP: ledger invariants (critical scenarios) | `030_ledger_invariants.test.sql` | ✅ 35/35 |
| pgTAP: debts & loans | `040_debts.test.sql` | ✅ 17/17 |
| pgTAP: rounding & amortisation | `050_rounding_amortization.test.sql` | ✅ 14/14 |
| pgTAP: sync protocol | `060_sync.test.sql` | ✅ 12/12 |
| Sync commit-order under real concurrency | `scripts/sync-commit-order-check.sh` | ✅ |
| TS reference engine unit tests | `node --test shared/financial-specs/reference/reference.test.ts` | ✅ 8/8 |
| Cross-engine parity SQL ⇄ TS | `node testing/cross-engine/amortization-parity.mjs` | ✅ 13/13 vectors, 723 rows identical |
| Design-token contrast gate | `node shared/design-tokens/build.mjs --check` | ✅ 99/99 pairs |
| OpenAPI structural check (refs, operationIds) | see CI | ✅ (full Redocly lint not yet run) |

**Not yet verified:** the cron migration on a real Supabase project (pg_cron/pg_net aren't in the CI shim); storage policies against real Supabase Storage (tested against an equivalent shim table); everything in apps/.

## 3. Test pyramid per layer
### 3.1 Backend (Supabase)
| Type | Tool | Scope |
|---|---|---|
| Migration tests | `test-local.sh` (fresh DB, all migrations) + `supabase db reset` on a local Supabase stack | Forward-only migrations apply cleanly; a **migration-drift** check diffs `supabase db diff` against the migrations |
| Database unit tests | pgTAP | Constraints, triggers, functions, views |
| RLS / authorization | pgTAP with `tests.login_as()` (sets JWT claims + `authenticated` role) | Every table: owner can, other user can't, anon can't; household role matrix |
| API / Edge Function integration | Deno test + `supabase functions serve` against a local stack | Auth required, Zod validation, structured errors, rate limit 429 + `Retry-After`, idempotency |
| Rollback policy | Forward-fix only: each migration ships a tested *down* script in `backend/database/rollback/` for emergency use, exercised in CI (apply → down → apply) | Phase 2 item DB-7 |

### 3.2 Web
| Type | Tool | Scope |
|---|---|---|
| Unit | Vitest (Jest-compatible API) | Formatters, Zod schemas, hooks, `@promoney/finance` |
| Component | React Testing Library + jest-axe | Forms, tables, empty/error states, a11y violations = failure |
| Visual regression | Storybook + Playwright screenshots | Components en/ur × dark/light |
| E2E | Playwright (`--trace off` by default) | Auth, onboarding, transaction CRUD, transfer/card payment, budget alerts, reports export, household privacy |
| Responsive | Playwright projects 360 / 768 / 1280 px | No horizontal scroll, nav switches, tables collapse |
| Performance, a11y, PWA | Lighthouse CI budgets | Perf ≥ 85 (mobile), a11y ≥ 95, PWA installable |

### 3.3 Android
| Type | Tool |
|---|---|
| Unit (JVM) | JUnit 5 + MockK + Turbine; `core:finance` runs the shared JSON vectors |
| Room | In-memory Room + migration tests (`MigrationTestHelper`) |
| Compose UI | `createAndroidComposeRule`, semantics-based; Roborazzi screenshots |
| Sync / offline | WorkManager `TestDriver` + MockWebServer simulating offline, 409, 5xx, killed process (`ProcessPhoenix`) |
| Device matrix | Emulators API 26 / 30 / 35, phone + tablet; Firebase Test Lab for release candidates |

### 3.4 iOS
| Type | Tool |
|---|---|
| Unit | XCTest / Swift Testing; `FinanceKit` runs the shared JSON vectors with `Decimal` |
| SwiftUI | ViewInspector for view logic; swift-snapshot-testing for visuals |
| Persistence | SwiftData in-memory `ModelConfiguration(isStoredInMemoryOnly: true)` |
| Background sync | BGTask simulation via `_simulateLaunchForTaskWithIdentifier` in debug + unit tests of the sync engine with URLProtocol stubs |
| UI | XCUITest on iPhone SE, 15 Pro Max, iPad Pro 12.9" |

## 4. Critical financial scenarios (traceability)
| Scenario from the brief | Backend test (passing) | Client tests (planned) |
|---|---|---|
| Transfers don't appear as income or expense | `030` cash flow excludes transfers | TS/Kotlin/Swift local summaries |
| Card purchases counted once | `030` "card index has each ledger row exactly once", expense count | dashboard snapshot |
| Card bill payment reduces outstanding, creates no expense | `030` "card payment created no expense", outstanding 15,000 | E2E "Pay bill" |
| Loan repayment splits interest and principal correctly | `040` interest-first 3,287.67 / 6,712.33 | vectors |
| Partial payments update all balances | `040` principal outstanding, bank balance | — |
| Refund reverses original in original currency; can't exceed | `030` refund cap + currency mismatch | form validation |
| Offline transaction syncs without duplicates | `030`/`040` replay no-ops, `060` | Android/iOS offline E2E |
| Simultaneous edits don't silently lose data | `030` version conflict, sync commit-order check | two-device conflict E2E |
| Family member can't read private transactions | `020`, `060` household scope | E2E as second user |
| PDF/XLSX export equals stored values | — | Report golden files: parse exported XLSX/CSV/PDF text, compare with `cash_flow_summary` |
| Currency conversion preserves originals, uses historical rate | `030` FX row + net worth with dated rate + stale flag | — |
| Health score matches formula | vectors (TS) | Kotlin/Swift vectors |
| OCR result never auto-saved | DB check `transaction_id is null or ocr_status <> 'extracted'` (schema) | OCR review UI tests |

## 5. Sync & offline test matrix
Offline create → reconnect → exactly one row · kill after send, before ack → resend is a no-op · kill mid-pull → page replayed · disjoint-field concurrent edit → merged · same financial field → `sync_conflicts` + UI prompt · edit vs server delete · 24 h stale edit · household join (backfill) / leave (purge) · 10k-row initial sync performance · clock skew ±24 h.

## 6. Security testing
gitleaks on every PR; web bundle scan for service-role JWTs; dependency audit (Dependabot + `npm audit`/OWASP dependency-check); OWASP ZAP baseline against staging; MobSF static scan of APK/IPA; manual pen-test before GA (external).

## 7. Accessibility testing
Automated: jest-axe, Playwright + axe, Lighthouse, Android Accessibility Scanner checks in Espresso, XCUITest `performAccessibilityAudit()` (iOS 17). Manual per release: TalkBack, VoiceOver, keyboard-only web, 200 % text, Urdu RTL, high contrast.

## 8. CI gates
Every PR: lint + typecheck + unit + pgTAP + parity + token contrast (+ platform builds for touched apps). Merge to `main` requires green CI and one review. Release tags additionally require E2E on staging, Lighthouse budgets, and the release checklist.
