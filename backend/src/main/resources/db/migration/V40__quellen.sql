-- Beliebig viele überwachte Ordner, siehe docs/entwicklung.md, Abschnitt "Überwachte Ordner"

-- "ordner" ist nur lesend eingehängt, die Dateien bleiben dort. "eingangsordner" liegt unter dem Eingang der
-- eigenen Ablage, von dort holt die Wühlmaus sie ab.
alter table quelle drop constraint quelle_art_check,
  add constraint quelle_art_check check (art in ('ordner', 'bestand', 'eingang', 'eingangsordner'));

alter table quelle
  add column pfad text,                              -- beim Ordner ab dem eingehängten, sonst ab der Ablage
  add column besitz text not null default 'inhalt'   -- wem gehört, was hier ankommt
    check (besitz in ('inhalt', 'person', 'gemeinsam')),
  add column aktiv boolean not null default true,
  add column nachgesehen_am timestamptz,             -- zuletzt ohne Fehler
  add constraint quelle_person_check check ((besitz = 'person') = (person_id is not null)),
  add constraint quelle_pfad_check check ((art in ('ordner', 'eingangsordner')) = (pfad is not null));
create unique index quelle_pfad on quelle (art, pfad) where pfad is not null;
create unique index quelle_name on quelle (lower(name));

-- Beides steht beim Dokument und nur, wer eines daraus sehen darf, sieht auch die Quelle.
grant select (name, pfad) on quelle to wm_person;

-- Einer Datei, der das Ende fehlt, lässt die Aufnahme länger Zeit.
alter table fund add column unveraendert_seit timestamptz not null default now();

-- Wie in V15. Nur sieht eine Datei, die noch kein Dokument ist, jetzt die Person, der die Quelle gehört.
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
