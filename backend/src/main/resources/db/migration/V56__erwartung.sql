-- Dokumente, die regelmäßig kommen, siehe docs/entwicklung.md, Abschnitt "Regelmäßige Dokumente"

-- Was jemand dazu entschieden hat. Welche Dokumente eine Reihe bilden, rechnet die App bei jedem Lesen aus dem, was die
-- Person sehen darf. Deshalb hängt es an einem Dokument der Reihe und wird mit ihm sichtbar, verborgen und gelöscht.
create table erwartung (
  dokument_id uuid primary key references dokument on delete cascade,
  wunsch text not null check (wunsch in ('erinnern', 'aus')),
  rhythmus text not null check (rhythmus in ('monat', 'quartal', 'halbjahr', 'jahr')),
  entfallen date[] not null default '{}',            -- etwa an diesen Tagen kam keines, und das ist in Ordnung
  geaendert_am timestamptz not null default now());

alter table erwartung enable row level security;
create policy sichtbar on erwartung for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on erwartung to wm_person;
grant select, insert, update, delete on erwartung to wm_dienst;
