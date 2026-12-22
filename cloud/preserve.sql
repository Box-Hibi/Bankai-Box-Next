create or replace function public.keep_index_parts() returns trigger language plpgsql security invoker set search_path='' as $$
begin
 if jsonb_array_length(new.entry->'parts')=0 and jsonb_array_length(old.entry->'parts')>0 and old.entry->>'details'=new.entry->>'details' then
   new.entry:=jsonb_set(new.entry,'{parts}',old.entry->'parts');
 end if;
 return new;
end $$;
revoke execute on function public.keep_index_parts() from public,anon,authenticated;
create trigger bankai_keep_parts before update on public.bankai_index for each row execute function public.keep_index_parts();