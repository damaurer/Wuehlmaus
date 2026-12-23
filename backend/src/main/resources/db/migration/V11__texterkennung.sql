-- Text, der von Scans und Fotos abgelesen ist

alter table seite
  drop constraint seite_gewinnung_check,
  add constraint seite_gewinnung_check check (gewinnung in ('textebene', 'struktur', 'texterkennung')),
  add column guete smallint check (guete between 0 and 100), -- leer: nicht abgelesen oder nichts auf der Seite
  add column unsicher boolean not null default false,        -- die Güte ist gering
  add column drehung smallint not null default 0             -- so viel Grad im Uhrzeigersinn steht die Schrift aufrecht
    check (drehung in (0, 90, 180, 270)),
  -- Je Wort [Anfang und Ende in text, links, oben, rechts, unten, Güte]. Die Lage gilt auf der aufrecht
  -- gedrehten Seite, in Zehntausendsteln ihrer Breite und Höhe.
  add column woerter jsonb,
  add constraint seite_nur_abgelesen check (gewinnung = 'texterkennung' or num_nonnulls(guete, woerter) = 0);

-- Seiten, die schon warten
insert into auftrag (art, angaben, vorrang, braucht_llm, fruehestens_am)
select 'text_erkennen', jsonb_build_object('dokument', dokument_id), 400, false, now()
  from seite where gewinnung is null group by dokument_id;

-- Bisher galt eine TIFF-Datei als eine Seite, auch wenn sie mehrere enthält. Sie wird neu gelesen.
with tiff as (
  delete from textstand where dokument_id in (select dokument_id from datei where mime = 'image/tiff')
  returning dokument_id)
insert into auftrag (art, angaben, vorrang, braucht_llm, fruehestens_am)
select 'text_gewinnen', jsonb_build_object('dokument', dokument_id), 300, false, now() from tiff;
