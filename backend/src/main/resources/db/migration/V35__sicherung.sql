-- Jeder beendete Versuch einer Sicherung, siehe docs/entwicklung.md, Abschnitt "Sicherung"
create table sicherung (
  id uuid primary key default uuidv7(),
  begonnen_am timestamptz not null,
  beendet_am timestamptz not null,
  gelungen boolean not null,
  grund jsonb,                              -- warum es nicht ging, als Text für die Oberfläche
  dateien bigint not null default 0,        -- so viele stehen in der Sicherung
  fehlende bigint not null default 0,       -- in der Datenbank, aber nicht mehr in der Ablage
  check (gelungen = (grund is null)));
create index sicherung_beendet on sicherung (beendet_am desc);

-- Bewusst ohne Rechte für wm_person
alter table sicherung enable row level security;
grant select, insert, delete on sicherung to wm_dienst;
