-- Test helpers (loaded before every *.test.sql by scripts/test-local.sh).
set search_path = public, extensions;
-- Simulates Supabase request context: JWT claims GUC + `authenticated` role.
create schema if not exists tests;
grant usage on schema tests to anon, authenticated;

create or replace function tests.create_user(p_email text, p_meta jsonb default '{}'::jsonb)
returns uuid language plpgsql security definer set search_path = '' as $$
declare v_id uuid;
begin
  insert into auth.users (email, raw_user_meta_data) values (p_email, p_meta) returning id into v_id;
  return v_id;
end $$;

-- Usage:  select tests.login_as(:'alice');   ...   reset role;
create or replace function tests.login_as(p_user uuid)
returns void language plpgsql set search_path = '' as $$
declare v_email text;
begin
  select email into v_email from auth.users where id = p_user;
  perform set_config('request.jwt.claims',
                     jsonb_build_object('sub', p_user, 'email', v_email, 'role', 'authenticated')::text, true);
  perform set_config('role', 'authenticated', true);
end $$;

create or replace function tests.login_anon()
returns void language plpgsql set search_path = '' as $$
begin
  perform set_config('request.jwt.claims', '{"role":"anon"}', true);
  perform set_config('role', 'anon', true);
end $$;

create or replace function tests.category(p_user uuid, p_key text)
returns uuid language sql security definer set search_path = '' as $$
  select id from public.categories where user_id = p_user and system_key = p_key
$$;

grant execute on all functions in schema tests to anon, authenticated;
