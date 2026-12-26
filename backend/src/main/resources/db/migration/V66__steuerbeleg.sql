-- Steuermappe je Jahr, siehe docs/entwicklung.md, Abschnitt "Steuermappe"

-- Was jemand zu einem Beleg gesagt hat. Was sonst in die Mappe gehört, rechnet die App bei jedem Lesen aus dem, was die
-- Person sehen darf. Deshalb hängt es am Dokument und wird mit ihm sichtbar, verborgen und gelöscht.
create table steuerbeleg (
  dokument_id uuid primary key references dokument on delete cascade,
  -- Leer: Die App entscheidet
  wunsch text check (wunsch in ('aufnehmen', 'ausschliessen')),
  -- Alle drei leer: wie die App es sieht
  thema text check (thema in (
    'einkommen', 'kapital', 'arbeit', 'spenden', 'handwerker', 'versicherungen', 'gesundheit', 'kinder', 'sonstiges')),
  jahr smallint check (jahr between 1990 and 2200),
  betrag numeric(9, 2) check (betrag >= 0),
  ohne_nachfolger boolean not null default false,    -- im Jahr darauf fehlt keiner
  geaendert_am timestamptz not null default now(),
  check (wunsch = 'aufnehmen' or num_nonnulls(thema, jahr, betrag) = 0));

alter table steuerbeleg enable row level security;
create policy sichtbar on steuerbeleg for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on steuerbeleg to wm_person;
grant select, insert, update, delete on steuerbeleg to wm_dienst;
