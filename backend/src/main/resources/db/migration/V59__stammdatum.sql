-- Feste Angaben einer Person, siehe docs/entwicklung.md, Abschnitt "Meine Angaben"

alter table fakt
  drop constraint fakt_art_check,
  add constraint fakt_art_check check (art in (
    'iban', 'steuer_id', 'steuernummer', 'nummer', 'betrag', 'frist', 'datum', 'bescheiddatum', 'vertrag', 'anschrift',
    'geburtsdatum', 'sonstiges'));

-- Was die Person selbst eingetragen oder aus einem Dokument übernommen hat. Frühere Werte bleiben stehen. Welcher heute
-- gilt, rechnet die Klasse Stammdaten aus.
create table stammdatum (
  id uuid primary key default uuidv7(),
  person_id uuid not null references person on delete cascade,
  art text not null check (art in (
    'anschrift', 'geburtsdatum', 'geburtsort', 'telefon', 'email', 'iban', 'steuer_id', 'steuernummer',
    'sozialversicherungsnummer', 'krankenversichertennummer', 'ausweisnummer')),
  wert text not null check (wert ~ '\S' and length(wert) <= 200),
  vergleichswert text not null check (vergleichswert <> ''), -- unabhängig von der Schreibweise, wie bei fakt
  gueltig_ab date,                                   -- leer: schon immer, oder niemand weiß es
  gueltig_bis date,
  herkunft text not null check (herkunft in ('eingabe', 'dokument')),
  dokument_id uuid references dokument on delete set null, -- leer auch dann, wenn es das Dokument nicht mehr gibt
  eingetragen_am timestamptz not null default now(),
  check (dokument_id is null or herkunft = 'dokument'),
  check (gueltig_bis >= gueltig_ab));
create index stammdatum_person on stammdatum (person_id, art);
create index stammdatum_dokument on stammdatum (dokument_id) where dokument_id is not null;

-- Werte aus Dokumenten, die nicht stimmen. Mit dem Dokument verschwindet auch der abgelehnte Wert.
create table stammdatum_abgelehnt (
  person_id uuid not null references person on delete cascade,
  art text not null,
  vergleichswert text not null,
  dokument_id uuid not null references dokument on delete cascade,
  primary key (person_id, art, vergleichswert));
create index stammdatum_abgelehnt_dokument on stammdatum_abgelehnt (dokument_id);

-- Niemand sonst sieht oder ändert sie, auch nicht der Verwalter. Der Dienst führt nur Bestätigungskarten aus.
alter table stammdatum enable row level security;
create policy eigene on stammdatum to wm_person
  using (person_id = (select ich())) with check (person_id = (select ich()));
grant select, insert, delete on stammdatum to wm_person, wm_dienst;
alter table stammdatum_abgelehnt enable row level security;
create policy eigene on stammdatum_abgelehnt to wm_person
  using (person_id = (select ich())) with check (person_id = (select ich()));
grant select, insert on stammdatum_abgelehnt to wm_person, wm_dienst;

-- Schon gelesene Dokumente. Was das LLM darin gefunden hat, bleibt, deshalb nur die Muster. Vorrang wie in der Klasse
-- Mustersuche.
insert into auftrag (art, angaben, vorrang, braucht_llm, einmalig, fruehestens_am)
select 'fakten_muster', jsonb_build_object('dokument', d.id, 'nur_muster', 'ja'),
       case when d.altbestand then 1200 else 200 end, false, 'personenangaben:' || d.id, now()
  from dokument d
 where not exists (select from kontoexport k where k.dokument_id = d.id)
   and exists (select from seite s where s.dokument_id = d.id and s.text ~* '\d{5} [[:alpha:]]|geboren|geb\.|geburts');
