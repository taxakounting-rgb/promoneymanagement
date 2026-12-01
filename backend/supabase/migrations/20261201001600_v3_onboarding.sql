-- ============================================================================
-- ProMoney Management — 1600 v3 onboarding + naming alignment
--   * public.complete_onboarding(): the 4-step wizard (currency → first account
--     → optional monthly budget → done) committed atomically in ONE call, used
--     identically by web, Android and iOS.
--   * public.subcategories: the brief's `subcategories` entity. Subcategories
--     are stored as categories with a parent_id (one tree, one RLS policy set);
--     this security-invoker view exposes them under the brief's name.
-- Runs after 1500_hardening, so it grants its own privileges.
-- ============================================================================

-- ---------------------------------------------------------------------------
-- Onboarding wizard commit
-- ---------------------------------------------------------------------------
-- SECURITY INVOKER: every write goes through the caller's RLS policies and
-- column grants, exactly as if the client had issued the statements itself.
-- Idempotent: once onboarding is complete, repeated calls (double-submit,
-- retry after a dropped response) create nothing and return the first result.
create or replace function public.complete_onboarding(
  p_default_currency char(3),
  p_account_name     text,
  p_account_type     public.account_type,
  p_opening_balance  numeric,
  p_monthly_budget   numeric default null
) returns jsonb
language plpgsql security invoker set search_path = '' as $$
declare
  v_uid     uuid := auth.uid();
  v_profile public.profiles%rowtype;
  v_minor   smallint;
  v_account uuid;
  v_budget  uuid;
  v_month   date;
begin
  if v_uid is null then
    raise exception using errcode = 'PM401', message = 'not_authenticated';
  end if;

  -- Serialises concurrent submits from two tabs/devices.
  select * into v_profile from public.profiles where id = v_uid for update;
  if not found then
    raise exception using errcode = 'PM404', message = 'profile_not_found';
  end if;

  if v_profile.onboarding_completed_at is not null then
    select a.id into v_account from public.accounts a
     where a.user_id = v_uid and a.deleted_at is null order by a.created_at limit 1;
    select b.id into v_budget from public.budgets b
     where b.user_id = v_uid and b.deleted_at is null order by b.created_at limit 1;
    return jsonb_build_object('already_completed', true, 'account_id', v_account, 'budget_id', v_budget,
                              'completed_at', v_profile.onboarding_completed_at);
  end if;

  -- Step 1: currency
  select c.minor_units into v_minor from public.currencies c where c.code = upper(p_default_currency);
  if v_minor is null then
    raise exception using errcode = 'PM422', message = 'unsupported_currency', detail = p_default_currency;
  end if;

  -- Step 2: first account (asset types only — cards and loans have their own flows)
  if p_account_type not in ('cash', 'bank_current', 'bank_savings', 'digital_wallet') then
    raise exception using errcode = 'PM422', message = 'onboarding_account_type_not_allowed';
  end if;
  if p_account_name is null or char_length(btrim(p_account_name)) not between 1 and 80 then
    raise exception using errcode = 'PM422', message = 'invalid_account_name';
  end if;
  if p_opening_balance is null or p_opening_balance < 0 then
    raise exception using errcode = 'PM422', message = 'invalid_amount';
  end if;
  if p_opening_balance <> private.round_half_even(p_opening_balance, v_minor) then
    raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
  end if;

  -- Step 3: optional monthly budget
  if p_monthly_budget is not null then
    if p_monthly_budget <= 0 then
      raise exception using errcode = 'PM422', message = 'invalid_amount';
    end if;
    if p_monthly_budget <> private.round_half_even(p_monthly_budget, v_minor) then
      raise exception using errcode = 'PM422', message = 'amount_precision_exceeded';
    end if;
  end if;

  update public.profiles
     set default_currency = upper(p_default_currency),
         onboarding_completed_at = now(),
         version = v_profile.version
   where id = v_uid;

  update public.user_settings s
     set reporting_currency = upper(p_default_currency),
         version = s.version
   where s.user_id = v_uid;

  insert into public.accounts (name, type, currency_code, opening_balance, opening_date)
  values (btrim(p_account_name), p_account_type, upper(p_default_currency), p_opening_balance,
          (now() at time zone v_profile.timezone)::date)
  returning id into v_account;

  if p_monthly_budget is not null then
    v_month := date_trunc('month', now() at time zone v_profile.timezone)::date;
    insert into public.budgets (name, period, start_date, currency_code, total_limit)
    values ('Monthly budget', 'monthly', v_month, upper(p_default_currency), p_monthly_budget)
    returning id into v_budget;
  end if;

  -- Audit: the profile, settings, account and budget writes above are each
  -- recorded by their tables' tg_90_audit triggers (audit_logs is not client-writable).

  return jsonb_build_object('already_completed', false, 'account_id', v_account, 'budget_id', v_budget,
                            'completed_at', now());
end $$;

revoke execute on function public.complete_onboarding(char, text, public.account_type, numeric, numeric) from public, anon;
grant  execute on function public.complete_onboarding(char, text, public.account_type, numeric, numeric) to authenticated;

-- ---------------------------------------------------------------------------
-- subcategories (view over the category tree)
-- ---------------------------------------------------------------------------
create or replace view public.subcategories
with (security_invoker = true, security_barrier = true) as
select c.id, c.user_id, c.parent_id as category_id, c.kind, c.name, c.system_key, c.icon, c.color,
       c.sort_order, c.archived_at, c.created_at, c.updated_at, c.deleted_at, c.version
  from public.categories c
 where c.parent_id is not null;

comment on view public.subcategories is
  'Subcategories = categories with a parent. Write through public.categories (parent_id); this view is read-only.';

revoke all on public.subcategories from anon, authenticated, public;
grant select on public.subcategories to authenticated;

-- ---------------------------------------------------------------------------
-- Optional email verification (never a gate)
-- ---------------------------------------------------------------------------
-- With direct signup Supabase Auth auto-confirms the address, so "confirmed"
-- proves nothing. The apps show a dismissible banner; tapping it emails a
-- sign-in link (Supabase OTP/magic link). When the user returns through that
-- link (or signs in with Google/Apple, which verify addresses), the session's
-- `amr` claim records the method, and this function stamps email_verified_at.
-- Clients cannot write the column directly (not in the profiles column grant).
alter table public.profiles add column if not exists email_verified_at timestamptz;

create or replace function public.mark_email_verified()
returns timestamptz
language plpgsql security definer set search_path = '' as $$
declare
  v_uid  uuid := auth.uid();
  v_amr  jsonb := coalesce(auth.jwt() -> 'amr', '[]'::jsonb);
  v_ok   boolean;
  v_when timestamptz;
begin
  if v_uid is null then
    raise exception using errcode = 'PM401', message = 'not_authenticated';
  end if;
  select exists (
    select 1 from jsonb_array_elements(v_amr) e
     where e ->> 'method' in ('otp', 'magiclink', 'oauth', 'email/signup')
       and to_timestamp((e ->> 'timestamp')::double precision) > now() - interval '15 minutes'
  ) into v_ok;
  if not v_ok then
    raise exception using errcode = 'PM403', message = 'email_link_session_required';
  end if;
  update public.profiles set email_verified_at = coalesce(email_verified_at, now()), version = version
   where id = v_uid
  returning email_verified_at into v_when;
  return v_when;
end $$;

revoke execute on function public.mark_email_verified() from public, anon;
grant  execute on function public.mark_email_verified() to authenticated;
