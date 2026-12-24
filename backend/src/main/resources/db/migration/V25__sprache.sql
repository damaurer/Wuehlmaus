-- Texte der Oberfläche in der Sprache der Person, siehe docs/entwicklung.md, Abschnitt "Texte und Sprachen"

alter table person
  add column sprache text -- fehlt, solange die des Browsers gilt
    check (sprache ~ '^[a-z]{2,3}(-[A-Za-z0-9]{2,8}){0,3}$');

-- Was die App selbst sagt, steht ab jetzt als {"schluessel": …, "werte": …} in der Datenbank. Fertige Sätze von
-- früher bleiben, wie sie sind.
create function pg_temp.wortlaut(satz text) returns jsonb language sql as $$
  select jsonb_build_object('schluessel', 'allgemein.wortlaut', 'werte', jsonb_build_object('text', satz))
$$;

alter table nachricht alter column hinweis type jsonb
  using case when hinweis is not null then
    jsonb_build_object('schluessel', 'allgemein.wortlaut', 'werte', jsonb_build_object('text', hinweis)) end;
-- Antworten der App auf einen Auftrag stehen weiter in dieser Spalte, damit nachrichtentext() auch sie verbirgt.
update nachricht set text = pg_temp.wortlaut(text)::text where auftrag and rolle = 'wuehlmaus' and text <> '';

update aktion set vorschau = jsonb_build_object(
  'titel', pg_temp.wortlaut(vorschau ->> 'titel'),
  'aenderungen', (select coalesce(jsonb_agg(zeile || jsonb_build_object('was', pg_temp.wortlaut(zeile ->> 'was'))
                                            order by nr), '[]')
                    from jsonb_array_elements(vorschau -> 'aenderungen') with ordinality as z (zeile, nr)));

-- Der Verbindungstest läuft danach von selbst noch einmal.
update einstellung set wert = wert - 'test' where schluessel = 'llm';

drop function pg_temp.wortlaut(text);
