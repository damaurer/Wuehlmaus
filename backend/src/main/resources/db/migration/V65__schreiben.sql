-- Kündigungen und andere Schreiben zu einem Dokument, siehe docs/entwicklung.md, Abschnitt "Schreiben"

-- Was eine Person selbst in ein Schreiben eingetragen hat. Alles andere setzt die App jedes Mal neu ein.
create table schreibeneintrag (
  dokument_id uuid not null references dokument on delete cascade,
  person_id uuid not null references person on delete cascade,
  art text not null check (art in ('kuendigung', 'reklamation', 'aenderung')),
  feld text not null,                                -- Name aus Brieffeld
  wert text not null check (length(wert) <= 5000),   -- leer: Das Feld soll leer bleiben
  geaendert_am timestamptz not null default now(),
  primary key (dokument_id, person_id, art, feld));
create index schreibeneintrag_person on schreibeneintrag (person_id);

-- Wie bei formulareintrag: Niemand sonst sieht oder ändert sie. Der Dienst räumt nach dem Versand auf.
alter table schreibeneintrag enable row level security;
create policy eigene on schreibeneintrag to wm_person
  using (person_id = (select ich()) and exists (select from dokument d where d.id = dokument_id))
  with check (person_id = (select ich()) and exists (select from dokument d where d.id = dokument_id));
grant select, insert, update, delete on schreibeneintrag to wm_person, wm_dienst;

-- Fertige Schreiben liegen wie ausgefüllte Formulare beim Dokument. Eine Vorlage aus einer Datei haben sie nicht.
do $$
declare
  alte text;
begin
  select conname into strict alte from pg_constraint
   where conrelid = 'datei'::regclass and contype = 'c'
     and pg_get_constraintdef(oid) like '%versandkarte_id IS NULL%' and pg_get_constraintdef(oid) like '%vorlage_sha256 IS NULL%';
  execute format('alter table datei drop constraint %I', alte);
end $$;
alter table datei
  add column schreiben text check (schreiben in ('kuendigung', 'reklamation', 'aenderung')),
  add check (schreiben is null or fassung_am is not null),
  add check ((versandkarte_id is null or schreiben is not null) = (vorlage_sha256 is null));
