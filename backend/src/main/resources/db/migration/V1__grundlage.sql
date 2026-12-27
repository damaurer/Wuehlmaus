create extension if not exists vector;
create extension if not exists pg_trgm;
create extension if not exists unaccent;

-- Deutsche Volltextsuche ohne Unterschied zwischen "Müller" und "Muller".
-- Füllwörter fallen vor unaccent heraus: "fur" stünde nicht mehr in der Liste, "für" schon.
create text search dictionary deutsch_fuellwoerter (template = simple, stopwords = german, accept = false);
create text search configuration deutsch (copy = german);
alter text search configuration deutsch
  alter mapping for hword, hword_part, word with deutsch_fuellwoerter, unaccent, german_stem;

-- Rollen gelten für den ganzen Datenbankserver und können schon da sein, etwa nach dem
-- Einspielen einer Sicherung. Die Passwörter setzt das Backend nach jeder Migration.
do $$
begin
  if not exists (select from pg_roles where rolname = 'wm_person') then
    create role wm_person;
  end if;
  if not exists (select from pg_roles where rolname = 'wm_dienst') then
    create role wm_dienst;
  end if;
end $$;
alter role wm_person login nosuperuser nobypassrls; -- Anfragen einer angemeldeten Person
alter role wm_dienst login nosuperuser bypassrls;   -- Hintergrundarbeit
grant usage on schema public to wm_person, wm_dienst;

-- Die Person, für die die Verbindung gerade arbeitet. Leer heißt: niemand.
create function ich() returns uuid language sql stable parallel safe
  as $$ select nullif(current_setting('wm.person', true), '')::uuid $$;
