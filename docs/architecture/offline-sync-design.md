# Offline Synchronisation Design

**Status:** v1.0 for approval. Server side implemented and tested (`sync_changes`, `sync_pull`, `tg_row_meta` version checks, idempotent RPCs); clients implement this in Phase 6. The Phase 2 clients use the same protocol online-only.

## 1. Goals and non-goals
* Record transactions offline on any device and never lose them, even if the app is killed mid-sync.
* No duplicates, however many times an operation is retried.
* Concurrent edits are never silently destroyed. Financial fields in conflict always reach the user.
* Deletions propagate (tombstones).
* Don't rely on exact background timing: Android WorkManager and iOS BGTaskScheduler run "eventually". Every sync is safe to run at any moment, as often as needed.
* **Non-goal:** real-time collaborative editing of the same record. Last writer doesn't silently win on money.

## 2. Identity and versioning (server-enforced)
| Field | Purpose | Enforcement |
|---|---|---|
| `id uuid` | Generated **on the client** at creation (UUID v4). Doubles as the create-idempotency key. | PK; replay with `resolution=ignore-duplicates` is a no-op |
| `version int` | Optimistic concurrency. The server sets 1 on insert and +1 on every update. | `private.tg_row_meta`: an update whose `version` ≠ the stored version raises `PM409 version_conflict` |
| `updated_at` | Server time of the last change (display, tie-break only) | Set by trigger; client values are ignored |
| `deleted_at` | Soft delete / tombstone | Clients have no DELETE privilege at all |
| `sync_changes.seq` | Global change sequence, assigned **at commit** | Deferred constraint trigger + per-scope advisory lock |

## 3. Scopes
Data is pulled per **scope**: the user's own scope (`scope_id = user_id`), plus one scope per household the user actively belongs to (`scope_id = household_id`). Each scope has its own cursor on the device. Private tables are only ever in the user scope, and household tables only in a household scope. Tests (`060_sync`) assert that shared rows never appear in a private scope, and that a member's household pull contains no other member's private rows.

When `sync_pull` returns a household id the device hasn't seen, the device starts that scope at cursor 0. That's why joining a household later still delivers its full history. When a household disappears from the list (the user left or was removed), the device **purges** that scope's local data.

## 4. Pull protocol
```
POST /rest/v1/rpc/sync_pull { p_cursor, p_limit (≤1000), p_scope }
→ { changes:[{table, seq, row}], next_cursor, has_more, households:[...], server_time }
```
* `sync_changes` holds one row per record: its **latest** seq. Multiple edits collapse to the current row state. Tombstones are just rows with `deleted_at` set.
* **No change can be skipped.** Seq numbers are assigned in a deferred trigger at commit, under `pg_advisory_xact_lock(scope)`, and the lock is released only after the commit is visible. So within a scope, seq order equals commit order. A transaction that started writing earlier but commits later always gets the higher seq. This is verified with two real concurrent connections in `backend/supabase/scripts/sync-commit-order-check.sh`.
* The client applies a page **in one local DB transaction** together with the new cursor. A crash mid-page replays the page (idempotent upserts keyed by `id`, accepted only if `row.version ≥ local.version`).
* Rows the caller can't see under RLS are skipped (never leaked).

## 5. Push protocol
Each device keeps a durable **outbox** (Room / SwiftData / IndexedDB) in the same local transaction as the user's change:

| outbox column | meaning |
|---|---|
| `op_id` | UUID, idempotency key |
| `kind` | `create` · `update` · `delete` · `rpc` |
| `table` / `rpc_name` | target |
| `row_id` | record id |
| `base_version` | version the user edited (update/delete) |
| `payload` | full row for create; **changed fields only** for update |
| `state` | `pending` → `in_flight` → `done` / `conflict` / `failed` |
| `attempts`, `next_attempt_at` | exponential backoff: 2^n s, cap 15 min, ±20 % jitter |

Rules:
1. **FIFO per record.** Operations on the same `row_id` are sent in order. Unrelated records may be sent in parallel (max 4).
2. **Create:** `POST` with `Prefer: resolution=ignore-duplicates,return=representation`. A replay is a no-op, and the server row comes back.
3. **Update/delete:** `PATCH ?id=eq.{id}` with `version = base_version` and the changed fields. On success the server returns `version + 1`.
4. **Compound operations** (transfer, card payment, debt payment, delete transfer) are a single `rpc` outbox entry with **client-generated ids for every resulting row**. The RPC returns `replayed: true` if it already ran. The device creates the local rows optimistically with the same ids, so no duplicates appear after sync.
5. An outbox entry is deleted **only after the server confirms**. A crash between send and confirm causes a resend, and steps 2–4 make that harmless.
6. **Offline creation followed by an offline edit** collapses into one `create` with the latest payload.
7. After each push batch, the client pulls. Its own changes come back with their server versions and replace the optimistic copies.

## 6. Conflict resolution (deterministic)
A conflict is a `PM409 version_conflict` on update or delete. The client fetches the current server row `S` and compares it with its base `B` (kept in the outbox) and its edit `C`.

