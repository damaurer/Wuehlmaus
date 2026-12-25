-- Vorhandene Dokumente nach einer Vorschau in die eigene Ablage umsortieren, siehe docs/entwicklung.md, Abschnitt
-- "Bestand umsortieren"

-- Ein Durchgang: Vorschau, Freigabe, Umzug und auf Wunsch alles zurück
create table umsortierung (
  id uuid primary key default uuidv7(),
  zustand text not null default 'vorbereitung'
    check (zustand in ('vorbereitung', 'vorschau', 'laeuft', 'fertig', 'nimmt_zurueck', 'zurueckgenommen')),
  angehalten boolean not null default false,
  grund jsonb,                                       -- warum er von selbst angehalten hat
  erstellt_von uuid references person on delete set null,
  erstellt_am timestamptz not null default now(),
  freigegeben_am timestamptz,
  beendet_am timestamptz,
  check (not angehalten or zustand in ('laeuft', 'nimmt_zurueck')),
  check (grund is null or angehalten));
create unique index umsortierung_nur_eine_offen on umsortierung ((true))
  where zustand in ('vorbereitung', 'vorschau', 'laeuft', 'nimmt_zurueck');

create table umsortierung_datei (
  id uuid primary key default uuidv7(),
  umsortierung_id uuid not null references umsortierung on delete cascade,
  datei_id uuid not null references datei on delete cascade,
  von_ordner text not null,                          -- im Bestand, leer für den obersten
  von_name text not null,
  nach_ordner text not null,                         -- in der eigenen Ablage
  nach_name text not null,
  zustand text not null default 'offen'
    check (zustand in ('offen', 'ausgenommen', 'verschoben', 'geblieben', 'zurueckgelegt', 'nicht_zurueck')),
  grund text,                                        -- warum sie geblieben ist
  war_beschraenkt boolean not null default false,    -- schon, als sie umzog
  check ((grund is not null) = (zustand in ('geblieben', 'nicht_zurueck'))),
  unique (umsortierung_id, datei_id));
create index umsortierung_datei_datei on umsortierung_datei (datei_id);
create index umsortierung_datei_zustand on umsortierung_datei (umsortierung_id, zustand, id);
create index umsortierung_datei_von on umsortierung_datei (umsortierung_id, von_ordner, von_name);
create index umsortierung_datei_nach on umsortierung_datei (umsortierung_id, nach_ordner, lower(nach_name));

-- Bewusst ohne Rechte für wm_person: Ob die Person ein Dokument sieht, prüft jede Abfrage selbst.
alter table umsortierung enable row level security;
alter table umsortierung_datei enable row level security;
grant select, insert, update, delete on umsortierung, umsortierung_datei to wm_dienst;

-- Eine Bewegung kann jetzt auch zwischen dem Bestand und der eigenen Ablage verlaufen.
alter table dateibewegung
  add column von_quelle_id uuid references quelle,   -- leer: eigene Ablage
  add column nach_quelle_id uuid references quelle;

drop index dateibewegung_offen_von;
create unique index dateibewegung_offen_von on dateibewegung (von_quelle_id, von_pfad) nulls not distinct
  where zustand = 'geplant';
-- Im Bestand können Namen nebeneinander liegen, die sich nur in Groß- und Kleinschreibung unterscheiden.
drop index dateibewegung_offen_nach;
create unique index dateibewegung_offen_nach on dateibewegung (lower(nach_pfad))
  where zustand = 'geplant' and nach_quelle_id is null;
create unique index dateibewegung_offen_nach_quelle on dateibewegung (nach_quelle_id, nach_pfad)
  where zustand = 'geplant' and nach_quelle_id is not null;
