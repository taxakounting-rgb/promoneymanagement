# Architecture (overview)

ProMoney is **three native clients on one Supabase backend**, built and run on free tiers.

```mermaid
flowchart LR
  subgraph Clients
    WEB["Web — Next.js PWA<br/>(Vercel)"]
    AND["Android — Kotlin + Compose<br/>core (pure Kotlin) + app"]
    IOS["iOS — SwiftUI<br/>ProMoneyCore (SPM) + app"]
  end
  subgraph Supabase["Supabase (one project per environment)"]
    AUTH["Auth<br/>email+password · Google · Apple<br/>no SMS / no confirmation gate"]
    REST["PostgREST + RPC<br/>RLS on every table"]
    DB[("PostgreSQL<br/>NUMERIC(19,4) money · audit · sync log")]
    RT["Realtime<br/>sync_changes"]
    EF["Edge Functions /v1/*"]
    CRON["pg_cron"]
    ST["Storage (private, signed URLs)"]
  end
  CLD["Cloudinary<br/>receipts · avatars"]
  RES["Resend<br/>auth + reminder email"]
  OXR["Open Exchange Rates"]
  GROQ["Groq / Gemini<br/>aggregates only"]
  PUSH["FCM · APNs · Web Push"]

  WEB & AND & IOS --> AUTH & REST
  WEB & AND & IOS -. live changes .-> RT
  REST --> DB
  RT --> DB
  CRON --> EF
  EF --> DB
  EF --> CLD & OXR & GROQ & PUSH & RES
  AUTH --> RES
  WEB & AND & IOS --> ST
```

* **Money is never a float**: `NUMERIC(19,4)` in SQL, an exact decimal type in TypeScript, `BigDecimal` (HALF_EVEN) on Android, `Decimal` on iOS. On the wire, amounts are decimal strings.
* **Business rules live in the database** (triggers + RPCs: transfers, card payments, debt payments, onboarding), so every client gets the same results, and pgTAP tests pin them down.
* **Client-side domain rules** (validation, amount parsing, onboarding state machine, PIN lockout) are pure modules with no UI or network: `apps/android/core`, `apps/ios/ProMoneyCore`, `apps/web/src/lib`. They are tested against **shared vectors** in `shared/`.
* **Only public keys ship in apps.** Third-party secrets live in Supabase function secrets / Vault and are used by Edge Functions.

Detailed documents:
| Topic | Document |
|---|---|
| Full system architecture, module layout per platform, data flows | [architecture/system-architecture.md](architecture/system-architecture.md) |
| Offline sync protocol and conflict rules | [architecture/offline-sync-design.md](architecture/offline-sync-design.md) |
| Sync state machines (all states and transitions) | [architecture/sync-state-machine.md](architecture/sync-state-machine.md) |
| Repository structure | [architecture/repository-structure.md](architecture/repository-structure.md) |
| Free-tier services and how to set them up | [setup.md](setup.md) |
| Limits and upgrade path | [scaling.md](scaling.md) |
