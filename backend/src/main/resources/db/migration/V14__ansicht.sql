-- Was die Ansicht der Dokumente braucht: wo Wörter auf der Seite stehen und woher ein Dokument kommt

-- Bisher gab es Lagen nur bei abgelesenem Text, jetzt auch bei Text aus PDF-Dateien.
alter table seite
  drop constraint seite_nur_abgelesen,
  add constraint seite_guete_nur_abgelesen check (gewinnung = 'texterkennung' or guete is null),
  add constraint seite_lage_nur_auf_festen_seiten
    check (gewinnung in ('textebene', 'texterkennung') or woerter is null);

-- Nur die Art. Der Name kann später ein Postfach nennen.
create policy sichtbar on quelle for select to wm_person
  using (exists (select from herkunft h where h.quelle_id = quelle.id));
grant select (id, art) on quelle to wm_person;

-- Lagen und Vorschaubilder entstehen beim Lesen. Solche Dokumente werden deshalb neu gelesen.
with neu as (
  delete from textstand where dokument_id in (
    select dokument_id from datei where mime = 'application/pdf' or mime like 'image/%')
  returning dokument_id)
insert into auftrag (art, angaben, vorrang, braucht_llm, fruehestens_am)
select 'text_gewinnen', jsonb_build_object('dokument', dokument_id), 300, false, now() from neu;
