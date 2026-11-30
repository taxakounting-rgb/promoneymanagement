-- ============================================================================
-- ProMoney Management — 1200 finance engine
-- Server-side implementation of shared/financial-specs/calculation-spec.md.
-- Every function here has a twin in shared/financial-specs/reference (TS) and
-- both are checked against shared/financial-specs/vectors/*.json.
-- ============================================================================

-- §7 Amortisation (reducing balance EMI or flat markup). Exact arithmetic:
-- the annual rate (max 4 dp) is scaled to an integer so (1+r)^n is computed
-- with exact integer powers; the only rounding is half-even to p_places.
create or replace function private.amortization_schedule(
  p_principal numeric, p_annual_rate numeric, p_months int, p_first_due date,
  p_places int, p_method text default 'reducing_balance')
returns table (seq_no int, due_date date, opening_balance numeric, installment numeric,
               interest numeric, principal numeric, closing_balance numeric)
language plpgsql immutable set search_path = '' as $$
declare
  r4   numeric := p_annual_rate * 10000;        -- rate in 1/10000 of a percent
  base numeric := 12000000;                     -- 1200 (months*percent) * 10000
  a numeric := 1; b numeric := 1;
  v_emi numeric; v_bal numeric := p_principal; v_int numeric; v_prin numeric;
  v_markup numeric; v_markup_each numeric; v_prin_each numeric; v_markup_left numeric;
  i int;
begin
  if p_months < 1 or p_principal <= 0 or p_annual_rate < 0 then
    raise exception using errcode = 'PM422', message = 'invalid_amortization_input';
  end if;
  if r4 <> trunc(r4) then
    raise exception using errcode = 'PM422', message = 'rate_precision_exceeded', detail = 'max 4 decimal places';
  end if;

  if p_method = 'flat' then
    v_markup      := private.div_round_half_even(p_principal * p_annual_rate * p_months, 1200, p_places);
    v_markup_each := private.div_round_half_even(v_markup, p_months, p_places);
    v_prin_each   := private.div_round_half_even(p_principal, p_months, p_places);
    v_markup_left := v_markup;
    for i in 1..p_months loop
      if i = p_months then v_prin := v_bal; v_int := v_markup_left;
      else v_prin := v_prin_each; v_int := v_markup_each; end if;
      seq_no := i; due_date := private.add_months_clamped(p_first_due, i - 1);
      opening_balance := v_bal; interest := v_int; principal := v_prin;
      installment := v_prin + v_int; closing_balance := v_bal - v_prin;
      return next;
      v_bal := v_bal - v_prin; v_markup_left := v_markup_left - v_int;
    end loop;
    return;
  elsif p_method <> 'reducing_balance' then
    raise exception using errcode = 'PM422', message = 'unknown_amortization_method';
  end if;

  if r4 = 0 then
    v_emi := private.div_round_half_even(p_principal, p_months, p_places);
  else
    for i in 1..p_months loop a := a * (base + r4); b := b * base; end loop;
    v_emi := private.div_round_half_even(p_principal * r4 * a, base * (a - b), p_places);
  end if;

  for i in 1..p_months loop
    v_int := private.div_round_half_even(v_bal * r4, base, p_places);
    if i = p_months then v_prin := v_bal;
    else v_prin := least(v_emi - v_int, v_bal); end if;
    seq_no := i; due_date := private.add_months_clamped(p_first_due, i - 1);
    opening_balance := v_bal; interest := v_int; principal := v_prin;
    installment := v_prin + v_int; closing_balance := v_bal - v_prin;
    return next;
    v_bal := v_bal - v_prin;
  end loop;
end $$;

-- §6.3 Simple interest, Actual/365 fixed, accrued on outstanding principal
-- between principal-changing events; one exact rounding at the end.
create or replace function private.simple_interest_accrued(p_debt uuid, p_as_of date)
returns numeric language plpgsql stable set search_path = '' as $$
declare
  d record; p record; v_bal numeric; v_from date; v_num numeric := 0; v_places int;
begin
  select dt.principal, dt.start_date, dt.annual_rate, dt.currency_code into d
    from public.debts dt where dt.id = p_debt;
  if d is null or d.annual_rate = 0 or p_as_of <= d.start_date then return 0; end if;
  select minor_units into v_places from public.currencies where code = d.currency_code;
  v_bal := d.principal; v_from := d.start_date;
  for p in select payment_date, principal_portion from public.debt_payments
            where debt_id = p_debt and deleted_at is null and payment_date <= p_as_of
            order by payment_date, created_at loop
    if p.payment_date > v_from then
      v_num := v_num + v_bal * d.annual_rate * (p.payment_date - v_from);
      v_from := p.payment_date;
    end if;
    v_bal := v_bal - p.principal_portion;
  end loop;
  v_num := v_num + v_bal * d.annual_rate * (p_as_of - v_from);
  return private.div_round_half_even(v_num, 36500, v_places);   -- rate% /100 * days/365
end $$;

-- Interest owed to date (before payments) for any interest method.
create or replace function private.debt_interest_to_date(p_debt uuid, p_as_of date)
returns numeric language sql stable set search_path = '' as $$
  select case d.interest_method
           when 'none'   then 0::numeric
           when 'simple' then private.simple_interest_accrued(d.id, p_as_of)
           else coalesce((select sum(s.interest_due) from public.debt_schedule s
                           where s.debt_id = d.id and s.deleted_at is null and s.due_date <= p_as_of), 0)
         end
    from public.debts d where d.id = p_debt
$$;

-- ---------------------------------------------------------------------------
-- Views (security_invoker: the caller's RLS applies)
-- ---------------------------------------------------------------------------

-- §3.1 Account balance = opening + Σ signed posted transactions dated on/after
-- the opening date (earlier rows are history already inside the opening balance).
create view public.account_balances with (security_invoker = true) as
select a.id as account_id, a.user_id, a.name, a.type, a.currency_code, a.is_liability,
       a.include_in_net_worth, a.archived_at,
       a.opening_balance
         + coalesce(sum(t.signed_amount) filter (where t.status = 'posted'), 0) as balance,
       coalesce(sum(t.account_amount) filter (where t.status = 'pending' and t.signed_amount < 0), 0) as pending_outflows,
       max(t.txn_date) as last_txn_date
  from public.accounts a
  left join public.transactions t
         on t.account_id = a.id and t.deleted_at is null and t.txn_date >= a.opening_date
 where a.deleted_at is null
 group by a.id;

-- §4 Credit card position.
create view public.credit_card_summary with (security_invoker = true) as
select cc.id as card_id, cc.user_id, cc.account_id, cc.bank_name, cc.card_name, cc.last4,
       ab.currency_code, cc.credit_limit,
       greatest(-ab.balance, 0) as outstanding,
       greatest(ab.balance, 0)  as credit_balance,
       ab.pending_outflows      as pending_charges,
       cc.credit_limit - greatest(-ab.balance, 0)
         - case when cc.include_pending_in_available then ab.pending_outflows else 0 end as available_credit,
       case when cc.credit_limit > 0
            then round(greatest(-ab.balance, 0) * 100 / cc.credit_limit, 2) end as utilization_pct
  from public.credit_cards cc
  join public.account_balances ab on ab.account_id = cc.account_id
 where cc.deleted_at is null;

-- §6 Debt position.
create view public.debt_balances with (security_invoker = true) as
select d.id as debt_id, d.user_id, d.direction, d.counterparty_name, d.currency_code, d.principal,
       d.principal - coalesce(p.principal_paid, 0)                                   as principal_outstanding,
       private.debt_interest_to_date(d.id, current_date)                             as interest_to_date,
       coalesce(p.interest_paid, 0)                                                  as interest_paid,
       greatest(private.debt_interest_to_date(d.id, current_date) - coalesce(p.interest_paid, 0), 0) as interest_outstanding,
       coalesce(c.charges_total, 0) - coalesce(p.charges_paid, 0)                    as charges_outstanding,
       (d.principal - coalesce(p.principal_paid, 0))
         + greatest(private.debt_interest_to_date(d.id, current_date) - coalesce(p.interest_paid, 0), 0)
         + coalesce(c.charges_total, 0) - coalesce(p.charges_paid, 0)                as total_outstanding,
       d.status
  from public.debts d
  left join lateral (select sum(principal_portion) principal_paid, sum(interest_portion) interest_paid,
                            sum(charges_portion) charges_paid
                       from public.debt_payments where debt_id = d.id and deleted_at is null) p on true
  left join lateral (select sum(amount) charges_total from public.debt_charges
                      where debt_id = d.id and deleted_at is null) c on true
 where d.deleted_at is null;

-- ---------------------------------------------------------------------------
-- Reporting functions (security invoker)
-- ---------------------------------------------------------------------------

-- §3.2 Cash flow. Transfers, adjustments and debt principal are excluded.
-- Refunds reduce expenses. Grouped by account currency (no conversion here).
create or replace function public.cash_flow_summary(p_from date, p_to date)
returns table (currency_code char(3), income numeric, expenses numeric, refunds numeric,
               net_expenses numeric, net_cash_flow numeric)
language sql stable set search_path = '' as $$
  select a.currency_code,
         coalesce(sum(t.account_amount) filter (where t.kind = 'income'), 0),
         coalesce(sum(t.account_amount) filter (where t.kind = 'expense'), 0),
         coalesce(sum(t.account_amount) filter (where t.kind = 'refund'), 0),
         coalesce(sum(t.account_amount) filter (where t.kind = 'expense'), 0)
           - coalesce(sum(t.account_amount) filter (where t.kind = 'refund'), 0),
         coalesce(sum(t.account_amount) filter (where t.kind = 'income'), 0)
           - coalesce(sum(t.account_amount) filter (where t.kind = 'expense'), 0)
           + coalesce(sum(t.account_amount) filter (where t.kind = 'refund'), 0)
    from public.transactions t
    join public.accounts a on a.id = t.account_id
   where t.user_id = auth.uid() and t.deleted_at is null and t.status = 'posted'
     and t.txn_date between p_from and p_to
     and t.kind in ('income','expense','refund')
   group by a.currency_code
$$;

-- §3.3 Net worth in a reporting currency as of a date. Each component is
-- converted with the historical rate for p_as_of and rounded half-even to the
-- reporting currency; components without a known rate are listed, not guessed.
create or replace function public.net_worth(p_currency char(3), p_as_of date default current_date)
returns table (assets numeric, liabilities numeric, net_worth numeric, missing_rates text[], stale_rates boolean)
language plpgsql stable set search_path = '' as $$
declare
  v_places int; r record; fx record;
  v_assets numeric := 0; v_liab numeric := 0; v_missing text[] := '{}'; v_stale boolean := false; v_conv numeric;
begin
  select minor_units into v_places from public.currencies where code = p_currency;
  for r in
    -- accounts
    select a.currency_code as cur,
           a.opening_balance + coalesce(sum(t.signed_amount), 0) as amt
      from public.accounts a
      left join public.transactions t on t.account_id = a.id and t.deleted_at is null
            and t.status = 'posted' and t.txn_date >= a.opening_date and t.txn_date <= p_as_of
     where a.user_id = auth.uid() and a.deleted_at is null and a.include_in_net_worth
     group by a.id
    union all
    -- personal debts: lent = receivable (+), borrowed = payable (-)
    select d.currency_code,
           case when d.direction = 'lent' then 1 else -1 end
             * (d.principal - coalesce((select sum(principal_portion) from public.debt_payments
                                         where debt_id = d.id and deleted_at is null and payment_date <= p_as_of), 0))
      from public.debts d
     where d.user_id = auth.uid() and d.deleted_at is null and d.status = 'active'
  loop
    select * into fx from public.fx_rate(r.cur, p_currency, p_as_of);
    if fx.rate is null then
      v_missing := array_append(v_missing, r.cur::text);
      continue;
    end if;
    v_stale := v_stale or fx.is_stale;
    v_conv := private.round_half_even(r.amt * fx.rate, v_places);
    if v_conv >= 0 then v_assets := v_assets + v_conv; else v_liab := v_liab - v_conv; end if;
  end loop;
  return query select v_assets, v_liab, v_assets - v_liab,
                      (select array_agg(distinct m) from unnest(v_missing) m), v_stale;
end $$;

-- ---------------------------------------------------------------------------
-- Compound-operation RPCs (security invoker; RLS applies). Client supplies all
-- ids so offline-created rows keep their identity; replays are no-ops.
-- ---------------------------------------------------------------------------

-- Transfer between own accounts. purpose 'card_payment' = paying a credit card
-- bill: reduces bank balance and card outstanding, creates NO expense.
create or replace function public.create_transfer(
  p_id uuid, p_from_account uuid, p_to_account uuid, p_from_amount numeric, p_date date,
  p_to_amount numeric default null, p_purpose public.transfer_purpose default 'transfer',
  p_description text default null, p_fee_amount numeric default 0,
  p_out_txn_id uuid default null, p_in_txn_id uuid default null, p_fee_txn_id uuid default null,
  p_notes text default null)
returns jsonb language plpgsql set search_path = '' as $$
declare
  f record; t record; v_to numeric; v_out uuid; v_in uuid; v_fee uuid; v_fee_cat uuid;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.transfers where id = p_id) then
    return jsonb_build_object('transfer_id', p_id, 'replayed', true);
  end if;

  select id, type, currency_code into f from public.accounts where id = p_from_account and user_id = auth.uid() and deleted_at is null;
  select id, type, currency_code into t from public.accounts where id = p_to_account   and user_id = auth.uid() and deleted_at is null;
  if f.id is null or t.id is null then raise exception using errcode = 'PM404', message = 'account_not_found'; end if;

  if f.currency_code = t.currency_code then
    v_to := coalesce(p_to_amount, p_from_amount);
    if v_to <> p_from_amount then
      raise exception using errcode = 'PM422', message = 'same_currency_amount_mismatch';
    end if;
  else
    if p_to_amount is null then raise exception using errcode = 'PM422', message = 'fx_to_amount_required'; end if;
    v_to := p_to_amount;
  end if;
  if p_purpose = 'card_payment' and t.type <> 'credit_card' then
    raise exception using errcode = 'PM422', message = 'card_payment_target_not_card';
  end if;

  v_out := coalesce(p_out_txn_id, gen_random_uuid());
  v_in  := coalesce(p_in_txn_id,  gen_random_uuid());

  perform private.begin_internal_op();
  insert into public.transfers (id, user_id, from_account_id, to_account_id, from_amount, to_amount, fx_rate,
                                fee_amount, purpose, transfer_date, description, notes)
  values (p_id, auth.uid(), p_from_account, p_to_account, p_from_amount, v_to,
          case when f.currency_code <> t.currency_code then round(v_to / p_from_amount, 10) end,
          coalesce(p_fee_amount, 0), p_purpose, p_date, p_description, p_notes);
  insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date, description, transfer_id)
  values (v_out, auth.uid(), p_from_account, 'transfer_out', p_from_amount, f.currency_code, p_from_amount, p_date, p_description, p_id);
  insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date, description, transfer_id)
  values (v_in, auth.uid(), p_to_account, 'transfer_in', v_to, t.currency_code, v_to, p_date, p_description, p_id);
  if coalesce(p_fee_amount, 0) > 0 then
    select id into v_fee_cat from public.categories where user_id = auth.uid() and system_key = 'expense.financial.bank_fees';
    v_fee := coalesce(p_fee_txn_id, gen_random_uuid());
    insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date,
                                     description, category_id, transfer_id)
    values (v_fee, auth.uid(), p_from_account, 'expense', p_fee_amount, f.currency_code, p_fee_amount, p_date,
            coalesce(p_description, 'Transfer fee'), v_fee_cat, p_id);
  end if;
  perform private.end_internal_op();

  return jsonb_build_object('transfer_id', p_id, 'out_transaction_id', v_out, 'in_transaction_id', v_in,
                            'fee_transaction_id', v_fee, 'replayed', false);
end $$;

create or replace function public.delete_transfer(p_id uuid, p_version int)
returns void language plpgsql set search_path = '' as $$
begin
  perform private.begin_internal_op();
  update public.transfers set deleted_at = now(), version = p_version
   where id = p_id and user_id = auth.uid() and deleted_at is null;
  if not found then
    perform private.end_internal_op();
    raise exception using errcode = 'PM404', message = 'transfer_not_found';
  end if;
  update public.transactions set deleted_at = now()
   where transfer_id = p_id and user_id = auth.uid() and deleted_at is null;
  perform private.end_internal_op();
end $$;

-- Debt repayment / collection with interest-first (default) or principal-first
-- allocation (calculation-spec §6.4). Portions may be supplied explicitly.
create or replace function public.record_debt_payment(
  p_payment_id uuid, p_debt_id uuid, p_amount numeric, p_payment_date date,
  p_account_id uuid default null,
  p_principal numeric default null, p_interest numeric default null, p_charges numeric default null,
  p_is_early_settlement boolean default false, p_notes text default null,
  p_principal_txn_id uuid default null, p_interest_txn_id uuid default null, p_charges_txn_id uuid default null)
returns jsonb language plpgsql set search_path = '' as $$
declare
  d record; a record; v_paid record; v_places int;
  v_prin_out numeric; v_int_out numeric; v_chg_out numeric; v_rest numeric;
  v_p numeric; v_i numeric; v_c numeric; v_cat uuid; v_cat_key text;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if exists (select 1 from public.debt_payments where id = p_payment_id) then
    return jsonb_build_object('payment_id', p_payment_id, 'replayed', true);
  end if;

  select * into d from public.debts where id = p_debt_id and user_id = auth.uid() and deleted_at is null for update;
  if d.id is null then raise exception using errcode = 'PM404', message = 'debt_not_found'; end if;
  if d.status <> 'active' then raise exception using errcode = 'PM409', message = 'debt_not_active'; end if;
  select minor_units into v_places from public.currencies where code = d.currency_code;
  if p_amount <= 0 or p_amount <> private.round_half_even(p_amount, v_places) then
    raise exception using errcode = 'PM422', message = 'invalid_amount';
  end if;

  select coalesce(sum(principal_portion), 0) pp, coalesce(sum(interest_portion), 0) ip, coalesce(sum(charges_portion), 0) cp
    into v_paid from public.debt_payments where debt_id = d.id and deleted_at is null;
  v_prin_out := d.principal - v_paid.pp;
  v_int_out  := greatest(private.debt_interest_to_date(d.id, p_payment_date) - v_paid.ip, 0);
  v_chg_out  := coalesce((select sum(amount) from public.debt_charges where debt_id = d.id and deleted_at is null), 0) - v_paid.cp;

  if p_principal is null and p_interest is null and p_charges is null then
    v_rest := p_amount;
    if d.allocation_order = 'interest_first' then
      v_c := least(v_rest, v_chg_out);  v_rest := v_rest - v_c;
      v_i := least(v_rest, v_int_out);  v_rest := v_rest - v_i;
      v_p := least(v_rest, v_prin_out); v_rest := v_rest - v_p;
    else
      v_p := least(v_rest, v_prin_out); v_rest := v_rest - v_p;
      v_i := least(v_rest, v_int_out);  v_rest := v_rest - v_i;
      v_c := least(v_rest, v_chg_out);  v_rest := v_rest - v_c;
    end if;
    if v_rest > 0 then
      raise exception using errcode = 'PM422', message = 'payment_exceeds_outstanding',
        detail = format('excess=%s', v_rest);
    end if;
  else
    v_p := coalesce(p_principal, 0); v_i := coalesce(p_interest, 0); v_c := coalesce(p_charges, 0);
    if v_p + v_i + v_c <> p_amount then
      raise exception using errcode = 'PM422', message = 'portions_do_not_sum_to_amount';
    end if;
    if v_p > v_prin_out then
      raise exception using errcode = 'PM422', message = 'principal_exceeds_outstanding';
    end if;
  end if;

  if p_account_id is not null then
    select id, currency_code into a from public.accounts
     where id = p_account_id and user_id = auth.uid() and deleted_at is null;
    if a.id is null then raise exception using errcode = 'PM404', message = 'account_not_found'; end if;
    if a.currency_code <> d.currency_code then
      raise exception using errcode = 'PM422', message = 'debt_account_currency_mismatch';
    end if;
  end if;

  perform private.begin_internal_op();
  insert into public.debt_payments (id, user_id, debt_id, payment_date, amount, principal_portion, interest_portion,
                                    charges_portion, account_id, is_early_settlement, notes)
  values (p_payment_id, auth.uid(), d.id, p_payment_date, p_amount, v_p, v_i, v_c, p_account_id, p_is_early_settlement, p_notes);

  if p_account_id is not null then
    if v_p > 0 then
      insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date,
                                       description, debt_id, debt_payment_id)
      values (coalesce(p_principal_txn_id, gen_random_uuid()), auth.uid(), p_account_id,
              case when d.direction = 'borrowed' then 'debt_out' else 'debt_in' end::public.txn_kind,
              v_p, d.currency_code, v_p, p_payment_date,
              format('%s principal — %s', case when d.direction = 'borrowed' then 'Loan repayment' else 'Loan collection' end,
                     d.counterparty_name), d.id, p_payment_id);
    end if;
    if v_i + v_c > 0 then
      v_cat_key := case when d.direction = 'borrowed' then 'expense.financial.loan_interest' else 'income.interest' end;
      select id into v_cat from public.categories where user_id = auth.uid() and system_key = v_cat_key;
    end if;
    if v_i > 0 then
      insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date,
                                       description, category_id, debt_id, debt_payment_id)
      values (coalesce(p_interest_txn_id, gen_random_uuid()), auth.uid(), p_account_id,
              case when d.direction = 'borrowed' then 'expense' else 'income' end::public.txn_kind,
              v_i, d.currency_code, v_i, p_payment_date, format('Interest — %s', d.counterparty_name), v_cat, d.id, p_payment_id);
    end if;
    if v_c > 0 then
      insert into public.transactions (id, user_id, account_id, kind, amount, currency_code, account_amount, txn_date,
                                       description, category_id, debt_id, debt_payment_id)
      values (coalesce(p_charges_txn_id, gen_random_uuid()), auth.uid(), p_account_id,
              case when d.direction = 'borrowed' then 'expense' else 'income' end::public.txn_kind,
              v_c, d.currency_code, v_c, p_payment_date, format('Charges — %s', d.counterparty_name), v_cat, d.id, p_payment_id);
    end if;
  end if;

  if v_prin_out - v_p = 0 and v_int_out - v_i <= 0 and v_chg_out - v_c <= 0 then
    update public.debts set status = 'settled', settled_at = now() where id = d.id;
  end if;
  perform private.end_internal_op();

  return jsonb_build_object('payment_id', p_payment_id, 'principal_portion', v_p, 'interest_portion', v_i,
                            'charges_portion', v_c, 'principal_outstanding', v_prin_out - v_p, 'replayed', false);
end $$;

-- Generates the installment schedule for reducing_balance / flat debts.
create or replace function public.generate_debt_schedule(p_debt_id uuid)
returns int language plpgsql set search_path = '' as $$
declare d record; v_places int; v_n int;
begin
  select * into d from public.debts where id = p_debt_id and user_id = auth.uid() and deleted_at is null for update;
  if d.id is null then raise exception using errcode = 'PM404', message = 'debt_not_found'; end if;
  if d.interest_method not in ('reducing_balance','flat') then
    raise exception using errcode = 'PM422', message = 'debt_has_no_schedule';
  end if;
  if exists (select 1 from public.debt_payments where debt_id = d.id and deleted_at is null) then
    raise exception using errcode = 'PM409', message = 'debt_has_payments';
  end if;
  select minor_units into v_places from public.currencies where code = d.currency_code;
  update public.debt_schedule set deleted_at = now() where debt_id = d.id and deleted_at is null;
  insert into public.debt_schedule (user_id, debt_id, seq_no, due_date, principal_due, interest_due)
  select auth.uid(), d.id, s.seq_no, s.due_date, s.principal, s.interest
    from private.amortization_schedule(d.principal, d.annual_rate, d.tenure_months, d.first_due_date,
                                       v_places, d.interest_method) s;
  get diagnostics v_n = row_count;
  return v_n;
end $$;

-- ---------------------------------------------------------------------------
-- Sync pull (docs/architecture/offline-sync-design.md §4). One cursor per
-- scope: the user's own scope (p_scope null) or a household id.
-- ---------------------------------------------------------------------------
create or replace function public.sync_pull(p_cursor bigint default 0, p_limit int default 500, p_scope uuid default null)
returns jsonb language plpgsql stable set search_path = '' as $$
declare
  v_scope uuid := coalesce(p_scope, auth.uid());
  r record; v_row jsonb; v_rows jsonb := '[]'::jsonb; v_next bigint := p_cursor; v_n int := 0;
begin
  if auth.uid() is null then raise exception using errcode = 'PM401', message = 'not_authenticated'; end if;
  if v_scope <> auth.uid() and not private.is_household_member(v_scope) then
    raise exception using errcode = 'PM403', message = 'scope_not_accessible';
  end if;
  p_limit := least(greatest(p_limit, 1), 1000);
  for r in select c.table_name, c.row_id, c.seq from public.sync_changes c
            where c.scope_id = v_scope and c.seq > p_cursor
            order by c.seq limit p_limit + 1 loop
    v_n := v_n + 1;
    exit when v_n > p_limit;
    execute format('select to_jsonb(t) from public.%I t where t.id = $1', r.table_name) into v_row using r.row_id;
    if v_row is not null then
      v_rows := v_rows || jsonb_build_array(jsonb_build_object('table', r.table_name, 'seq', r.seq, 'row', v_row));
    end if;
    v_next := r.seq;
  end loop;
  return jsonb_build_object(
    'scope', v_scope, 'changes', v_rows, 'next_cursor', v_next, 'has_more', v_n > p_limit,
    'households', coalesce((select jsonb_agg(h) from private.my_household_ids() h), '[]'::jsonb),
    'server_time', now());
end $$;
