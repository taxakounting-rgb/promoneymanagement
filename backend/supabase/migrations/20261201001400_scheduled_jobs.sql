-- ============================================================================
-- ProMoney Management — 1400 scheduled jobs (pg_cron + pg_net)
-- Applied only where pg_cron and pg_net are available (Supabase projects).
-- Jobs call versioned Edge Functions; the service key and project URL are
-- read from Supabase Vault (secrets 'project_url', 'cron_service_key') —
-- never stored in this file. Background timing on MOBILE is never relied
-- upon: all time-based work (reminders, recurring posting) runs here.
-- NOTE: not executable on the plain-Postgres CI shim; verified on staging only.
-- ============================================================================

-- Pure-SQL housekeeping (no Edge Function needed).
create or replace function private.purge_expired_data()
returns void language plpgsql security definer set search_path = '' as $$
begin
  delete from public.notification_log where created_at < now() - interval '30 days';
  delete from public.sync_queue      where created_at < now() - interval '30 days';
  delete from public.audit_logs      where created_at < now() - interval '2 years';
  update public.household_invitations set status = 'expired'
   where status = 'pending' and expires_at < now();
  update public.user_data_exports set status = 'expired'
   where status = 'ready' and expires_at < now();
end $$;

do $outer$
declare
  have_cron boolean := exists (select 1 from pg_available_extensions where name = 'pg_cron');
  have_net  boolean := exists (select 1 from pg_available_extensions where name = 'pg_net');
  job record;
begin
  if not (have_cron and have_net) then
    raise notice 'pg_cron/pg_net not available: scheduled jobs skipped (expected on CI shim)';
    return;
  end if;
  create extension if not exists pg_cron;
  create extension if not exists pg_net with schema extensions;

  perform cron.schedule('promoney-purge-expired', '17 2 * * *', 'select private.purge_expired_data()');

  for job in select * from (values
      -- name,                     schedule,        edge function path
      ('promoney-fx-refresh',       '10 1 * * *',    'v1/jobs/fx-refresh'),
      ('promoney-recurring',        '7 * * * *',     'v1/jobs/process-recurring'),
      ('promoney-reminders',        '*/5 * * * *',   'v1/jobs/dispatch-reminders'),
      ('promoney-budget-alerts',    '23 * * * *',    'v1/jobs/budget-alerts'),
      ('promoney-card-statements',  '40 0 * * *',    'v1/jobs/card-statements'),
      ('promoney-webhook-retry',    '*/10 * * * *',  'v1/jobs/webhook-retry'),
      ('promoney-exports',          '*/5 * * * *',   'v1/jobs/process-exports'),
      ('promoney-account-purge',    '33 3 * * *',    'v1/jobs/account-purge'),
      ('promoney-monthly-insights', '15 4 1 * *',    'v1/jobs/monthly-insights')
    ) as v(name, sched, path)
  loop
    perform cron.schedule(job.name, job.sched, format($job$
      select net.http_post(
        url     := (select decrypted_secret from vault.decrypted_secrets where name = 'project_url') || '/functions/%s',
        headers := jsonb_build_object(
                     'Content-Type', 'application/json',
                     'Authorization', 'Bearer ' || (select decrypted_secret from vault.decrypted_secrets where name = 'cron_service_key')),
        body    := jsonb_build_object('triggered_at', now()))
    $job$, job.path));
  end loop;
end $outer$;
