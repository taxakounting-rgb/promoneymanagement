# Offline Sync — State Machines

**Status:** v1.0 (Phase 1 deliverable 13). It complements [offline-sync-design.md](offline-sync-design.md) (protocol, conflict rules, storage), which stays the source for *why*; this page is the exact *what*: every state, event, guard and action, for both the **device sync engine** and each **outbox entry**. The server side (idempotent upserts, version check, commit-ordered `sync_changes`, `sync_pull`) is implemented and tested (`backend/supabase/tests/060_sync.test.sql`, `scripts/sync-commit-order-check.sh`).

## 0. Invariants (must hold in every state)
1. **No financial write is lost.** A local change is written to the local DB *and* the outbox in one local transaction. The outbox entry is deleted **only** after the server confirms it (2xx, or 409 resolved per §3).
2. **Exactly-once effect.** Every entry carries an idempotency key = the record's client-generated UUID v4 (+ `version` for updates). Replays return 200 and change nothing.
3. **Order.** Entries for the same record are sent in creation order; compound operations (transfer, debt payment) are one entry.
4. **Pull never overwrites a pending local edit.** Incoming rows for records that have outbox entries are held until those entries settle.
5. **Cursor moves only with data.** The pull cursor is committed in the same local transaction as the page it describes.
6. **Server truth for money.** A financial field conflict is never auto-resolved (D-03).

## 1. Device sync engine
```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Offline: connectivity lost
    Offline --> Idle: connectivity regained [outbox empty]
    Offline --> Pushing: connectivity regained [outbox not empty]
    Idle --> Pushing: trigger
    Pushing --> Pushing: batch confirmed [more entries]
    Pushing --> ResolvingConflict: 409 on an entry
    ResolvingConflict --> Pushing: auto-merged / parked
    Pushing --> Pulling: outbox drained or only parked entries
    Pulling --> Pulling: page applied [has_more]
    Pulling --> Idle: up to date
    Pushing --> Backoff: network error / 5xx / 429
    Pulling --> Backoff: network error / 5xx / 429
    Backoff --> Pushing: timer elapsed or connectivity regained
    Backoff --> Offline: connectivity lost
    Pushing --> AuthRequired: 401 after refresh failed
    Pulling --> AuthRequired: 401 after refresh failed
    AuthRequired --> Idle: user signed in again
    Pulling --> Purging: household scope no longer listed
    Purging --> Pulling
    Idle --> Wiped: sign-out or PIN lockout wipe
    Wiped --> [*]
```

### 1.1 States
| State | Meaning | UI indicator (all platforms) |
|---|---|---|
| **Idle** | Online; outbox empty or only parked entries; every scope pulled | **Synced ✓** + "last synced hh:mm" |
| **Offline** | No network. Local writes continue into the outbox | **Offline – N pending** |
| **Pushing** | Sending outbox batches (≤ 50 entries, oldest first) | **Syncing…** |
| **ResolvingConflict** | Applying §6 rules of the design doc to a 409 | **Syncing…** |
| **Pulling** | Calling `sync_pull(cursor, 500, scope)` per scope until `has_more = false` | **Syncing…** |
| **Backoff** | Waiting before retry | **Error ✗ — retrying at hh:mm** (after the 3rd consecutive failure; earlier ones show Syncing) |
| **AuthRequired** | Refresh token rejected/revoked | **Needs attention — sign in** (outbox kept, encrypted) |
| **Purging** | Removing local rows of a scope the user lost (left a household) | **Syncing…** |
| **Wiped** | Local DB and keys deleted | Signed-out screen |

Parked entries (financial conflicts, stale > 24 h, edits of server-deleted rows) do not block Idle; they surface as **Needs attention (n)** in Settings › Sync.

