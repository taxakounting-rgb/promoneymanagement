-- ============================================================================
-- ProMoney Management — 2000 committees (ROSCA / "committee" / "BC") and a
-- schema version the app can check.
--   * A committee has N members who each pay the same installment every round
--     (weekly, fortnightly or monthly); each round one member receives the pot
--     (installment x N). The user records which round is theirs.
--   * Each committee gets its own account (type other_asset, "Committee: name").
--     Paying an installment is a transfer from a bank/cash account into it and
--     receiving the pot is a transfer out of it, so income and expense figures
--     are not distorted and the account balance is the user's position:
--     positive = paid in and not yet received, negative = received early and
--     still owing installments.
--   * create_committee() can start mid-way: rounds already paid (and the pot
--     if already received) are recorded without moving money today; they go
--     into the account's opening balance.
--   * public.app_schema_version() lets the app tell the user when the server
--     database is older than the app.
--   * Safe to run again (everything is "if not exists" / "or replace").
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2000 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

do $$
begin
  if to_regclass('public.committees') is null then
    create table public.committees (
      id                 uuid primary key default gen_random_uuid(),
      user_id            uuid not null default auth.uid() references public.profiles(id) on delete cascade,
      name               text not null check (char_length(name) between 1 and 120),
      organizer_name     text check (char_length(organizer_name) <= 120),
      i_am_organizer     boolean not null default false,
      currency_code      char(3) not null references public.currencies(code),
      installment_amount numeric(19,4) not null check (installment_amount > 0),
      members_count      smallint not null check (members_count between 2 and 100),
      frequency          text not null default 'monthly' check (frequency in ('weekly','fortnightly','monthly')),
      start_date         date not null,
      my_payout_round    smallint not null check (my_payout_round >= 1),
      account_id         uuid not null,
      status             text not null default 'active' check (status in ('active','completed','cancelled')),
      notes              text check (char_length(notes) <= 2000),
      created_at timestamptz not null default now(),
      updated_at timestamptz not null default now(),
      deleted_at timestamptz,
      version    int not null default 1,
      unique (id, user_id),
      foreign key (account_id, user_id) references public.accounts(id, user_id),
      check (my_payout_round <= members_count)
    );
    create index committees_user_idx on public.committees (user_id, status) where deleted_at is null;

    create table public.committee_payments (
      id           uuid primary key default gen_random_uuid(),
      user_id      uuid not null default auth.uid() references public.profiles(id) on delete cascade,
      committee_id uuid not null,
      round_no     smallint not null check (round_no >= 1),
      kind         text not null check (kind in ('contribution','payout')),
      amount       numeric(19,4) not null check (amount > 0),
      paid_on      date not null,
      transfer_id  uuid,          -- null for rounds recorded as "already paid" when the committee was added
      notes        text check (char_length(notes) <= 500),
      created_at timestamptz not null default now(),
      updated_at timestamptz not null default now(),
      deleted_at timestamptz,
      version    int not null default 1,
      foreign key (committee_id, user_id) references public.committees(id, user_id)
    );
    -- One installment per round, and the pot only once.
    create unique index committee_payments_round_uq on public.committee_payments (committee_id, round_no)
      where deleted_at is null and kind = 'contribution';
    create unique index committee_payments_payout_uq on public.committee_payments (committee_id)
      where deleted_at is null and kind = 'payout';

    call private.register_table('public.committees', 'user_id');
    call private.register_table('public.committee_payments', 'user_id');
    call private.apply_owner_policies('public.committees');
    call private.apply_owner_policies('public.committee_payments');
    revoke all on public.committees, public.committee_payments from public, anon, authenticated;
    grant select, insert, update on public.committees, public.committee_payments to authenticated;
  end if;
end $$;

