# Authentication & Authorization Design

**Status:** v1.0 for approval. Database authorization is implemented and tested (pgTAP suites `010`, `020`, `060`). Auth flows, Edge Functions and client storage are specified here and built in Phases 2 and 8.

## 1. Threat model (summary)
| Threat | Primary control | Where verified |
|---|---|---|
| User A reads or modifies user B's data via the API | RLS owner policies + composite `(id, user_id)` foreign keys | `010_rls_isolation` |
| Household member reads another member's private transactions | Private tables are owner-only; households only see copies in `shared_*` | `020_households` |
| Stolen / lost phone | App PIN + biometrics, encrypted local DB, session revocation, wipe after 10 PIN failures | Phase 8 device tests |
| Leaked service-role key | Never shipped to any client; only Edge Functions/cron read it, from secrets | CI secret scan + bundle scan (§10) |
| Replay / duplicate submissions | Client UUIDs, idempotent RPCs, `sync_queue` journal | `030`, `040` replays |
| Silent tampering with history | No DELETE privilege; soft delete; append-only audit log | `001`, `010`, `030` |
| Brute force / credential stuffing | Supabase Auth rate limits + Edge rate limiter (D-10). **No CAPTCHA** (v3 direct signup); revisit only if abuse appears | Phase 8 |
| SSRF via user webhooks | HTTPS only, DNS-resolved IP blocklist (RFC 1918, link-local, loopback, metadata), no redirects, 5 s timeout | Phase 7 tests |
| PII leakage to AI provider | Only aggregated, anonymised totals; opt-in; no merchant names or notes | Phase 7 contract test |

## 2. Identity providers (Supabase Auth)
| Method | Status | Notes |
|---|---|---|
| Email + password | v1 | **Direct signup (v3):** full name + email + password ≥ 8 chars → signed in immediately, no confirmation gate (`enable_confirmations = false`). Optional verification banner → `mark_email_verified()` (D-16). Leaked-password check when on Supabase Pro |
| Password reset | v1 | Emailed **link** only (no codes) → set new password; resets revoke all other sessions |
| Phone / SMS OTP | **not offered (v3)** | No phone number is collected anywhere |
| Google | v1 | OAuth client per platform (web, Android SHA-256, iOS bundle id) |
| Sign in with Apple | v1, **mandatory on iOS** while Google is offered (App Store rule 4.8) | Services ID + key in Supabase |
| MFA (TOTP) | v1.1 | Supabase MFA; required for data export and account deletion when enabled |

Sign-up passes `display_name`, `default_currency` and `language` as metadata. The trigger `on_auth_user_created` creates the profile, settings and 41 default categories (tested in `001`).

## 3. Tokens and sessions
| Setting | Value |
|---|---|
| Access token (JWT) lifetime | **1 hour** (`jwt_expiry = 3600`) |
| Refresh token | Rotated **on every use**; reuse interval 10 s; reuse of an old token revokes the session family |
| Session inactivity timeout | 30 days (configurable) |
| Logout | `signOut({ scope: 'local' })` revokes this session's refresh token; "log out everywhere" uses `scope: 'global'` |

**Storage per platform**

| Platform | Where tokens live | Why |
|---|---|---|
| Web | **httpOnly, Secure, SameSite=Lax cookies** set by Next.js route handlers (`@supabase/ssr`); no tokens in `localStorage` | JS can't read them, so XSS can't exfiltrate them. *Lax* rather than *Strict* so that OAuth and email-link redirects work; every state change is a POST with an `Origin` check, which covers CSRF |
| Android | `EncryptedSharedPreferences` (AES-256-GCM, key in Android **Keystore**, `setUserAuthenticationRequired(false)` for the refresh token; the biometric-bound key gates the app unlock) | Hardware-backed key storage |
| iOS | **Keychain**, `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`, not synced to iCloud | Never leaves the device |

The brief asked for `SameSite=Strict`. We recommend `Lax` because Strict breaks the OAuth and email-confirmation returns (D-09).

