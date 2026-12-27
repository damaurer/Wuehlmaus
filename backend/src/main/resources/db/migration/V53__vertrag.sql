-- Vertragsübersicht, siehe docs/entwicklung.md, Abschnitt "Verträge"

alter table fakt
  drop constraint fakt_art_check,
  add constraint fakt_art_check check (art in (
    'iban', 'steuer_id', 'steuernummer', 'nummer', 'betrag', 'frist', 'datum', 'bescheiddatum', 'vertrag', 'sonstiges'));

-- Was jemand zu einem Vertrag gesagt hat. Welche Dokumente zusammengehören, rechnet die App bei jedem Lesen aus dem, was
-- die Person sehen darf. Deshalb hängt es an einem Dokument und wird mit ihm sichtbar, verborgen und gelöscht.
create table vertragsdokument (
  dokument_id uuid primary key references dokument on delete cascade,
  -- Leer: Die App entscheidet. eigener: ein Vertrag für sich. keiner: gehört in keinen. mit: in den von mit_dokument_id
  zuordnung text check (zuordnung in ('eigener', 'keiner', 'mit')),
  mit_dokument_id uuid references dokument on delete set null,
  angaben jsonb,                                     -- siehe die Klasse Handangaben
  angaben_am date,
  als_frist boolean not null default false,          -- der Kündigungstag steht unter den Fristen
  check (mit_dokument_id is null or zuordnung = 'mit'),
  check (mit_dokument_id <> dokument_id),
  check ((angaben is null) = (angaben_am is null)));
create index vertragsdokument_mit on vertragsdokument (mit_dokument_id);

alter table vertragsdokument enable row level security;
create policy sichtbar on vertragsdokument for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on vertragsdokument to wm_person;
grant select, insert, update, delete on vertragsdokument to wm_dienst;

-- Schon gelesene Dokumente. Was das LLM darin gefunden hat, bleibt, deshalb nur die Muster. Vorrang wie in der Klasse
-- Mustersuche.
insert into auftrag (art, angaben, vorrang, braucht_llm, einmalig, fruehestens_am)
select 'fakten_muster', jsonb_build_object('dokument', d.id, 'nur_muster', 'ja'),
       case when d.altbestand then 1200 else 200 end, false, 'vertragsangaben:' || d.id, now()
  from dokument d
 where exists (select from seite s where s.dokument_id = d.id
                and s.text ~* 'vertrag|versicherung|kündig|mitglied|kunden-?\s?(nummer|nr)|laufzeit|monatlich|im monat');

-- Der Bereich "Kündigungstage" ist in der Vertragsübersicht aufgegangen.
update nachricht set sprung = 'vertraege' where sprung = 'kuendigungen';
