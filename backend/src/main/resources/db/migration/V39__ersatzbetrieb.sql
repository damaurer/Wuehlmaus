-- Was das Ersatzmodell eingeordnet hat, prüft das eingestellte LLM nach, siehe docs/entwicklung.md, Abschnitt
-- "Wenn das LLM fehlt"

alter table zuordnung
  add column ersatzmodell boolean not null default false; -- vom Ersatzmodell und noch nicht nachgeprüft
create index zuordnung_ersatzmodell on zuordnung (dokument_id) where ersatzmodell;

alter table zuordnung_alternative
  add column jahr int; -- nur beim Nachprüfen, sonst ergibt es sich erst beim Verschieben
