-- ============================================================================
-- ProMoney Management — 0600 budgets
-- Spending against a budget is always computed from the ledger
-- (calculation-spec §5); budget_history stores per-period snapshots written
-- by the period-close job and the alert de-duplication state.
-- ============================================================================

create type public.budget_period as enum ('weekly','monthly','annual','custom');

create table public.budgets (
  id               uuid primary key default gen_random_uuid(),
  user_id          uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name             text not null check (char_length(name) between 1 and 80),
  period           public.budget_period not null default 'monthly',
  start_date       date not null,                    -- anchor of the first period
  end_date         date,                             -- custom periods only
  currency_code    char(3) not null references public.currencies(code),
  total_limit      numeric(19,4) check (total_limit > 0),   -- optional overall cap
  rollover_enabled boolean not null default false,
  alert_thresholds smallint[] not null default '{50,80,100}',
  is_template      boolean not null default false,
  status           text not null default 'active' check (status in ('active','archived')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  check (period <> 'custom' or (end_date is not null and end_date >= start_date))
);
create index budgets_user_idx on public.budgets (user_id) where deleted_at is null;

-- A category budget on a parent category includes its subcategories.
create table public.budget_categories (
  id           uuid primary key default gen_random_uuid(),
  user_id      uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  budget_id    uuid not null,
  category_id  uuid not null,
  limit_amount numeric(19,4) not null check (limit_amount > 0),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (budget_id, user_id) references public.budgets(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id)
);
create unique index budget_categories_uq on public.budget_categories (budget_id, category_id) where deleted_at is null;

-- Written by the budget job (service role). category_id NULL = whole budget.
create table public.budget_history (
  id            uuid primary key default gen_random_uuid(),
  user_id       uuid not null references public.profiles(id) on delete cascade,
  budget_id     uuid not null,
  category_id   uuid,
  period_start  date not null,
  period_end    date not null,
  limit_amount  numeric(19,4) not null,
  rollover_in   numeric(19,4) not null default 0,
  actual_spent  numeric(19,4) not null default 0,
  alerts_sent   smallint[] not null default '{}',     -- thresholds already notified this period
  closed_at     timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (budget_id, user_id) references public.budgets(id, user_id),
  foreign key (category_id, user_id) references public.categories(id, user_id)
);
create unique index budget_history_period_uq on public.budget_history
  (budget_id, coalesce(category_id, '00000000-0000-0000-0000-000000000000'::uuid), period_start);

call private.register_table('public.budgets', 'user_id');
call private.register_table('public.budget_categories', 'user_id');
call private.register_table('public.budget_history', 'user_id', p_audit => false);
call private.apply_owner_policies('public.budgets');
call private.apply_owner_policies('public.budget_categories');
call private.apply_owner_policies('public.budget_history', 'user_id', false);
