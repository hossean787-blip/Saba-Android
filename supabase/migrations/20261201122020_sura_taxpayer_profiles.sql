-- Server-side directory profiles for taxpayer names and contact numbers.
-- Each owner may only publish profiles belonging to their own authenticated account.
create table if not exists public.sura_taxpayer_profiles (
  owner_id uuid not null references auth.users(id) on delete cascade,
  local_taxpayer_id bigint not null check (local_taxpayer_id > 0),
  full_name text not null check (char_length(btrim(full_name)) between 1 and 200),
  mobile text not null default '' check (char_length(mobile) <= 20),
  updated_at timestamptz not null default now(),
  primary key (owner_id, local_taxpayer_id)
);
create index if not exists sura_taxpayer_profiles_owner_name_idx
  on public.sura_taxpayer_profiles(owner_id, full_name);
alter table public.sura_taxpayer_profiles enable row level security;
revoke all on public.sura_taxpayer_profiles from public, anon;
grant select, insert, update on public.sura_taxpayer_profiles to authenticated;
grant select, insert, update, delete on public.sura_taxpayer_profiles to service_role;
drop policy if exists sura_taxpayer_profiles_owner_access on public.sura_taxpayer_profiles;
create policy sura_taxpayer_profiles_owner_access
  on public.sura_taxpayer_profiles
  for all to authenticated
  using ((select auth.uid()) = owner_id)
  with check ((select auth.uid()) = owner_id);
comment on table public.sura_taxpayer_profiles is
  'Owner-scoped taxpayer display names and contact phones synchronized from SURA Android; no tax credentials or national identifiers are stored.';
