-- ============================================================================
-- ProMoney Management — 1000 household sharing
-- shared_expenses are COPIES of the facts a payer chooses to share (amount,
-- date, description, label). They may point at the payer's own private
-- transaction, but other members can never read that transaction: RLS on
-- public.transactions is owner-only.
-- ============================================================================

create table public.shared_expenses (
  id                    uuid primary key default gen_random_uuid(),
  household_id          uuid not null references public.households(id) on delete cascade,
  created_by            uuid not null default auth.uid() references public.profiles(id),
  paid_by               uuid not null references public.profiles(id),
  entry_type            text not null default 'expense' check (entry_type in ('expense','settlement','contribution')),
  description           text not null check (char_length(description) between 1 and 200),
  amount                numeric(19,4) not null check (amount > 0),
  currency_code         char(3) not null references public.currencies(code),
  expense_date          date not null,
  category_label        text check (char_length(category_label) <= 60),
  split_method          text not null default 'equal' check (split_method in ('equal','percentage','amount','assigned','pooled')),
  source_transaction_id uuid,
  notes                 text check (char_length(notes) <= 2000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  -- may only reference the creator's own transaction
  foreign key (source_transaction_id, created_by) references public.transactions(id, user_id)
);
create index shared_expenses_household_idx on public.shared_expenses (household_id, expense_date desc) where deleted_at is null;

create table public.shared_expense_splits (
  id                uuid primary key default gen_random_uuid(),
  household_id      uuid not null references public.households(id) on delete cascade,
  shared_expense_id uuid not null references public.shared_expenses(id) on delete cascade,
  user_id           uuid not null references public.profiles(id),
  share_amount      numeric(19,4) not null check (share_amount >= 0),
  share_percent     numeric(7,4) check (share_percent between 0 and 100),
  settled_amount    numeric(19,4) not null default 0 check (settled_amount >= 0),
  settled_at        timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  check (settled_amount <= share_amount)
);
create unique index shared_expense_splits_uq on public.shared_expense_splits (shared_expense_id, user_id) where deleted_at is null;

create table public.shared_budgets (
  id               uuid primary key default gen_random_uuid(),
  household_id     uuid not null references public.households(id) on delete cascade,
  created_by       uuid not null default auth.uid() references public.profiles(id),
  name             text not null check (char_length(name) between 1 and 80),
  period           public.budget_period not null default 'monthly',
  start_date       date not null,
  end_date         date,
  currency_code    char(3) not null references public.currencies(code),
  limit_amount     numeric(19,4) not null check (limit_amount > 0),
  category_labels  text[] not null default '{}',     -- empty = all shared expenses
  rollover_enabled boolean not null default false,
  alert_thresholds smallint[] not null default '{50,80,100}',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  version    int not null default 1,
  check (period <> 'custom' or (end_date is not null and end_date >= start_date))
);

-- ---------------------------------------------------------------------------
create or replace function private.is_active_member(p_household uuid, p_user uuid)
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.household_members
                  where household_id = p_household and user_id = p_user
                    and status = 'active' and deleted_at is null)
$$;

create or replace function private.can_edit_shared_expense(p_expense uuid)
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.shared_expenses e
     where e.id = p_expense
       and (private.has_household_role(e.household_id, array['admin']::public.household_role[])
            or (e.created_by = auth.uid()
                and private.has_household_role(e.household_id, array['admin','member']::public.household_role[]))))
$$;

create or replace function private.tg_validate_shared_expense()
returns trigger language plpgsql set search_path = '' as $$
begin
  if not private.is_active_member(new.household_id, new.paid_by) then
    raise exception using errcode = 'PM422', message = 'payer_not_household_member';
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.shared_expenses
  for each row execute function private.tg_validate_shared_expense();

create or replace function private.tg_validate_split()
returns trigger language plpgsql set search_path = '' as $$
begin
  if (select household_id from public.shared_expenses where id = new.shared_expense_id) <> new.household_id then
    raise exception using errcode = 'PM422', message = 'split_household_mismatch';
  end if;
  if not private.is_active_member(new.household_id, new.user_id) then
    raise exception using errcode = 'PM422', message = 'split_user_not_member';
  end if;
  return new;
end $$;
create trigger tg_10_validate before insert or update on public.shared_expense_splits
  for each row execute function private.tg_validate_split();

-- Deferred (commit-time) check: active splits must add up to the expense amount.
create or replace function private.tg_check_split_total()
returns trigger language plpgsql set search_path = '' as $$
declare v_expense uuid; v_amount numeric; v_sum numeric; v_n int;
begin
  v_expense := coalesce(new.shared_expense_id, old.shared_expense_id);
  select amount into v_amount from public.shared_expenses where id = v_expense and deleted_at is null;
  if v_amount is null then return null; end if;
  select coalesce(sum(share_amount), 0), count(*) into v_sum, v_n
    from public.shared_expense_splits where shared_expense_id = v_expense and deleted_at is null;
  if v_n > 0 and v_sum <> v_amount then
    raise exception using errcode = 'PM422', message = 'split_total_mismatch',
      detail = format('expense=%s splits=%s', v_amount, v_sum);
  end if;
  return null;
end $$;
create constraint trigger tg_98_split_total after insert or update on public.shared_expense_splits
  deferrable initially deferred for each row execute function private.tg_check_split_total();

call private.register_table('public.shared_expenses', 'household_id');
call private.register_table('public.shared_expense_splits', 'household_id');
call private.register_table('public.shared_budgets', 'household_id');

create policy shared_expenses_select on public.shared_expenses for select to authenticated
  using (private.is_household_member(household_id));
create policy shared_expenses_insert on public.shared_expenses for insert to authenticated
  with check (created_by = (select auth.uid())
              and private.has_household_role(household_id, array['admin','member']::public.household_role[]));
create policy shared_expenses_update on public.shared_expenses for update to authenticated
  using (private.can_edit_shared_expense(id)) with check (private.can_edit_shared_expense(id));

create policy shared_expense_splits_select on public.shared_expense_splits for select to authenticated
  using (private.is_household_member(household_id));
create policy shared_expense_splits_insert on public.shared_expense_splits for insert to authenticated
  with check (private.can_edit_shared_expense(shared_expense_id));
create policy shared_expense_splits_update on public.shared_expense_splits for update to authenticated
  using (private.can_edit_shared_expense(shared_expense_id) or user_id = (select auth.uid()))
  with check (private.can_edit_shared_expense(shared_expense_id) or user_id = (select auth.uid()));

create policy shared_budgets_select on public.shared_budgets for select to authenticated
  using (private.is_household_member(household_id));
create policy shared_budgets_admin_insert on public.shared_budgets for insert to authenticated
  with check (created_by = (select auth.uid())
              and private.has_household_role(household_id, array['admin']::public.household_role[]));
create policy shared_budgets_admin_update on public.shared_budgets for update to authenticated
  using (private.has_household_role(household_id, array['admin']::public.household_role[]))
  with check (private.has_household_role(household_id, array['admin']::public.household_role[]));
