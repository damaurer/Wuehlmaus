-- Wo ein Dokument liegt: Besitzer, Kategorie und Jahr, siehe docs/entwicklung.md, Abschnitt "Ordner und Dateinamen"

alter table kategorie
  add column umfasst text not null default '',       -- was außer dem Offensichtlichen dazugehört
  add column nach_betroffenem_jahr boolean not null default false; -- sonst zählt das Jahr des Datums
insert into kategorie (name, umfasst, nach_betroffenem_jahr, vorgegeben)
select name, umfasst, name = 'Steuern', true from (values
  ('Steuern', 'alles für die Einkommensteuer, auch Lohnsteuerbescheinigung und Spenden'),
  ('Versicherung', 'auch für das Auto, aber ohne Krankenkasse'),
  ('Wohnen', 'Miete, Gebühren der Stadt, Haus und Garten'),
  ('Energie', 'Strom und Gas'),
  ('Gesundheit', 'Ärzte, Apotheke, Krankenkasse'),
  ('Arbeit', ''),
  ('Bank', 'Konten und Darlehen'),
  ('Auto', 'auch Kfz-Steuer und Verstöße im Verkehr'),
  ('Schule', 'auch Musikunterricht der Kinder'),
  ('Einkauf', 'Kassenbons, Geräte, Möbel'),
  ('Telefon', 'auch Internet'),
  ('Behörde', 'Ausweis, Meldewesen, Kindergeld'),
  ('Rente', 'gesetzliche Rente'),
  ('Verein', 'auch Hobbys der Erwachsenen'),
  ('Sonstiges', 'nur was in keine andere Kategorie passt')) startsatz (name, umfasst)
-- Manche hat vielleicht schon jemand selbst angelegt.
on conflict (lower(name)) do update
  set name = excluded.name, umfasst = excluded.umfasst,
      nach_betroffenem_jahr = excluded.nach_betroffenem_jahr, vorgegeben = true;

-- Woran die Wühlmaus ihre Ordner wiedererkennt, auch wenn die Person inzwischen anders heißt
alter table ordner
  add column person_id uuid references person on delete set null,
  add column kategorie_id uuid references kategorie,
  add check (person_id is null or eltern_id is null),
  add check (kategorie_id is null or eltern_id is not null);
create unique index ordner_person on ordner (person_id) where person_id is not null;
create unique index ordner_kategorie on ordner (eltern_id, kategorie_id) where kategorie_id is not null;

-- Windows und macOS unterscheiden Groß- und Kleinschreibung nicht.
alter table ordner drop constraint ordner_eltern_id_name_key;
create unique index ordner_name on ordner (eltern_id, lower(name)) nulls not distinct;

-- Wie bisher (V8). Dazu verrät ein Ordner keine Kategorie, die die Person nicht sehen darf.
drop policy sichtbar on ordner;
create policy sichtbar on ordner for select to wm_person using (
  (select ich()) is not null
  and (not beschraenkt
    or exists (select from ordner_sichtbar s where s.ordner_id = id and s.person_id = (select ich())))
  and (kategorie_id is null or exists (select from kategorie k where k.id = kategorie_id)));
