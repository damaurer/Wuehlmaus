-- Umzug oder neue Bankverbindung, siehe docs/entwicklung.md, Abschnitt "Umzug und neue Bankverbindung"

-- Was sich bei einer Person gerade ändert. Ist alles erledigt, löscht sie die Zeile und mit ihr den Stand der Liste.
create table angabenwechsel (
  person_id uuid primary key references person on delete cascade,
  anschrift text check (length(anschrift) between 1 and 200),
  iban text check (length(iban) between 1 and 50),
  gueltig_ab date not null,
  begonnen_am timestamptz not null default now(),
  check (num_nonnulls(anschrift, iban) > 0));

-- Wer schon Bescheid weiß. Wer es überhaupt erfahren muss, rechnet die App bei jedem Lesen aus. Ohne Zeile ist es offen.
create table mitteilung (
  person_id uuid not null references angabenwechsel on delete cascade,
  empfaenger text not null check (length(empfaenger) between 1 and 300), -- Schlüssel aus Empfaengersuche
  stand text not null check (stand in ('offen', 'verschickt', 'erledigt', 'nicht_noetig')),
  am date not null,
  primary key (person_id, empfaenger));

-- Niemand sonst sieht oder ändert sie, auch nicht der Verwalter. Der Dienst vermerkt, was verschickt ist.
alter table angabenwechsel enable row level security;
create policy eigene on angabenwechsel to wm_person
  using (person_id = (select ich())) with check (person_id = (select ich()));
grant select, insert, update, delete on angabenwechsel to wm_person;
grant select on angabenwechsel to wm_dienst;
alter table mitteilung enable row level security;
create policy eigene on mitteilung to wm_person
  using (person_id = (select ich())) with check (person_id = (select ich()));
grant select, insert, update, delete on mitteilung to wm_person;
grant select, insert, update on mitteilung to wm_dienst;
