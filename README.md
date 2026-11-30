# ProMoney Management

Personal finance platform for **Web (Next.js PWA)**, **Android (Kotlin/Compose)** and **iOS (Swift/SwiftUI)** on a shared **Supabase** backend. Default currency PKR, all ISO currencies, English and Urdu (RTL).

> **Status: Phase 1 — Foundation, awaiting approval.** Specs, database and finance engine are built and tested. The apps are not started yet (by design: build after approval, milestone by milestone).

## What exists today
| Deliverable | Location | Verified |
|---|---|---|
| 1. Product Requirements | [docs/product/PRD.md](docs/product/PRD.md) | review |
| 2. System Architecture | [docs/architecture/system-architecture.md](docs/architecture/system-architecture.md) | review |
| 3. Repository structure | [docs/architecture/repository-structure.md](docs/architecture/repository-structure.md) | — |
| 4. ERD | [docs/database/erd.md](docs/database/erd.md) (generated from the migrated DB) | generated |
| 5. PostgreSQL migrations | [backend/supabase/migrations](backend/supabase/migrations) — 54 tables, RLS, triggers, finance engine | ✅ 123/123 pgTAP assertions |
| 6. API spec | [shared/api-contracts/openapi.yaml](shared/api-contracts/openapi.yaml) | refs resolve |
| 7. Financial calculation spec | [shared/financial-specs/calculation-spec.md](shared/financial-specs/calculation-spec.md) + vectors + TS reference | ✅ SQL ⇄ TS identical on 723 schedule rows |
| 8. Design tokens | [shared/design-tokens](shared/design-tokens) → CSS / Kotlin / Swift | ✅ 99/99 WCAG AA pairs |
| 9. Web UI/UX + wireframes | [docs/ux/web-design-system-and-wireframes.md](docs/ux/web-design-system-and-wireframes.md) | review |
| 10. Android UI/UX | [docs/ux/android-spec.md](docs/ux/android-spec.md) | review |
| 11. iOS UI/UX | [docs/ux/ios-spec.md](docs/ux/ios-spec.md) | review |
| 12. AuthN/AuthZ design | [docs/security/auth-design.md](docs/security/auth-design.md) | DB part ✅ tested |
| 13. Offline sync design | [docs/architecture/offline-sync-design.md](docs/architecture/offline-sync-design.md) | server part ✅ tested (incl. real concurrency) |
| 14. Testing strategy | [docs/testing/testing-strategy.md](docs/testing/testing-strategy.md) | — |
| 15. Backlog & milestones | [docs/planning/backlog.md](docs/planning/backlog.md) | — |
| **Decisions needed** | [docs/planning/open-decisions.md](docs/planning/open-decisions.md) | **please review** |
| Credentials checklist | [docs/deployment/environments.md](docs/deployment/environments.md) | — |

## Run the checks locally
Requirements: PostgreSQL 15+ server with the `pgtap` extension available, `psql`, Node 22+.

```bash
export PGHOST=localhost PGPORT=5432 PGUSER=postgres   # a superuser connection
```
```bash
backend/supabase/scripts/test-local.sh                 # fresh DB → shim → 15 migrations → pgTAP suites
```
```bash
backend/supabase/scripts/sync-commit-order-check.sh    # sync guarantee with two concurrent sessions
```
```bash
node --test shared/financial-specs/reference/reference.test.ts
```
```bash
node testing/cross-engine/amortization-parity.mjs      # SQL vs TypeScript, every row of every vector
```
```bash
node shared/design-tokens/build.mjs                    # contrast gate + regenerate platform tokens
```
The suites currently run through `test-local.sh` on plain PostgreSQL with a Supabase-compatible shim (`backend/database/ci-shim/`, never applied to a Supabase project). Running them via `supabase test db` on a local Supabase stack is backlog item DB-8 (not yet wired up or verified).

## Ground rules (enforced, not just documented)
* No floating point for money — NUMERIC(19,4) in SQL, bigint decimals in TS, BigDecimal/Decimal on mobile; schema test fails on any float column.
* No hard deletes; soft delete + audit log on every financial mutation.
* RLS on every table; composite `(id, user_id)` foreign keys make cross-user references impossible.
* Credit-card payments are transfers, never expenses; transfers never count as income/expense.
* No secrets in Git (`.env.example` only); service-role key never reaches a client.
