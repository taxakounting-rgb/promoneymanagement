# Changelog
All notable changes follow [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/).

## [Unreleased] — Web app v0.1
### Added
- `apps/web`: Next.js 15 PWA — auth (sign up / in / reset, email callback), dashboard, accounts (incl. credit cards),
  transactions (income, expense, transfer / card payment), settings; English + Urdu RTL; dark/light; installable on Android.
- `backend/supabase/setup/supabase-setup.sql`: one-paste database setup for a new Supabase project.
- `.github/workflows/web.yml`: typecheck, tests, build.
### Fixed
- `private.purge_expired_data()` moved to the platform migration so the hardening migration no longer depends on the cron migration.

## Phase 1: Foundation
### Added
- Product, architecture, sync, auth, testing, UX (web/Android/iOS) specifications and backlog.
- 15 Supabase migrations: 54 tables, RLS on all, composite ownership FKs, soft delete, versioning, audit log,
  commit-ordered sync change log, finance engine (exact half-even rounding, amortisation, simple interest,
  balances, cash flow, net worth, transfers, debt payments), storage buckets/policies, cron jobs, privilege hardening.
- pgTAP suites (123 assertions) and a plain-Postgres Supabase shim for CI.
- TypeScript reference finance engine with shared JSON vectors; SQL ⇄ TS parity check.
- Design tokens with generators for CSS, Compose and SwiftUI and a WCAG contrast gate.
- OpenAPI 3.1 contract.
