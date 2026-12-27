-- Wo das Original auf Papier liegt, siehe docs/entwicklung.md, Abschnitt "Original auf Papier"

-- Ein Baum für alle gemeinsam. Er sagt nichts darüber, ob dort etwas liegt.
create table ort (
  id uuid primary key default uuidv7(),
  eltern_id uuid references ort,                     -- leer: oberste Ebene
  name text not null check (name <> ''),
  art text not null check (art in (
    'ort', 'raum', 'schrank', 'fach', 'ordner', 'register', 'kiste', 'sonstiges')),
  entfernt_am timestamptz);                          -- bleibt stehen, solange Dokumente darauf verweisen können
create unique index ort_name on ort (eltern_id, lower(name)) nulls not distinct where entfernt_am is null;

-- Was ein Mensch dazu gesagt hat. Ohne Zeile folgt der Zustand aus der Datei, siehe original_geltung.
create table original (
  dokument_id uuid primary key references dokument on delete cascade,
  zustand text not null check (zustand in (
    'unbekannt', 'nur_digital', 'vorgeschlagen', 'zugewiesen', 'bestaetigt', 'entliehen', 'vernichtet')),
  ort_id uuid references ort,                        -- bei Entliehenem: wohin es zurückgehört
  bestaetigt_von uuid references person,
  bestaetigt_am timestamptz,
  entliehen_an text,
  entliehen_seit date,
  check (zustand not in ('vorgeschlagen', 'zugewiesen', 'bestaetigt') or ort_id is not null),
  check (zustand in ('vorgeschlagen', 'zugewiesen', 'bestaetigt', 'entliehen') or ort_id is null),
  check ((zustand = 'bestaetigt') = (bestaetigt_von is not null) and
         (zustand = 'bestaetigt') = (bestaetigt_am is not null)),
  check ((zustand = 'entliehen') = (entliehen_an is not null) and
         (zustand = 'entliehen') = (entliehen_seit is not null)));
create index original_ort on original (ort_id) where ort_id is not null;

create function ortspfad(p_ort uuid) returns text[] language sql stable as $$
  with recursive kette as (
    select name, eltern_id, 1 as ebene from ort where id = p_ort
    union all
    select o.name, o.eltern_id, k.ebene + 1 from kette k join ort o on o.id = k.eltern_id)
  select coalesce(array_agg(name order by ebene desc), '{}') from kette
$$;

alter table ort enable row level security;
create policy alle on ort for select to wm_person using ((select ich()) is not null);
alter table original enable row level security;
create policy sichtbar on original for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on ort, original to wm_person;
grant select, insert, update, delete on ort, original to wm_dienst;

-- Was jetzt gilt. Digital Entstandenes ist nur digital, Scans und Fotos gibt es auf Papier. Lässt sich das aus der
-- Datei nicht schließen, fragt die App (fragen), bis es jemand gesagt hat.
create view original_geltung with (security_invoker = true) as
select d.id as dokument_id,
       coalesce(o.zustand, case when s.digital and not s.papier and not s.wartet then 'nur_digital'
                                else 'unbekannt' end) as zustand,
       o.dokument_id is null and t.dokument_id is not null and not s.wartet and s.papier = s.digital as fragen,
       o.ort_id, ortspfad(o.ort_id) as ort,
       coalesce((select r.entfernt_am is not null from ort r where r.id = o.ort_id), false) as ort_entfernt,
       (select p.name from person p where p.id = o.bestaetigt_von) as bestaetigt_von,
       o.bestaetigt_am, o.entliehen_an, o.entliehen_seit
  from dokument d
  left join original o on o.dokument_id = d.id
  left join textstand t on t.dokument_id = d.id
  cross join lateral (
    select coalesce(bool_or(gewinnung in ('textebene', 'struktur')), false) as digital,
           -- Eine leere Seite zwischen anderen sagt nichts, eine Datei nur aus Bildern schon.
           coalesce(bool_or(gewinnung = 'textebene_scan' or gewinnung = 'texterkennung' and guete is not null)
             or bool_and(gewinnung = 'texterkennung'), false) as papier,
           coalesce(bool_or(gewinnung is null), false) as wartet
      from seite where dokument_id = d.id) s;
grant select on original_geltung to wm_person, wm_dienst;
