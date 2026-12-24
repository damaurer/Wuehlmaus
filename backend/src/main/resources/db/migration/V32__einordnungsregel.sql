-- Was die Wühlmaus aus Korrekturen lernt, siehe docs/entwicklung.md, Abschnitt "Gelernte Regeln"

-- Jede Regel sagt zu einem Absender und einer Art von Dokument genau eines: die Kategorie oder den Besitzer.
create table einordnungsregel (
  id uuid primary key default uuidv7(),
  absender_id uuid not null references absender on delete cascade,
  dokumenttyp_id uuid references dokumenttyp on delete cascade, -- leer: alle Arten
  wirkung text not null check (wirkung in ('kategorie', 'besitz')),
  kategorie_id uuid references kategorie on delete cascade,
  person_id uuid references person on delete cascade, -- bei 'besitz' leer: gemeinsam
  aktiv boolean not null default true,
  von_hand boolean not null default false,           -- jemand hat sie selbst so festgelegt
  -- Woraus sie gelernt ist. Ohne dieses Dokument gilt eine gelernte Regel nicht mehr.
  dokument_id uuid references dokument on delete set null,
  erstellt_am timestamptz not null default now(),
  check ((wirkung = 'kategorie') = (kategorie_id is not null)),
  check (wirkung = 'besitz' or person_id is null),
  check (not von_hand or dokument_id is null),
  unique nulls not distinct (absender_id, dokumenttyp_id, wirkung));
create index einordnungsregel_typ on einordnungsregel (dokumenttyp_id);
create index einordnungsregel_kategorie on einordnungsregel (kategorie_id);
create index einordnungsregel_person on einordnungsregel (person_id);
create index einordnungsregel_dokument on einordnungsregel (dokument_id);

-- Eine Regel nennt Absender, Art und Kategorie. Sehen darf sie nur, wer das alles auch aus Dokumenten kennt.
alter table einordnungsregel enable row level security;
create policy sichtbar on einordnungsregel for select to wm_person
  using (exists (select from absender a where a.id = absender_id)
    and (dokumenttyp_id is null or exists (select from dokumenttyp t where t.id = dokumenttyp_id))
    and (kategorie_id is null or exists (select from kategorie k where k.id = kategorie_id))
    and (dokument_id is null or exists (select from dokument d where d.id = dokument_id)));
grant select on einordnungsregel to wm_person;
grant select, insert, update, delete on einordnungsregel to wm_dienst;

-- Dokumente, von denen Regeln lernen: Ein Mensch hat über ihren Ort entschieden, und alle dürfen sie sehen.
create view vorbild with (security_invoker = true) as
select d.id as dokument_id, d.absender_id, d.dokumenttyp_id, d.kategorie_id,
       -- leeres Feld: gemeinsam, null: niemand
       case when d.gemeinsam then '{}'
            else (select array_agg(b.person_id order by b.person_id) from dokument_besitzer b where b.dokument_id = d.id)
       end as besitz
  from dokument d join zuordnung z on z.dokument_id = d.id
 where z.zustand in ('bestaetigt', 'geaendert') and not d.beschraenkt and d.absender_id is not null;
grant select on vorbild to wm_person, wm_dienst;

-- Ob eine Regel gerade wirkt. Das folgt immer aus dem jetzigen Stand der Dokumente.
create view regel_geltung with (security_invoker = true) as
select g.*, g.aktiv and (g.von_hand or g.belegt and not g.uneinig) as wirkt
  from (
    select r.*,
           -- Das Dokument, aus dem sie gelernt ist, liegt noch so.
           exists (select from vorbild v
                    where v.dokument_id = r.dokument_id and v.absender_id = r.absender_id
                      and case r.wirkung when 'kategorie' then v.kategorie_id = r.kategorie_id
                               else v.besitz = array_remove(array[r.person_id], null) end) as belegt,
           -- Ein anderes Dokument, für das sie gälte, wollte ein Mensch woanders haben.
           exists (select from vorbild v
                    where v.absender_id = r.absender_id
                      and (r.dokumenttyp_id is null or v.dokumenttyp_id = r.dokumenttyp_id)
                      and case r.wirkung when 'kategorie' then v.kategorie_id <> r.kategorie_id
                               else v.besitz <> array_remove(array[r.person_id], null) end) as uneinig
      from einordnungsregel r) g;
grant select on regel_geltung to wm_person, wm_dienst;
