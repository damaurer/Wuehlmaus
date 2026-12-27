-- Käufe und Garantien, siehe docs/entwicklung.md, Abschnitt "Käufe und Garantien"

-- Was jemand zu einem Kauf gesagt hat. Alles andere rechnet die App bei jedem Lesen aus dem, was die Person sehen darf.
-- Deshalb hängt es am Beleg und wird mit ihm sichtbar, verborgen und gelöscht.
create table kauf (
  dokument_id uuid primary key references dokument on delete cascade,
  wunsch text not null check (wunsch in ('aufnehmen', 'ausschliessen')),
  -- Alle drei leer: wie es in den Dokumenten steht
  name text check (length(name) between 1 and 120),
  gekauft_am date,
  garantie_bis date,
  geaendert_am timestamptz not null default now(),
  check (wunsch = 'aufnehmen' or num_nonnulls(name, gekauft_am, garantie_bis) = 0));

alter table kauf enable row level security;
create policy sichtbar on kauf for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on kauf to wm_person;
grant select, insert, update, delete on kauf to wm_dienst;

-- Ob eine Anleitung, eine Garantiekarte oder etwas anderes zu einem Kauf gehört. Ohne Zeile entscheidet die App.
create table kaufunterlage (
  kauf_id uuid not null references dokument on delete cascade,        -- der Beleg
  dokument_id uuid not null references dokument on delete cascade,    -- die Unterlage
  passt boolean not null,
  geaendert_am timestamptz not null default now(),
  primary key (kauf_id, dokument_id),
  check (kauf_id <> dokument_id));
create index on kaufunterlage (dokument_id);

alter table kaufunterlage enable row level security;
-- Sonst verriete die eine, dass es die andere gibt.
create policy sichtbar on kaufunterlage for select to wm_person
  using (exists (select from dokument d where d.id = kauf_id)
    and exists (select from dokument d where d.id = dokument_id));
grant select on kaufunterlage to wm_person;
grant select, insert, update, delete on kaufunterlage to wm_dienst;
