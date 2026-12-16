-- ============================================================================
-- ProMoney Management — 1800 immediate account deletion
-- request_account_deletion() keeps the 30-day grace period. delete_account_now()
-- lets a signed-in user erase their own account at once. It only ever acts on
-- auth.uid(): a caller can never delete anyone else.
--   * personal rows go through the existing ON DELETE CASCADE chain
--     (auth.users -> profiles -> every user-owned table);
--   * household rows that reference the user without a cascade are removed or
--     handed to the next member first (the user's share of other members'
--     expenses moves to the payer), so shared households keep working for the
--     people who stay;
--   * storage objects (receipts, avatars, exports) are removed by the daily
--     purge job, as Supabase does not allow deleting them from SQL.
-- ============================================================================
-- Row guard: created_by stays immutable for every client write. The one exception
-- is a trusted server-side operation (promoney.internal_op, which clients cannot
-- set), used below to hand a household to the next member. Otherwise unchanged.
create or replace function private.tg_row_meta()
returns trigger language plpgsql set search_path = '' as $$
declare
  o jsonb; n jsonb; k text;
begin
  if tg_op = 'INSERT' then
    new.created_at := now();
    new.updated_at := now();
    new.version := 1;
    return new;
  end if;

  if new.version is distinct from old.version then
    raise exception using
      errcode = 'PM409',
      message = 'version_conflict',
      detail  = format('table=%s id=%s client_version=%s server_version=%s',
                       tg_table_name, old.id, new.version, old.version);
  end if;

  o := to_jsonb(old);
  n := to_jsonb(new);
  foreach k in array array['id','user_id','household_id','created_by'] loop
    if k = 'created_by' and private.internal_op() then continue; end if;
    if o ? k and (n -> k) is distinct from (o -> k) then
      raise exception using errcode = 'PM403', message = 'immutable_column',
        detail = format('%s.%s cannot be changed', tg_table_name, k);
    end if;
  end loop;

  new.created_at := old.created_at;
  new.updated_at := now();
  new.version := old.version + 1;
  return new;
end $$;

create or replace function public.delete_account_now()
returns void language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := auth.uid();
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
end $$;

revoke execute on function public.delete_account_now() from public, anon;
grant  execute on function public.delete_account_now() to authenticated;
