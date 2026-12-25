-- Notizen sind Dokumente ohne Datei, siehe docs/entwicklung.md, Abschnitt "Notizen"

create table notiz (
  dokument_id uuid primary key references dokument on delete cascade,
  text text not null check (text ~ '\S' and length(text) <= 4000));
alter table notiz enable row level security;
create policy sichtbar on notiz for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on notiz to wm_person;
grant select, insert, update, delete on notiz to wm_dienst;

-- Gelöschtes bleibt noch 30 Tage stehen, sehen kann es niemand mehr.
alter table dokument
  add column geloescht_am timestamptz,
  add column geloescht_von uuid references person,
  add check ((geloescht_am is null) = (geloescht_von is null));
create index dokument_geloescht on dokument (geloescht_am) where geloescht_am is not null;
grant update (geloescht_am, geloescht_von) on dokument to wm_dienst;

-- Wie in V8. Nur ist Gelöschtes für alle verborgen.
create or replace function berechne_dokumente(ids uuid[]) returns void language plpgsql as $$
begin
  perform from dokument where id = any (ids) order by id for no key update;
  update dokument d set beschraenkt = neu.beschraenkt
    from (select d.id, d.geloescht_am is not null or d.ordner_id is null or d.beschraenkt_selbst
                       or o.beschraenkt as beschraenkt
            from dokument d left join ordner o on o.id = d.ordner_id
           where d.id = any (ids)) neu
   where d.id = neu.id and d.beschraenkt <> neu.beschraenkt;
  delete from dokument_sichtbar where dokument_id = any (ids);
  insert into dokument_sichtbar (dokument_id, person_id)
  select d.id, p.id
    from dokument d left join ordner o on o.id = d.ordner_id cross join person p
   where d.id = any (ids) and d.beschraenkt and d.geloescht_am is null
     and case when d.ordner_id is null then p.id = d.eingeliefert_von
              else not o.beschraenkt or exists (
                select from ordner_sichtbar s where s.ordner_id = o.id and s.person_id = p.id) end
     and (not d.beschraenkt_selbst or exists (
           select from zugriff_person z where z.dokument_id = d.id and z.person_id = p.id));
end $$;
drop trigger rechte_geaendert on dokument;
create trigger rechte_geaendert after update of ordner_id, eingeliefert_von, beschraenkt_selbst, geloescht_am on dokument
  for each row execute function bei_dokument();

-- Wer etwas gelöscht hat, behält die Karte dazu im Chat und kann es dort zurückholen.
create function selbst_geloescht(p_dokument uuid, p_person uuid) returns boolean
language sql stable security definer set search_path = public, pg_temp as $$
  select exists (select from dokument where id = p_dokument and geloescht_von = p_person)
$$;
revoke all on function selbst_geloescht from public;
grant execute on function selbst_geloescht to wm_person, wm_dienst;

create or replace function alle_sichtbar(p_dokumente uuid[], p_person uuid) returns boolean
language sql stable as $$
  select p_person is not null and not exists (
    select from unnest(p_dokumente) as gesucht (id) where not exists (
      select from dokument d where d.id = gesucht.id and (not d.beschraenkt or exists (
        select from dokument_sichtbar s where s.dokument_id = d.id and s.person_id = p_person)))
      and not selbst_geloescht(gesucht.id, p_person))
$$;

-- Der einzige Weg, auf dem etwas aus dem Protokoll verschwindet. Auch die Karten im Chat nennen den Text.
create function entferne_geloeschte() returns int
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  ids uuid[];
begin
  select coalesce(array_agg(id), '{}') into ids from (
    select d.id from dokument d join notiz n on n.dokument_id = d.id
     where d.geloescht_am < now() - interval '30 days' order by d.id for update of d);
  delete from aktion where dokumente && ids or angaben ->> 'dokument' = any (ids::text[]);
  update protokoll set vorher = null, nachher = null where dokument_id = any (ids);
  delete from dokument where id = any (ids);
  return cardinality(ids);
end $$;
revoke all on function entferne_geloeschte from public;
grant execute on function entferne_geloeschte to wm_dienst;

