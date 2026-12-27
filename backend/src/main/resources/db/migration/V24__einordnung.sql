-- Die automatische Einordnung: was ein Dokument ist, von wem, von wann und in welchen Ordner es gehört

insert into dokumenttyp (name) values
  ('Bescheid'), ('Rechnung'), ('Vertrag'), ('Lohnabrechnung'), ('Brief'), ('Bescheinigung'), ('Quittung'),
  ('Kontoauszug'), ('Mahnung'), ('Sonstiges')
on conflict do nothing;

-- Den Namen sieht nur, wer ein solches Dokument sehen darf, wie beim Absender.
create policy sichtbar on dokumenttyp for select to wm_person
  using (exists (select from dokument d where d.dokumenttyp_id = dokumenttyp.id));
grant select on dokumenttyp to wm_person;

alter table dokument
  add column datum date,                             -- das im Dokument steht
  add column titel_von_hand boolean not null default false; -- die Einordnung ändert ihn dann nicht mehr
grant update (datum, titel_von_hand) on dokument to wm_dienst;
update dokument d set titel_von_hand = true
 where d.ergaenzt_am is not null
    or exists (select from protokoll p
                where p.art = 'dokument_umbenannt' and p.nachher ->> 'dokument' = d.nummer::text);

-- In welchen Ordner ein Dokument kam und warum. Frühere Zuordnungen bleiben als "ersetzt" stehen.
create table zuordnung (
  id uuid primary key default uuidv7(),
  dokument_id uuid not null references dokument on delete cascade,
  ordner_id uuid not null references ordner on delete cascade,
  zustand text not null check (zustand in ('vorgeschlagen', 'bestaetigt', 'geaendert', 'automatisch', 'ersetzt')),
  unsicher boolean not null,
  teilweise_gelesen boolean not null,                -- das LLM hat nur den Anfang und Überschriften gesehen
  gruende jsonb not null,                            -- [{"art": …, "text": …}], nie etwas über andere Dokumente
  erstellt_am timestamptz not null default now());
create unique index zuordnung_gueltige on zuordnung (dokument_id) where zustand <> 'ersetzt';
create index zuordnung_dokument on zuordnung (dokument_id);
create index zuordnung_ordner on zuordnung (ordner_id);

-- Wohin es auch gepasst hätte, das Wahrscheinlichste zuerst. Diese Ordner muss es noch nicht geben.
create table zuordnung_alternative (
  zuordnung_id uuid not null references zuordnung on delete cascade,
  nr int not null,
  person_id uuid references person on delete cascade, -- leer: gemeinsam
  kategorie_id uuid not null references kategorie on delete cascade,
  primary key (zuordnung_id, nr));

alter table zuordnung enable row level security;
create policy sichtbar on zuordnung for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id)
    and exists (select from ordner o where o.id = ordner_id));
alter table zuordnung_alternative enable row level security;
create policy sichtbar on zuordnung_alternative for select to wm_person
  using (exists (select from zuordnung z where z.id = zuordnung_id)
    and exists (select from kategorie k where k.id = kategorie_id));
grant select on zuordnung, zuordnung_alternative to wm_person;
grant select, insert, update, delete on zuordnung, zuordnung_alternative to wm_dienst;

-- Dokumente, die schon gelesen sind. Vorrang und Kennzeichen wie in der Klasse Einordnung.
insert into auftrag (art, angaben, vorrang, braucht_llm, einmalig, fruehestens_am)
select 'dokument_einordnen', jsonb_build_object('dokument', d.id), case when d.altbestand then 1500 else 500 end,
       true, 'dokument_einordnen:' || d.id || ':' || encode(t.sha256, 'hex'), now()
  from dokument d join textstand t on t.dokument_id = d.id
 where d.ordner_id is null
   and exists (select from seite s where s.dokument_id = d.id and s.text ~ '\S')
   and not exists (select from seite s where s.dokument_id = d.id and s.nr <= 10 and s.gewinnung is null);
