-- ============================================================================
-- ProMoney Management — 1100 platform
-- sync_queue (server idempotency journal), sync_metadata (per-device cursor),
-- sync_conflicts, user_data_exports, documents (vault), ai_insights,
-- webhooks, webhook_deliveries.
-- ============================================================================

-- Server-side journal of compound operations received from client sync queues.
-- (user_id, idempotency_key) is unique: a replayed operation returns the
-- stored response instead of writing twice. Purged after 30 days.
create table public.sync_queue (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null references public.profiles(id) on delete cascade,
  device_id       uuid,
  idempotency_key uuid not null,
  operation       text not null,
  request_hash    text,
  status          text not null default 'applied' check (status in ('applied','rejected')),
  response        jsonb,
  created_at      timestamptz not null default now(),
  unique (user_id, idempotency_key)
);
alter table public.sync_queue enable row level security;
create policy sync_queue_owner_select on public.sync_queue for select to authenticated
  using (user_id = (select auth.uid()));

create table public.sync_metadata (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  device_id           uuid not null,
  last_pull_seq       bigint not null default 0,
  last_pull_at        timestamptz,
  last_push_at        timestamptz,
  last_full_resync_at timestamptz,
  pending_ops         int not null default 0,      -- reported by the client
  last_error          text,
  client_schema       int not null default 1,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (user_id, device_id),
  foreign key (device_id, user_id) references public.user_devices(id, user_id)
);
call private.register_table('public.sync_metadata', 'user_id', p_audit => false, p_sync => false);
call private.apply_owner_policies('public.sync_metadata');

