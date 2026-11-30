-- ============================================================================
-- ProMoney Management — 0900 recurring rules, bills, subscriptions,
-- reminders, notification log.
-- Occurrences are materialised in recurring_instances with a unique
-- (rule_id, scheduled_date) key so the hourly processor is idempotent.
-- ============================================================================

create type public.recurring_frequency as enum
  ('daily','weekly','biweekly','monthly','quarterly','annual','custom');

create table public.recurring_rules (
  id               uuid primary key default gen_random_uuid(),
  user_id          uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name             text not null check (char_length(name) between 1 and 80),
  rule_type        text not null default 'transaction' check (rule_type in
                     ('transaction','expected_income','bill','subscription','savings','reminder')),
  frequency        public.recurring_frequency not null,
  interval_count   smallint not null default 1 check (interval_count between 1 and 365),
  interval_unit    text check (interval_unit in ('day','week','month','year')),   -- custom only
  day_of_month     smallint check (day_of_month between 1 and 31),              -- 29-31 clamp to month end
  weekday          smallint check (weekday between 1 and 7),                     -- ISO weekday
  start_date       date not null,
  end_date         date,
  max_occurrences  int check (max_occurrences > 0),
  timezone         text not null default 'Asia/Karachi',
  auto_post        boolean not null default false,   -- true: create the transaction; false: remind + await confirmation
  -- transaction template
  kind             public.txn_kind,
  account_id       uuid,
  amount           numeric(19,4) check (amount > 0),
  currency_code    char(3) references public.currencies(code),
  category_id      uuid,
  merchant_id      uuid,
  description      text check (char_length(description) <= 200),
  payment_method   public.payment_method,
  -- lifecycle
  status           text not null default 'active' check (status in ('active','paused','cancelled','completed')),
  paused_until     date,
  next_occurrence  date,
  last_generated   date,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (account_id, user_id)  references public.accounts(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id),
  foreign key (merchant_id, user_id) references public.merchants(id, user_id),
  check (frequency <> 'custom' or interval_unit is not null),
  check (end_date is null or end_date >= start_date),
  check (kind is null or kind in ('income','expense')),
  check (rule_type = 'reminder' or (kind is not null and amount is not null and currency_code is not null)),
  check (not auto_post or account_id is not null)
);
create index recurring_rules_next_idx on public.recurring_rules (next_occurrence) where status = 'active' and deleted_at is null;

create table public.recurring_instances (
  id             uuid primary key default gen_random_uuid(),
  user_id        uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  rule_id        uuid not null,
  scheduled_date date not null,
  status         text not null default 'upcoming' check (status in ('upcoming','due','posted','paid','skipped','overdue','cancelled')),
  amount         numeric(19,4) check (amount > 0),   -- override for this occurrence (variable bills)
  transaction_id uuid,
  is_exception   boolean not null default false,
  notes          text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (rule_id, scheduled_date),
  foreign key (rule_id, user_id) references public.recurring_rules(id, user_id),
  foreign key (transaction_id, user_id) references public.transactions(id, user_id)
);
create index recurring_instances_due_idx on public.recurring_instances (user_id, scheduled_date) where status in ('upcoming','due','overdue');

alter table public.transactions
  add foreign key (recurring_rule_id, user_id) references public.recurring_rules(id, user_id);

-- ---------------------------------------------------------------------------
create table public.bills (
  id                uuid primary key default gen_random_uuid(),
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name              text not null check (char_length(name) between 1 and 80),
  bill_type         text not null default 'other' check (bill_type in
                      ('electricity','gas','water','rent','school_fee','insurance','internet','mobile','tv_cable',
                       'maintenance','tax','loan','other')),
  merchant_id       uuid,
  consumer_ref      text check (char_length(consumer_ref) <= 60),   -- utility consumer / reference number
  expected_amount   numeric(19,4) check (expected_amount > 0),      -- null = variable amount
  currency_code     char(3) not null references public.currencies(code),
  account_id        uuid,
  category_id       uuid,
  recurring_rule_id uuid not null unique,
  reminder_days     smallint[] not null default '{7,1}',
  status            text not null default 'active' check (status in ('active','paused','archived')),
  notes             text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (merchant_id, user_id) references public.merchants(id, user_id),
  foreign key (account_id, user_id) references public.accounts(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id),
  foreign key (recurring_rule_id, user_id) references public.recurring_rules(id, user_id)
);

