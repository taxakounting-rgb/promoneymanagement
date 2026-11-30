-- ============================================================================
-- ProMoney Management — 0500 ledger
-- accounts, categories, merchants, tags, transfers, transactions,
-- transaction_tags, transaction_attachments, merchant_category_rules.
--
-- Single-ledger rule: every money movement is exactly one row in
-- public.transactions against exactly one account. Amounts are always
-- positive; the sign comes from `kind`. Transfers are TWO rows (out + in)
-- linked by public.transfers and are never income or expense.
-- Cross-user references are impossible: every FK to a user-owned row is a
-- composite (id, user_id) FK.
-- ============================================================================

create type public.account_type as enum
  ('cash','bank_current','bank_savings','digital_wallet','credit_card','investment','loan','other_asset','other_liability');
create type public.txn_kind as enum
  ('income','expense','refund','transfer_in','transfer_out','adjustment_in','adjustment_out','debt_in','debt_out');
create type public.txn_status as enum ('posted','pending');
create type public.payment_method as enum
  ('cash','debit_card','credit_card','bank_transfer','digital_wallet','cheque','other');
create type public.txn_source as enum ('manual','recurring','import','ocr','template','system');
create type public.category_kind as enum ('income','expense');
create type public.transfer_purpose as enum ('transfer','card_payment','savings_deposit','savings_withdrawal','cash_withdrawal','cash_deposit');

-- ---------------------------------------------------------------------------
create table public.accounts (
  id                   uuid primary key default gen_random_uuid(),
  user_id              uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name                 text not null check (char_length(name) between 1 and 80),
  type                 public.account_type not null,
  currency_code        char(3) not null references public.currencies(code),
  -- Signed from the owner's perspective: liabilities are negative when owed.
  opening_balance      numeric(19,4) not null default 0,
  opening_date         date not null default current_date,
  institution_name     text check (char_length(institution_name) <= 100),
  account_last4        char(4) check (account_last4 ~ '^[0-9]{4}$'),   -- never store full numbers
  is_liability         boolean generated always as (type in ('credit_card','loan','other_liability')) stored,
  include_in_net_worth boolean not null default true,
  color                text,
  icon                 text,
  sort_order           int not null default 0,
  notes                text check (char_length(notes) <= 2000),
  archived_at          timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id)
);
create index accounts_user_idx on public.accounts (user_id) where deleted_at is null;

-- ---------------------------------------------------------------------------
create table public.categories (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  parent_id       uuid,
  kind            public.category_kind not null,
  name            text not null check (char_length(name) between 1 and 60),
  system_key      text,                         -- e.g. 'expense.utilities.electricity'; i18n key
  name_customized boolean not null default false,
  icon            text,
  color           text,
  sort_order      int not null default 0,
  archived_at     timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (parent_id, user_id) references public.categories(id, user_id)
);
create unique index categories_name_uq on public.categories
  (user_id, coalesce(parent_id, '00000000-0000-0000-0000-000000000000'::uuid), kind, lower(name))
  where deleted_at is null;
create unique index categories_system_key_uq on public.categories (user_id, system_key)
  where system_key is not null and deleted_at is null;

create or replace function private.tg_validate_category()
returns trigger language plpgsql set search_path = '' as $$
declare p record;
begin
  if new.parent_id is not null then
    select parent_id, kind into p from public.categories where id = new.parent_id;
    if p.parent_id is not null then
      raise exception using errcode = 'PM422', message = 'category_depth_exceeded', detail = 'max 2 levels';
    end if;
    if p.kind <> new.kind then
      raise exception using errcode = 'PM422', message = 'category_kind_mismatch';
    end if;
  end if;
  if tg_op = 'UPDATE' and new.name <> old.name and new.system_key is not null then
    new.name_customized := true;
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.categories
  for each row execute function private.tg_validate_category();

-- ---------------------------------------------------------------------------
create table public.merchants (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name                text not null check (char_length(name) between 1 and 120),
  normalized_name     text generated always as (lower(regexp_replace(btrim(name), '\s+', ' ', 'g'))) stored,
  aliases             text[] not null default '{}',
  default_category_id uuid,
  merged_into_id      uuid,
  website             text,
  notes               text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (default_category_id, user_id) references public.categories(id, user_id),
  foreign key (merged_into_id, user_id) references public.merchants(id, user_id),
  check (merged_into_id is null or merged_into_id <> id)
);
create index merchants_name_trgm_idx on public.merchants using gin (normalized_name extensions.gin_trgm_ops);
create unique index merchants_name_uq on public.merchants (user_id, normalized_name) where deleted_at is null;

