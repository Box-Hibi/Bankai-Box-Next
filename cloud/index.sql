create table public.bankai_index (
 id text primary key check(length(id)=64),
 kind text not null check(kind in ('anime','book')),
 title text not null,
 source text not null,
 entry jsonb not null,
 updated_at timestamptz not null default now()
);
alter table public.bankai_index enable row level security;
revoke all on public.bankai_index from public,anon,authenticated;
grant select on public.bankai_index to anon,authenticated;
grant all on public.bankai_index to service_role;
create policy public_catalog on public.bankai_index for select to anon,authenticated using(true);
create index bankai_recent on public.bankai_index(kind,updated_at desc);
create index bankai_title on public.bankai_index(lower(title));
