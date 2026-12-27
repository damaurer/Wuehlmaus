-- Der Chat als Bedienung: Sprünge an eine Stelle der App, und keine Änderung, wo Dokumente gelesen wurden

alter table nachricht add column sprung text; -- wohin die Antwort führt, Name aus Sprungziel
grant select (sprung), update (sprung) on nachricht to wm_person;

-- Wie bisher (V21), dazu: Eine Karte gibt es nur, wo die App selbst auf einen Auftrag geantwortet hat. Hat sie
-- für die Antwort in Dokumenten gesucht, lehnt die Datenbank ab.
drop policy eigene_schreiben on aktion;
create policy eigene_schreiben on aktion for insert to wm_person
  with check (person_id = (select ich()) and zustand = 'offen' and alle_sichtbar(dokumente, person_id)
    and exists (select from nachricht n where n.id = nachricht_id and n.auftrag and n.gesucht is null));