-- ---------------------------------------------------------------------------
create table public.tags (
  id      uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  name    text not null check (char_length(name) between 1 and 40),
  color   text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id)
);
create unique index tags_name_uq on public.tags (user_id, lower(name)) where deleted_at is null;

-- ---------------------------------------------------------------------------
create table public.transfers (
  id              uuid primary key default gen_random_uuid(),
  user_id         uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  from_account_id uuid not null,
  to_account_id   uuid not null,
  from_amount     numeric(19,4) not null check (from_amount > 0),   -- in from-account currency
  to_amount       numeric(19,4) not null check (to_amount > 0),     -- in to-account currency
  fx_rate         numeric(24,10) check (fx_rate > 0),               -- to_amount / from_amount (cross-currency only)
  fee_amount      numeric(19,4) not null default 0 check (fee_amount >= 0), -- charged on from-account, posted as expense
  purpose         public.transfer_purpose not null default 'transfer',
  transfer_date   date not null,
  description     text check (char_length(description) <= 200),
  notes           text check (char_length(notes) <= 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (from_account_id, user_id) references public.accounts(id, user_id),
  foreign key (to_account_id, user_id) references public.accounts(id, user_id),
  check (from_account_id <> to_account_id)
);
create index transfers_user_date_idx on public.transfers (user_id, transfer_date desc);

-- ---------------------------------------------------------------------------
create table public.transactions (
  id                uuid primary key default gen_random_uuid(),   -- client-generated UUID = idempotency key
  user_id           uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  account_id        uuid not null,
  kind              public.txn_kind not null,
  status            public.txn_status not null default 'posted',
  amount            numeric(19,4) not null check (amount > 0),              -- original amount, transaction currency
  currency_code     char(3) not null references public.currencies(code),
  account_amount    numeric(19,4) not null check (account_amount > 0),      -- amount in the account's currency
  fx_rate           numeric(24,10) check (fx_rate > 0),                     -- account_amount / amount (cross-currency only)
  signed_amount     numeric(19,4) generated always as (
                      case when kind in ('income','refund','transfer_in','adjustment_in','debt_in')
                           then account_amount else -account_amount end) stored,
  txn_date          date not null,                                          -- booking date in the user's timezone
  occurred_at       timestamptz,
  description       text check (char_length(description) <= 200),
  notes             text check (char_length(notes) <= 2000),
  category_id       uuid,
  merchant_id       uuid,
  payment_method    public.payment_method,
  transfer_id       uuid,
  refund_of_id      uuid,
  debt_id           uuid,          -- FK added in debts migration
  debt_payment_id   uuid,          -- FK added in debts migration
  split_group_id    uuid,          -- groups rows of one split payment (across categories/accounts)
  recurring_rule_id uuid,          -- FK added in recurring migration
  source            public.txn_source not null default 'manual',
  import_hash       text,          -- normalised (date|amount|description) hash for duplicate detection
  external_ref      text,
  reconciled_at     timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (account_id, user_id)   references public.accounts(id, user_id),
  foreign key (category_id, user_id)  references public.categories(id, user_id),
  foreign key (merchant_id, user_id)  references public.merchants(id, user_id),
  foreign key (transfer_id, user_id)  references public.transfers(id, user_id),
  foreign key (refund_of_id, user_id) references public.transactions(id, user_id),
  check (kind not in ('transfer_in','transfer_out') or transfer_id is not null),
  check (kind <> 'refund' or refund_of_id is not null),
  check (kind not in ('debt_in','debt_out') or debt_id is not null),
  check (kind in ('income','expense','refund') or category_id is null),
  check (refund_of_id is null or kind = 'refund')
);
create index transactions_user_date_idx    on public.transactions (user_id, txn_date desc) where deleted_at is null;
create index transactions_account_date_idx on public.transactions (account_id, txn_date desc) where deleted_at is null;
create index transactions_category_idx     on public.transactions (category_id) where deleted_at is null;
create index transactions_merchant_idx     on public.transactions (merchant_id) where merchant_id is not null;
create index transactions_transfer_idx     on public.transactions (transfer_id) where transfer_id is not null;
create index transactions_refund_of_idx    on public.transactions (refund_of_id) where refund_of_id is not null;
create index transactions_debt_idx         on public.transactions (debt_id) where debt_id is not null;
create index transactions_import_hash_idx  on public.transactions (user_id, import_hash) where import_hash is not null;
create index transactions_desc_trgm_idx    on public.transactions using gin (description extensions.gin_trgm_ops);

create or replace function private.tg_validate_transaction()
returns trigger language plpgsql set search_path = '' as $$
declare
  a record; v_minor int; v_cat public.category_kind; o record; v_refunded numeric;
begin
  -- Legs of transfers / debt payments may only change through their RPCs.
  if not private.internal_op() and (
       new.transfer_id is not null or new.debt_payment_id is not null
       or new.kind in ('transfer_in','transfer_out','debt_in','debt_out')
       or (tg_op = 'UPDATE' and (old.transfer_id is not null or old.debt_payment_id is not null))) then
    raise exception using errcode = 'PM403', message = 'use_compound_operation_api',
      detail = 'transfer and debt legs are managed by create_transfer / delete_transfer / record_debt_payment';
  end if;

  select ac.type, ac.currency_code, ac.archived_at, ac.deleted_at into a
    from public.accounts ac where ac.id = new.account_id and ac.user_id = new.user_id;
  if not found then
    raise exception using errcode = 'PM404', message = 'account_not_found';
  end if;
  if tg_op = 'INSERT' and (a.archived_at is not null or a.deleted_at is not null) then
    raise exception using errcode = 'PM422', message = 'account_archived';
  end if;
  if tg_op = 'UPDATE' and new.account_id <> old.account_id and (a.archived_at is not null or a.deleted_at is not null) then
    raise exception using errcode = 'PM422', message = 'account_archived';
  end if;

  -- Currency precision: reject (never silently round) amounts finer than ISO minor units.
  select c.minor_units into v_minor from public.currencies c where c.code = new.currency_code;
  if new.amount <> private.round_half_even(new.amount, v_minor) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded',
      detail = format('%s allows %s decimal places', new.currency_code, v_minor);
  end if;

  if new.currency_code = a.currency_code then
    new.account_amount := coalesce(new.account_amount, new.amount);
    if new.account_amount <> new.amount then
      raise exception using errcode = 'PM422', message = 'account_amount_mismatch';
    end if;
    new.fx_rate := null;
  else
    if new.account_amount is null then
      raise exception using errcode = 'PM422', message = 'fx_account_amount_required';
    end if;
    select c.minor_units into v_minor from public.currencies c where c.code = a.currency_code;
    if new.account_amount <> private.round_half_even(new.account_amount, v_minor) then
      raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
    end if;
    new.fx_rate := coalesce(new.fx_rate, round(new.account_amount / new.amount, 10));
  end if;

  if new.kind = 'refund' then
    -- Lock the original so concurrent refunds cannot exceed it.
    select t.kind, t.currency_code, t.amount, t.category_id, t.deleted_at into o
      from public.transactions t where t.id = new.refund_of_id and t.user_id = new.user_id for update;
    if not found or o.kind <> 'expense' or o.deleted_at is not null then
      raise exception using errcode = 'PM422', message = 'refund_target_invalid';
    end if;
    if new.currency_code <> o.currency_code then
      raise exception using errcode = 'PM422', message = 'refund_currency_mismatch';
    end if;
    new.category_id := coalesce(new.category_id, o.category_id);
    if new.deleted_at is null then
      select coalesce(sum(t.amount), 0) into v_refunded from public.transactions t
       where t.refund_of_id = new.refund_of_id and t.kind = 'refund' and t.deleted_at is null and t.id <> new.id;
      if v_refunded + new.amount > o.amount then
        raise exception using errcode = 'PM422', message = 'refund_exceeds_original',
          detail = format('original=%s already_refunded=%s requested=%s', o.amount, v_refunded, new.amount);
      end if;
    end if;
  end if;

  if new.category_id is not null then
    select c.kind into v_cat from public.categories c where c.id = new.category_id and c.user_id = new.user_id;
    if (new.kind = 'income' and v_cat <> 'income') or (new.kind in ('expense','refund') and v_cat <> 'expense') then
      raise exception using errcode = 'PM422', message = 'category_kind_mismatch';
    end if;
  end if;

  if tg_op = 'UPDATE' and old.deleted_at is null and new.deleted_at is not null and new.kind = 'expense'
     and exists (select 1 from public.transactions r where r.refund_of_id = new.id and r.deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'expense_has_refunds',
      detail = 'delete the refunds first';
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.transactions
  for each row execute function private.tg_validate_transaction();

-- Account currency cannot change once it has transactions.
create or replace function private.tg_validate_account()
returns trigger language plpgsql set search_path = '' as $$
begin
  if tg_op = 'UPDATE' and new.currency_code <> old.currency_code
     and exists (select 1 from public.transactions t where t.account_id = old.id) then
    raise exception using errcode = 'PM409', message = 'account_currency_locked';
  end if;
  if tg_op = 'UPDATE' and new.type <> old.type
     and (old.type = 'credit_card' or new.type = 'credit_card')
     and exists (select 1 from public.transactions t where t.account_id = old.id) then
    raise exception using errcode = 'PM409', message = 'account_type_locked';
  end if;
  return new;
end $$;
create trigger tg_10_validate before update on public.accounts
  for each row execute function private.tg_validate_account();

-- Transfers are created/edited only by create_transfer/delete_transfer.
create or replace function private.tg_guard_transfer()
returns trigger language plpgsql set search_path = '' as $$
begin
  if not private.internal_op() then
    raise exception using errcode = 'PM403', message = 'use_compound_operation_api';
  end if;
  return new;
end $$;
create trigger tg_10_guard before insert or update on public.transfers
  for each row execute function private.tg_guard_transfer();

-- ---------------------------------------------------------------------------
create table public.transaction_tags (
  id             uuid primary key default gen_random_uuid(),
  user_id        uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  transaction_id uuid not null,
  tag_id         uuid not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (transaction_id, user_id) references public.transactions(id, user_id),
  foreign key (tag_id, user_id) references public.tags(id, user_id)
);
create unique index transaction_tags_uq on public.transaction_tags (transaction_id, tag_id) where deleted_at is null;
create index transaction_tags_tag_idx on public.transaction_tags (tag_id);

-- ---------------------------------------------------------------------------
create table public.transaction_attachments (
  id               uuid primary key default gen_random_uuid(),
  user_id          uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  transaction_id   uuid,                        -- null while an OCR draft is being reviewed
  kind             text not null default 'receipt' check (kind in ('receipt','invoice','statement','other')),
  storage_bucket   text not null default 'receipts' check (storage_bucket = 'receipts'),
  storage_path     text not null,
  mime_type        text not null check (mime_type in ('image/jpeg','image/png','image/webp','image/heic','application/pdf')),
  size_bytes       int not null check (size_bytes between 1 and 10485760),
  sha256           text check (sha256 ~ '^[0-9a-f]{64}$'),
  ocr_status       text not null default 'none' check (ocr_status in ('none','extracted','confirmed','rejected')),
  ocr_engine       text,                         -- 'mlkit_v2' | 'apple_vision' | 'gcv'
  ocr_result       jsonb,                        -- {merchant:{value,confidence}, amount:{...}, date, tax, currency}
  ocr_confirmed_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (transaction_id, user_id) references public.transactions(id, user_id),
  -- files live under <user_id>/... so storage RLS and row ownership agree
  check (split_part(storage_path, '/', 1) = user_id::text),
  -- OCR output is never attached to a saved transaction until the user reviewed it
  check (transaction_id is null or ocr_status <> 'extracted'),
  check ((ocr_status = 'confirmed') = (ocr_confirmed_at is not null))
);
create index transaction_attachments_txn_idx on public.transaction_attachments (transaction_id);

-- ---------------------------------------------------------------------------
-- Auto-categorisation rules. user_id NULL = global system rule (read-only).
create table public.merchant_category_rules (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid references public.profiles(id) on delete cascade,
  pattern             text not null check (char_length(pattern) between 2 and 120),
  match_type          text not null default 'contains' check (match_type in ('contains','starts_with','exact')),
  category_id         uuid,
  category_system_key text,
  priority            int not null default 100,
  source              text not null default 'user' check (source in ('system','user','learned')),
  hit_count           int not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (category_id, user_id) references public.categories(id, user_id),
  check ((user_id is null and category_system_key is not null and category_id is null)
      or (user_id is not null and category_id is not null))
);
create index merchant_category_rules_user_idx on public.merchant_category_rules (user_id, priority);

-- ---------------------------------------------------------------------------
-- Registration + policies
-- ---------------------------------------------------------------------------
call private.register_table('public.accounts', 'user_id');
call private.register_table('public.categories', 'user_id');
call private.register_table('public.merchants', 'user_id');
call private.register_table('public.tags', 'user_id');
call private.register_table('public.transfers', 'user_id');
call private.register_table('public.transactions', 'user_id');
call private.register_table('public.transaction_tags', 'user_id');
call private.register_table('public.transaction_attachments', 'user_id');
call private.register_table('public.merchant_category_rules', 'user_id');

call private.apply_owner_policies('public.accounts');
call private.apply_owner_policies('public.categories');
call private.apply_owner_policies('public.merchants');
call private.apply_owner_policies('public.tags');
call private.apply_owner_policies('public.transfers');   -- direct writes blocked by tg_10_guard; RPCs only
call private.apply_owner_policies('public.transactions');
call private.apply_owner_policies('public.transaction_tags');
call private.apply_owner_policies('public.transaction_attachments');
call private.apply_owner_policies('public.merchant_category_rules');
create policy merchant_category_rules_global_select on public.merchant_category_rules
  for select to authenticated using (user_id is null);

-- ---------------------------------------------------------------------------
-- Default categories (called on signup). system_key doubles as i18n key.
-- ---------------------------------------------------------------------------
create or replace function private.seed_default_categories(p_user uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
  r record; v_parent uuid;
begin
  for r in
    select * from (values
      -- kind, parent_key, key, name, icon
      ('income',  null, 'income.salary',        'Salary',               'briefcase'),
      ('income',  null, 'income.freelance',     'Freelancing',          'laptop'),
      ('income',  null, 'income.business',      'Business income',      'store'),
      ('income',  null, 'income.rental',        'Rental income',        'home'),
      ('income',  null, 'income.commission',    'Commission',           'percent'),
      ('income',  null, 'income.investment',    'Investment income',    'trending-up'),
      ('income',  null, 'income.interest',      'Interest received',    'landmark'),
      ('income',  null, 'income.gifts',         'Gifts received',       'gift'),
      ('income',  null, 'income.other',         'Other income',         'plus-circle'),
      ('expense', null, 'expense.food',         'Food',                 'utensils'),
      ('expense', 'expense.food', 'expense.food.groceries', 'Groceries',  'shopping-cart'),
      ('expense', 'expense.food', 'expense.food.dining',    'Dining out', 'coffee'),
      ('expense', null, 'expense.transport',    'Transport',            'car'),
      ('expense', 'expense.transport', 'expense.transport.fuel',        'Fuel',               'fuel'),
      ('expense', 'expense.transport', 'expense.transport.ride_hailing','Ride hailing',       'navigation'),
      ('expense', 'expense.transport', 'expense.transport.maintenance', 'Vehicle maintenance','wrench'),
      ('expense', null, 'expense.housing',      'Housing',              'home'),
      ('expense', 'expense.housing', 'expense.housing.rent',        'Rent',        'key'),
      ('expense', 'expense.housing', 'expense.housing.maintenance', 'Maintenance', 'hammer'),
      ('expense', null, 'expense.utilities',    'Utilities',            'zap'),
      ('expense', 'expense.utilities', 'expense.utilities.electricity', 'Electricity', 'zap'),
      ('expense', 'expense.utilities', 'expense.utilities.gas',         'Gas',         'flame'),
      ('expense', 'expense.utilities', 'expense.utilities.water',       'Water',       'droplet'),
      ('expense', 'expense.utilities', 'expense.utilities.internet',    'Internet',    'wifi'),
      ('expense', 'expense.utilities', 'expense.utilities.mobile',      'Mobile',      'smartphone'),
      ('expense', null, 'expense.education',    'Education',            'graduation-cap'),
      ('expense', null, 'expense.health',       'Health',               'heart-pulse'),
      ('expense', null, 'expense.insurance',    'Insurance',            'shield'),
      ('expense', null, 'expense.shopping',     'Shopping',             'shopping-bag'),
      ('expense', null, 'expense.family',       'Family & household',   'users'),
      ('expense', null, 'expense.entertainment','Entertainment',        'film'),
      ('expense', null, 'expense.subscriptions','Subscriptions',        'repeat'),
      ('expense', null, 'expense.travel',       'Travel',               'plane'),
      ('expense', null, 'expense.personal_care','Personal care',        'sparkles'),
      ('expense', null, 'expense.giving',       'Zakat, charity & gifts','hand-heart'),
      ('expense', null, 'expense.financial',    'Financial charges',    'landmark'),
      ('expense', 'expense.financial', 'expense.financial.bank_fees',     'Bank fees',            'receipt'),
      ('expense', 'expense.financial', 'expense.financial.card_interest', 'Card interest & fees', 'credit-card'),
      ('expense', 'expense.financial', 'expense.financial.loan_interest', 'Loan interest',        'percent'),
      ('expense', 'expense.financial', 'expense.financial.taxes',         'Taxes',                'file-text'),
      ('expense', null, 'expense.other',        'Other expenses',       'more-horizontal')
    ) as v(kind, parent_key, key, name, icon)
  loop
    v_parent := null;
    if r.parent_key is not null then
      select id into v_parent from public.categories where user_id = p_user and system_key = r.parent_key;
    end if;
    insert into public.categories (user_id, parent_id, kind, name, system_key, icon)
    values (p_user, v_parent, r.kind::public.category_kind, r.name, r.key, r.icon)
    on conflict do nothing;
  end loop;
end $$;
