-- Wem eine Nummer gehört, wenn jemand das richtiggestellt hat

-- Hängt wie faktpruefung am Dokument und am abgelesenen Wert statt am Fakt und übersteht deshalb neues Lesen.
-- Beides ist unabhängig: Hier steht nichts darüber, ob der Wert richtig abgelesen ist.
create table faktinhaber (
  id uuid primary key default uuidv7(),
  dokument_id uuid not null references dokument on delete cascade,
  art text not null,
  gelesen text not null,                             -- fakt.vergleichswert
  -- besitzer: wem das Dokument gehört. niemand: dem Absender oder sonst jemandem ohne Konto
  wem text not null check (wem in ('personen', 'besitzer', 'niemand')),
  -- Nur bei 'personen'. Gibt es eine davon nicht mehr, zählt sie nicht mehr.
  personen uuid[] not null default '{}',
  von uuid references person on delete set null,
  am timestamptz not null default now(),
  unique (dokument_id, art, gelesen),
  check ((wem = 'personen') = (cardinality(personen) > 0)));
create index faktinhaber_von on faktinhaber (von);

alter table faktinhaber enable row level security;
create policy sichtbar on faktinhaber for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on faktinhaber to wm_person;
grant select, insert, update, delete on faktinhaber to wm_dienst;

-- Wie bisher (V28), dazu geht vor, wem ein Mensch die Nummer zugeordnet hat. zugeordnet ist dann wahr.
drop view fakt_geltung;
create view fakt_geltung with (security_invoker = true) as
select f.id, f.dokument_id, f.seite, f.anfang, f.ende, f.art, f.bezeichnung,
       coalesce(p.wert, f.wert) as wert,
       coalesce(p.vergleichswert, f.vergleichswert) as vergleichswert,
       f.wert as gelesen,                            -- so steht es im Text der Seite
       f.vergleichswert as gelesen_vergleichswert,
       case when p.wert is null then f.pruefung else 'mensch' end as pruefung,
       case when i.wem is null then f.fremd else i.wem = 'niemand' end as fremd,
       f.person_id, f.gueltig_ab, f.gueltig_bis,
       coalesce(f.gueltig_ab, d.datum) as gilt_ab,   -- leer: Datum unbekannt, nie der Tag des Einlesens
       case when i.wem = 'personen' then array(select q.id from person q where q.id = any (i.personen) order by 1)
            when i.wem = 'niemand' or i.wem is null and f.fremd is not false then '{}'
            when i.wem is null and f.person_id is not null then array[f.person_id]
            else array(select b.person_id from dokument_besitzer b where b.dokument_id = d.id order by 1)
       end as personen,
       case when i.wem is null then f.fremd is false and f.person_id is null and d.gemeinsam
            else i.wem = 'besitzer' and d.gemeinsam
       end as gemeinsam,
       i.wem is not null as zugeordnet
  from fakt f join dokument d on d.id = f.dokument_id
  -- Liest eine bessere Texterkennung den Wert später gleich richtig, gilt die Prüfung auch dafür.
  left join lateral (
    select u.gelesen, u.wert, u.vergleichswert from faktpruefung u
     where u.dokument_id = f.dokument_id and u.art = f.art and f.vergleichswert in (u.gelesen, u.vergleichswert)
     order by u.gelesen = f.vergleichswert desc, u.geprueft_am desc limit 1) p on true
  -- Ebenso die Zuordnung. Sie gilt für dieselbe Nummer im selben Dokument, auch wenn sie dort einmal verlesen ist.
  left join lateral (
    select z.wem, z.personen from faktinhaber z
     where z.dokument_id = f.dokument_id and z.art = f.art
       and z.gelesen in (f.vergleichswert, p.gelesen, p.vergleichswert)
     order by z.gelesen = f.vergleichswert desc, z.am desc limit 1) i on true;
grant select on fakt_geltung to wm_person, wm_dienst;

-- Was eine Bestätigungskarte ändert, ist jetzt immer ein Text aus Schlüssel und Werten und lässt sich übersetzen.
update aktion set vorschau = jsonb_set(vorschau, '{aenderungen}', (
  select jsonb_agg(zeile || (
           select coalesce(jsonb_object_agg(feld.key, jsonb_build_object(
                    'schluessel', 'allgemein.wortlaut', 'werte', jsonb_build_object('text', feld.value))), '{}')
             from jsonb_each(zeile) feld
            where feld.key in ('vorher', 'nachher') and jsonb_typeof(feld.value) = 'string') order by nr)
    from jsonb_array_elements(vorschau -> 'aenderungen') with ordinality as t (zeile, nr)))
 where jsonb_typeof(vorschau -> 'aenderungen') = 'array' and jsonb_array_length(vorschau -> 'aenderungen') > 0;
