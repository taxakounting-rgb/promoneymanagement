-- ============================================================================
-- ProMoney Management — 0700 credit cards
--
-- A credit card IS an account (accounts.type = 'credit_card') whose balance is
-- negative while money is owed. Consequences (calculation-spec §4):
--   * card purchase  = ONE expense transaction on the card account
--   * card payment   = transfer bank -> card (purpose 'card_payment'):
--                      reduces bank balance and card outstanding, NO expense
--   * interest/fees  = expense transactions on the card account
-- credit_card_transactions is a server-maintained INDEX over those ledger rows
-- (statement assignment, EMI linkage); it never carries its own amounts, so
-- nothing can be double-counted.
-- ============================================================================

create table public.credit_cards (
  id                           uuid primary key default gen_random_uuid(),
  user_id                      uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  account_id                   uuid not null unique,
  bank_name                    text not null check (char_length(bank_name) between 1 and 80),
  card_name                    text check (char_length(card_name) <= 80),
  network                      text check (network in ('visa','mastercard','unionpay','amex','paypak','jcb','other')),
  last4                        char(4) check (last4 ~ '^[0-9]{4}$'),         -- never PAN, CVV or PIN
  credit_limit                 numeric(19,4) not null check (credit_limit >= 0),
  cash_advance_limit           numeric(19,4) check (cash_advance_limit >= 0),
  statement_day                smallint not null check (statement_day between 1 and 31),  -- 29-31 clamp to month end
  payment_due_days             smallint not null default 20 check (payment_due_days between 1 and 60),
  min_payment_percent          numeric(7,4) not null default 5 check (min_payment_percent between 0 and 100),
  min_payment_floor            numeric(19,4) not null default 0 check (min_payment_floor >= 0),
  interest_rate_apr            numeric(9,4) check (interest_rate_apr >= 0),
  late_payment_fee             numeric(19,4) check (late_payment_fee >= 0),
  annual_fee                   numeric(19,4) check (annual_fee >= 0),
  annual_fee_month             smallint check (annual_fee_month between 1 and 12),
  include_pending_in_available boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (account_id, user_id) references public.accounts(id, user_id)
);

create or replace function private.tg_validate_credit_card()
returns trigger language plpgsql set search_path = '' as $$
begin
  if (select type from public.accounts where id = new.account_id) <> 'credit_card' then
    raise exception using errcode = 'PM422', message = 'account_not_credit_card';
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.credit_cards
  for each row execute function private.tg_validate_credit_card();

-- ---------------------------------------------------------------------------
create table public.card_statements (
  id                    uuid primary key default gen_random_uuid(),
  user_id               uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  card_id               uuid not null,
  period_start          date not null,
  statement_date        date not null,
  due_date              date not null,
  -- snapshot as computed from the ledger at issue time (positive = owed)
  opening_balance       numeric(19,4) not null default 0,
  purchases             numeric(19,4) not null default 0,
  cash_advances         numeric(19,4) not null default 0,
  fees                  numeric(19,4) not null default 0,
  interest              numeric(19,4) not null default 0,
  refunds_credits       numeric(19,4) not null default 0,
  payments              numeric(19,4) not null default 0,
  emi_billed            numeric(19,4) not null default 0,
  closing_balance       numeric(19,4) not null default 0,
  minimum_due           numeric(19,4) not null default 0,
  bank_reported_balance numeric(19,4),          -- what the bank's statement says (reconciliation)
  status                text not null default 'open' check (status in ('open','issued','paid','partially_paid','overdue')),
  paid_amount           numeric(19,4) not null default 0,
  paid_at               timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (card_id, user_id) references public.credit_cards(id, user_id),
  check (statement_date >= period_start and due_date >= statement_date)
);
create unique index card_statements_period_uq on public.card_statements (card_id, statement_date) where deleted_at is null;

-- ---------------------------------------------------------------------------
create table public.card_installment_plans (
  id                      uuid primary key default gen_random_uuid(),
  user_id                 uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  card_id                 uuid not null,
  purchase_transaction_id uuid not null,
  principal               numeric(19,4) not null check (principal > 0),
  rate_method             text not null default 'reducing_balance' check (rate_method in ('reducing_balance','flat')),
  annual_rate             numeric(9,4) not null default 0 check (annual_rate >= 0),
  tenure_months           smallint not null check (tenure_months between 1 and 120),
  monthly_installment     numeric(19,4) not null check (monthly_installment > 0),
  total_markup            numeric(19,4) not null default 0 check (total_markup >= 0),
  processing_fee          numeric(19,4) not null default 0 check (processing_fee >= 0),
  first_due_date          date not null,
  status                  text not null default 'active' check (status in ('active','completed','settled_early','cancelled')),
  settled_at              timestamptz,
  settlement_amount       numeric(19,4),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (id, user_id),
  foreign key (card_id, user_id) references public.credit_cards(id, user_id),
  foreign key (purchase_transaction_id, user_id) references public.transactions(id, user_id)
);
create unique index card_installment_plans_purchase_uq on public.card_installment_plans (purchase_transaction_id)
  where deleted_at is null and status <> 'cancelled';

