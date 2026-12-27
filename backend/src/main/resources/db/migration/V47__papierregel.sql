-- In welchen Papierordner etwas gehört, siehe docs/entwicklung.md, Abschnitt "Abheften"

-- Gilt für einen Ordner der App oder mehrere: „Steuern 2026 gehört in den Ordner Steuern 2026“.
create table papierregel (
  id uuid primary key default uuidv7(),
  ort_id uuid not null references ort on delete cascade,
  kategorie_id uuid not null references kategorie on delete cascade,
  besitz text not null check (besitz in ('alle', 'gemeinsam', 'person')),
  person_id uuid references person on delete cascade,
  jahr int,                                          -- leer: jedes Jahr
  check ((besitz = 'person') = (person_id is not null)),
  unique nulls not distinct (kategorie_id, besitz, person_id, jahr));
create index papierregel_ort on papierregel (ort_id);
create index papierregel_person on papierregel (person_id);

-- Eine Kategorie, die jemand nur aus verborgenen Dokumenten kennen könnte, verrät auch die Regel nicht.
alter table papierregel enable row level security;
create policy sichtbar on papierregel for select to wm_person
  using (exists (select from kategorie k where k.id = kategorie_id));
grant select on papierregel to wm_person;
grant select, insert, update, delete on papierregel to wm_dienst;

-- Wohin Papier aus einem Ordner der App gehört, leer ohne Regel. Die genauere gewinnt, erst nach Person, dann nach Jahr.
create function papierziel(p_ordner uuid) returns uuid language sql stable as $$
  select r.ort_id
    from ordner jahr
    join ordner kategorie on kategorie.id = jahr.eltern_id
    join ordner besitz on besitz.id = kategorie.eltern_id
    join papierregel r on r.kategorie_id = kategorie.kategorie_id
   where jahr.id = p_ordner
     and (r.jahr is null or r.jahr::text = jahr.name)
     and case r.besitz when 'person' then r.person_id = besitz.person_id
                       when 'gemeinsam' then besitz.person_id is null
                       else true end
   order by r.besitz = 'alle', r.jahr nulls last
   limit 1
$$;

-- Was ein Mensch gesagt hat, steht in original, und nur das. Vorgeschlagenes und Zugewiesenes folgt immer aus den
-- Regeln, siehe original_geltung.
alter table original add constraint original_von_menschen check (zustand not in ('vorgeschlagen', 'zugewiesen'));

-- Was die Datei und ihre Herkunft darüber verraten, ob es ein Dokument auf Papier gibt, wie in V37. Neu ist: Was nur mit
-- E-Mails kam, ist nie Papier. Trifft beides nicht zu, ist es unklar oder noch nicht gelesen.
create view papierart with (security_invoker = true) as
select d.id as dokument_id, s.wartet,
       s.digital and not s.papier and not s.wartet or e.nur_email as nur_digital,
       s.papier and not s.digital and not s.wartet and not e.nur_email as auf_papier
  from dokument d
  cross join lateral (
    select coalesce(bool_or(gewinnung in ('textebene', 'struktur')), false) as digital,
           -- Eine leere Seite zwischen anderen sagt nichts, eine Datei nur aus Bildern schon.
           coalesce(bool_or(gewinnung = 'textebene_scan' or gewinnung = 'texterkennung' and guete is not null)
             or bool_and(gewinnung = 'texterkennung'), false) as papier,
           coalesce(bool_or(gewinnung is null), false) as wartet
      from seite where dokument_id = d.id) s
  cross join lateral (
    select coalesce(bool_and(q.art = 'postfach'), false) as nur_email
      from herkunft h join quelle q on q.id = h.quelle_id where h.dokument_id = d.id) e;
grant select on papierart to wm_person, wm_dienst;

-- Wie bisher, dazu: Weiß niemand, wo ein Papier liegt, sagt die passende Regel, wohin es gehört. Solange der Ordner in
-- der App ein Vorschlag ist, ist es auch der Ort (bis offen_bis). Welche Dokumente das sind, sagt ebenso Abheften.java.
create or replace view original_geltung with (security_invoker = true) as
select d.id as dokument_id,
       case when z.ort_id is null
              then coalesce(o.zustand, case when p.nur_digital then 'nur_digital' else 'unbekannt' end)
            when v.frist_bis is not null then 'vorgeschlagen'
            else 'zugewiesen' end as zustand,
       o.dokument_id is null and t.dokument_id is not null
         and not p.wartet and not p.nur_digital and not p.auf_papier as fragen,
       coalesce(z.ort_id, o.ort_id) as ort_id, ortspfad(coalesce(z.ort_id, o.ort_id)) as ort,
       coalesce((select r.entfernt_am is not null from ort r where r.id = o.ort_id), false) as ort_entfernt,
       (select w.name from person w where w.id = o.bestaetigt_von) as bestaetigt_von,
       o.bestaetigt_am, o.entliehen_an, o.entliehen_seit,
       case when z.ort_id is not null then v.frist_bis end as offen_bis
  from dokument d
  join papierart p on p.dokument_id = d.id
  left join original o on o.dokument_id = d.id
  left join textstand t on t.dokument_id = d.id
  left join zuordnung v on v.dokument_id = d.id and v.zustand = 'vorgeschlagen'
  left join lateral (
    select papierziel(d.ordner_id) as ort_id
     where o.zustand = 'unbekannt' or o.dokument_id is null and p.auf_papier) z on true;
