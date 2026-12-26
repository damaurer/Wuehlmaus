-- Womit eine Rechnung zu bezahlen ist, siehe docs/entwicklung.md, Abschnitt "Rechnungen bezahlen"

-- Nur was jemand mit dem Dokument verglichen hat. Solange die Zeile fehlt, liest die App alles aus den Fakten.
create table zahlungsangabe (
  dokument_id uuid primary key references dokument on delete cascade,
  empfaenger text not null,
  iban text not null check (iban_stimmt(iban)),      -- ohne Leerzeichen
  betrag numeric(11, 2) not null check (betrag > 0), -- in Euro
  zweck text not null,                               -- leer: ohne
  person_id uuid references person on delete set null,
  bestaetigt_am timestamptz not null default now());
create index zahlungsangabe_person on zahlungsangabe (person_id);

alter table zahlungsangabe enable row level security;
create policy sichtbar on zahlungsangabe for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on zahlungsangabe to wm_person;
grant select, insert, update, delete on zahlungsangabe to wm_dienst;
