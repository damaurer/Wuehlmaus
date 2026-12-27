-- Notfallmappe für Angehörige, siehe docs/entwicklung.md, Abschnitt "Notfallmappe"

-- Eine Zeile, sobald die Person ihre Mappe eingerichtet hat. Die Mappe selbst steht nirgends, die App stellt sie jedes
-- Mal neu zusammen.
create table notfallmappe (
  person_id uuid primary key references person on delete cascade,
  zugangsdaten text check (zugangsdaten ~ '\S' and length(zugangsdaten) <= 2000), -- wo sie liegen, nie sie selbst
  hinweise text check (hinweise ~ '\S' and length(hinweise) <= 2000),
  haushalt boolean not null default false,           -- ihr Teil steht auch in der Mappe des Haushalts
  eingerichtet_am timestamptz not null default now(),
  geaendert_am timestamptz not null default now());

-- Was die Person zu einem Dokument gesagt hat. Alles andere entscheidet die App bei jedem Lesen.
create table notfalleintrag (
  person_id uuid not null references notfallmappe on delete cascade,
  dokument_id uuid not null references dokument on delete cascade,
  wunsch text not null check (wunsch in ('aufnehmen', 'ausschliessen')),
  thema text check (thema in ('konten', 'versicherungen', 'vollmachten', 'vertraege', 'wichtiges')), -- leer: wie die App es sieht
  kopie boolean not null default false,
  beschraenkt boolean not null default false,        -- auch wenn das Dokument beschränkt ist
  primary key (person_id, dokument_id),
  check (wunsch = 'aufnehmen' or thema is null and not kopie and not beschraenkt));
create index notfalleintrag_dokument on notfalleintrag (dokument_id);

-- Niemand sonst sieht oder ändert sie, auch nicht der Verwalter.
alter table notfallmappe enable row level security;
create policy eigene on notfallmappe to wm_person
  using (person_id = (select ich())) with check (person_id = (select ich()));
grant select, insert, update, delete on notfallmappe to wm_person;
grant select on notfallmappe to wm_dienst;
alter table notfalleintrag enable row level security;
create policy eigene on notfalleintrag to wm_person
  using (person_id = (select ich()) and exists (select from dokument d where d.id = dokument_id))
  with check (person_id = (select ich()) and exists (select from dokument d where d.id = dokument_id));
grant select, insert, update, delete on notfalleintrag to wm_person;
grant select on notfalleintrag to wm_dienst;

-- Prüfsummen aller herausgegebenen Mappen. Kommt eine zurück, etwa aus einem überwachten Ordner für Downloads, wird
-- daraus kein Dokument. Sonst läge sie danach im offenen Archiv.
create table ausgegebene_mappe (
  sha256 bytea primary key check (length(sha256) = 32),
  am timestamptz not null default now());
alter table ausgegebene_mappe enable row level security;
grant select, insert on ausgegebene_mappe to wm_dienst;

alter table hochladung_datei drop constraint hochladung_datei_ergebnis_check,
  add constraint hochladung_datei_ergebnis_check check (ergebnis in (
    'neu', 'schon_da', 'hilfsdatei', 'leer', 'zu_gross', 'archiv_im_archiv', 'archiv_geschuetzt', 'archiv_unlesbar',
    'archiv_zu_gross', 'kein_platz', 'notfallmappe', 'gestoert'));
alter table email drop constraint email_ergebnis_check,
  add constraint email_ergebnis_check check (ergebnis in (
    'aufgenommen', 'kein_beleg', 'newsletter', 'werbung', 'absender', 'zu_gross', 'unlesbar', 'notfallmappe'));
