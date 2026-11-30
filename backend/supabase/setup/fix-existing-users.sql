-- Run this ONLY if supabase-setup.sql was already run earlier ("already exists" error).
-- Creates the missing profile, settings and categories for users who signed up
-- before the setup ran. Safe to run more than once.
insert into public.profiles (id) select id from auth.users on conflict (id) do nothing;
insert into public.user_settings (user_id) select id from auth.users on conflict (user_id) do nothing;
select private.seed_default_categories(id) from auth.users;
