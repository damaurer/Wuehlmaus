-- Gescheiterte Aufträge ansehen, wiederholen und verwerfen, siehe docs/entwicklung.md, Abschnitt "Hintergrundarbeit"

alter table auftrag
  add column ursache text,              -- Name aus Fehlerursache, darf angezeigt werden
  add column fehlerklassen text,        -- nur Namen von Klassen, darf angezeigt werden
  add column wiederholt_am timestamptz, -- zuletzt vom Verwalter neu angestoßen
  add column verworfen_am timestamptz,  -- bleibt gescheitert, damit Dokumente ihren Grund behalten
  add constraint auftrag_verworfen_check check (verworfen_am is null or zustand = 'gescheitert');
create index auftrag_wiederholt on auftrag (wiederholt_am)
  where wiederholt_am is not null and zustand in ('bereit', 'laeuft');

-- Von früheren Fehlern steht nur der Name der Klasse vor dem Doppelpunkt fest.
update auftrag set
    ursache = case when letzter_fehler = 'Das Backend wurde jedes Mal mittendrin beendet.' then 'abgebrochen' end,
    fehlerklassen = substring(letzter_fehler from '^(?:[a-z][a-z0-9_]*\.)+([A-Z][A-Za-z0-9_$]*)(?::|$)')
 where letzter_fehler is not null;
