-- Postfächer, die von selbst abgerufen werden, siehe docs/entwicklung.md, Abschnitt "Postfächer"

alter table quelle drop constraint quelle_art_check,
  add constraint quelle_art_check check (art in ('ordner', 'bestand', 'eingang', 'eingangsordner', 'postfach'));

-- Die Verbindung ist getrennt. Die Zeile bleibt, denn Dokumente nennen sie als Herkunft.
alter table quelle add column getrennt_am timestamptz;

-- Ein Postfach heißt wie seine Adresse. „Den Namen gibt es schon“ verriete anderen, dass jemand es verbunden hat.
drop index quelle_name;
create unique index quelle_name on quelle (lower(name)) where art <> 'postfach';

-- Dieselbe Id wie die Quelle. Dort stehen Adresse (name), Person, Schalter und letzter Abruf.
create table postfach (
  id uuid primary key references quelle,
  rechner text not null,
  port integer not null check (port between 1 and 65535),
  verschluesselung text not null check (verschluesselung in ('tls', 'starttls')),
  benutzer text not null,
  zugang_id uuid references zugang,                     -- leer: getrennt
  nur_fuer_mich boolean not null,                       -- wer die Dokumente daraus sieht, ohne Vorgabe
  verbunden_am timestamptz not null default now(),      -- was davor ankam, bleibt außen vor
  naechster_abruf_am timestamptz not null default now(),
  fehler text check (fehler in ('unbekannt', 'nicht_erreichbar', 'verschluesselung', 'kein_postfach', 'anmeldung',
                                'abgebrochen', 'ohne_abholer', 'nicht_gespeichert', 'ohne_schluessel')),
  fehler_seit timestamptz,
  check ((fehler is null) = (fehler_seit is null)));

create table postfach_ordner (
  postfach_id uuid not null references postfach on delete cascade,
  name text not null,
  gueltigkeit bigint not null,                          -- UIDVALIDITY
  letzte_uid bigint not null,                           -- bis hierhin gelesen
  primary key (postfach_id, name));

-- Jede Nachricht, die angesehen wurde. Von denen ohne Beleg bleibt nur der Schlüssel.
create table email (
  id uuid primary key default uuidv7(),
  postfach_id uuid not null references postfach,
  schluessel text not null,                             -- für dieselbe Nachricht immer gleich
  ergebnis text not null check (ergebnis in ('aufgenommen', 'kein_beleg', 'zu_gross')),
  person_id uuid not null references person,            -- wem das Postfach gehört
  nur_fuer_mich boolean not null,                       -- wie es beim Abruf eingestellt war
  gelesen_am timestamptz not null default now(),
  absender text,
  betreff text,
  gesendet_am timestamptz,
  ausgelassen integer not null default 0,               -- Anhänge, deren Format die Wühlmaus nicht liest
  pfad text,                                            -- die Originalnachricht in der eigenen Ablage
  sha256 bytea check (length(sha256) = 32),
  groesse bigint,
  unique (postfach_id, schluessel),
  check ((ergebnis = 'aufgenommen') = (num_nonnulls(pfad, sha256, groesse) = 3)));

create table email_dokument (
  email_id uuid not null references email on delete cascade,
  dokument_id uuid not null references dokument on delete cascade,
  primary key (email_id, dokument_id));
create index email_dokument_dokument on email_dokument (dokument_id);

alter table postfach enable row level security;
alter table postfach_ordner enable row level security;
alter table email enable row level security;
alter table email_dokument enable row level security;

-- Wer ein Dokument sieht, sieht nicht unbedingt, wer es wem geschickt hat.
create policy sichtbar on email for select to wm_person using (
  person_id = (select ich())
  or not nur_fuer_mich and exists (
    select from email_dokument e join dokument d on d.id = e.dokument_id where e.email_id = email.id));
create policy sichtbar on email_dokument for select to wm_person
  using (exists (select from dokument d where d.id = email_dokument.dokument_id));

grant select on email, email_dokument to wm_person;
grant select (person_id) on quelle to wm_person; -- sagt der Anwendung, wem sie die Adresse zeigen darf
grant select, insert, update, delete on postfach, postfach_ordner, email, email_dokument to wm_dienst;

-- Eigene Postfächer, aus denen nichts mehr ankommt. Mit abgelehnter Anmeldung bleibt das so, alles andere erledigt sich
-- oft von selbst und zählt erst nach einem Tag.
create function gestoerte_postfaecher(p_seit timestamptz, out anzahl bigint, out zuletzt timestamptz)
language sql stable security definer set search_path = public, pg_temp as $$
  select count(*), max(seit) from (
    select case when p.fehler = 'anmeldung' then p.fehler_seit else p.fehler_seit + interval '1 day' end as seit
      from postfach p join quelle q on q.id = p.id
     where q.person_id = (select ich()) and q.aktiv and p.fehler is not null)
   where seit <= now() and seit > p_seit
$$;
revoke all on function gestoerte_postfaecher from public;
grant execute on function gestoerte_postfaecher to wm_person;
