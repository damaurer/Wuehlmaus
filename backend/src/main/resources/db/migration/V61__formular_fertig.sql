-- Vorausgefüllte Formulare prüfen und fertigstellen, siehe docs/entwicklung.md, Abschnitt "Formulare"

alter table formular
  add column zugeordnet_am timestamptz;              -- seitdem sehen Personen etwas davon
update formular set zugeordnet_am = now() where zugeordnet;
alter table formular add check (not zugeordnet or zugeordnet_am is not null);

alter table formularfeld
  add column optionen text[] not null default '{}',  -- nur bei einer Auswahl, in der Reihenfolge der Datei
  add column mehrzeilig boolean not null default false,
  add column lage int[] check (cardinality(lage) = 4); -- links, oben, rechts, unten in Zehntausendsteln der Seite

-- Was eine Person selbst in ein Feld geschrieben hat. Hängt nicht an formular: Liest die App die Datei noch einmal, bleibt
-- es stehen. Es gilt, solange die Datei dieselbe ist.
create table formulareintrag (
  dokument_id uuid not null references dokument on delete cascade,
  person_id uuid not null references person on delete cascade,
  sha256 bytea not null check (length(sha256) = 32),
  nr int not null check (nr > 0),
  wert text not null check (length(wert) <= 2000),   -- leer: Das Feld soll leer bleiben
  geaendert_am timestamptz not null default now(),
  primary key (dokument_id, person_id, sha256, nr));
create index formulareintrag_person on formulareintrag (person_id);

-- Wie bei stammdatum: Niemand sonst sieht oder ändert sie. Der Dienst führt nur Bestätigungskarten aus.
alter table formulareintrag enable row level security;
create policy eigene on formulareintrag to wm_person
  using (person_id = (select ich()) and exists (select from dokument d where d.id = dokument_id))
  with check (person_id = (select ich()) and exists (select from dokument d where d.id = dokument_id));
grant select, insert, update, delete on formulareintrag to wm_person, wm_dienst;

-- Gilt für alle, die das Dokument sehen: Abgeschickt ist ein Formular nur einmal.
create table formular_erledigt (
  dokument_id uuid primary key references dokument on delete cascade,
  sha256 bytea not null check (length(sha256) = 32), -- mit einer neuen Datei ist es wieder offen
  person_id uuid references person on delete set null,
  erledigt_am timestamptz not null default now());
create index formular_erledigt_person on formular_erledigt (person_id);

alter table formular_erledigt enable row level security;
create policy sichtbar on formular_erledigt for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on formular_erledigt to wm_person;
grant select, insert, update, delete on formular_erledigt to wm_dienst;

-- Ausgefüllte Fassungen eines Formulars liegen neben dem Original. Bei allem anderen fehlt beides.
alter table datei
  add column fassung_am timestamptz,
  add column fassung_von uuid references person on delete set null,
  add check (fassung_am is null or ablage_id is not null and not duplikat),
  add check (fassung_von is null or fassung_am is not null);
create index datei_fassung_von on datei (fassung_von) where fassung_von is not null;

-- Wie in V42, nur ohne die ausgefüllten Fassungen. Die liest niemand.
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
      from datei f where f.fassung_am is null group by f.dokument_id),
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
           select f.pfad from datei f where f.dokument_id = b.id and f.fassung_am is null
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

-- Zu schon gelesenen Formularen fehlt, was in Listen zur Wahl steht. Vorrang wie in der Klasse Formularlesung.
insert into auftrag (art, angaben, vorrang, braucht_llm, einmalig, fruehestens_am)
select 'formular_lesen', jsonb_build_object('dokument', d.id), case when d.altbestand then 1250 else 250 end, false,
       'formular_optionen:' || d.id, now()
  from dokument d join textstand t on t.dokument_id = d.id
 where exists (select from formular f where f.dokument_id = d.id);
