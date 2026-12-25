-- Dateien aus dem Browser hochladen, siehe docs/entwicklung.md, Abschnitt "Hochladen"

alter table quelle drop constraint quelle_art_check,
  add constraint quelle_art_check
    check (art in ('ordner', 'bestand', 'eingang', 'eingangsordner', 'postfach', 'hochgeladen'));
create unique index quelle_hochgeladen on quelle (art) where art = 'hochgeladen';

-- Ein überwachter Ordner darf schon so heißen.
drop index quelle_name;
create unique index quelle_name on quelle (lower(name)) where art not in ('postfach', 'hochgeladen');

-- Eine Datei auf dem Weg vom Browser. Ihr Inhalt liegt solange im Zwischenlager der Ablage.
create table hochladung (
  id uuid primary key default uuidv7(),
  person_id uuid not null references person,
  stapel uuid not null,                                 -- was jemand auf einmal ausgewählt hat
  name text not null check (name <> ''),                -- bei ganzen Ordnern mit dem Pfad darin
  kennung text not null,                                -- daran erkennt der Browser dieselbe Datei wieder
  groesse bigint not null check (groesse >= 0),
  empfangen bigint not null default 0 check (empfangen between 0 and groesse),
  zustand text not null default 'offen' check (zustand in ('offen', 'vollstaendig', 'fertig')),
  geaendert_am timestamptz not null default now());
create unique index hochladung_offen on hochladung (person_id, md5(kennung)) where zustand = 'offen';
create index hochladung_stapel on hochladung (stapel);
create index hochladung_geaendert on hochladung (geaendert_am);

-- Was daraus wurde. Ein ZIP-Archiv hat viele Zeilen.
create table hochladung_datei (
  hochladung_id uuid not null references hochladung on delete cascade,
  nr integer not null,                                  -- 0 ist die hochgeladene Datei selbst
  name text not null,
  dokument_id uuid references dokument on delete set null,
  ergebnis text not null check (ergebnis in ('neu', 'schon_da', 'hilfsdatei', 'leer', 'zu_gross', 'archiv_im_archiv',
                                             'archiv_geschuetzt', 'archiv_unlesbar', 'archiv_zu_gross', 'kein_platz',
                                             'gestoert')),
  primary key (hochladung_id, nr));
create index hochladung_datei_dokument on hochladung_datei (dokument_id);

-- Nur über das Modul hochladen, das immer nach der Person fragt.
alter table hochladung enable row level security;
alter table hochladung_datei enable row level security;
grant select, insert, update, delete on hochladung, hochladung_datei to wm_dienst;
