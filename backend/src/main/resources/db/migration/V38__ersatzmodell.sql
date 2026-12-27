-- Antworten des Ersatzmodells sind gekennzeichnet

alter table nachricht add column ersatzmodell boolean not null default false;
grant select (ersatzmodell), update (ersatzmodell) on nachricht to wm_person;

-- Hält das Ersatzmodell eine Nachricht für einen Auftrag, fragt die App nach. Die Dokumente, die sie vorher
-- dazu gesucht hat, gehören dann nicht zur Antwort.
grant delete on nachricht_dokument to wm_person;
