-- Etiketten für Ablageorte, siehe docs/entwicklung.md, Abschnitt "Etiketten"

-- Steht im QR-Code. Sie bleibt für immer gleich und kommt nie wieder vor, denn gedruckte Etiketten kleben noch.
alter table ort add column nummer bigint generated always as identity unique;

-- Ein Ort und alles, was in ihm steht, auch inzwischen Entferntes: Dort liegt vielleicht noch Papier.
create function orte_in(p_ort uuid) returns setof uuid language sql stable as $$
  with recursive darin as (
    select id from ort where id = p_ort
    union all
    select o.id from darin d join ort o on o.eltern_id = d.id)
  select id from darin
$$;