### Sessions and devices
* `user_devices` is a client-generated installation id with platform, name, app version and push token. It's registered or refreshed on every app open (`v1/devices/register`).
* `user_sessions` mirrors `auth.sessions` with device info. It's written by Edge Functions (service role) and **read-only** for users.
* Security screen: list sessions (current one marked), revoke one, revoke all others. Revocation calls the admin API (`auth.admin.signOut(sessionId)`), sets `revoked_at`, clears the device's push token and sends a security alert.
* **New device sign-in** sends a push + email alert to the user's other devices: "New sign-in on Pixel 8 – Lahore. Not you? Revoke".

## 4. App lock (mobile; web optional)
* 4–6 digit PIN chosen by the user. It's stored as **PBKDF2-SHA256 (≥ 310k iterations) / Argon2id with a random salt**, inside Keystore/Keychain-protected storage. Never on the server, never in plaintext.
* Biometrics (BiometricPrompt `BIOMETRIC_STRONG` / LocalAuthentication `.deviceOwnerAuthenticationWithBiometrics`) unlock a Keystore/Keychain key that is bound to biometric enrolment. A new fingerprint or face enrolment invalidates it and requires the PIN.
* Re-lock after a configurable background timeout (default 1 min).
* **Brute-force policy:** 5 consecutive failures → 30 s lockout (doubling per further failure: 60 s, 120 s…). **10 failures → wipe the local database and keys on that device, revoke that device's session, and send a security alert** (`v1/security/pin-lockout`). Unlocking again requires a full sign-in (password + MFA if enabled).
* ⚠️ The brief also says "10 attempts → account lock". A server-side **account** lock triggered from a device would let anyone holding a stolen phone lock the owner out of every device. We propose the per-device wipe + session revoke above instead (D-02).

## 5. Authorization model
### 5.1 Personal data
Every user-data table has RLS enabled (test: `001` "RLS is enabled on every public table"). Standard policies (`private.apply_owner_policies`) are:
* `SELECT / INSERT / UPDATE ... to authenticated using (user_id = auth.uid())`.
* **No DELETE policy anywhere, and the DELETE privilege is revoked** (soft delete only). This deviates from the brief's "users can DELETE their own rows" (D-07): hard deletes would break sync tombstones and the "no silent deletion of financial records" rule.
* Every foreign key to user-owned rows is **composite** `(x_id, user_id) → x(id, user_id)`, so a user can't reference another user's account, category, transaction or debt, even by guessing UUIDs (test: "bob cannot post into alice account").
* `user_id` defaults to `auth.uid()` and is **immutable** (`PM403 immutable_column`).

### 5.2 Household roles
| Capability | admin | member | viewer |
|---|---|---|---|
| See household, members, shared expenses/budgets | ✅ | ✅ | ✅ |
| Add shared expenses / edit own | ✅ | ✅ | ❌ |
| Edit anyone's shared expense, splits | ✅ | ❌ | ❌ |
| Manage shared budgets | ✅ | ❌ | ❌ |
| Invite, change roles, remove members | ✅ | ❌ | ❌ |
| Leave household | ✅ (unless the last admin) | ✅ | ✅ |
| See any member's **private** accounts/transactions | ❌ | ❌ | ❌ |

These rules are implemented with `SECURITY DEFINER` helpers (`private.household_role`, `has_household_role`, `can_edit_shared_expense`) that avoid RLS recursion, plus a guard trigger that stops non-admins changing roles or anyone removing the last admin. Invitations store only `sha256(token)`, expire after 7 days, and can be accepted only by a signed-in user whose **verified email** matches (tests in `020`).

