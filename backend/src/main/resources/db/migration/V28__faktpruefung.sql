-- Von Hand bestätigte und berichtigte Fakten, und Fakten als Antwort im Chat

-- Was jemand am Dokument nachgesehen hat. Hängt am Dokument und am abgelesenen Wert statt am Fakt: Der entsteht
-- neu, wenn das Dokument noch einmal gelesen wird, und die Bestätigung soll das überstehen.
create table faktpruefung (
  id uuid primary key default uuidv7(),
  dokument_id uuid not null references dokument on delete cascade,
  art text not null,
  gelesen text not null,                             -- fakt.vergleichswert
  wert text not null,                                -- was wirklich im Dokument steht
  vergleichswert text not null check (vergleichswert <> ''),
  person_id uuid references person on delete set null,
  geprueft_am timestamptz not null default now(),
  unique (dokument_id, art, gelesen),
  check (art <> 'iban' or iban_stimmt(vergleichswert)));
create index faktpruefung_person on faktpruefung (person_id);

alter table faktpruefung enable row level security;
create policy sichtbar on faktpruefung for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on faktpruefung to wm_person;
grant select, insert, update, delete on faktpruefung to wm_dienst;

-- Wie bisher (V26), dazu geht vor, was ein Mensch geprüft hat. pruefung ist dann 'mensch'.
drop view fakt_geltung;
create view fakt_geltung with (security_invoker = true) as
select f.id, f.dokument_id, f.seite, f.anfang, f.ende, f.art, f.bezeichnung,
       coalesce(p.wert, f.wert) as wert,
       coalesce(p.vergleichswert, f.vergleichswert) as vergleichswert,
       f.wert as gelesen,                            -- so steht es im Text der Seite
       f.vergleichswert as gelesen_vergleichswert,
       case when p.wert is null then f.pruefung else 'mensch' end as pruefung,
       f.fremd, f.person_id, f.gueltig_ab, f.gueltig_bis,
       coalesce(f.gueltig_ab, d.datum) as gilt_ab,   -- leer: Datum unbekannt, nie der Tag des Einlesens
       case when f.fremd is not false then '{}'
            when f.person_id is not null then array[f.person_id]
            else array(select b.person_id from dokument_besitzer b where b.dokument_id = d.id order by 1)
       end as personen,
       f.fremd is false and f.person_id is null and d.gemeinsam as gemeinsam
  from fakt f join dokument d on d.id = f.dokument_id
  -- Liest eine bessere Texterkennung den Wert später gleich richtig, gilt die Prüfung auch dafür.
  left join lateral (
    select u.wert, u.vergleichswert from faktpruefung u
     where u.dokument_id = f.dokument_id and u.art = f.art and f.vergleichswert in (u.gelesen, u.vergleichswert)
     order by u.gelesen = f.vergleichswert desc, u.geprueft_am desc limit 1) p on true;
grant select on fakt_geltung to wm_person, wm_dienst;

-- Fakten, mit denen die App eine Frage selbst beantwortet hat. Wie bei Dokumenten steht hier nur, welche es
-- sind. Was sie lauten und ob sie geprüft sind, kommt beim Ansehen frisch aus der Datenbank.
create table nachricht_fakt (
  nachricht_id uuid not null references nachricht on delete cascade,
  nr int not null,
  dokument_id uuid not null references dokument on delete cascade,
  art text not null,
  gelesen text not null,                             -- fakt.vergleichswert
  weiterer boolean not null,                         -- nicht die Antwort selbst, nur auf Wunsch zu sehen
  primary key (nachricht_id, nr));
create index nachricht_fakt_dokument on nachricht_fakt (dokument_id);

-- Der Dienst hat keine Rechte, wie bei Gesprächen.
alter table nachricht_fakt enable row level security;
create policy eigene on nachricht_fakt to wm_person
  using (exists (select from nachricht n where n.id = nachricht_id)
    and exists (select from dokument d where d.id = dokument_id));
grant select, insert on nachricht_fakt to wm_person;
