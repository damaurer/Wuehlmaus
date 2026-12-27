-- Fragen nach mehreren Personen, Jahren oder Absendern zugleich, und was der Assistent woraufhin gesucht hat

drop function suche_wortlaut, suche_bedeutung, suchbare_dokumente;

-- Wie bisher (V13), nur mit mehreren Werten je Angabe. Leere Angaben filtern nicht.
create function suchbare_dokumente(
  p_besitzer uuid[], p_jahre int[], p_arten uuid[], p_kategorien uuid[], p_absender uuid[])
returns setof dokument language sql stable as $$
  select d.* from dokument d
   where (select ich()) is not null
     and (not d.beschraenkt or exists (
           select from dokument_sichtbar s where s.dokument_id = d.id and s.person_id = (select ich())))
     and (coalesce(cardinality(p_besitzer), 0) = 0 or d.gemeinsam
           or (d.ordner_id is null and d.eingeliefert_von = any (p_besitzer))
           or exists (select from dokument_besitzer b where b.dokument_id = d.id and b.person_id = any (p_besitzer)))
     and (coalesce(cardinality(p_jahre), 0) = 0 or d.jahr = any (p_jahre))
     and (coalesce(cardinality(p_arten), 0) = 0 or d.dokumenttyp_id = any (p_arten))
     and (coalesce(cardinality(p_kategorien), 0) = 0 or d.kategorie_id = any (p_kategorien))
     and (coalesce(cardinality(p_absender), 0) = 0 or d.absender_id = any (p_absender))
$$;

create function suche_wortlaut(
  p_frage text, p_besitzer uuid[], p_jahre int[], p_arten uuid[], p_kategorien uuid[], p_absender uuid[],
  p_anzahl int)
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
    join suchbare_dokumente(p_besitzer, p_jahre, p_arten, p_kategorien, p_absender) d on d.id = t.dokument_id
   order by t.woerter desc, d.nummer desc, t.id
   limit p_anzahl
$$;

create function suche_bedeutung(
  p_vektor vector, p_modell text, p_besitzer uuid[], p_jahre int[], p_arten uuid[], p_kategorien uuid[],
  p_absender uuid[], p_anzahl int)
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
        select from suchbare_dokumente(p_besitzer, p_jahre, p_arten, p_kategorien, p_absender) d
          join abschnitt a on a.dokument_id = d.id limit 5001) g) <= 5000 then
    return query
      select a.id, (1 - (a.vektor <=> p_vektor))::real
        from suchbare_dokumente(p_besitzer, p_jahre, p_arten, p_kategorien, p_absender) d
        join abschnitt a on a.dokument_id = d.id
       where a.vektor_modell = p_modell and a.vektor is not null
       order by (a.vektor <=> p_vektor) + 0 -- so geht es am Index vorbei
       limit p_anzahl;
  else
    return query
      select a.id, (1 - (a.vektor <=> p_vektor))::real
        from abschnitt a
        join suchbare_dokumente(p_besitzer, p_jahre, p_arten, p_kategorien, p_absender) d on d.id = a.dokument_id
       where a.vektor_modell = p_modell
       order by a.vektor <=> p_vektor
       limit p_anzahl;
  end if;
end $$;

-- Wie bisher (V18).
create or replace function nachrichtentext(p_nachricht uuid) returns text
language sql stable security definer set search_path = public, pg_temp as $$
  select n.text from nachricht n join gespraech g on g.id = n.gespraech_id
   where n.id = p_nachricht and g.person_id = (select ich())
     and (n.text = '' or not exists (
       select from nachricht_beleg b where b.nachricht_id = n.id and not exists (
         select from suchbare_dokumente(null, null, null, null, null) d where d.id = b.dokument_id)))
$$;

revoke all on function suchbare_dokumente, suche_wortlaut, suche_bedeutung from public;
grant execute on function suche_wortlaut, suche_bedeutung to wm_person;

-- Wonach die App für eine Antwort gesucht hat. Nachfragen knüpfen daran an.
alter table nachricht
  add column gesucht text,                           -- leer: gar nicht, etwa nach einem Gruß
  add column gesucht_bei uuid[];                     -- in Dokumenten dieser Personen, leer: aller
grant select (gesucht, gesucht_bei), update (gesucht, gesucht_bei) on nachricht to wm_person;
