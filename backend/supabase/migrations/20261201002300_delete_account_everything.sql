-- ============================================================================
-- ProMoney Management — 2300 deleting an account erases everything.
--   * private.erase_user() does the whole erase: households are handed on or
--     removed (as before), personal rows go through the cascade, and then the
--     rows the cascade cannot reach are removed too: the user's audit history
--     (which holds copies of their records), their sync change log and join-code
--     attempts. In other members' household history the user's id is cleared.
--   * public.delete_account_now() erases the signed-in user at once.
--   * The 30-day "Delete account" now really happens: private.purge_expired_data()
--     (run daily where scheduled jobs are set up) erases accounts whose date has
--     passed, and public.process_due_account_deletions() lets the app trigger it
--     for a user who signs in after their date.
--   * Owners may now delete their own files in the receipts, documents, avatars
--     and exports buckets (paths start with their user id), so the app removes
--     them before erasing the account.
--   * Safe to run again.
-- ============================================================================

create or replace function public.app_schema_version()
returns int language sql immutable set search_path = '' as $$ select 2300 $$;
revoke execute on function public.app_schema_version() from public, anon;
grant  execute on function public.app_schema_version() to authenticated;

create or replace function private.erase_user(p_uid uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := p_uid;
  h record;
  s record;
  v_admin uuid;
begin
  if v_uid is null then
    raise exception using errcode = '42501', message = 'not_authenticated';
  end if;
  -- Server-side clean-up: household guards (admin-only changes) do not apply here.
  perform set_config('promoney.internal_op', 'on', true);

  -- Shared expenses the user created or paid go with the account.
  delete from public.shared_expenses where created_by = v_uid or paid_by = v_uid;

  -- The user's share in other members' expenses moves to the payer, so every
  -- expense still adds up. If the payer has left the household, the share is dropped.
  for s in select a.id, a.share_amount, e.id as expense_id, e.household_id, e.paid_by
             from public.shared_expense_splits a
             join public.shared_expenses e on e.id = a.shared_expense_id
            where a.user_id = v_uid loop
    delete from public.shared_expense_splits where id = s.id;
    begin
      update public.shared_expense_splits
         set share_amount = share_amount + s.share_amount, updated_at = now()
       where shared_expense_id = s.expense_id and user_id = s.paid_by and deleted_at is null;
      if not found then
        insert into public.shared_expense_splits (household_id, shared_expense_id, user_id, share_amount)
        values (s.household_id, s.expense_id, s.paid_by, s.share_amount);
      end if;
    exception when others then
      null;
    end;
  end loop;

  -- Invitations the user sent are withdrawn; other references become anonymous.
  delete from public.household_invitations where invited_by = v_uid;
  update public.household_invitations set accepted_by = null where accepted_by = v_uid;
  update public.household_members     set invited_by  = null where invited_by  = v_uid;

  -- Households the user created or belongs to: keep them for the people who stay
  -- (making the longest-standing member admin if the user was the only admin),
  -- or delete them when nobody else is left.
  for h in select x.id, x.created_by from public.households x
            where x.created_by = v_uid
               or x.id in (select household_id from public.household_members
                            where user_id = v_uid and status = 'active' and deleted_at is null) loop
    select m.user_id into v_admin
      from public.household_members m
     where m.household_id = h.id and m.user_id <> v_uid and m.status = 'active' and m.deleted_at is null
     order by (m.role = 'admin') desc, m.joined_at
     limit 1;
    if v_admin is null then
      delete from public.households where id = h.id;
    else
      update public.household_members set role = 'admin', updated_at = now()
       where household_id = h.id and user_id = v_admin and role <> 'admin';
      if h.created_by = v_uid then
        update public.households set created_by = v_admin, updated_at = now() where id = h.id;
      end if;
      update public.shared_budgets set created_by = v_admin, updated_at = now()
       where household_id = h.id and created_by = v_uid;
    end if;
  end loop;
  delete from public.shared_budgets where created_by = v_uid;

  -- Everything personal cascades from the auth user (profiles -> every user-owned table).
  delete from auth.users where id = v_uid;

  -- What the cascade does not reach. The cascade itself writes audit rows (the deleted
  -- records' contents), and sync log rows are written by deferred triggers, so fire
  -- those now and clean up after them.
  set constraints all immediate;
  delete from public.audit_logs where user_id = v_uid;
  update public.audit_logs set actor_id = null where actor_id = v_uid;   -- other members' history stays, without the name
  delete from public.sync_changes where scope_id = v_uid;
  delete from private.household_join_attempts where user_id = v_uid;

  -- Files (receipt photos, documents, avatar, exports) are kept under "<user id>/".
  -- The app removes them through the Storage API first; this catches any left over where
  -- the project still allows it (newer Supabase projects refuse SQL deletes of files).
  begin
    delete from storage.objects
     where bucket_id in ('receipts','documents','avatars','exports') and (storage.foldername(name))[1] = v_uid::text;
  exception when others then
    null;
  end;
end $$;

revoke execute on function private.erase_user(uuid) from public, anon, authenticated;

create or replace function public.delete_account_now()
returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then
    raise exception using errcode = '42501', message = 'not_authenticated';
  end if;
  perform private.erase_user(auth.uid());
end $$;
revoke execute on function public.delete_account_now() from public, anon;
grant  execute on function public.delete_account_now() to authenticated;

-- Accounts whose 30-day deletion date has passed.
create or replace function private.erase_due_accounts()
returns int language plpgsql security definer set search_path = '' as $$
declare r record; n int := 0;
begin
  for r in select id from public.profiles where deletion_scheduled_for is not null and deletion_scheduled_for <= now() loop
    perform private.erase_user(r.id);
    n := n + 1;
  end loop;
  return n;
end $$;
revoke execute on function private.erase_due_accounts() from public, anon, authenticated;

-- A signed-in user whose deletion date has passed is erased now (the app calls this at start).
create or replace function public.process_due_account_deletions()
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then return false; end if;
  if exists (select 1 from public.profiles where id = auth.uid()
              and deletion_scheduled_for is not null and deletion_scheduled_for <= now()) then
    perform private.erase_user(auth.uid());
    return true;
  end if;
  return false;
end $$;
revoke execute on function public.process_due_account_deletions() from public, anon;
grant  execute on function public.process_due_account_deletions() to authenticated;

create or replace function private.purge_expired_data()
returns void language plpgsql security definer set search_path = '' as $$
begin
  perform private.erase_due_accounts();
  delete from public.notification_log where created_at < now() - interval '30 days';
  delete from public.sync_queue      where created_at < now() - interval '30 days';
  delete from public.audit_logs      where created_at < now() - interval '2 years';
  update public.household_invitations set status = 'expired'
   where status = 'pending' and expires_at < now();
  update public.user_data_exports set status = 'expired'
   where status = 'ready' and expires_at < now();
end $$;
revoke execute on function private.purge_expired_data() from public, anon, authenticated;

-- Owners may delete their own files.
do $$
declare b text;
begin
  foreach b in array array['receipts','documents','avatars','exports'] loop
    execute format('drop policy if exists %I on storage.objects', b || ': owner delete');
    execute format('create policy %I on storage.objects for delete to authenticated using (bucket_id = %L and (storage.foldername(name))[1] = (select auth.uid()::text))',
                   b || ': owner delete', b);
  end loop;
end $$;

notify pgrst, 'reload schema';
