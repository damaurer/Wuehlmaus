-- Mit welchem Konto beim Anmeldedienst sich eine Person anmeldet, siehe docs/entwicklung.md, Abschnitt "Anmeldedienst".
-- Es zählt nur die feste Kennung, die der Dienst vergibt, nie Name oder E-Mail-Adresse.
create table anbieterkonto (
  person_id uuid primary key references person on delete cascade,
  aussteller text not null, -- Adresse des Dienstes ohne Schrägstrich am Ende
  kennung text not null,    -- "sub" im ID-Token
  verknuepft_am timestamptz not null default now(),
  unique (aussteller, kennung));

-- Bewusst ohne Rechte für wm_person
alter table anbieterkonto enable row level security;
grant select, insert, update, delete on anbieterkonto to wm_dienst;
