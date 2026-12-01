# Repository Structure

Monorepo: platform code stays platform-specific; contracts, specs, tokens and the database are shared. ✅ = exists and is exercised by tests or CI.

```
ProMoneyManagement/
├── apps/
│   ├── web/                      ✅ Next.js 15 App Router PWA (v0.1: auth, onboarding, dashboard, accounts, transactions, settings)
│   │   └── src/app/{(auth),(app),onboarding,auth/callback}  src/lib/{money,supabase,i18n}  src/components
│   ├── android/                  ✅ Gradle (wrapper 8.14.3), version catalog gradle/libs.versions.toml
│   │   ├── core/                 ✅ pure Kotlin/JVM included build: validation, money, onboarding state machine, PIN policy (+ JUnit 5)
│   │   └── app/                  ✅ Compose + Hilt + supabase-kt: signup, login, reset, onboarding, home (compiled in CI)
│   └── ios/                      ✅ XcodeGen project.yml (the .xcodeproj is generated, not committed)
│       ├── ProMoneyCore/         ✅ SPM package: same domain rules as android/core (+ XCTest, runs on Linux/macOS)
│       ├── ProMoney/             ✅ SwiftUI app: signup, login, reset, onboarding, home (compiled in CI)
│       └── ProMoneyTests/  Config/Secrets.xcconfig.example
├── backend/
│   ├── supabase/                 Supabase CLI workdir (`--workdir backend`)
│   │   ├── config.toml           ✅ v3 auth: no confirmation gate, 8-char passwords, no SMS
│   │   ├── migrations/           ✅ 16 versioned SQL migrations (schema, RLS, engine, storage, cron, hardening, v3 onboarding)
│   │   ├── setup/                ✅ supabase-setup.sql (generated one-paste setup)
│   │   ├── functions/            Edge Functions, /v1/* (Phase 4+)
│   │   ├── seed/                 dev seed data
│   │   ├── tests/                ✅ pgTAP suites + _helpers
│   │   └── scripts/              ✅ test-local.sh, sync-commit-order-check.sh, build-setup-sql.mjs
│   └── database/
│       ├── ci-shim/              ✅ Supabase-compatible shim for plain-Postgres CI (never deployed)
│       └── scripts/              ✅ gen-currencies.ts, gen-erd.py
├── shared/
│   ├── api-contracts/            ✅ openapi.yaml
│   ├── financial-specs/          ✅ calculation-spec.md, vectors/*.json, reference/*.ts (+ tests)
│   ├── validation-specs/         ✅ signup-vectors.json (run by web, Android and iOS tests)
│   ├── design-tokens/            ✅ tokens.json, build.mjs → dist/{tokens.css, ProMoneyTokens.kt, ProMoneyTokens.swift}
│   └── design-assets/            logos, icons, store art (to be supplied)
├── docs/
│   ├── setup.md  scaling.md  architecture.md  database.md  security.md  api.md   (v3 entry points)
│   ├── product/PRD.md
│   ├── architecture/             system-architecture, offline-sync-design, sync-state-machine, repository-structure
│   ├── database/erd.md           generated from the live catalog
│   ├── security/auth-design.md
│   ├── api/README.md
│   ├── ux/                       web design system & wireframes, android-spec, ios-spec
│   ├── testing/testing-strategy.md
│   ├── deployment/environments.md
│   └── planning/                 backlog, open-decisions
├── testing/
│   ├── cross-engine/             ✅ amortization-parity.mjs (SQL ⇄ TS)
│   └── e2e/                      ✅ onboarding.e2e.mjs + stub-supabase.mjs (web signup → wizard)
├── .github/                      ✅ workflows: backend, web, android, ios · dependabot.yml
├── .env.example  .gitignore  .editorconfig  README.md  CHANGELOG.md
```

**Naming conventions:** SQL snake_case; migrations `YYYYMMDDHHMMSS_description.sql`; tests `NNN_topic.test.sql`; TS camelCase; Kotlin packages `com.promoney.<module>`; Swift modules UpperCamelCase.

**Ownership:** `backend/` and `shared/financial-specs/` changes need a review from a finance-engine owner; anything touching RLS needs a security review (CODEOWNERS, Phase 2).
