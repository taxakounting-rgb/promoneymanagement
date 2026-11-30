-- ============================================================================
-- ProMoney Management — 1500 privilege hardening (run last)
-- RLS is the primary control; these grants are defence in depth.
-- ============================================================================

-- anon (signed-out) gets nothing except public reference data.
revoke all on all tables in schema public from anon;
grant select on public.currencies, public.app_config to anon;

-- TRUNCATE/REFERENCES/TRIGGER bypass or sidestep RLS: never needed by clients.
revoke truncate, references, trigger on all tables in schema public from authenticated, anon;

-- No client hard-deletes anywhere: deletions are soft (deleted_at) so they sync
-- as tombstones and financial history is preserved.
revoke delete on all tables in schema public from authenticated;

-- Server-only writers.
revoke insert, update on public.audit_logs, public.sync_changes, public.sync_queue,
                         public.exchange_rates, public.currencies, public.app_config,
                         public.webhook_deliveries, public.user_sessions,
                         public.credit_card_transactions, public.budget_history,
                         public.subscription_price_history
  from authenticated;

-- Functions: nothing executable by anon / PUBLIC unless granted here.
revoke execute on all functions in schema public  from public, anon;
revoke execute on all functions in schema private from public, anon;
grant execute on function
  public.fx_rate(char, char, date, int),
  public.request_account_deletion(),
  public.cancel_account_deletion(),
  public.create_household_invitation(uuid, text, public.household_role),
  public.accept_household_invitation(text),
  public.cash_flow_summary(date, date),
  public.net_worth(char, date),
  public.create_transfer(uuid, uuid, uuid, numeric, date, numeric, public.transfer_purpose, text, numeric, uuid, uuid, uuid, text),
  public.delete_transfer(uuid, int),
  public.record_debt_payment(uuid, uuid, numeric, date, uuid, numeric, numeric, numeric, boolean, text, uuid, uuid, uuid),
  public.generate_debt_schedule(uuid),
  public.sync_pull(bigint, int, uuid)
to authenticated;

-- Helpers evaluated inside RLS policies / invoker functions / triggers.
grant execute on all functions in schema private to authenticated;
-- ...except maintenance routines.
revoke execute on function private.purge_expired_data() from authenticated;
revoke execute on function private.seed_default_categories(uuid) from authenticated;

grant select on public.account_balances, public.credit_card_summary, public.debt_balances to authenticated;
revoke all on public.account_balances, public.credit_card_summary, public.debt_balances from anon;
