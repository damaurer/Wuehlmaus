-- Umsätze aus Exporten der Bank, siehe docs/entwicklung.md, Abschnitt "Kontobewegungen"

-- Was in einem CAMT- oder CSV-Export steht, so wie es dasteht. Gelesen wird die Datei nur einmal, denn die Zuordnung der
-- Spalten kommt oft erst später.
create table kontoexport (
  dokument_id uuid primary key references dokument on delete cascade,
  art text not null check (art in ('camt', 'csv')),
  konto text not null,                               -- eigene IBAN, leer: steht nur bei den Buchungen oder gar nicht
  kopf text not null,                                -- Überschriften der Spalten. Daran erkennt die App die Bank wieder
  zeilen jsonb not null,                             -- Liste von Listen, siehe die Klasse Kontoexport
  verworfen boolean not null default false);         -- jemand hat gesagt, dass es keiner ist
create index kontoexport_kopf on kontoexport (kopf);

alter table kontoexport enable row level security;
create policy sichtbar on kontoexport for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on kontoexport to wm_person;
grant select, insert, update, delete on kontoexport to wm_dienst;

-- Welche Spalte was bedeutet, einmal je Bank für den ganzen Haushalt. Über ein Konto steht darin nichts.
create table csvzuordnung (
  kopf text primary key,
  spalten jsonb not null,                            -- siehe die Klasse Spaltenwahl
  person_id uuid references person on delete set null,
  geaendert_am timestamptz not null default now());
create index csvzuordnung_person on csvzuordnung (person_id);

alter table csvzuordnung enable row level security;
create policy sichtbar on csvzuordnung for select to wm_person
  using (exists (select from kontoexport k where k.kopf = csvzuordnung.kopf));
grant select on csvzuordnung to wm_person;
grant select, insert, update, delete on csvzuordnung to wm_dienst;

-- Überschneiden sich zwei Exporte, steht dieselbe Buchung in beiden Dokumenten und hat denselben Vorgang. Wer nur eines
-- davon sehen darf, sieht sie trotzdem. Summen zählen jeden Vorgang einmal.
create table buchung (
  dokument_id uuid not null references dokument on delete cascade,
  nr int not null,                                   -- Reihenfolge im Export
  vorgang uuid not null,
  konto text not null,                               -- eigene IBAN, leer: unbekannt
  tag date not null,
  betrag numeric(14, 2) not null,                    -- Ausgaben sind negativ
  waehrung text not null,
  name text not null,                                -- wer das Geld bekommen oder geschickt hat
  iban text not null,                                -- dessen Konto
  zweck text not null,
  referenz text not null,
  primary key (dokument_id, nr));
create index buchung_vorgang on buchung (vorgang);
create index buchung_tag on buchung (tag, betrag);

alter table buchung enable row level security;
create policy sichtbar on buchung for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on buchung to wm_person;
grant select, insert, update, delete on buchung to wm_dienst;

-- Welche Buchung welche Rechnung bezahlt hat, oder dass sie es nicht war
create table zahlungszuordnung (
  dokument_id uuid not null references dokument on delete cascade, -- die Rechnung
  vorgang uuid not null,                             -- buchung.vorgang
  passt boolean not null,
  gelesen text[] not null default '{}',              -- welche Fristen dadurch als bezahlt gelten, frist_erledigt.gelesen
  person_id uuid references person on delete set null, -- leer: von selbst
  seit timestamptz not null default now(),
  primary key (dokument_id, vorgang));
create index zahlungszuordnung_vorgang on zahlungszuordnung (vorgang);
create index zahlungszuordnung_person on zahlungszuordnung (person_id);

alter table zahlungszuordnung enable row level security;
create policy sichtbar on zahlungszuordnung for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id)
    and exists (select from buchung b where b.vorgang = zahlungszuordnung.vorgang));
grant select on zahlungszuordnung to wm_person;
grant select, insert, update, delete on zahlungszuordnung to wm_dienst;

-- Exporte, die schon da sind, noch einmal lesen. E-Rechnungen sind keine.
with export as (
  delete from textstand t
   where exists (select from datei f where f.dokument_id = t.dokument_id
                    and (f.mime in ('application/xml', 'text/xml', 'application/zip', 'text/csv', 'text/tab-separated-values')
                         or f.pfad ilike '%.csv'))
     and not exists (select from erechnung e where e.dokument_id = t.dokument_id)
  returning t.dokument_id)
insert into auftrag (art, angaben, vorrang, braucht_llm, fruehestens_am)
select 'text_gewinnen', jsonb_build_object('dokument', dokument_id), 300, false, now() from export;
