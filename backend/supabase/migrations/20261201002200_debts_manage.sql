-- ============================================================================
-- ProMoney Management — 2200 manage debts and committees after adding them.
--   * create_debt(): adds a debt in one step (with its installment schedule).
--     When an account is chosen and p_move_money is true, the borrowed money
--     goes into that account (debt_in) or the lent money leaves it (debt_out).
--   * update_debt(): name, type, email, due date and notes can always change.
--     Amount, dates, interest and account can change while nothing has been
--     paid; the schedule and the opening entry are rebuilt to match.
--   * delete_debt(): removes a debt with its payments, charges, schedule and
--     every account entry they made.
--   * delete_debt_payment() / update_debt_payment(): undo or correct a payment
--     (its account entries go with it; a settled debt becomes active again).
--   * update_debt_charge() / delete_debt_charge(): correct or remove a charge.
--   * update_committee(): edit a committee's details after adding it.
--   * Safe to run again (everything is "create or replace").
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2200 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

-- Shared checks for the money terms of a debt.
create or replace function private.check_debt_terms(
  p_name text, p_currency char(3), p_principal numeric, p_start date, p_due date, p_method text, p_rate numeric,
  p_tenure int, p_first_due date, p_account uuid)
returns void language plpgsql stable set search_path = '' as $$
declare v_places int; a record;
begin
  if p_name is null or char_length(btrim(p_name)) not between 1 and 120 then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'name';
  end if;
  select minor_units into v_places from public.currencies where code = p_currency;
  if v_places is null then raise exception using errcode = 'PM422', message = 'unsupported_currency'; end if;
  if p_principal is null or p_principal <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if p_principal <> private.round_half_even(p_principal, v_places) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
  end if;
  if p_start is null or (p_due is not null and p_due < p_start) then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'dates';
  end if;
  if p_method is null or p_method not in ('none','simple','reducing_balance','flat') then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'interest_method';
  end if;
  if p_method <> 'none' and (p_rate is null or p_rate < 0 or p_rate > 100) then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'rate';
  end if;
  if p_rate is not null and p_rate <> round(p_rate, 4) then
    raise exception using errcode = 'PM422', message = 'rate_precision_exceeded';
  end if;
  if p_method in ('reducing_balance','flat') and (p_tenure is null or p_tenure not between 1 and 480 or p_first_due is null) then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'tenure';
  end if;
  if p_account is not null then
    select id, currency_code into a from public.accounts where id = p_account and user_id = auth.uid() and deleted_at is null;
    if a.id is null then raise exception using errcode = 'PM404', message = 'account_not_found'; end if;
    if a.currency_code <> p_currency then raise exception using errcode = 'PM422', message = 'debt_account_currency_mismatch'; end if;
  end if;
end $$;

-- The account entry made when the debt was added (borrowed money in / lent money out).
create or replace function private.write_debt_opening(p_debt uuid, p_txn uuid)
returns void language plpgsql set search_path = '' as $$
declare d record;
begin
  select * into d from public.debts where id = p_debt;
  insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date, description, debt_id)
  values (coalesce(p_txn, gen_random_uuid()), d.user_id, d.linked_account_id,
          case when d.direction = 'borrowed' then 'debt_in' else 'debt_out' end::public.txn_kind,
          d.principal, d.currency_code, d.principal, d.start_date,
          case when d.direction = 'borrowed' then 'Borrowed from ' else 'Lent to ' end || d.counterparty_name, d.id);
end $$;

create or replace function public.create_debt(
  p_id uuid, p_direction text, p_type text, p_name text, p_email text, p_currency char(3), p_principal numeric,
  p_start date, p_due date, p_method text, p_rate numeric, p_tenure int, p_first_due date, p_account uuid,
  p_notes text default null, p_move_money boolean default false, p_txn_id uuid default null)
