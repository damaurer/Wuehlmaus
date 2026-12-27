-- Was XRechnung und ZUGFeRD in ihren Daten sagen, jede Angabe mit ihrer Stelle in der lesbaren Ansicht

create table erechnung (
  dokument_id uuid primary key references dokument on delete cascade,
  seite int not null,                                -- dort steht die lesbare Ansicht
  format text not null,                              -- zum Beispiel XRechnung
  gutschrift boolean not null,
  -- Liste aus feld, wert, vergleichswert, anfang und ende, siehe die Klasse ERechnung
  angaben jsonb not null,
  -- Wird das Dokument neu gelesen, entsteht auch das neu.
  foreign key (dokument_id, seite) references seite (dokument_id, nr) on delete cascade);

alter table erechnung enable row level security;
create policy sichtbar on erechnung for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on erechnung to wm_person;
grant select, insert, update, delete on erechnung to wm_dienst;

-- XML-Dateien, die es schon gibt, noch einmal lesen. PDF-Dateien nicht, das dauerte bei großen Beständen Tage.
with xml as (
  delete from textstand t
   where exists (select from datei f where f.dokument_id = t.dokument_id and f.mime in ('application/xml', 'text/xml'))
  returning t.dokument_id)
insert into auftrag (art, angaben, vorrang, braucht_llm, fruehestens_am)
select 'text_gewinnen', jsonb_build_object('dokument', dokument_id), 300, false, now() from xml;
