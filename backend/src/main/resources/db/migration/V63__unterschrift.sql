-- Hinterlegte Unterschriften, siehe docs/entwicklung.md, Abschnitt "Unterschrift"

-- Das Bild selbst steht verschlüsselt in zugang. An das kommt nur der Dienst.
create table unterschrift (
  person_id uuid primary key references person on delete cascade,
  zugang_id uuid not null unique references zugang,
  hinterlegt_am timestamptz not null default now());

alter table unterschrift enable row level security;
create policy eigene on unterschrift for select to wm_person using (person_id = (select ich()));
grant select on unterschrift to wm_person;
grant select, insert, update, delete on unterschrift to wm_dienst;

-- Ein selbst ergänztes Feld mit der eigenen Unterschrift statt mit Text. Geht auch auf PDF mit Feldern: Oft ist dort für
-- die Unterschrift nur eine Linie gedruckt.
alter table formularstelle
  add column unterschrift boolean not null default false,
  add check (not unterschrift or nr > 1000);

-- Eine Fassung mit Unterschrift sieht nur, wer unterschrieben hat, auch wenn alle das Dokument sehen.
alter table datei
  add column unterschrieben boolean not null default false,
  add check (not unterschrieben or fassung_am is not null);
create policy unterschriebene on datei as restrictive to wm_person
  using (not unterschrieben or fassung_von = (select ich()));

-- Wann jemand die eigene Unterschrift verwendet hat, geht auch sonst niemanden etwas an.
create policy unterschriften on protokoll as restrictive for select to wm_person
  using (art <> 'unterschrift_verwendet' or person_id = (select ich()));
-- Auch dann noch, wenn sie das Dokument nicht mehr sieht.
create policy eigene_unterschriften on protokoll for select to wm_person
  using (art = 'unterschrift_verwendet' and person_id = (select ich()));