-- Conflicts that could not be merged automatically (docs/architecture/offline-sync-design.md §6).
create table public.sync_conflicts (
  id                 uuid primary key default gen_random_uuid(),
  user_id            uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  device_id          uuid,
  table_name         text not null,
  row_id             uuid not null,
  base_version       int not null,
  server_version     int not null,
  client_payload     jsonb not null,
  server_payload     jsonb not null,
  conflicting_fields text[] not null,
  reason             text not null check (reason in ('financial_field_conflict','stale_edit_over_24h','deleted_on_server','other')),
  resolution         text not null default 'pending' check (resolution in ('pending','kept_server','kept_client','merged')),
  resolved_at        timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
create index sync_conflicts_pending_idx on public.sync_conflicts (user_id) where resolution = 'pending';
call private.register_table('public.sync_conflicts', 'user_id');
call private.apply_owner_policies('public.sync_conflicts');

-- ---------------------------------------------------------------------------
create table public.user_data_exports (
  id           uuid primary key default gen_random_uuid(),
  user_id      uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  export_type  text not null check (export_type in ('full_json','full_pdf','encrypted_backup','report')),
  format       text not null check (format in ('json','pdf','zip','xlsx','csv')),
  params       jsonb not null default '{}',
  status       text not null default 'requested' check (status in ('requested','processing','ready','failed','expired')),
  storage_path text,
  file_size    bigint,
  sha256       text,
  started_at   timestamptz,
  completed_at timestamptz,
  expires_at   timestamptz,
  error        text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
create index user_data_exports_queue_idx on public.user_data_exports (status, created_at) where status in ('requested','processing');
call private.register_table('public.user_data_exports', 'user_id');
call private.apply_owner_policies('public.user_data_exports', 'user_id', false);
create policy user_data_exports_request on public.user_data_exports for insert to authenticated
  with check (user_id = (select auth.uid()) and status = 'requested');

-- ---------------------------------------------------------------------------
create table public.documents (
  id                 uuid primary key default gen_random_uuid(),
  user_id            uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  title              text not null check (char_length(title) between 1 and 120),
  doc_type           text not null default 'other' check (doc_type in
                       ('id_document','tax','insurance','property','vehicle','bank','loan','warranty','receipt','education','medical','other')),
  storage_bucket     text not null default 'documents' check (storage_bucket = 'documents'),
  storage_path       text not null,
  mime_type          text not null,
  size_bytes         int not null check (size_bytes between 1 and 26214400),
  sha256             text check (sha256 ~ '^[0-9a-f]{64}$'),
  tags               text[] not null default '{}',
  issued_on          date,
  expires_on         date,
  linked_entity_type text,
  linked_entity_id   uuid,
  notes              text check (char_length(notes) <= 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  check (split_part(storage_path, '/', 1) = user_id::text)
);
create index documents_user_idx on public.documents (user_id, created_at desc) where deleted_at is null;
call private.register_table('public.documents', 'user_id');
call private.apply_owner_policies('public.documents');

-- ---------------------------------------------------------------------------
-- AI output. ALWAYS labelled; never rendered as a balance (PRD §9.O).
create table public.ai_insights (
  id           uuid primary key default gen_random_uuid(),
  user_id      uuid not null references public.profiles(id) on delete cascade,
  insight_type text not null check (insight_type in
                 ('spending_trend','unusual_spending','budget_recommendation','savings_opportunity',
                  'debt_projection','cash_flow_warning','monthly_summary','subscription_analysis')),
  label        text not null check (label in ('estimate','insight')),
  severity     text not null default 'info' check (severity in ('info','warning','critical')),
  period_start date,
  period_end   date,
  title        text not null,
  body         text not null,
  data         jsonb not null default '{}',
  generator    text not null check (generator in ('rules','statistics','llm')),
  model        text,
  input_hash   text,
  generated_at timestamptz not null default now(),
  expires_at   timestamptz,
  dismissed_at timestamptz,
  feedback     text check (feedback in ('helpful','not_helpful')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
create index ai_insights_user_idx on public.ai_insights (user_id, generated_at desc) where dismissed_at is null;
call private.register_table('public.ai_insights', 'user_id', p_audit => false);
call private.apply_owner_policies('public.ai_insights', 'user_id', false);
create policy ai_insights_feedback on public.ai_insights for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
revoke update on public.ai_insights from authenticated;
grant update (dismissed_at, feedback, version) on public.ai_insights to authenticated;

-- ---------------------------------------------------------------------------
create table public.webhooks (
  id                   uuid primary key default gen_random_uuid(),
  user_id              uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  url                  text not null check (url ~ '^https://[^/\s]+' and char_length(url) <= 500),
  description          text check (char_length(description) <= 200),
  events               text[] not null check (array_length(events, 1) > 0 and events <@ array[
                         'transaction.created','budget.exceeded','bill.due','debt.reminder']::text[]),
  secret_vault_id      uuid,          -- Supabase Vault secret id; provisioned by v1/webhooks, never readable by clients
  active               boolean not null default true,
  consecutive_failures int not null default 0,
  disabled_reason      text,
  last_success_at      timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
call private.register_table('public.webhooks', 'user_id', p_sync => false);   -- column-restricted; fetched directly
call private.apply_owner_policies('public.webhooks');
revoke insert, update on public.webhooks from authenticated;
grant insert (id, user_id, url, description, events, active) on public.webhooks to authenticated;
grant update (url, description, events, active, deleted_at, version) on public.webhooks to authenticated;
revoke select on public.webhooks from authenticated;
grant select (id, user_id, url, description, events, active, consecutive_failures, disabled_reason,
              last_success_at, created_at, updated_at, deleted_at, version) on public.webhooks to authenticated;

create table public.webhook_deliveries (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null references public.profiles(id) on delete cascade,
  webhook_id      uuid not null references public.webhooks(id) on delete cascade,
  event_id        uuid not null,
  event_type      text not null,
  payload         jsonb not null,
  attempt         smallint not null default 1 check (attempt between 1 and 3),
  status          text not null default 'pending' check (status in ('pending','succeeded','failed','abandoned')),
  response_status int,
  duration_ms     int,
  error           text,
  next_attempt_at timestamptz,
  delivered_at    timestamptz,
  created_at      timestamptz not null default now(),
  unique (webhook_id, event_id, attempt)
);
create index webhook_deliveries_retry_idx on public.webhook_deliveries (next_attempt_at) where status = 'failed';
alter table public.webhook_deliveries enable row level security;
create policy webhook_deliveries_owner_select on public.webhook_deliveries for select to authenticated
  using (user_id = (select auth.uid()));

-- ---------------------------------------------------------------------------
-- Retention housekeeping (scheduled daily by 1400_scheduled_jobs where pg_cron exists).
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

