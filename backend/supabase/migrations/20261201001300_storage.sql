-- ============================================================================
-- ProMoney Management — 1300 storage buckets & policies
-- Object keys are always "<user_id>/<...>" so ownership is checkable by path.
-- Private buckets are read through signed URLs (1 hour expiry).
-- Users never hard-delete receipts/documents directly: the row is
-- soft-deleted and the purge job removes the object after 30 days.
-- ============================================================================

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('receipts',  'receipts',  false, 10485760, array['image/jpeg','image/png','image/webp','image/heic','application/pdf']),
  ('documents', 'documents', false, 26214400, array['image/jpeg','image/png','image/webp','image/heic','application/pdf',
                                                    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
                                                    'application/vnd.openxmlformats-officedocument.wordprocessingml.document']),
  ('avatars',   'avatars',   true,  5242880,  array['image/jpeg','image/png','image/webp']),
  ('exports',   'exports',   false, 104857600, null)
on conflict (id) do update set public = excluded.public, file_size_limit = excluded.file_size_limit,
                               allowed_mime_types = excluded.allowed_mime_types;

create policy "receipts: owner read"   on storage.objects for select to authenticated
  using (bucket_id = 'receipts'  and (storage.foldername(name))[1] = (select auth.uid()::text));
create policy "receipts: owner upload" on storage.objects for insert to authenticated
  with check (bucket_id = 'receipts' and (storage.foldername(name))[1] = (select auth.uid()::text));

create policy "documents: owner read"   on storage.objects for select to authenticated
  using (bucket_id = 'documents' and (storage.foldername(name))[1] = (select auth.uid()::text));
create policy "documents: owner upload" on storage.objects for insert to authenticated
  with check (bucket_id = 'documents' and (storage.foldername(name))[1] = (select auth.uid()::text));

create policy "avatars: owner upload" on storage.objects for insert to authenticated
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid()::text));
create policy "avatars: owner replace" on storage.objects for update to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid()::text))
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid()::text));

-- exports are written by the export worker (service role); owner can read.
create policy "exports: owner read" on storage.objects for select to authenticated
  using (bucket_id = 'exports' and (storage.foldername(name))[1] = (select auth.uid()::text));
