-- Vorläufig ist ein Passwort, das der Verwalter vergeben hat. Die Person muss zuerst ein eigenes festlegen.
alter table person add column passwort_vorlaeufig boolean not null default false;

-- Angemeldete Geräte. Der Wert im Cookie steht hier nur als SHA-256, aus der Tabelle lässt er sich
-- nicht zurückrechnen.
create table sitzung (
  kennung bytea primary key,
  person_id uuid not null references person on delete cascade,
  genutzt_am timestamptz not null default now());
create index sitzung_person on sitzung (person_id);

-- Bewusst ohne Rechte für wm_person
alter table sitzung enable row level security;
grant select, insert, update, delete on sitzung to wm_dienst;

-- Wessen Konto ein Eintrag betrifft. Diese Person darf ihn auch lesen, wenn jemand anderes gehandelt hat.
alter table protokoll add column betroffene_person_id uuid references person;
create index protokoll_betroffene_person on protokoll (betroffene_person_id, zeit desc)
  where betroffene_person_id is not null;
create policy betroffene_lesen on protokoll for select to wm_person using (betroffene_person_id = ich());
