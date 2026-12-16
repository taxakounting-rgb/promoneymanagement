# Scaling & Upgrade Path

ProMoney launches entirely on free tiers. This page says **what runs out first, how we notice, and what we upgrade to**, so growth never turns into an outage.

## 1. Free-tier limits and when we hit them
Rough sizing: an active user adds about 60 transactions a month. With indexes, audit and sync rows, that is about **1.5 KB per transaction**, or about **1 MB per user per year**.

| Service | Free limit | First pressure point | Early-warning signal | Upgrade |
|---|---|---|---|---|
| Supabase DB | 500 MB | ≈ 400 active users after a year (audit + sync logs dominate) | Dashboard → Database size > 350 MB; weekly `pg_database_size` check in the cron job report | **Supabase Pro, USD 25/month**: 8 GB DB, daily backups (7 days), PITR add-on, no pausing |
| Supabase project pausing | Free projects pause after 7 days without activity | Staging only (production always has traffic) | Pause email | Pro, or a weekly keep-alive CI ping for staging |
| Supabase Auth | 50,000 MAU | Far away | Auth → Users | Pro (100k MAU) |
| Supabase Storage | 1 GB | Exports + documents (images go to Cloudinary) | Storage usage > 700 MB | Pro: 100 GB |
| Edge Functions | 500k invocations/month | Push fan-out + webhooks at ~10k users | Functions → invocations | Pro: 2M |
| Realtime | 200 concurrent connections, 2M messages | ~200 simultaneously open apps | Realtime inspector | Pro: 500 connections (more on request) |
| Cloudinary | 25 credits (≈ 25 GB storage or bandwidth) | ~50k receipt images | Cloudinary usage report | **Cloudinary Plus, USD 89/month** (225 credits) or move receipts to Supabase Storage on Pro |
| Vercel Hobby | 100 GB bandwidth; **non-commercial use only** | The moment the app is monetised | Vercel usage | **Vercel Pro, USD 20/user/month** (required for commercial use) |
| Resend | 3,000 emails/month, 100/day | Daily cap with ~100 password resets or reminders a day | Resend dashboard | Resend Pro, USD 20/month (50k emails) |
| Open Exchange Rates | 1,000 calls/month, USD base only | Never at one call a day | — | Developer plan only if hourly rates are needed |
| Groq | Per-minute / per-day token limits | Monthly batch of ~5k opted-in users | 429s in the ai-insights job log | Batch across hours, or a paid Groq / Gemini tier |
| FCM / APNs / Web Push | Free | — | — | — |
| GitHub Actions | 2,000 min/month (private), unlimited (public); macOS minutes count ×10 on private repos | iOS builds on a private repo | Billing → Actions | GitHub Team, or Xcode Cloud (25 free hours/month) |

## 2. Data growth controls already in the schema
* **Retention job** (`private.purge_expired_data`, daily via pg_cron): notification_log 30 days, sync_queue 30 days, audit_logs 2 years; expires stale invitations and exports.
* **Not built yet (backlog):** `sync_changes` compaction once every device cursor has passed a sequence number (SYNC-6), and the hard-erase job that runs 30 days after an account-deletion request (`profiles.deletion_scheduled_for` is recorded today; PRIV-3).
* **No hard deletes** are exposed to clients.
* **Indexes** are partial (`where deleted_at is null`) to keep them small.

## 3. Upgrade order (recommended)
1. **Before public launch:** Supabase **Pro** for production (backups and no pausing are non-negotiable for financial data), Vercel **Pro** if the product is commercial, and a **custom domain** for email deliverability.
2. **~1,000 users:** add the Supabase PITR add-on, and move the staging project to Pro if team testing pauses it.
3. **~10,000 users:** Cloudinary Plus (or receipts to Supabase Storage), Resend Pro, a read replica for reports (Supabase add-on), and heavier PDF/XLSX rendering moved to a queue (Edge Function + `pg_net`).
4. **~100,000 users:** larger Supabase compute, partitioning of `transactions` / `audit_logs` / `sync_changes` by month, and a dedicated reporting database.

## 4. What does NOT change when we upgrade
Upgrading tiers changes limits, not code. The apps talk to the same Supabase URL and the Edge Function contract (`/v1/...`) stays the same. Moving off a provider (for example Cloudinary → Supabase Storage) affects only the one Edge Function that signs uploads, because clients never hold provider credentials.
