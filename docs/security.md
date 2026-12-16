# Security & Privacy (overview)

The full threat model, auth design and controls are in [security/auth-design.md](security/auth-design.md). This page summarises the v3 decisions.

## Authentication (v3: direct signup)
* **Signup = full name + email + password (8+ characters).** The user is signed in immediately and taken to the onboarding wizard. No phone number, no SMS/OTP, no CAPTCHA, no confirmation screen. Supabase *Confirm email* is **off** ([setup.md §1.2](setup.md#12-auth--direct-signup-v3)).
* **Optional email verification:** a dismissible banner sends a sign-in link; the database stamps `email_verified_at` only for a session that really came from that link (`amr` claim check, D-16). Nothing is ever gated on it.
* **Password reset:** emailed **link** → set new password. No codes.
* Google and Apple sign-in are optional (Apple is required on iOS if any social login is offered).
* Sessions: 1 h access token, rotating refresh token, 30-day session time-box; session list/revoke and new-device notifications (backlog C-2).
* **App PIN + biometrics** (mobile): `PinLockoutPolicy` in both mobile cores: 5 failures → 30 s lockout, 10 → the account is locked on that device (password sign-in required, session revoked, alert). See D-02.

## Data protection
| Where | Control |
|---|---|
| Transport | TLS 1.2+ (Supabase, Vercel); HSTS preload on web |
| Web tokens | httpOnly, Secure cookies via `@supabase/ssr` (SameSite=Lax, D-09); session validated with `getUser()` on every request |
| Android tokens | `EncryptedSharedPreferences` with an Android-Keystore master key; excluded from backups. Screenshots are allowed (owner decision, 0.7.0) |
| iOS tokens | Keychain (supabase-swift `KeychainLocalStorage`), never UserDefaults |
| Database | RLS on every table, column-level grants, no client DELETE, composite ownership FKs, server-only tables, `security definer` functions with empty `search_path` |
| Files | Private buckets + 1 h signed URLs; Cloudinary receipts with authenticated delivery; avatars public, 5 MB limit |
| Secrets | Only the Supabase **anon** key and URL in apps; everything else in Supabase secrets/Vault, Vercel env or GitHub secrets. gitleaks runs in CI |
| Never stored | CVV, card PIN, banking passwords, full card or account numbers (last 4 only, enforced by check constraints) |
| AI | Opt-in; aggregates only; output labelled "Estimate"/"Insight" |

## Privacy operations
* Audit log of sensitive actions (login, password change, device add/remove, export, deletion request…), 2-year retention; notifications 30 days.
* Account deletion: 30-day recovery window (`request_account_deletion` / `cancel_account_deletion`), then hard erase (job: backlog PRIV-3); or immediately with `delete_account_now()` (security definer, scoped to `auth.uid()`; shared households are handed to the next member). Storage objects are removed by the purge job.
* Data export (ZIP within 24 h): `/v1/reports/*` + `user_data_exports` (Phase 5).


## Admin panel (`apps/admin`)
- Uses only the public URL and anon key; the service-role key is never in the panel or any app.
- Admin tables (`platform_admins`, plans, payments, announcements, settings, audit log) are in the `private` schema, which the API does not expose, with RLS on and no grants to `anon` or `authenticated`.
- Every admin action is a `public.admin_*` SECURITY DEFINER function with `search_path = ''` that checks the caller's role (owner > admin > support) and writes `private.admin_audit_log`.
- An owner cannot be blocked or deleted from the panel, and nobody can change their own role.
- **Users' financial data:** an admin (not support) can view a user's accounts, last 100 transactions, budgets, debts, bills and subscriptions only after typing a reason; the view and the reason are logged as `view_financial_data`. The privacy policy should say that authorised staff can view account data to give support, and that each view is recorded.
- Payment references that look like card numbers are refused by a check constraint; no card number, CVV or PIN is stored.
- Feature switches are enforced by the apps (screens close); the database does not refuse data for a switched-off feature.