-- ---------------------------------------------------------------------------
-- Due date of a round: start + (round - 1) periods (month ends are clamped).
create or replace function public.committee_round_date(p_start date, p_frequency text, p_round int)
returns date language sql immutable set search_path = '' as $$
  select case p_frequency
           when 'weekly'      then p_start + (p_round - 1) * 7
           when 'fortnightly' then p_start + (p_round - 1) * 14
           else (p_start + make_interval(months => p_round - 1))::date
         end
$$;

create or replace function public.create_committee(
  p_id uuid, p_name text, p_currency char(3), p_installment numeric, p_members int, p_frequency text,
  p_start date, p_my_round int, p_organizer_name text default null, p_i_am_organizer boolean default false,
  p_rounds_already_paid int default 0, p_payout_already_received boolean default false, p_notes text default null)
returns uuid language plpgsql set search_path = '' as $$
declare
  v_account uuid := gen_random_uuid();
  v_opening numeric;
  r int;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.committees where id = p_id) then return p_id; end if;   -- replay
  if p_installment is null or p_installment <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if p_members is null or p_members < 2 or p_members > 100 or p_my_round is null or p_my_round < 1 or p_my_round > p_members
     or coalesce(p_rounds_already_paid, 0) < 0 or coalesce(p_rounds_already_paid, 0) > p_members then
    raise exception using errcode = 'PM422', message = 'invalid_committee';
  end if;
  v_opening := coalesce(p_rounds_already_paid, 0) * p_installment
             - case when p_payout_already_received then p_installment * p_members else 0 end;

  insert into public.accounts (id, name, type, currency_code, opening_balance, opening_date, notes)
  values (v_account, left('Committee: ' || btrim(p_name), 80), 'other_asset', p_currency, v_opening, least(p_start, current_date),
          'Holds what you have paid into this committee minus what you have received.');
  insert into public.committees (id, name, organizer_name, i_am_organizer, currency_code, installment_amount, members_count,
                                 frequency, start_date, my_payout_round, account_id, notes)
  values (p_id, btrim(p_name), nullif(btrim(p_organizer_name), ''), coalesce(p_i_am_organizer, false), p_currency, p_installment,
          p_members, p_frequency, p_start, p_my_round, v_account, p_notes);
  for r in 1 .. coalesce(p_rounds_already_paid, 0) loop
    insert into public.committee_payments (committee_id, round_no, kind, amount, paid_on, notes)
    values (p_id, r, 'contribution', p_installment, least(public.committee_round_date(p_start, p_frequency, r), current_date), 'Paid before tracking');
  end loop;
  if p_payout_already_received then
    insert into public.committee_payments (committee_id, round_no, kind, amount, paid_on, notes)
    values (p_id, p_my_round, 'payout', p_installment * p_members,
            least(public.committee_round_date(p_start, p_frequency, p_my_round), current_date), 'Received before tracking');
  end if;
  return p_id;
end $$;

-- Pays an installment (account -> committee) or receives the pot (committee -> account).
create or replace function public.record_committee_payment(
  p_id uuid, p_committee_id uuid, p_kind text, p_round int, p_account_id uuid, p_amount numeric, p_date date,
  p_notes text default null)
