-- Die Einordnung bleibt eine Woche lang ein Vorschlag, siehe docs/entwicklung.md, Abschnitt "Vorschläge"

alter table zuordnung
  -- Danach gilt ein Vorschlag als angenommen. Die Vorgabe gibt auch älteren die volle Woche, ansehen konnte sie
  -- bisher niemand.
  add column frist_bis timestamptz not null default now() + interval '7 days',
  add column von_hand boolean not null default false, -- ein Mensch hat den Ordner gewählt
  add column person_id uuid references person on delete set null, -- wer bestätigt oder gewählt hat
  add column entschieden_am timestamptz,              -- leer: noch offen
  add column vorige_id uuid references zuordnung on delete set null, -- nur bei von_hand: was vorher galt
  add column nimmt_zurueck uuid references zuordnung on delete set null; -- stellt den Stand davor wieder her
create index zuordnung_offen on zuordnung (frist_bis) where zustand = 'vorgeschlagen';
create index zuordnung_person on zuordnung (person_id);
create index zuordnung_vorige on zuordnung (vorige_id);
create index zuordnung_nimmt_zurueck on zuordnung (nimmt_zurueck);

-- Namen der Ordner bis zu diesem, der oberste zuerst. Es gilt der Zeilenschutz dessen, der fragt.
create function ordnerpfad(p_ordner uuid) returns text[] language sql stable as $$
  with recursive kette as (
    select name, eltern_id, 1 as ebene from ordner where id = p_ordner
    union all
    select o.name, o.eltern_id, k.ebene + 1 from kette k join ordner o on o.id = k.eltern_id)
  select coalesce(array_agg(name order by ebene desc), '{}') from kette
$$;
