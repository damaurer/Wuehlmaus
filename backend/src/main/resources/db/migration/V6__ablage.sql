-- Wo die Dateien liegen. Die Id steht auch als Kennzeichen in der Ablage selbst. So fällt auf, wenn
-- dort etwas anderes oder nichts eingehängt ist.
create table ablage (
  id uuid primary key,
  art text not null check (art in ('ordner')),
  angelegt_am timestamptz not null default now());
-- Je Installation gibt es eine.
create unique index ablage_nur_eine on ablage ((true));

-- Bewusst ohne Rechte für wm_person
alter table ablage enable row level security;
grant select, insert, update, delete on ablage to wm_dienst;