### 5.3 Server-only data
Clients can only read `audit_logs`, `sync_changes`, `sync_queue`, `credit_card_transactions`, `budget_history`, `subscription_price_history`, `exchange_rates`, `user_sessions` and `webhook_deliveries`. Column-level grants restrict writable columns on `profiles` (no deletion bookkeeping), `user_devices` (no `revoked_at`), `ai_insights` and `notification_log` (feedback and read flags only) and `webhooks` (the secret's Vault id is not even readable).

### 5.4 Compound operations
Transfer legs, debt-payment legs, `transfers` and `debt_payments` can only be written inside server RPCs. Guard triggers check a transaction-local flag that only `private.*` functions can set. PostgREST exposes the `public` schema only, so clients can't set it.

### 5.5 Edge Functions
Every function: (1) verifies the JWT with Supabase (`auth.getUser(jwt)`), never trusting claims sent in the body; (2) uses the **user-scoped client** (RLS applies) unless it genuinely needs service role; (3) validates input with Zod; (4) returns `{code, message, field?}` and never stack traces or SQL text; (5) logs full errors server-side with a request id.

### 5.6 Administrative functions
No admin UI in v1. Operational access goes through the Supabase dashboard with organisation SSO and MFA, plus least-privilege roles (read-only analyst vs. owner). Every manual production SQL change is a migration in Git. Support never needs user data access. If it ever does, it would be a time-boxed, logged, user-consented "support access" grant (backlog: v1.2).

## 6. API protections
* **Rate limiting** (Edge Functions): 100 req/min per user and 10 req/min per IP when unauthenticated, as a fixed-window counter in Postgres (`private.rate_limit_hit`, D-10). Returns `429` + `Retry-After`. Supabase Auth's own limits cover the auth endpoints. *Needs an Upstash account* (D-10).
* **CORS:** Edge Functions allow only the environment's web origins (`https://app.promoney.pk`, preview `https://*-promoney.vercel.app` in staging only, `http://localhost:3000` in dev). Native apps don't send an `Origin`.
* **Versioning:** `/functions/v1/v1/...`. Deprecated endpoints send `Deprecation` and `Sunset` headers. A breaking change bumps `app_config.min_supported_version`, which shows the blocking update screen on outdated clients.
* **Transport:** TLS 1.2+ only (Supabase/Vercel); HSTS `max-age=63072000; includeSubDomains; preload` on the web app; CSP with nonces, `frame-ancestors 'none'`.

## 7. Storage security
Private buckets are `receipts` (10 MB, images/PDF), `documents` (25 MB) and `exports` (written by the worker). `avatars` is public, capped at 5 MB, images only. Object keys start with `<user_id>/`, and storage RLS checks that prefix (test: "bob cannot upload into alice receipt folder"). Private files are served through **signed URLs valid for 1 hour**. Users can't hard-delete objects; the purge job removes files of rows soft-deleted more than 30 days ago. Encryption at rest is provided by Supabase Storage (AES-256). Client-side encryption of vault documents is a v1.1 option (D-11).

## 8. Data never stored
CVV, card PIN, banking passwords, full card numbers (last 4 only, `^[0-9]{4}$` check constraint), full bank account numbers (last 4 only), OTP codes, and raw OCR images unless the user saves the receipt.

## 9. Audit, retention and erasure
* `private.tg_audit` logs every insert, update, soft delete, restore and hard delete on financial tables with actor, role, changed fields, old and new values, IP and user agent. Security events (`LOGIN`, `DEVICE_ADDED`, `SESSION_REVOKED`, `DATA_EXPORT`, `PIN_LOCKOUT`, …) are written by Edge Functions.
* Retention: audit logs **2 years**, notification log **30 days**, sync journal **30 days** (`private.purge_expired_data`, daily cron).
* **Account deletion:** `request_account_deletion()` → 30-day recovery window (sign in and cancel) → the purge job deletes the auth user, which cascades through all personal tables, and deletes storage objects. Audit rows are **pseudonymised** (`user_id`, IP and user agent nulled, values stripped) rather than deleted, to keep security records for the 2-year window without personal data.
* **Data export:** JSON (all tables) + PDF summary, generated within 72 h (normally minutes) into `exports/<user_id>/…`, with a 7-day signed download.

## 10. Secrets management
| Secret | Lives in | Never in |
|---|---|---|
| Supabase service-role key | Supabase Edge Function secrets, Vault (`cron_service_key`), GitHub Actions secret for migrations | Any client, `.env` committed, Vercel public env (`NEXT_PUBLIC_*`) |
| Groq / Gemini / Open Exchange Rates / Cloudinary / Resend / FCM / APNs / VAPID private keys | Supabase function secrets | Clients |
| Android keystore, iOS certificates | GitHub Actions encrypted secrets / App Store Connect API key | Repository |

CI runs `gitleaks` on every PR and scans built web bundles for `service_role` / JWT patterns (Phase 2 backlog item SEC-3).
