-- Eingang in der eigenen Ablage und das Verschieben von Dateien darin, siehe docs/entwicklung.md, Abschnitt
-- "Dateien verschieben"

alter table quelle drop constraint quelle_art_check,
  add constraint quelle_art_check check (art in ('ordner', 'bestand', 'eingang'));
create unique index quelle_nur_ein_eingang on quelle (art) where art = 'eingang';

-- Denselben Inhalt gab es schon, als die Datei ankam. Sie bleibt im Ordner "Duplikate".
alter table datei add column duplikat boolean not null default false;
create index datei_eigene on datei (lower(pfad)) where ablage_id is not null;

-- Erst eintragen, dann verschieben, dann als ausgeführt eintragen. Nach einem Absturz sagt "geplant",
-- wo die Datei liegen kann: am alten Ort, am neuen oder an beiden.
create table dateibewegung (
  id uuid primary key default uuidv7(),
  datei_id uuid references datei on delete cascade,  -- leer: im Eingang, noch nicht aufgenommen
  von_pfad text not null,
  nach_pfad text not null,
  sha256 bytea not null check (length(sha256) = 32),
  zustand text not null default 'geplant'
    check (zustand in ('geplant', 'ausgefuehrt', 'gescheitert', 'zurueckgenommen')),
  nimmt_zurueck uuid references dateibewegung on delete cascade,
  person_id uuid references person on delete set null, -- leer: von selbst
  geplant_am timestamptz not null default now(),
  ausgefuehrt_am timestamptz,
  check ((zustand in ('ausgefuehrt', 'zurueckgenommen')) = (ausgefuehrt_am is not null)));
create index dateibewegung_datei on dateibewegung (datei_id, geplant_am);
create unique index dateibewegung_offen_datei on dateibewegung (datei_id) where zustand = 'geplant';
create unique index dateibewegung_offen_von on dateibewegung (von_pfad) where zustand = 'geplant';
create unique index dateibewegung_offen_nach on dateibewegung (lower(nach_pfad)) where zustand = 'geplant';

alter table dateibewegung enable row level security;
create policy sichtbar on dateibewegung for select to wm_person
  using (exists (select from datei f where f.id = datei_id));
grant select on dateibewegung to wm_person;
grant select, insert, update, delete on dateibewegung to wm_dienst;