returns uuid language plpgsql set search_path = '' as $$
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.debts where id = p_id) then return p_id; end if;   -- replay
  if p_direction is null or p_direction not in ('borrowed','lent') then
    raise exception using errcode = 'PM422', message = 'invalid_debt', detail = 'direction';
  end if;
  perform private.check_debt_terms(p_name, p_currency, p_principal, p_start, p_due, p_method, p_rate, p_tenure, p_first_due, p_account);

  insert into public.debts (id, direction, debt_type, counterparty_name, counterparty_email, currency_code, principal, start_date,
                            due_date, interest_method, annual_rate, tenure_months, first_due_date, linked_account_id, notes)
  values (p_id, p_direction,
          case when p_type in ('personal','family','friend','bank_loan','employer_advance','other') then p_type else 'personal' end,
          btrim(p_name), nullif(btrim(p_email), ''), p_currency, p_principal, p_start,
          case when p_method in ('reducing_balance','flat') then null else p_due end,
          p_method, case when p_method = 'none' then 0 else p_rate end,
          case when p_method in ('reducing_balance','flat') then p_tenure end,
          case when p_method in ('reducing_balance','flat') then p_first_due end,
          p_account, nullif(btrim(p_notes), ''));
  if p_method in ('reducing_balance','flat') then perform public.generate_debt_schedule(p_id); end if;
  if p_account is not null and coalesce(p_move_money, false) then
    perform private.begin_internal_op();
    perform private.write_debt_opening(p_id, p_txn_id);
    perform private.end_internal_op();
  end if;
  return p_id;
end $$;

create or replace function public.update_debt(
  p_id uuid, p_type text, p_name text, p_email text, p_principal numeric, p_start date, p_due date, p_method text,
  p_rate numeric, p_tenure int, p_first_due date, p_account uuid, p_notes text default null)
