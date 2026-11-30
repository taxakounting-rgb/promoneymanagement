# Repository Structure

Monorepo: platform code stays platform-specific; contracts, specs, tokens and the database are shared. Items marked *(Phase 2)* are placeholders today.

```
ProMoneyManagement/
├── apps/
│   ├── web/                      Next.js 14+ App Router (Phase 2)
│   │   ├── app/(public)/ (auth)/ (app)/      route groups: landing · auth · authenticated
│   │   ├── components/ features/ lib/ messages/{en,ur}.json
│   │   └── tests/ (vitest) e2e/ (playwright)
│   ├── android/                  Gradle multi-module (Phase 2)
│   │   ├── app/  core/{designsystem,finance,database,network,sync,security}/  feature/*/
│   │   └── gradle/libs.versions.toml
│   └── ios/                      Xcode project + local SPM packages (Phase 2)
│       ├── ProMoney/  Packages/{DesignSystem,FinanceKit,Persistence,Networking,Sync,Security,Features}/
│       └── ProMoneyTests/ ProMoneyUITests/
├── backend/
│   ├── supabase/                 Supabase CLI workdir (`--workdir backend`)
│   │   ├── config.toml
│   │   ├── migrations/           ✅ 15 versioned SQL migrations (schema, RLS, engine, storage, cron, hardening)
│   │   ├── functions/            Edge Functions, /v1/* (Phase 2+)
│   │   ├── seed/                 dev seed data
│   │   ├── tests/                ✅ pgTAP suites + _helpers
│   │   └── scripts/              ✅ test-local.sh, sync-commit-order-check.sh
│   └── database/
│       ├── ci-shim/              ✅ Supabase-compatible shim for plain-Postgres CI (never deployed)
│       ├── scripts/              ✅ gen-currencies.ts, gen-erd.py
│       └── rollback/             reviewed down-scripts (Phase 2)
├── shared/
│   ├── api-contracts/            ✅ openapi.yaml
│   ├── financial-specs/          ✅ calculation-spec.md, vectors/*.json, reference/*.ts (+ tests)
│   ├── design-tokens/            ✅ tokens.json, build.mjs → dist/{tokens.css, ProMoneyTokens.kt, ProMoneyTokens.swift}
│   └── design-assets/            logos, icons, store art (to be supplied)
├── docs/
│   ├── product/PRD.md
│   ├── architecture/             system-architecture, offline-sync-design, repository-structure
│   ├── database/erd.md           generated from the live catalog
│   ├── security/auth-design.md
│   ├── api/README.md
│   ├── ux/                       web design system & wireframes, android-spec, ios-spec
│   ├── testing/testing-strategy.md
│   ├── deployment/environments.md
│   └── planning/                 backlog, open-decisions
├── testing/
│   ├── cross-engine/             ✅ amortization-parity.mjs (SQL ⇄ TS)
│   └── e2e/                      cross-platform Playwright suites (Phase 2)
├── .github/workflows/            ✅ backend.yml (more per app as apps land)
├── .env.example  .gitignore  .editorconfig  README.md  CHANGELOG.md
```

**Naming conventions:** SQL snake_case; migrations `YYYYMMDDHHMMSS_description.sql`; tests `NNN_topic.test.sql`; TS camelCase; Kotlin packages `com.promoney.<module>`; Swift modules UpperCamelCase.

**Ownership:** `backend/` and `shared/financial-specs/` changes need a review from a finance-engine owner; anything touching RLS needs a security review (CODEOWNERS, Phase 2).
