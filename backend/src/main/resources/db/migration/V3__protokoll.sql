create table protokoll (
  id uuid primary key default uuidv7(),
  zeit timestamptz not null default now(),
  person_id uuid references person, -- leer: Hintergrundarbeit
  art text not null,
  vorgang_id uuid,                  -- verbindet Einträge, die zusammengehören
  vorher jsonb,
  nachher jsonb);
create index protokoll_person on protokoll (person_id, zeit desc);

-- Einträge kommen nur dazu, niemand ändert oder löscht sie.
alter table protokoll enable row level security;
create policy eigene_lesen on protokoll for select to wm_person using (person_id = ich());
create policy eigene_schreiben on protokoll for insert to wm_person with check (person_id = ich());
grant select, insert on protokoll to wm_person, wm_dienst;