returns uuid language plpgsql set search_path = '' as $$
declare d record; v_terms_changed boolean; v_opening uuid;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into d from public.debts where id = p_id and user_id = auth.uid() and deleted_at is null for update;
  if d.id is null then raise exception using errcode = 'PM404', message = 'debt_not_found'; end if;
  perform private.check_debt_terms(p_name, d.currency_code, p_principal, p_start, p_due, p_method, p_rate, p_tenure, p_first_due, p_account);

  v_terms_changed := p_principal <> d.principal or p_start <> d.start_date or p_method <> d.interest_method
    or coalesce(case when p_method = 'none' then 0 else p_rate end, 0) <> d.annual_rate
    or (p_method in ('reducing_balance','flat') and (p_tenure is distinct from d.tenure_months::int or p_first_due is distinct from d.first_due_date))
    or p_account is distinct from d.linked_account_id;
  if v_terms_changed and exists (select 1 from public.debt_payments where debt_id = d.id and deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'debt_has_payments';
  end if;

  update public.debts set
    debt_type = case when p_type in ('personal','family','friend','bank_loan','employer_advance','other') then p_type else debt_type end,
    counterparty_name = btrim(p_name), counterparty_email = nullif(btrim(p_email), ''), notes = nullif(btrim(p_notes), ''),
    due_date = case when p_method in ('reducing_balance','flat') then null else p_due end,
    principal = p_principal, start_date = p_start, interest_method = p_method,
    annual_rate = case when p_method = 'none' then 0 else p_rate end,
    tenure_months = case when p_method in ('reducing_balance','flat') then p_tenure end,
    first_due_date = case when p_method in ('reducing_balance','flat') then p_first_due end,
    linked_account_id = p_account
  where id = d.id;

  if v_terms_changed then
    update public.debt_schedule set deleted_at = now() where debt_id = d.id and deleted_at is null;
    if p_method in ('reducing_balance','flat') then perform public.generate_debt_schedule(d.id); end if;
    -- Rebuild the opening entry (if one was made) for the new amount, date or account.
    select id into v_opening from public.transactions
     where debt_id = d.id and debt_payment_id is null and deleted_at is null limit 1;
    if v_opening is not null then
      perform private.begin_internal_op();
      update public.transactions set deleted_at = now() where debt_id = d.id and debt_payment_id is null and deleted_at is null;
      if p_account is not null then perform private.write_debt_opening(d.id, null); end if;
      perform private.end_internal_op();
    end if;
  elsif d.counterparty_name <> btrim(p_name) then
    perform private.begin_internal_op();
    update public.transactions
       set description = case when d.direction = 'borrowed' then 'Borrowed from ' else 'Lent to ' end || btrim(p_name)
     where debt_id = d.id and debt_payment_id is null and deleted_at is null;
    perform private.end_internal_op();
  end if;
  return d.id;
end $$;

create or replace function public.delete_debt(p_id uuid)
returns uuid language plpgsql set search_path = '' as $$
declare d record;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into d from public.debts where id = p_id and user_id = auth.uid() and deleted_at is null for update;
  if d.id is null then raise exception using errcode = 'PM404', message = 'debt_not_found'; end if;
  perform private.begin_internal_op();
  update public.transactions  set deleted_at = now() where debt_id = d.id and deleted_at is null;
  update public.debt_payments set deleted_at = now() where debt_id = d.id and deleted_at is null;
  update public.debt_charges  set deleted_at = now() where debt_id = d.id and deleted_at is null;
  update public.debt_schedule set deleted_at = now() where debt_id = d.id and deleted_at is null;
  update public.debts         set deleted_at = now() where id = d.id;
  perform private.end_internal_op();
  return d.id;
end $$;

create or replace function public.delete_debt_payment(p_id uuid)
returns uuid language plpgsql set search_path = '' as $$
declare p record;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into p from public.debt_payments where id = p_id and user_id = auth.uid() and deleted_at is null;
  if p.id is null then raise exception using errcode = 'PM404', message = 'debt_payment_not_found'; end if;
  perform 1 from public.debts where id = p.debt_id for update;
  perform private.begin_internal_op();
  update public.transactions  set deleted_at = now() where debt_payment_id = p.id and deleted_at is null;
  update public.debt_payments set deleted_at = now() where id = p.id;
  update public.debts set status = 'active', settled_at = null where id = p.debt_id and status = 'settled';
  perform private.end_internal_op();
  return p.debt_id;
end $$;

-- Correcting a payment = undo it and record the corrected one, in one step.
create or replace function public.update_debt_payment(
  p_id uuid, p_new_id uuid, p_amount numeric, p_payment_date date, p_account_id uuid default null,
  p_is_early_settlement boolean default false, p_notes text default null)
returns jsonb language plpgsql set search_path = '' as $$
declare v_debt uuid;
begin
  if exists (select 1 from public.debt_payments where id = p_new_id) then
    return jsonb_build_object('payment_id', p_new_id, 'replayed', true);
  end if;
  v_debt := public.delete_debt_payment(p_id);
  return public.record_debt_payment(p_new_id, v_debt, p_amount, p_payment_date, p_account_id, null, null, null,
                                    p_is_early_settlement, p_notes, gen_random_uuid(), gen_random_uuid(), gen_random_uuid());
end $$;

-- Charges cannot drop below what payments have already covered.
create or replace function private.check_debt_charges(p_debt uuid)
returns void language plpgsql stable set search_path = '' as $$
begin
  if coalesce((select sum(amount) from public.debt_charges where debt_id = p_debt and deleted_at is null), 0)
     < coalesce((select sum(charges_portion) from public.debt_payments where debt_id = p_debt and deleted_at is null), 0) then
    raise exception using errcode = 'PM409', message = 'debt_charge_paid';
  end if;
end $$;

create or replace function public.update_debt_charge(p_id uuid, p_amount numeric, p_date date, p_description text)
returns uuid language plpgsql set search_path = '' as $$
declare c record; v_places int;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select ch.*, d.currency_code into c from public.debt_charges ch join public.debts d on d.id = ch.debt_id
   where ch.id = p_id and ch.user_id = auth.uid() and ch.deleted_at is null;
  if c.id is null then raise exception using errcode = 'PM404', message = 'debt_charge_not_found'; end if;
  select minor_units into v_places from public.currencies where code = c.currency_code;
  if p_amount is null or p_amount <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if p_amount <> private.round_half_even(p_amount, v_places) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
  end if;
  update public.debt_charges set amount = p_amount, charge_date = coalesce(p_date, charge_date),
         description = left(nullif(btrim(p_description), ''), 200) where id = p_id;
  perform private.check_debt_charges(c.debt_id);
  return p_id;
end $$;

create or replace function public.delete_debt_charge(p_id uuid)
returns uuid language plpgsql set search_path = '' as $$
declare c record;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into c from public.debt_charges where id = p_id and user_id = auth.uid() and deleted_at is null;
  if c.id is null then raise exception using errcode = 'PM404', message = 'debt_charge_not_found'; end if;
  update public.debt_charges set deleted_at = now() where id = p_id;
  perform private.check_debt_charges(c.debt_id);
  return p_id;
end $$;

-- Edit a committee. Rounds already recorded must still fit the new members count.
create or replace function public.update_committee(
  p_id uuid, p_name text, p_installment numeric, p_members int, p_frequency text, p_start date, p_my_round int,
  p_organizer_name text default null, p_i_am_organizer boolean default false, p_notes text default null)
returns uuid language plpgsql set search_path = '' as $$
declare c record; v_places int;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  select * into c from public.committees where id = p_id and user_id = auth.uid() and deleted_at is null for update;
  if c.id is null then raise exception using errcode = 'PM404', message = 'committee_not_found'; end if;
  select minor_units into v_places from public.currencies where code = c.currency_code;
  if p_installment is null or p_installment <= 0 then raise exception using errcode = 'PM422', message = 'invalid_amount'; end if;
  if p_installment <> private.round_half_even(p_installment, v_places) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
  end if;
  if p_name is null or char_length(btrim(p_name)) not between 1 and 120 or p_start is null
     or p_frequency is null or p_frequency not in ('weekly','fortnightly','monthly')
     or p_members is null or p_members < 2 or p_members > 100 or p_my_round is null or p_my_round < 1 or p_my_round > p_members
     or p_members < coalesce((select max(round_no) from public.committee_payments where committee_id = c.id and deleted_at is null), 0) then
    raise exception using errcode = 'PM422', message = 'invalid_committee';
  end if;
  update public.committees set name = btrim(p_name), installment_amount = p_installment, members_count = p_members,
         frequency = p_frequency, start_date = p_start, my_payout_round = p_my_round,
         organizer_name = nullif(btrim(p_organizer_name), ''), i_am_organizer = coalesce(p_i_am_organizer, false),
         notes = nullif(btrim(p_notes), '')
   where id = c.id;
  update public.committee_payments set round_no = p_my_round where committee_id = c.id and kind = 'payout' and deleted_at is null;
  update public.accounts set name = left('Committee: ' || btrim(p_name), 80), opening_date = least(opening_date, p_start)
   where id = c.account_id;
  return c.id;
end $$;

revoke execute on function
  private.check_debt_terms(text, char, numeric, date, date, text, numeric, int, date, uuid),
  private.write_debt_opening(uuid, uuid),
  private.check_debt_charges(uuid)
from public, anon;
grant execute on function
  private.check_debt_terms(text, char, numeric, date, date, text, numeric, int, date, uuid),
  private.write_debt_opening(uuid, uuid),
  private.check_debt_charges(uuid)
to authenticated;

revoke execute on function
  public.create_debt(uuid, text, text, text, text, char, numeric, date, date, text, numeric, int, date, uuid, text, boolean, uuid),
  public.update_debt(uuid, text, text, text, numeric, date, date, text, numeric, int, date, uuid, text),
  public.delete_debt(uuid),
  public.delete_debt_payment(uuid),
  public.update_debt_payment(uuid, uuid, numeric, date, uuid, boolean, text),
  public.update_debt_charge(uuid, numeric, date, text),
  public.delete_debt_charge(uuid),
  public.update_committee(uuid, text, numeric, int, text, date, int, text, boolean, text)
from public, anon;
grant execute on function
  public.create_debt(uuid, text, text, text, text, char, numeric, date, date, text, numeric, int, date, uuid, text, boolean, uuid),
  public.update_debt(uuid, text, text, text, numeric, date, date, text, numeric, int, date, uuid, text),
  public.delete_debt(uuid),
  public.delete_debt_payment(uuid),
  public.update_debt_payment(uuid, uuid, numeric, date, uuid, boolean, text),
  public.update_debt_charge(uuid, numeric, date, text),
  public.delete_debt_charge(uuid),
  public.update_committee(uuid, text, numeric, int, text, date, int, text, boolean, text)
to authenticated;

notify pgrst, 'reload schema';
