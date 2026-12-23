-- Text der Dokumente, Seite für Seite, und ein Bild der ersten Seite

-- Was beim letzten Lesen herauskam. Fehlt die Zeile oder passt sha256 nicht zur Datei, steht es noch aus.
create table textstand (
  dokument_id uuid primary key references dokument on delete cascade,
  sha256 bytea not null check (length(sha256) = 32), -- der gelesene Inhalt
  ergebnis text not null check (ergebnis in (
    'gelesen', 'passwort', 'beschaedigt', 'unbekannt', 'zu_gross', 'abgebrochen')),
  unvollstaendig boolean not null,                   -- eine Grenze war erreicht oder ein Anhang nicht lesbar
  gelesen_am timestamptz not null default now());

create table seite (
  dokument_id uuid not null references dokument on delete cascade,
  nr int not null check (nr > 0),
  text text not null,
  gewinnung text check (gewinnung in ('textebene', 'struktur')), -- leer: Bild ohne brauchbaren Text
  primary key (dokument_id, nr),
  check (gewinnung is not null or text = ''));

create table vorschau (
  dokument_id uuid primary key references dokument on delete cascade,
  jpeg bytea not null);

alter table textstand enable row level security;
create policy sichtbar on textstand for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
alter table seite enable row level security;
create policy sichtbar on seite for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
alter table vorschau enable row level security;
create policy sichtbar on vorschau for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on textstand, seite, vorschau to wm_person;
grant select, insert, update, delete on textstand, seite, vorschau to wm_dienst;

-- Dokumente, die es schon gibt
insert into auftrag (art, angaben, vorrang, braucht_llm, fruehestens_am)
select 'text_gewinnen', jsonb_build_object('dokument', id), 300, false, now() from dokument;
