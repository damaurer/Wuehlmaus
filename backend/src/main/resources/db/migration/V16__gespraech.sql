-- Gespräche mit dem Assistenten. Sie gehören nur der Person, die sie führt. Auch der Dienst hat
-- bewusst keine Rechte.
create table gespraech (
  id uuid primary key default uuidv7(),
  person_id uuid not null references person on delete cascade,
  titel text not null,
  geaendert_am timestamptz not null default now()); -- letzte Frage
create index gespraech_person on gespraech (person_id, geaendert_am desc);

-- Die Id steigt mit der Zeit und legt die Reihenfolge fest. Auf jede Frage folgt genau eine Antwort.
create table nachricht (
  id uuid primary key default uuidv7(),
  gespraech_id uuid not null references gespraech on delete cascade,
  rolle text not null check (rolle in ('person', 'wuehlmaus')),
  text text not null,
  -- 'laeuft' bleibt nach einem Absturz stehen und zählt dann als abgebrochen
  zustand text not null check (zustand in ('laeuft', 'fertig', 'abgebrochen', 'gescheitert')),
  hinweis text,                                     -- warum die Antwort fehlt oder unvollständig ist
  erstellt_am timestamptz not null default now(),
  check (rolle = 'wuehlmaus' or zustand = 'fertig'));
create index nachricht_gespraech on nachricht (gespraech_id, id);

alter table gespraech enable row level security;
create policy eigene on gespraech to wm_person using (person_id = ich());
grant select, insert, update (geaendert_am), delete on gespraech to wm_person;

alter table nachricht enable row level security;
create policy eigene on nachricht to wm_person
  using (exists (select from gespraech g where g.id = gespraech_id and g.person_id = ich()));
grant select, insert, update (text, zustand, hinweis) on nachricht to wm_person;
