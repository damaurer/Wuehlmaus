-- Einlesen vorhandener Dokumente aus einem Ordner, der nur gelesen wird
alter table quelle drop constraint quelle_art_check,
  add constraint quelle_art_check check (art in ('ordner', 'bestand'));
create unique index quelle_nur_ein_bestand on quelle (art) where art = 'bestand';

-- Daran erkennt die Durchsicht ohne Lesen, ob sich eine Datei geändert hat.
alter table datei
  add column geaendert_am timestamptz,
  add column vermisst_seit timestamptz;              -- beim letzten Abgleich nicht mehr da
create index datei_quelle on datei (quelle_id, id) where vermisst_seit is null;

-- Gefundene Dateien, die noch aufzunehmen sind. Zu jeder Zeile gehört genau ein offener oder
-- gescheiterter Auftrag, er löscht sie mit seinem Abschluss.
create table fund (
  id uuid primary key default uuidv7(),
  quelle_id uuid not null references quelle on delete cascade,
  pfad text not null,
  groesse bigint not null,                           -- Größe und Zeitpunkt beim letzten Nachsehen
  geaendert_am timestamptz not null,
  unique (quelle_id, pfad));

-- Bewusst ohne Rechte für wm_person
alter table fund enable row level security;
grant select, insert, update, delete on fund to wm_dienst;
