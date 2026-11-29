-- Retain the winning deletion for accounts that reconnect after any offline period.
-- Older clients read that row through both the revision cursor and exact-key lookups.
create or replace function public.prune_sync_tombstones()
returns bigint
language sql
security invoker
set search_path = ''
as $$
  select 0::bigint
$$;

comment on function public.prune_sync_tombstones() is
  'Compatibility no-op for existing jobs. Sync tombstones remain until an intentional newer write or account deletion.';

revoke all on function public.prune_sync_tombstones() from public, anon, authenticated;
grant execute on function public.prune_sync_tombstones() to service_role;
