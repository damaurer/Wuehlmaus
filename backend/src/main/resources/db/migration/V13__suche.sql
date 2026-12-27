-- Die Suche: nach Wortlaut und Bedeutung zugleich, nur in Dokumenten, die die Person sehen darf

create table absender (
  id uuid primary key default uuidv7(),
  name text not null);
create unique index absender_name on absender (lower(name));

-- Beides steht erst fest, wenn das Dokument eingeordnet ist.
alter table dokument
  add column absender_id uuid references absender,
  add column jahr smallint;                          -- dem es zugeordnet ist, nicht immer das seines Datums
create index dokument_absender on dokument (absender_id);
create index dokument_typ on dokument (dokumenttyp_id);
create index dokument_jahr on dokument (jahr);
grant update (absender_id, jahr) on dokument to wm_dienst;

-- Bewusst ohne Rechte für wm_person, wie dokumenttyp: Ein Name verriete, dass es ein Dokument von ihm gibt.
alter table absender enable row level security;
grant select, insert, update, delete on absender to wm_dienst;

-- Der Zeilenschutz auf abschnitt schaltet den Index für den Volltext ab. Deshalb umgehen ihn die
-- Suchfunktionen und lesen Dokumente nur über diese hier. Leere Angaben filtern nicht.
create function suchbare_dokumente(p_besitzer uuid, p_jahr int, p_art uuid, p_absender uuid)
returns setof dokument language sql stable as $$
  select d.* from dokument d
   where (select ich()) is not null
     and (not d.beschraenkt or exists (
           select from dokument_sichtbar s where s.dokument_id = d.id and s.person_id = (select ich())))
     and (p_besitzer is null or d.gemeinsam
           or (d.ordner_id is null and d.eingeliefert_von = p_besitzer)
           or exists (select from dokument_besitzer b where b.dokument_id = d.id and b.person_id = p_besitzer))
     and (p_jahr is null or d.jahr = p_jahr)
     and (p_art is null or d.dokumenttyp_id = p_art)
     and (p_absender is null or d.absender_id = p_absender)
$$;

-- Die Wörter der Frage in ihrer Grundform. Füllwörter und Satzzeichen fallen weg.
create function suchwoerter(p_frage text) returns setof tsquery language sql immutable as $$
  select ('''' || replace(replace(w, '\', '\\'), '''', '''''') || '''')::tsquery
    from unnest(tsvector_to_array(to_tsvector('deutsch', p_frage))) w
$$;

-- Je Abschnitt der Anteil der Wörter aus der Frage, die darin vorkommen.
create function suche_wortlaut(
  p_frage text, p_besitzer uuid, p_jahr int, p_art uuid, p_absender uuid, p_anzahl int)
returns table (abschnitt_id uuid, anteil real)
language sql stable security definer
set search_path = public, pg_temp
set enable_seqscan = off -- sonst liest PostgreSQL bei häufigen Wörtern lieber alle Texte, das dauert viel länger
set work_mem = '64MB'
as $$
  with wort as materialized (
    select gesucht from suchwoerter(p_frage) gesucht)
  select t.id, (t.woerter::real / (select count(*) from wort))::real
    from (select a.id, a.dokument_id, count(*) as woerter
            from wort join abschnitt a on a.volltext @@ wort.gesucht
           group by a.id, a.dokument_id) t
    join suchbare_dokumente(p_besitzer, p_jahr, p_art, p_absender) d on d.id = t.dokument_id
   order by t.woerter desc, d.nummer desc, t.id
   limit p_anzahl
$$;

-- Die Abschnitte, deren Vektor dem der Frage am ähnlichsten ist. 1 heißt gleich. Ohne Vektor keine.
create function suche_bedeutung(
  p_vektor vector, p_modell text, p_besitzer uuid, p_jahr int, p_art uuid, p_absender uuid, p_anzahl int)
returns table (abschnitt_id uuid, aehnlichkeit real)
language plpgsql stable security definer
set search_path = public, pg_temp
set plan_cache_mode = force_custom_plan
set hnsw.ef_search = 200
-- Sucht weiter, bis genug Treffer den Filter überstehen. Sonst fehlten fast alle.
set hnsw.iterative_scan = 'strict_order'
set hnsw.max_scan_tuples = 200000
as $$
begin
  if p_vektor is null then
    return;
  end if;
  -- Bleibt vom Filter wenig übrig, ist es schneller und vollständig, alles davon zu vergleichen.
  if (select count(*) from (
        select from suchbare_dokumente(p_besitzer, p_jahr, p_art, p_absender) d
          join abschnitt a on a.dokument_id = d.id limit 5001) g) <= 5000 then
    return query
      select a.id, (1 - (a.vektor <=> p_vektor))::real
        from suchbare_dokumente(p_besitzer, p_jahr, p_art, p_absender) d
        join abschnitt a on a.dokument_id = d.id
       where a.vektor_modell = p_modell and a.vektor is not null
       order by (a.vektor <=> p_vektor) + 0 -- so geht es am Index vorbei
       limit p_anzahl;
  else
    return query
      select a.id, (1 - (a.vektor <=> p_vektor))::real
        from abschnitt a
        join suchbare_dokumente(p_besitzer, p_jahr, p_art, p_absender) d on d.id = a.dokument_id
       where a.vektor_modell = p_modell
       order by a.vektor <=> p_vektor
       limit p_anzahl;
  end if;
end $$;

revoke all on function suchbare_dokumente, suchwoerter, suche_wortlaut, suche_bedeutung from public;
grant execute on function suchwoerter, suche_wortlaut, suche_bedeutung to wm_person;
