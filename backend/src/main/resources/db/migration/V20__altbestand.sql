-- Neue Dokumente kommen beim Einlesen vor dem Altbestand an die Reihe. Dazu gehört, was die Durchsicht
-- findet, bis sie den Bestandsordner zum ersten Mal ganz gesehen hat.

alter table quelle add column erfasst_am timestamptz; -- erste vollständige Durchsicht, leer: steht noch aus
grant update (erfasst_am) on quelle to wm_dienst;

alter table fund add column altbestand boolean not null default true;
alter table fund alter column altbestand set default false;

alter table dokument add column altbestand boolean not null default false;
grant update (altbestand) on dokument to wm_dienst;
update dokument set altbestand = true;

-- Steht auch hier, damit der Index die nächsten Abschnitte ohne Vektor in der richtigen Reihenfolge kennt.
alter table abschnitt add column altbestand boolean not null default true;
alter table abschnitt alter column altbestand set default false;
drop index abschnitt_vektor_modell;
create index abschnitt_vektor_modell on abschnitt (vektor_modell, altbestand, seite, nr);

-- Derselbe Abstand wie in NeuerAuftrag. Was jemand von Hand angestoßen hat, hat Vorrang 100 und behält ihn.
update auftrag set vorrang = vorrang + 1000
 where zustand <> 'fertig' and vorrang > 100
   and art in ('datei_aufnehmen', 'text_gewinnen', 'abschnitte_bilden', 'text_erkennen', 'suchindex_ergaenzen');
