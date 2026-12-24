-- Stand des Einlesens: was gelesen ist, was wartet, was nicht ging und was jemand von Hand ergänzt hat

create table kategorie (
  id uuid primary key default uuidv7(),
  name text not null,
  vorgegeben boolean not null default false);        -- gehört zum Startsatz, den alle sehen
create unique index kategorie_name on kategorie (lower(name));
insert into kategorie (name, vorgegeben)
select name, true from unnest(array[
  'Arbeit', 'Energie', 'Gesundheit', 'Steuern', 'Versicherung', 'Wohnen']) name;

alter table dokument
  add column kategorie_id uuid references kategorie,
  add column unlesbar boolean not null default false, -- gelesen, aber ohne jeden Text
  add column ergaenzt_am timestamptz;                -- jemand hat Titel und Kategorie von Hand angegeben
create index dokument_kategorie on dokument (kategorie_id);
grant update (kategorie_id, unlesbar, ergaenzt_am) on dokument to wm_dienst;

-- Ein selbst vergebener Name verriete, dass es ein Dokument dazu gibt.
alter table kategorie enable row level security;
create policy sichtbar on kategorie for select to wm_person
  using (vorgegeben or exists (select from dokument d where d.kategorie_id = kategorie.id));
grant select on kategorie to wm_person;
grant select, insert, update, delete on kategorie to wm_dienst;

create index seite_wartet on seite (dokument_id) where gewinnung is null;

update dokument d set unlesbar = true
 where exists (select from textstand t where t.dokument_id = d.id)
   and not exists (select from seite s where s.dokument_id = d.id and (s.gewinnung is null or s.text ~ '\S'));

-- Eine Zeile je Dokument, das die Person der Verbindung sehen darf, und je Datei, die noch kein
-- Dokument ist. Solche Dateien sieht nur der Verwalter, der auch das Dokument bekäme. Die Funktion
-- umgeht den Zeilenschutz, weil Personen weder Funde noch Aufträge lesen dürfen.
create function einlesestand()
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
    select u.id, u.pfad, f.dokument_id, e.seit as gescheitert_am
      from fund u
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
     and (select ich()) = (select p.id from person p where p.rolle = 'verwalter' and p.aktiv order by p.id limit 1)
$$;
revoke all on function einlesestand from public;
grant execute on function einlesestand to wm_person;
