-- Was seit dem letzten Besuch dazukam, siehe docs/entwicklung.md, Abschnitt "Neuigkeiten"

-- Vorhandene Konten beginnen jetzt, sonst wäre für sie der ganze Bestand neu.
alter table person add column angelegt_am timestamptz not null default now();
grant select (angelegt_am) on person to wm_person;

-- Seit wann ein Dokument eine Person betrifft. Jedes steht je Person nur einmal da, auch wenn es umzieht. Fehlt
-- es, war es nie neu für sie: Es war vor ihrem Konto oder vor dieser Tabelle da, oder sie hat es selbst verschoben.
create table dokument_neu (
  dokument_id uuid not null references dokument on delete cascade,
  person_id uuid not null references person on delete cascade,
  -- Nicht der Beginn der Transaktion, sonst fiele ein länger dauernder Vorgang hinter einen Besuch zurück.
  seit timestamptz not null default clock_timestamp(),
  primary key (dokument_id, person_id));
create index dokument_neu_person on dokument_neu (person_id, seit);
alter table dokument_neu enable row level security;
create policy eigene on dokument_neu for select to wm_person
  using (person_id = ich() and exists (select from dokument d where d.id = dokument_id));
grant select on dokument_neu to wm_person;
grant select, insert, update, delete on dokument_neu to wm_dienst;

-- Bis wohin eine Person die Neuigkeiten einer Art kennt. Ohne Eintrag gilt, seit wann es ihr Konto gibt.
create table neuigkeit_gesehen (
  person_id uuid not null references person on delete cascade,
  art text not null,
  bis timestamptz not null,
  primary key (person_id, art));
alter table neuigkeit_gesehen enable row level security;
create policy eigene on neuigkeit_gesehen to wm_person using (person_id = ich());
grant select, insert, update on neuigkeit_gesehen to wm_person;
grant select, insert, update, delete on neuigkeit_gesehen to wm_dienst;