create table public.card_installments (
  id                    uuid primary key default gen_random_uuid(),
  user_id               uuid not null default auth.uid() references public.profiles(id) on delete cascade,
  plan_id               uuid not null,
  seq_no                smallint not null check (seq_no >= 1),
  due_date              date not null,
  principal_component   numeric(19,4) not null check (principal_component >= 0),
  markup_component      numeric(19,4) not null check (markup_component >= 0),
  amount                numeric(19,4) generated always as (principal_component + markup_component) stored,
  status                text not null default 'scheduled' check (status in ('scheduled','billed','paid','cancelled')),
  statement_id          uuid,
  markup_transaction_id uuid,        -- expense posted for the markup when billed
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  unique (plan_id, seq_no),
  foreign key (plan_id, user_id) references public.card_installment_plans(id, user_id),
  foreign key (statement_id, user_id) references public.card_statements(id, user_id),
  foreign key (markup_transaction_id, user_id) references public.transactions(id, user_id)
);
create index card_installments_due_idx on public.card_installments (user_id, due_date) where status = 'scheduled';

-- ---------------------------------------------------------------------------
create table public.credit_card_transactions (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid not null references public.profiles(id) on delete cascade,
  card_id             uuid not null,
  transaction_id      uuid not null unique,
  entry_type          text not null check (entry_type in
                        ('purchase','refund','payment','fee','interest','cash_advance','credit','adjustment')),
  posted_date         date not null,
  statement_id        uuid,
  installment_plan_id uuid,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  foreign key (card_id, user_id) references public.credit_cards(id, user_id),
  foreign key (transaction_id, user_id) references public.transactions(id, user_id),
  foreign key (statement_id, user_id) references public.card_statements(id, user_id),
  foreign key (installment_plan_id, user_id) references public.card_installment_plans(id, user_id)
);
create index credit_card_transactions_card_idx on public.credit_card_transactions (card_id, posted_date);

-- Keeps credit_card_transactions in step with ledger rows on card accounts.
create or replace function private.tg_index_card_transaction()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
  v_card uuid; v_key text; v_type text;
begin
  select cc.id into v_card from public.credit_cards cc
   where cc.account_id = new.account_id and cc.deleted_at is null;
  if v_card is null then
    -- moved off a card account
    if tg_op = 'UPDATE' then
      update public.credit_card_transactions set deleted_at = now()
       where transaction_id = new.id and deleted_at is null;
    end if;
    return null;
  end if;

  select c.system_key into v_key from public.categories c where c.id = new.category_id;
  v_type := case
    when new.kind = 'expense' and v_key = 'expense.financial.card_interest' then 'interest'
    when new.kind = 'expense' and v_key = 'expense.financial.bank_fees'     then 'fee'
    when new.kind = 'expense'      then 'purchase'
    when new.kind = 'refund'       then 'refund'
    when new.kind = 'transfer_in'  then 'payment'
    when new.kind = 'transfer_out' then 'cash_advance'
    when new.kind = 'income'       then 'credit'
    else 'adjustment' end;

  insert into public.credit_card_transactions (user_id, card_id, transaction_id, entry_type, posted_date, deleted_at)
  values (new.user_id, v_card, new.id, v_type, new.txn_date, new.deleted_at)
  on conflict (transaction_id) do update
    set card_id = excluded.card_id, entry_type = excluded.entry_type,
        posted_date = excluded.posted_date, deleted_at = excluded.deleted_at;
  return null;
end $$;
create trigger tg_50_index_card after insert or update on public.transactions
  for each row execute function private.tg_index_card_transaction();

call private.register_table('public.credit_cards', 'user_id');
call private.register_table('public.card_statements', 'user_id');
call private.register_table('public.card_installment_plans', 'user_id');
call private.register_table('public.card_installments', 'user_id');
call private.register_table('public.credit_card_transactions', 'user_id', p_audit => false);
call private.apply_owner_policies('public.credit_cards');
call private.apply_owner_policies('public.card_statements');
call private.apply_owner_policies('public.card_installment_plans');
call private.apply_owner_policies('public.card_installments');
call private.apply_owner_policies('public.credit_card_transactions', 'user_id', false);  -- server-maintained
