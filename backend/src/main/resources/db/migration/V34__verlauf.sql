-- Verlauf und Rückgängig, siehe docs/entwicklung.md, Abschnitt "Verlauf"

alter table protokoll
  -- Leer: Der Eintrag betrifft kein Dokument, sondern etwa ein Konto oder eine Regel.
  add column dokument_id uuid references dokument on delete set null,
  add column nimmt_zurueck uuid references protokoll; -- stellt den Stand vor diesem Eintrag wieder her
create index protokoll_dokument on protokoll (dokument_id, id) where dokument_id is not null;
create index protokoll_nimmt_zurueck on protokoll (nimmt_zurueck) where nimmt_zurueck is not null;

-- Bisher stand dort nur die Nummer. Zurücknehmen lassen sich die meisten dieser Einträge nicht, dafür fehlt ihnen
-- der Stand davor.
update protokoll p set dokument_id = d.id from dokument d
 where d.nummer::text = p.nachher ->> 'dokument';
update protokoll p set nachher = p.nachher || jsonb_build_object('datei', b.datei_id) from dateibewegung b
 where p.art = 'datei_verschoben' and p.vorgang_id = b.id and b.datei_id is not null;
update protokoll p set nimmt_zurueck = q.id
  from dateibewegung b join protokoll q on q.vorgang_id = b.nimmt_zurueck and q.art = 'datei_verschoben'
 where p.art = 'datei_verschoben' and p.vorgang_id = b.id;

-- Was zu einem Dokument gehört, sieht jeder, der das Dokument sieht, und sonst niemand mehr, auch nicht, wer es
-- damals selbst geändert hat.
drop policy eigene_lesen on protokoll;
create policy lesen on protokoll for select to wm_person
  using (case when dokument_id is null then person_id = ich()
              else exists (select from dokument d where d.id = dokument_id) end);
