-- Damit legt am Anfang nur ein Konto an, wer Zugang zum Gerät hat, siehe docs/entwicklung.md,
-- Abschnitt "Anmeldung und Rechte". Höchstens eine Zeile, ein neuer Code ersetzt den vorigen. Der Code
-- steht hier nur als SHA-256, aus der Tabelle lässt er sich nicht zurückrechnen.
create table einrichtungscode (
  einzig boolean primary key default true check (einzig),
  kennung bytea not null,
  gueltig_bis timestamptz not null);

-- Bewusst ohne Rechte für wm_person
alter table einrichtungscode enable row level security;
grant select, insert, update, delete on einrichtungscode to wm_dienst;