create table public.subscriptions (
  id                uuid primary key default gen_random_uuid(),
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name              text not null check (char_length(name) between 1 and 80),
  service_category  text not null default 'other' check (service_category in
                      ('streaming','music','software','cloud','news','fitness','membership','gaming','education','other')),
  merchant_id       uuid,
  amount            numeric(19,4) not null check (amount > 0),
  currency_code     char(3) not null references public.currencies(code),
  account_id        uuid,
  category_id       uuid,
  recurring_rule_id uuid not null unique,
  trial_ends_on     date,
  reminder_days     smallint[] not null default '{7,1}',
  status            text not null default 'active' check (status in ('trial','active','paused','cancelled')),
  cancelled_at      timestamptz,
  website           text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (merchant_id, user_id) references public.merchants(id, user_id),
  foreign key (account_id, user_id) references public.accounts(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id),
  foreign key (recurring_rule_id, user_id) references public.recurring_rules(id, user_id)
);

create table public.subscription_price_history (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null references public.profiles(id) on delete cascade,
  subscription_id uuid not null,
  effective_date  date not null default current_date,
  old_amount      numeric(19,4) not null,
  new_amount      numeric(19,4) not null,
  currency_code   char(3) not null references public.currencies(code),
  source          text not null default 'manual' check (source in ('manual','detected')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (subscription_id, user_id) references public.subscriptions(id, user_id)
);

create or replace function private.tg_subscription_price_change()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if new.amount <> old.amount or new.currency_code <> old.currency_code then
    insert into public.subscription_price_history (user_id, subscription_id, old_amount, new_amount, currency_code)
    values (new.user_id, new.id, old.amount, new.amount, new.currency_code);
  end if;
  return null;
end $$;
create trigger tg_50_price_history after update on public.subscriptions
  for each row execute function private.tg_subscription_price_change();

-- ---------------------------------------------------------------------------
create table public.reminders (
  id                uuid primary key default gen_random_uuid(),
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  source_type       text not null check (source_type in
                      ('bill','subscription','card_payment','card_statement','debt_installment','emi','savings_goal','salary','custom')),
  source_id         uuid,
  title             text not null check (char_length(title) between 1 and 120),
  body              text check (char_length(body) <= 500),
  remind_at         timestamptz not null,
  recurring_rule_id uuid,
  channels          text[] not null default '{push,in_app}',
  deep_link         text,
  status            text not null default 'scheduled' check (status in ('scheduled','sent','dismissed','snoozed','cancelled')),
  snoozed_until     timestamptz,
  sent_at           timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (recurring_rule_id, user_id) references public.recurring_rules(id, user_id),
  check (channels <@ array['push','in_app','email']::text[])
);
create index reminders_dispatch_idx on public.reminders (remind_at) where status in ('scheduled','snoozed') and deleted_at is null;

-- Notification centre + delivery log (retained 30 days, purged by cron).
create table public.notification_log (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null references public.profiles(id) on delete cascade,
  device_id           uuid,
  reminder_id         uuid references public.reminders(id) on delete set null,
  notification_type   text not null,
  channel             text not null check (channel in ('push','in_app','email','web_push')),
  title               text not null,
  body                text,
  deep_link           text,
  data                jsonb,
  status              text not null default 'queued' check (status in ('queued','sent','delivered','failed','read')),
  provider_message_id text,
  error               text,
  sent_at             timestamptz,
  read_at             timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1
);
create index notification_log_user_idx on public.notification_log (user_id, created_at desc);

call private.register_table('public.recurring_rules', 'user_id');
call private.register_table('public.recurring_instances', 'user_id');
call private.register_table('public.bills', 'user_id');
call private.register_table('public.subscriptions', 'user_id');
call private.register_table('public.subscription_price_history', 'user_id');
call private.register_table('public.reminders', 'user_id');
call private.register_table('public.notification_log', 'user_id', p_audit => false);
call private.apply_owner_policies('public.recurring_rules');
call private.apply_owner_policies('public.recurring_instances');
call private.apply_owner_policies('public.bills');
call private.apply_owner_policies('public.subscriptions');
call private.apply_owner_policies('public.subscription_price_history', 'user_id', false);
call private.apply_owner_policies('public.reminders');
call private.apply_owner_policies('public.notification_log', 'user_id', false);
create policy notification_log_mark_read on public.notification_log for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
revoke update on public.notification_log from authenticated;
grant update (read_at, status, version) on public.notification_log to authenticated;
