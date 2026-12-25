-- Übersprungene E-Mails mit Grund und Absender, die eine Person zulässt oder überspringt, siehe docs/entwicklung.md,
-- Abschnitt "Übersprungene E-Mails"

alter table email drop constraint email_ergebnis_check,
  add constraint email_ergebnis_check
    check (ergebnis in ('aufgenommen', 'kein_beleg', 'newsletter', 'werbung', 'absender', 'zu_gross'));

alter table email
  add column adresse text,                              -- die des Absenders, klein geschrieben
  add column nachricht_id text,                         -- Message-ID, findet eine verschobene Nachricht wieder
  -- Wo eine übersprungene Nachricht zuletzt lag. Leer, sobald sie nicht mehr in der Liste steht.
  add column ordner text,
  add column gueltigkeit bigint,
  add column uid bigint,
  add column wunsch text check (wunsch in ('offen', 'nicht_gefunden')), -- soll doch eingelesen werden
  add check (num_nonnulls(ordner, gueltigkeit, uid) in (0, 3)),
  add check (ergebnis <> 'aufgenommen' or uid is null),
  add check (wunsch is null or uid is not null);

create index email_uebersprungen on email (postfach_id, id) where uid is not null;

create table absenderregel (
  id uuid primary key default uuidv7(),
  postfach_id uuid not null references postfach on delete cascade,
  adresse text not null check (adresse = lower(adresse)),
  einlesen boolean not null,                            -- sonst überspringen
  unique (postfach_id, adresse));

alter table absenderregel enable row level security;
create policy eigene on absenderregel for select to wm_person using (
  exists (select from quelle q where q.id = postfach_id and q.person_id = (select ich())));
grant select on absenderregel to wm_person;
grant select (getrennt_am) on quelle to wm_person;
grant select, insert, update, delete on absenderregel to wm_dienst;
