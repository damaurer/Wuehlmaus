-- Formulare mit Feldern, siehe docs/entwicklung.md, Abschnitt "Formulare"

create table formular (
  dokument_id uuid primary key references dokument on delete cascade,
  sha256 bytea not null check (length(sha256) = 32), -- der gelesene Inhalt, nur zu ihm passen die Nummern der Felder
  gesperrt boolean not null,                         -- unterschrieben, oder die Datei verbietet das Ausfüllen
  unvollstaendig boolean not null,                   -- es gibt mehr Felder, als hier stehen
  text text not null,                                -- mit einer Marke je Feld, siehe die Klasse Formularinhalt
  zugeordnet boolean not null);                      -- steht fest, was in welches Feld gehört

create table formularfeld (
  dokument_id uuid not null references formular on delete cascade,
  nr int not null check (nr > 0),
  seite int not null,
  art text not null check (art in ('text', 'ankreuzen', 'auswahl', 'unterschrift')),
  beschriftung text not null,                        -- was daneben steht, manchmal leer
  eingetragen text,                                  -- stand schon im Original
  laenge int check (laenge > 0),                     -- so viele Zeichen passen hinein
  -- Was hineingehört, nie der Wert. Den setzt die App erst beim Ansehen für die Person ein, die gerade nachsieht.
  angabe text check (angabe in (
    'vorname', 'nachname', 'name', 'anschrift', 'strasse', 'hausnummer', 'plz', 'ort', 'plz_ort', 'geburtsdatum',
    'geburtsort', 'telefon', 'email', 'iban', 'steuer_id', 'steuernummer', 'sozialversicherungsnummer',
    'krankenversichertennummer', 'ausweisnummer', 'kundennummer', 'vertragsnummer')),
  primary key (dokument_id, nr),
  check (angabe is null or art = 'text' and eingetragen is null));

alter table formular enable row level security;
create policy sichtbar on formular for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on formular to wm_person;
grant select, insert, update, delete on formular to wm_dienst;
alter table formularfeld enable row level security;
create policy sichtbar on formularfeld for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on formularfeld to wm_person;
grant select, insert, update, delete on formularfeld to wm_dienst;

-- Schon gelesene Dokumente. Vorrang und Kennzeichen wie in der Klasse Formularlesung.
insert into auftrag (art, angaben, vorrang, braucht_llm, einmalig, fruehestens_am)
select 'formular_lesen', jsonb_build_object('dokument', d.id), case when d.altbestand then 1250 else 250 end, false,
       'formular_lesen:' || d.id || ':' || (extract(epoch from t.gelesen_am) * 1000000)::bigint, now()
  from dokument d join textstand t on t.dokument_id = d.id
 where exists (select from datei f where f.dokument_id = d.id and lower(f.mime) in (
   'application/pdf',
   'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
   'application/vnd.openxmlformats-officedocument.wordprocessingml.template',
   'application/vnd.ms-word.document.macroenabled.12',
   'application/vnd.ms-word.template.macroenabled.12'));