returns uuid language plpgsql set search_path = '' as $$
declare
  c record; a record; v_transfer uuid := gen_random_uuid();
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.committee_payments where id = p_id) then return p_id; end if;   -- replay
  select * into c from public.committees where id = p_committee_id and user_id = auth.uid() and deleted_at is null;
  if c.id is null then raise exception using errcode = 'PM404', message = 'committee_not_found'; end if;
  if c.status <> 'active' then raise exception using errcode = 'PM409', message = 'committee_not_active'; end if;
  if p_kind not in ('contribution','payout') or p_round is null or p_round < 1 or p_round > c.members_count then
    raise exception using errcode = 'PM422', message = 'invalid_committee';
  end if;
  if p_amount is null or p_amount <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  -- The committee account counts movements from its opening date (the start, or the day it was added).
  if p_date < (select opening_date from public.accounts where id = c.account_id) then
    raise exception using errcode = 'PM422', message = 'committee_date_before_start';
  end if;
  select id, currency_code into a from public.accounts where id = p_account_id and user_id = auth.uid() and deleted_at is null;
  if a.id is null then raise exception using errcode = 'PM404', message = 'account_not_found'; end if;
  if a.currency_code <> c.currency_code then raise exception using errcode = 'PM422', message = 'committee_currency_mismatch'; end if;
  if p_kind = 'contribution' and exists (select 1 from public.committee_payments where committee_id = c.id and kind = 'contribution'
                                          and round_no = p_round and deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'committee_round_already_paid';
  end if;
  if p_kind = 'payout' and exists (select 1 from public.committee_payments where committee_id = c.id and kind = 'payout' and deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'committee_payout_already_received';
  end if;

  if p_kind = 'contribution' then
    perform public.create_transfer(v_transfer, p_account_id, c.account_id, p_amount, p_date,
                                   p_description => c.name || ' committee — installment ' || p_round);
  else
    perform public.create_transfer(v_transfer, c.account_id, p_account_id, p_amount, p_date,
                                   p_description => c.name || ' committee — received');
  end if;
  insert into public.committee_payments (id, committee_id, round_no, kind, amount, paid_on, transfer_id, notes)
  values (p_id, c.id, p_round, p_kind, p_amount, p_date, v_transfer, p_notes);
  return p_id;
end $$;

-- Undo a recorded installment / pot (its transfer is removed too).
create or replace function public.delete_committee_payment(p_id uuid)
returns void language plpgsql set search_path = '' as $$
declare p record; v_ver int;
begin
  select * into p from public.committee_payments where id = p_id and user_id = auth.uid() and deleted_at is null;
  if p.id is null then raise exception using errcode = 'PM404', message = 'committee_payment_not_found'; end if;
  if p.transfer_id is not null then
    select version into v_ver from public.transfers where id = p.transfer_id and deleted_at is null;
    if v_ver is not null then perform public.delete_transfer(p.transfer_id, v_ver); end if;
  else
    -- Recorded as "already paid" when the committee was added: it sits in the opening balance.
    update public.accounts a set opening_balance = opening_balance
        - case when p.kind = 'contribution' then p.amount else -p.amount end
      from public.committees c where c.id = p.committee_id and a.id = c.account_id;
  end if;
  update public.committee_payments set deleted_at = now() where id = p_id;
end $$;

-- Removes a committee added by mistake: its payments (and their transfers) and its account.
create or replace function public.delete_committee(p_id uuid)
returns void language plpgsql set search_path = '' as $$
declare c record; p record;
begin
  select * into c from public.committees where id = p_id and user_id = auth.uid() and deleted_at is null;
  if c.id is null then raise exception using errcode = 'PM404', message = 'committee_not_found'; end if;
  for p in select id from public.committee_payments where committee_id = c.id and deleted_at is null and transfer_id is not null loop
    perform public.delete_committee_payment(p.id);
  end loop;
  update public.committee_payments set deleted_at = now() where committee_id = c.id and deleted_at is null;
  update public.committees set deleted_at = now() where id = c.id;
  update public.accounts set deleted_at = now() where id = c.account_id;
end $$;

revoke execute on function public.committee_round_date(date, text, int),
                           public.create_committee(uuid, text, char, numeric, int, text, date, int, text, boolean, int, boolean, text),
                           public.record_committee_payment(uuid, uuid, text, int, uuid, numeric, date, text),
                           public.delete_committee_payment(uuid),
                           public.delete_committee(uuid)
  from public, anon;
grant execute on function public.committee_round_date(date, text, int),
                          public.create_committee(uuid, text, char, numeric, int, text, date, int, text, boolean, int, boolean, text),
                          public.record_committee_payment(uuid, uuid, text, int, uuid, numeric, date, text),
                          public.delete_committee_payment(uuid),
                          public.delete_committee(uuid)
  to authenticated;