| Case | Rule | Result |
|---|---|---|
| C and S changed **disjoint fields** | Field-level 3-way merge: take S, apply C's changed fields | Auto-merged, re-sent with `version = S.version`. No user prompt |
| Same field changed, **non-financial** (notes, tags, description, colour, icon, names, ordering) | **Last writer wins**, comparing the outbox entry's `edited_at` (device clock at the moment of the edit) with S's server `updated_at`; ties go to the server. The losing value is kept in `sync_conflicts` | Auto-resolved, reviewable in Settings › Sync › History |
| Same field changed, **financial** (`amount`, `account_amount`, `currency_code`, `account_id`, `kind`, `txn_date`, `status`, `category_id`, limits, rates, schedule fields) | **Never auto-resolved** | `sync_conflicts` row (`financial_field_conflict`). Server state stays live; the user picks *keep mine / keep theirs / edit* |
| Edit based on a version more than **24 hours** older than S's `updated_at` | Treated as stale even if fields are disjoint | `sync_conflicts` (`stale_edit_over_24h`) for review |
| Edit to a record deleted on the server | Delete wins; the edit is preserved | `sync_conflicts` (`deleted_on_server`); the user may restore it |
| Delete of a record edited on the server | Edit wins, delete not applied | User is told; may delete again |

This satisfies the brief's "last-write-wins with version check; flag conflicts over 24h" for ordinary fields. It tightens the rule for money, because the brief also requires that *simultaneous edits do not silently destroy data* (D-03). Nothing is lost: the losing side of every conflict is stored in `sync_conflicts` (and the audit log has every server change).

## 7. Client sync state machine
```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Pushing: trigger (local change · app foreground · connectivity regained · periodic job · manual "Sync now")
    Pushing --> Pushing: next outbox batch
    Pushing --> Backoff: network error / 5xx / 429
    Pushing --> Conflict: PM409 on an entry
    Conflict --> Pushing: auto-merged (§6) or parked in sync_conflicts
    Pushing --> Pulling: outbox drained (or only parked entries left)
    Pulling --> Pulling: has_more
    Pulling --> Backoff: network error
    Pulling --> Idle: all scopes up to date (record last_synced_at)
    Backoff --> Pushing: retry timer elapses / connectivity regained
    Pushing --> AuthRequired: 401 (refresh token rejected/revoked)
    AuthRequired --> Idle: user signs in again (outbox kept, encrypted)
    Pulling --> Purging: household missing from list
    Purging --> Pulling
```
UI sync indicator: **Synced** (idle, outbox empty) · **Syncing** · **Offline – N pending** · **Needs attention** (conflicts or auth) · **Error** (retrying at hh:mm). The manual "Sync now" button and "last synced" timestamp live in Settings › Sync on every platform.

## 8. Platform scheduling
| Platform | Triggers | Notes |
|---|---|---|
| Android | `WorkManager` unique work `promoney-sync` with a `NetworkType.CONNECTED` constraint, `ExistingWorkPolicy.KEEP`; periodic every 6 h (flex); expedited on local change; app foreground | Runs whenever the OS allows; never assumed punctual |
| iOS | `BGAppRefreshTask` (`com.promoney.sync`) best-effort; sync on `scenePhase == .active` and on `NWPathMonitor` becoming satisfied; silent push (`content-available`) when the server has changes | iOS may never run background tasks, so foreground sync is the primary path |
| Web/PWA | On focus, on `online` events, every 60 s while visible; Background Sync API where available; IndexedDB outbox via service worker | Safari lacks Background Sync, so the foreground path covers it |

**Time-critical work never depends on the device.** Reminders, recurring postings, budget alerts and statements all run in server cron jobs (`20261201001400_scheduled_jobs.sql`), and pushes are delivered by FCM/APNs/Web Push.

## 9. Local storage
* Android: Room with SQLCipher (key in Android Keystore); outbox and cursor tables in the same DB, so a single transaction covers both.
* iOS: SwiftData store with `NSFileProtectionComplete`. The key material and tokens live in the Keychain (`kSecAttrAccessibleWhenUnlockedThisDeviceOnly`).
* Web: IndexedDB with a minimal offline cache (recent 90 days plus the outbox). Contents are encrypted with a non-extractable WebCrypto AES-GCM key and wiped on logout.
* Signing out or a PIN-lockout wipe (10 failed attempts) deletes the local DB and keys. The **outbox is preserved only for voluntary sign-out**, after warning the user about unsynced entries.

## 10. Recovery
* **Interrupted pull:** the cursor is committed only together with the page, so the page is re-read.
* **Interrupted push:** idempotency (§5) makes resend safe.
* **Corrupt or unknown local state** (schema mismatch, `client_schema` bump, reinstall): full resync from cursor 0 per scope. The server records `sync_metadata.last_full_resync_at`.
* **Server restore from backup:** cursors could point past the restored seq. `sync_pull` detects `p_cursor > max(seq)` and the client performs a full resync (planned guard).

## 11. Test matrix (see testing-strategy §5)
Offline create → reconnect → exactly one server row; kill the app during push (each step) → no loss or duplicates; two devices editing disjoint fields → merged; two devices editing `amount` → conflict surfaced; edit after a server delete; a 24 h stale edit; household join/leave purges; 10k-row initial sync within budget; clock skew ±1 day doesn't change outcomes except the documented non-financial tie-break.
