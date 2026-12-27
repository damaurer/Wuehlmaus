create table person (
  id uuid primary key default uuidv7(),
  anmeldename text not null,
  name text not null,
  passwort_hash text not null,
  rolle text not null check (rolle in ('verwalter', 'nutzer')),
  aktiv boolean not null default true);
create unique index person_anmeldename on person (lower(anmeldename));

-- Alle im Haushalt sehen, wer dazugehört. Anmeldename und Passwort-Hash sieht nur der Dienst.
alter table person enable row level security;
create policy sichtbar on person for select to wm_person using (ich() is not null);
grant select (id, name, rolle, aktiv) on person to wm_person;
grant select, insert, update, delete on person to wm_dienst;

-- Einstellungen der ganzen Anwendung, bewusst ohne Rechte für wm_person
create table einstellung (
  schluessel text primary key,
  wert jsonb not null);
alter table einstellung enable row level security;
grant select, insert, update, delete on einstellung to wm_dienst;
