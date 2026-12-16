-- ============================================================================
-- ProMoney Management — 2400 "Clear all data" (start fresh, keep the account).
--   * public.clear_my_data() erases the signed-in user's own money records:
--     accounts, transactions, transfers, budgets, cards, EMI plans, debts,
--     savings goals, emergency fund, bills, subscriptions, reminders,
--     committees, documents, insights and exports, with their audit history
--     and sync log. Categories go back to the defaults.
--   * Kept: the sign-in, profile, settings (currency, theme, notifications),
--     devices, and family groups with their shared expenses (other members'
--     data). A shared expense that pointed at one of the user's transactions
--     keeps its amount but loses the link.
--   * Onboarding starts again (the first account is created there), and
--     profiles.data_cleared_at records when it happened. sync_pull() returns it
--     so the user's other phones clear their copies too.
--   * Safe to run again.
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2400 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

-- Set only by clear_my_data(); clients cannot write it (profiles uses column grants).
alter table public.profiles add column if not exists data_cleared_at timestamptz;

create or replace function public.clear_my_data()
returns timestamptz language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := auth.uid();
  v_tables text[] := array[
    'transaction_tags', 'transaction_attachments', 'credit_card_transactions', 'card_installments',
    'card_installment_plans', 'card_statements', 'savings_contributions', 'emergency_funds',
    'debt_payments', 'debt_charges', 'debt_schedule', 'committee_payments', 'subscription_price_history',
    'recurring_instances', 'reminders', 'notification_log', 'bills', 'subscriptions', 'budget_history',
    'budget_categories', 'budgets', 'merchant_category_rules', 'transactions', 'transfers', 'debts',
    'committees', 'savings_goals', 'recurring_rules', 'credit_cards', 'accounts', 'merchants', 'tags',
    'categories', 'documents', 'ai_insights', 'user_data_exports', 'sync_queue', 'sync_conflicts'];
  v_left text[];
  v_failed text[];
  t text;
  v_pass int := 0;
  v_now timestamptz := now();
begin
  if v_uid is null then
    raise exception using errcode = '42501', message = 'not_authenticated';
  end if;
  perform 1 from public.profiles where id = v_uid for update;   -- one clear at a time per user
  if not found then
    raise exception using errcode = 'PM404', message = 'profile_not_found';
  end if;
  -- Trusted server-side clean-up: the "use the compound API" guards do not apply.
  perform set_config('promoney.internal_op', 'on', true);

  -- Family expenses stay for the other members; only the link to the user's own entry goes.
  update public.shared_expenses set source_transaction_id = null, updated_at = now()
   where created_by = v_uid and source_transaction_id is not null;

  -- Rows refer to each other (a payment to its debt, an entry to its account), so tables
  -- are emptied in dependency order; any table still held by a reference is retried.
  v_left := v_tables;
  while array_length(v_left, 1) > 0 loop
    v_pass := v_pass + 1;
    v_failed := '{}';
    foreach t in array v_left loop
      begin
        execute format('delete from public.%I where user_id = $1', t) using v_uid;
      exception when foreign_key_violation then
        v_failed := v_failed || t;
      end;
    end loop;
    if array_length(v_failed, 1) is null then exit; end if;
    if v_pass >= 6 then
      raise exception using errcode = 'PM409', message = 'clear_data_blocked', detail = array_to_string(v_failed, ',');
    end if;
    v_left := v_failed;
  end loop;

  -- Default categories, as for a new account.
  perform private.seed_default_categories(v_uid);

  update public.profiles
     set onboarding_completed_at = null, data_cleared_at = v_now, updated_at = now()
   where id = v_uid;

  -- The deletes above wrote audit rows holding the erased records; deferred sync triggers
  -- fire now so their log rows can be removed as well.
  set constraints all immediate;
  delete from public.audit_logs
   where user_id = v_uid and (table_name is null or table_name = any (v_tables));
  delete from public.sync_changes
   where scope_id = v_uid and table_name = any (v_tables)
     and not exists (select 1 from public.categories c where c.id = row_id);   -- keep the new default categories

  -- Receipt photos, documents and exports are kept under "<user id>/" (the avatar stays).
  -- The app removes them through the Storage API first; this catches any left over where
  -- the project still allows it.
  begin
    delete from storage.objects
     where bucket_id in ('receipts','documents','exports') and (storage.foldername(name))[1] = v_uid::text;
  exception when others then
    null;
  end;
  return v_now;
end $$;
revoke execute on function public.clear_my_data() from public, anon;
grant  execute on function public.clear_my_data() to authenticated;

-- sync_pull also reports when the user last cleared their data, so every phone can start fresh.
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
    'data_cleared_at', (select p.data_cleared_at from public.profiles p where p.id = auth.uid()),
    'server_time', now());
end $$;

notify pgrst, 'reload schema';