-- Wie in V40. Nur haben Notizen keine Datei, die zu lesen wäre.
create or replace function einlesestand()
returns table (id uuid, nummer bigint, titel text, pfad text, zustand text, grund text, seit timestamptz)
language sql stable security definer
set search_path = public, pg_temp
set jit = off -- das Übersetzen dauerte viel länger als die Abfrage
as $$
  with fehler as materialized (
    select a.art, a.angaben, max(a.beendet_am) as seit from auftrag a
     where a.zustand = 'gescheitert' and a.art in ('datei_aufnehmen', 'text_gewinnen', 'text_erkennen')
     group by a.art, a.angaben),
  offen as materialized (
    select u.id, u.pfad, q.person_id, f.dokument_id, e.seit as gescheitert_am
      from fund u
      join quelle q on q.id = u.quelle_id
      left join datei f on f.quelle_id = u.quelle_id and f.pfad = u.pfad
      left join fehler e on e.art = 'datei_aufnehmen' and e.angaben ->> 'fund' = u.id::text),
  geaendert as (
    select o.dokument_id, max(o.gescheitert_am) as gescheitert_am from offen o
     where o.dokument_id is not null group by o.dokument_id),
  gescheitert as (
    select e.art, e.angaben ->> 'dokument' as dokument, max(e.seit) as seit from fehler e
     where e.art <> 'datei_aufnehmen' group by e.art, e.angaben ->> 'dokument'),
  dateien as (
    select f.dokument_id, bool_or(f.vermisst_seit is null) as da, max(f.vermisst_seit) as vermisst_seit
      from datei f group by f.dokument_id),
  stand as materialized (
    select d.id, d.nummer, d.titel, d.unlesbar, d.ergaenzt_am is not null as ergaenzt,
           t.ergebnis, t.gelesen_am, t.dokument_id is not null as aktuell,
           exists (select from seite s where s.dokument_id = d.id and s.gewinnung is null) as wartet,
           coalesce(o.da, false) as da, o.vermisst_seit,
           g.dokument_id is not null as geaendert, g.gescheitert_am as aufnahme_gescheitert,
           lesen.seit as lesen_gescheitert, ablesen.seit as ablesen_gescheitert
      from dokument d
      left join dateien o on o.dokument_id = d.id
      left join textstand t on t.dokument_id = d.id and exists (
        select from datei f where f.dokument_id = t.dokument_id and f.sha256 = t.sha256)
      left join geaendert g on g.dokument_id = d.id
      left join gescheitert lesen on lesen.art = 'text_gewinnen' and lesen.dokument = d.id::text
      left join gescheitert ablesen on ablesen.art = 'text_erkennen' and ablesen.dokument = d.id::text
     where (select ich()) is not null
       and not exists (select from notiz n where n.dokument_id = d.id)
       and (not d.beschraenkt or exists (
             select from dokument_sichtbar s where s.dokument_id = d.id and s.person_id = (select ich())))),
  beurteilt as (
    select s.*, u.grund, u.seit from stand s cross join lateral (
      select case
          when s.aufnahme_gescheitert is not null then 'nicht_geholt'
          when not s.aktuell and s.lesen_gescheitert is not null then 'nicht_geholt'
          when s.aktuell and s.wartet and s.ablesen_gescheitert is not null then 'nicht_abgelesen'
          when (not s.aktuell or s.wartet) and not s.da then 'datei_fehlt'
          when s.aktuell and s.unlesbar and s.ergebnis = 'gelesen' then 'ohne_text'
          when s.aktuell and s.unlesbar then s.ergebnis end,
        case
          when s.aufnahme_gescheitert is not null then s.aufnahme_gescheitert
          when not s.aktuell and s.lesen_gescheitert is not null then s.lesen_gescheitert
          when s.aktuell and s.wartet and s.ablesen_gescheitert is not null then s.ablesen_gescheitert
          when (not s.aktuell or s.wartet) and not s.da then s.vermisst_seit
          else s.gelesen_am end) u (grund, seit))
  select b.id, b.nummer, b.titel,
         case when b.grund is not null then (
           select f.pfad from datei f where f.dokument_id = b.id
            order by f.vermisst_seit is not null, f.ablage_id is null, f.id limit 1) end,
         case when b.grund is not null and b.ergaenzt then 'von_hand'
              when b.grund is not null then 'gescheitert'
              when not b.aktuell or b.wartet or b.geaendert then 'wartend'
              else 'gelesen' end,
         b.grund, b.seit
    from beurteilt b
  union all
  select o.id, null, regexp_replace(o.pfad, '^.*/', ''), o.pfad,
         case when o.gescheitert_am is null then 'wartend' else 'gescheitert' end,
         case when o.gescheitert_am is not null then 'nicht_geholt' end, o.gescheitert_am
    from offen o
   where o.dokument_id is null
     and (select ich()) = coalesce(o.person_id, (
       select p.id from person p where p.rolle = 'verwalter' and p.aktiv order by p.id limit 1))
$$;