### 1.2 Transitions
| # | From | Event | Guard | Action | To |
|---|---|---|---|---|---|
| T1 | Idle | trigger: local write · app foreground · connectivity regained · periodic job (Android WorkManager 6 h, iOS BGAppRefresh best-effort, web 60 s while visible) · manual **Sync now** · Realtime `sync_changes` notification | online | take the sync mutex | Pushing |
| T2 | Idle / Backoff | connectivity lost | — | cancel timer | Offline |
| T3 | Offline | connectivity regained | outbox empty | — | Idle → T1 (pull) |
| T4 | Offline | connectivity regained | outbox not empty | reset attempt counter | Pushing |
| T5 | Pushing | batch 2xx | more ready entries | delete confirmed entries (one local txn per entry) | Pushing |
| T6 | Pushing | 409 `version_conflict` | — | fetch server row S, keep base B and edit C | ResolvingConflict |
| T7 | ResolvingConflict | rule result | disjoint / non-financial | re-queue merged entry with `version = S.version` | Pushing |
| T8 | ResolvingConflict | rule result | financial / stale > 24 h / deleted on server | mark entry **parked**, write `sync_conflicts` | Pushing |
| T9 | Pushing | no ready entries | — | — | Pulling |
| T10 | Pulling | page received | `has_more` | apply rows + cursor in one local txn (skip rows with pending entries, invariant 4) | Pulling |
| T11 | Pulling | page received | `!has_more` for every scope | record `last_synced_at`; release mutex | Idle |
| T12 | Pushing / Pulling | network error, timeout, 5xx, 429 | — | attempt += 1; schedule retry (§1.3); honour `Retry-After` | Backoff |
| T13 | Backoff | timer elapsed / connectivity regained | online | — | Pushing |
| T14 | Pushing / Pulling | 401 | silent refresh failed | stop; keep outbox | AuthRequired |
| T15 | AuthRequired | user signs in (same user id) | — | resume | Idle → T1 |
| T16 | AuthRequired | a *different* user signs in | — | export-then-discard prompt for the old outbox | Wiped |
| T17 | Pulling | scope list lacks a household scope held locally | — | delete that scope's rows | Purging → Pulling |
| T18 | any | voluntary sign-out | outbox not empty | warn "N changes not synced"; on confirm keep the encrypted outbox for that user | Wiped |
| T19 | any | 10th failed PIN (`PinLockoutPolicy`) | — | delete local DB + keys, revoke device session | Wiped |
| T20 | Pushing / Pulling | 400/422 validation error on an entry | — | park entry as `rejected` with the error code (user can edit or discard) | continue |

### 1.3 Retry schedule (v3)
Exponential backoff **1 s, 2 s, 4 s, 8 s, 16 s, 32 s, then 60 s max**, with ±20 % jitter. The attempt counter resets on any 2xx. `Retry-After` (429) overrides the computed delay when it is longer. Platform schedulers may run later than asked (iOS especially); correctness never depends on timing.

## 2. Outbox entry lifecycle
```mermaid
stateDiagram-v2
    [*] --> Pending: local write (same txn as the row)
    Pending --> InFlight: picked into a batch
    InFlight --> Confirmed: 2xx (incl. idempotent replay)
    InFlight --> Pending: network error / 5xx / 429 / app killed
    InFlight --> Conflict: 409
    Conflict --> Pending: auto-merged (new base version)
    Conflict --> Parked: financial / stale / deleted on server
    InFlight --> Rejected: 400 / 422
    Parked --> Pending: user chose "keep mine" or edited
    Parked --> Discarded: user chose "keep theirs"
    Rejected --> Pending: user edited
    Rejected --> Discarded: user discarded
    Confirmed --> [*]: entry deleted
    Discarded --> [*]: entry deleted, local row refreshed from server
```
| State | Stored? | Retried automatically? | Counts as "pending" in UI? |
|---|---|---|---|
| Pending | yes | yes | yes |
| InFlight | yes (flag + batch id) | on restart it is treated as Pending (idempotency makes the resend safe) | yes |
| Conflict | yes | resolved immediately | yes |
| Parked | yes + `sync_conflicts` row | no — needs the user | "Needs attention" |
| Rejected | yes + error code | no — needs the user | "Needs attention" |
| Confirmed / Discarded | deleted | — | no |

**Crash safety:** an app kill can happen between any two steps. Because the entry is deleted only after confirmation and the server ignores replays, the worst case is one duplicate *request*, never a duplicate *row* (verified server-side by `060_sync.test.sql`).

## 3. Platform mapping
| | Android | iOS | Web/PWA |
|---|---|---|---|
| Engine host | `SyncEngine` in a `:core:data` module, driven by WorkManager unique work `promoney-sync` | `SyncEngine` actor, driven by `scenePhase`, `NWPathMonitor`, `BGAppRefreshTask` | Service worker + `BroadcastChannel` to the open tab |
| Local store | Room (+ SQLCipher) — rows, outbox, cursors in one DB | SwiftData (file protection complete) | IndexedDB (encrypted with a non-extractable WebCrypto key) |
| Mutex | WorkManager `KEEP` + in-process `Mutex` | actor isolation | Web Locks API (`navigator.locks`) |
| Connectivity | `ConnectivityManager` callback | `NWPathMonitor` | `online` / `offline` events |
| Background | periodic 6 h + expedited on write | best-effort only; silent push | Background Sync API where supported (not Safari) |

## 4. Tests that pin this down
* Server: `060_sync.test.sql` (idempotent replay, version conflict, commit-ordered pull, scope isolation) and `sync-commit-order-check.sh` (two real concurrent sessions).
* Client (Phase 6, SY-1…SY-5): a table-driven test per platform that feeds every row of §1.2 and §2 into the engine with a fake transport, plus the kill-at-each-step matrix from testing-strategy §5.
