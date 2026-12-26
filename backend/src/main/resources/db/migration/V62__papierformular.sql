-- Formulare, deren Datei keine Felder kennt, siehe docs/entwicklung.md, Abschnitt "Formulare"

alter table formular
  add column ohne_felder boolean not null default false, -- die App hat sie am Aussehen der Seiten erkannt
  add column unsicher boolean not null default false,    -- wahrscheinlich fehlen welche oder liegen daneben
  add check (ohne_felder or not unsicher);

-- Wohin eine Person ein Feld geschoben oder wo sie selbst Text ergänzt hat. Wie formulareintrag hängt es nicht an
-- formular: Es gilt, solange die Datei dieselbe ist.
create table formularstelle (
  dokument_id uuid not null references dokument on delete cascade,
  person_id uuid not null references person on delete cascade,
  sha256 bytea not null check (length(sha256) = 32),
  nr int not null check (nr > 0),                    -- über 1000 sind es eigene, siehe die Klasse Formularstellen
  seite int not null check (seite > 0),
  lage int[] not null check (cardinality(lage) = 4), -- links, oben, rechts, unten in Zehntausendsteln der Seite
  primary key (dokument_id, person_id, sha256, nr));
create index formularstelle_person on formularstelle (person_id);

alter table formularstelle enable row level security;
create policy eigene on formularstelle to wm_person
  using (person_id = (select ich()) and exists (select from dokument d where d.id = dokument_id))
  with check (person_id = (select ich()) and exists (select from dokument d where d.id = dokument_id));
grant select, insert, update, delete on formularstelle to wm_person, wm_dienst;

-- Schon gelesene Scans, Fotos und PDF, die nach einem Formular aussehen. Die Wörter stehen auch in der Klasse
-- Papierformular, Vorrang wie in der Klasse Formularlesung.
insert into auftrag (art, angaben, vorrang, braucht_llm, einmalig, fruehestens_am)
select 'formular_lesen', jsonb_build_object('dokument', d.id), case when d.altbestand then 1250 else 250 end, false,
       'papierformular:' || d.id, now()
  from dokument d join textstand t on t.dokument_id = d.id
 where not exists (select from formular f where f.dokument_id = d.id)
   and exists (select from datei f where f.dokument_id = d.id and f.fassung_am is null
                 and (lower(f.mime) = 'application/pdf' or lower(f.mime) like 'image/%'))
   and not exists (select from seite s where s.dokument_id = d.id and s.gewinnung is null)
   and exists (select from seite s where s.dokument_id = d.id and s.nr <= 20
                 and s.text ~* 'antrag|formular|fragebogen|vordruck|ausfüllen|auszufüllen|ausgefüllt|anmeldung|abmeldung|ummeldung|unterschrift|einverständnis|zurücksenden|erklärung|mandat|vollmacht');
