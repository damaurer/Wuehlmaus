-- Fristen, die jemand als erledigt gekennzeichnet hat, siehe docs/entwicklung.md, Abschnitt "Überblick"

-- Hängt wie faktpruefung am Dokument und am abgelesenen Wert statt am Fakt: Der entsteht neu, wenn das Dokument noch
-- einmal gelesen wird. Die Art gehört dazu, denn am selben Tag kann etwas zu bezahlen und ein Vertrag zu kündigen sein.
create table frist_erledigt (
  dokument_id uuid not null references dokument on delete cascade,
  art text not null check (art in ('kuendigung', 'zahlung', 'sonstige')),
  gelesen text not null,                             -- fakt.vergleichswert
  person_id uuid references person on delete set null,
  erledigt_am timestamptz not null default now(),
  primary key (dokument_id, art, gelesen));
create index frist_erledigt_person on frist_erledigt (person_id);

alter table frist_erledigt enable row level security;
create policy sichtbar on frist_erledigt for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on frist_erledigt to wm_person;
grant select, insert, update, delete on frist_erledigt to wm_dienst;
