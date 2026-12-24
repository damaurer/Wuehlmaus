-- Die Dokumentkarte nennt den Absender. Sein Name verriete, dass es ein Dokument von ihm gibt,
-- deshalb sieht ihn nur, wer ein solches Dokument sehen darf.
create policy sichtbar on absender for select to wm_person
  using (exists (select from dokument d where d.absender_id = absender.id));
grant select on absender to wm_person;
