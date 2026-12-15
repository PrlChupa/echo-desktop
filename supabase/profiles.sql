-- Echo: your profile (name and avatar) in your account, the same on every device you sign in on.
-- Run once in Supabase → SQL Editor, after schema.sql. Safe to run again.
--
-- One row per signed-in user. The picture is a small JPEG (512×512) as base64 text, at most ~1 MB.
-- changed_at is when the profile was last edited, on whichever device: the newest edit wins.
-- avatar_id changes with every new picture, so a device downloads the picture only when it changed.

create table if not exists public.profiles (
    user_id    uuid primary key default auth.uid() references auth.users (id) on delete cascade,
    name       text not null default '',
    avatar_id  text,
    avatar     text,
    changed_at bigint not null default 0,
    updated_at timestamptz not null default now(),
    constraint profile_name_length check (char_length(name) <= 64),
    constraint profile_avatar_size check (avatar is null or octet_length(avatar) < 1500000)
);

-- Everyone sees and changes only their own row.
alter table public.profiles enable row level security;

drop policy if exists "own profile: read" on public.profiles;
drop policy if exists "own profile: add" on public.profiles;
drop policy if exists "own profile: change" on public.profiles;
drop policy if exists "own profile: delete" on public.profiles;

create policy "own profile: read" on public.profiles
    for select to authenticated using ((select auth.uid()) = user_id);
create policy "own profile: add" on public.profiles
    for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "own profile: change" on public.profiles
    for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "own profile: delete" on public.profiles
    for delete to authenticated using ((select auth.uid()) = user_id);

-- Signed-out visitors get nothing; signed-in users get only what the policies above allow.
revoke all on public.profiles from anon, public;
grant select, insert, update, delete on public.profiles to authenticated;
