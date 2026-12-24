-- Fakten aus Dokumenten: Nummern, Beträge, Fristen und andere Angaben, jede mit ihrer Fundstelle

-- PDF-Dateien aus Scannern bringen oft Text mit, den ein anderes Programm vom Bild abgelesen hat.
alter table seite
  drop constraint seite_gewinnung_check,
  add constraint seite_gewinnung_check
    check (gewinnung in ('textebene', 'struktur', 'texterkennung', 'textebene_scan')),
  drop constraint seite_lage_nur_auf_festen_seiten,
  add constraint seite_lage_nur_auf_festen_seiten
    check (gewinnung in ('textebene', 'texterkennung', 'textebene_scan') or woerter is null);

-- Prüfziffer nach ISO 7064, modulo 97. Die Länge je Land prüft die Klasse Pruefziffern.
create function iban_stimmt(iban text) returns boolean language sql immutable strict as $$
  select case when iban ~ '^[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}$' then (
    select string_agg(case when z between '0' and '9' then z else (ascii(z) - 55)::text end, '' order by nr)::numeric
      from regexp_split_to_table(substr(iban, 5) || substr(iban, 1, 4), '') with ordinality as t (z, nr)) % 97 = 1
  else false end
$$;

create table fakt (
  id uuid primary key default uuidv7(),
  dokument_id uuid not null,
  seite int not null,
  anfang int not null check (anfang >= 0),           -- Stelle in seite.text, gezählt wie in Java und JavaScript
  ende int not null,
  art text not null check (art in (
    'iban', 'steuer_id', 'steuernummer', 'nummer', 'betrag', 'frist', 'datum', 'sonstiges')),
  bezeichnung text,                                  -- wie das LLM sie nennt, etwa "Rechnungsnummer". Leer: sagt die Art
  wert text not null,                                -- steht genau so in seite.text
  -- Unabhängig von der Schreibweise: Beträge als 1234.50, Tage als 2025-02-13, Monate als 2025-02, sonst nur
  -- Buchstaben und Ziffern
  vergleichswert text not null check (vergleichswert <> ''),
  -- offen: von einem Bild abgelesen, oder die Prüfziffer ist falsch. text: stand als Text in der Datei
  pruefung text not null check (pruefung in ('offen', 'text', 'pruefziffer')),
  fremd boolean,                                     -- gehört dem Absender oder sonst jemandem. Leer: noch nicht bestimmt
  person_id uuid references person on delete cascade, -- leer: gilt für die Besitzer des Dokuments
  gueltig_ab date,                                   -- leer: ab dem Datum des Dokuments
  gueltig_bis date,
  -- Wird eine Seite neu gelesen, verschwinden auch ihre Fakten.
  foreign key (dokument_id, seite) references seite (dokument_id, nr) on delete cascade,
  unique nulls not distinct (dokument_id, art, bezeichnung, vergleichswert),
  check (ende > anfang),
  check (person_id is null or fremd is false),
  check (art <> 'iban' or pruefung = 'offen' or iban_stimmt(vergleichswert)));
create index fakt_wert on fakt (art, vergleichswert);
create index fakt_seite on fakt (dokument_id, seite);
create index fakt_person on fakt (person_id) where person_id is not null;

alter table fakt enable row level security;
create policy sichtbar on fakt for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on fakt to wm_person;
grant select, insert, update, delete on fakt to wm_dienst;

-- Wen ein Fakt betrifft und ab wann er gilt. Beides folgt dem Dokument, wenn der Fakt selbst nichts dazu sagt.
-- Deshalb stimmt es auch, wenn jemand Besitzer oder Datum später berichtigt.
create view fakt_geltung with (security_invoker = true) as
select f.*,
       coalesce(f.gueltig_ab, d.datum) as gilt_ab,   -- leer: Datum unbekannt, nie der Tag des Einlesens
       case when f.fremd is not false then '{}'
            when f.person_id is not null then array[f.person_id]
            else array(select b.person_id from dokument_besitzer b where b.dokument_id = d.id order by 1)
       end as personen,
       f.fremd is false and f.person_id is null and d.gemeinsam as gemeinsam
  from fakt f join dokument d on d.id = f.dokument_id;
grant select on fakt_geltung to wm_person, wm_dienst;

-- Dokumente, die schon gelesen sind. Vorrang und Kennzeichen wie in der Klasse Mustersuche.
insert into auftrag (art, angaben, vorrang, braucht_llm, einmalig, fruehestens_am)
select 'fakten_muster', jsonb_build_object('dokument', d.id), case when d.altbestand then 1200 else 200 end, false,
       'fakten_muster:' || d.id || ':' || (extract(epoch from t.gelesen_am) * 1000000)::bigint, now()
  from dokument d join textstand t on t.dokument_id = d.id
 where exists (select from seite s where s.dokument_id = d.id and s.text ~ '\S')
   and not exists (select from seite s where s.dokument_id = d.id and s.gewinnung is null);
