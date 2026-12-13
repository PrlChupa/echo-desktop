-- Echo: library sync (favorites and playlists) between the desktop and Android apps.
-- Run once in Supabase → SQL Editor. Safe to run again.
--
-- Each signed-in user has one row: their library as JSON, plus a version number.
-- A device reads the row, merges it with its own library (newest change wins, removals included),
-- and saves the result with save_library(), which only succeeds if nobody saved in between;
-- otherwise the device reads again and merges again.

create table if not exists public.libraries (
    user_id    uuid primary key default auth.uid() references auth.users (id) on delete cascade,
    data       jsonb not null,
    version    bigint not null default 1,
    updated_at timestamptz not null default now(),
    constraint library_size check (octet_length(data::text) < 5000000)
);

-- Everyone sees and changes only their own row.
alter table public.libraries enable row level security;

drop policy if exists "own library: read" on public.libraries;
drop policy if exists "own library: add" on public.libraries;
drop policy if exists "own library: change" on public.libraries;
drop policy if exists "own library: delete" on public.libraries;

create policy "own library: read" on public.libraries
    for select to authenticated using ((select auth.uid()) = user_id);
create policy "own library: add" on public.libraries
    for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "own library: change" on public.libraries
    for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "own library: delete" on public.libraries
    for delete to authenticated using ((select auth.uid()) = user_id);

-- Signed-out visitors get nothing; signed-in users get only what the policies above allow.
revoke all on public.libraries from anon, public;
grant select, insert, update, delete on public.libraries to authenticated;

-- Saves the caller's library if it is still at expected_version (0 = there is none yet).
-- Returns the new version, or null if another device saved first.
create or replace function public.save_library(new_data jsonb, expected_version bigint)
returns bigint
language plpgsql
security invoker
set search_path = ''
as $$
declare
    uid uuid := auth.uid();
    saved bigint;
begin
    if uid is null then
        raise exception 'not signed in';
    end if;
    if expected_version = 0 then
        insert into public.libraries (user_id, data)
        values (uid, new_data)
        on conflict (user_id) do nothing
        returning version into saved;
    else
        update public.libraries
        set data = new_data, version = version + 1, updated_at = now()
        where user_id = uid and version = expected_version
        returning version into saved;
    end if;
    return saved;
end;
$$;

revoke execute on function public.save_library(jsonb, bigint) from public, anon;
grant execute on function public.save_library(jsonb, bigint) to authenticated;
