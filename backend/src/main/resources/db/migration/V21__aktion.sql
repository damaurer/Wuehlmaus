-- Bestätigungskarten: Änderungen, die im Chat vorbereitet sind und erst nach einem Tipp der Person gelten

-- Ob die Person alle diese Dokumente sehen darf. Ein gelöschtes sieht niemand.
create function alle_sichtbar(p_dokumente uuid[], p_person uuid) returns boolean
language sql stable as $$
  select p_person is not null and not exists (
    select from unnest(p_dokumente) as gesucht (id) where not exists (
      select from dokument d where d.id = gesucht.id and (not d.beschraenkt or exists (
        select from dokument_sichtbar s where s.dokument_id = d.id and s.person_id = p_person))))
$$;

create table aktion (
  id uuid primary key default uuidv7(),
  person_id uuid not null references person on delete cascade,
  nachricht_id uuid not null unique references nachricht on delete cascade, -- die Antwort mit der Karte
  art text not null,
  angaben jsonb not null,                           -- genau das wird ausgeführt
  vorschau jsonb not null,                          -- genau das zeigt die Karte
  dokumente uuid[] not null,                        -- alle, die sich ändern
  zustand text not null default 'offen'
    check (zustand in ('offen', 'ausgefuehrt', 'abgelehnt', 'zurueckgenommen')),
  gueltig_bis timestamptz not null);

-- Angaben und Vorschau nennen Titel. Darf die Person eines der Dokumente nicht mehr sehen, gibt es
-- deshalb die ganze Karte nicht mehr. Den Zustand ändert nur der Dienst, alles andere niemand.
alter table aktion enable row level security;
create policy eigene_lesen on aktion for select to wm_person
  using (person_id = (select ich()) and alle_sichtbar(dokumente, person_id));
create policy eigene_schreiben on aktion for insert to wm_person
  with check (person_id = (select ich()) and zustand = 'offen' and alle_sichtbar(dokumente, person_id)
    and exists (select from nachricht n where n.id = nachricht_id));
grant select, insert on aktion to wm_person;
grant select, update (zustand) on aktion to wm_dienst;

-- Auf einen Auftrag antwortet die App selbst, ohne LLM.
alter table nachricht add column auftrag boolean not null default false;
grant select (auftrag), update (auftrag) on nachricht to wm_person;
