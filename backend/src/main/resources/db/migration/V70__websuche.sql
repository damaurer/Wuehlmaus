-- Websuche: Karten mit dem Suchtext, den die Person vor dem Absenden sieht, und wie verlässlich die Suche ist

-- Treffer stehen bewusst nirgends: Manche Suchdienste erlauben nicht, sie aufzuheben.
create table websuche (
  id uuid primary key default uuidv7(),
  person_id uuid not null references person on delete cascade,
  nachricht_id uuid not null unique references nachricht on delete cascade, -- die Antwort mit der Karte
  suchtext text not null,                            -- der Vorschlag, nach dem Suchen der zuletzt gesuchte
  gesucht_am timestamptz);                           -- leer: Es ging noch nichts hinaus

alter table websuche enable row level security;
create policy eigene on websuche for all to wm_person
  using (person_id = (select ich()))
  with check (person_id = (select ich()) and exists (select from nachricht n where n.id = nachricht_id));
grant select, insert, update (suchtext, gesucht_am) on websuche to wm_person;

-- Wie jede Suche ausging, ohne Suchtext und ohne Person. Daran sieht der Verwalter, ob der Suchdienst taugt.
create table websuche_ergebnis (
  id uuid primary key default uuidv7(),
  anbieter text not null check (anbieter in ('searxng', 'brave')),
  ergebnis text not null check (ergebnis in ('treffer', 'nichts', 'gescheitert')),
  am timestamptz not null default now());
create index websuche_ergebnis_am on websuche_ergebnis (am);

alter table websuche_ergebnis enable row level security;
grant select, insert, delete on websuche_ergebnis to wm_dienst;

-- Welche dieser Wörter in sichtbaren Dokumenten als Name einer Person vorkommen: vor einem Nachnamen aus dem
-- Haushalt, nach „Frau“, „Dr.“ oder einem Anfangsbuchstaben oder in einer Zeile, die nur aus einem Namen besteht.
-- Umgeht den Zeilenschutz wie die Suche und liest Dokumente deshalb nur über suchbare_dokumente().
-- p_woerter und p_nachnamen bestehen nur aus Buchstaben und Bindestrichen.
create function namen_in_dokumenten(p_woerter text[], p_nachnamen text[]) returns setof text
language sql stable security definer
set search_path = public, pg_temp
set enable_seqscan = off -- wie bei suche_wortlaut()
as $$
  with sichtbar as materialized (
    select id from suchbare_dokumente(null, null, null, null, null)),
  muster as materialized (
    select w as wort, phraseto_tsquery('deutsch', w || ' ' || n) as gesucht,
           '\m' || w || '\s+' || n || '\M' as genau
      from unnest(p_woerter) w, unnest(p_nachnamen) n where w <> n
    union all
    select w, phraseto_tsquery('deutsch', a || ' ' || w), '\m' || a || '\.?\s+' || w || '\M'
      from unnest(p_woerter) w, unnest(array['Frau', 'Herr', 'Herrn', 'Familie', 'Dr', 'Prof']) a
    union all
    -- „Dr. Petra Musterfrau“, und „Frau Petra Musterfrau“ nur am Ende einer Zeile, sonst zählte auch „Herr Muster Rechnung“
    select w, tsquery_phrase(phraseto_tsquery('deutsch', a), phraseto_tsquery('deutsch', w), 2),
           '\m' || a || '\.? [[:upper:]][[:alpha:].-]* ' || w || case when a in ('Dr', 'Prof') then '\M' else '[ \t]*(,|\n|$)' end
      from unnest(p_woerter) w, unnest(array['Frau', 'Herr', 'Herrn', 'Dr', 'Prof']) a
    union all
    -- Nicht nach „B.“, das ist meistens „z. B.“
    select w, (select '(' || string_agg('''' || chr(z) || '''', '|') || ')' from generate_series(97, 122) z)::tsquery
              <-> phraseto_tsquery('deutsch', w), '(^|[^.\s])\s*\m[AC-Z]\.\s?' || w || '\M'
      from unnest(p_woerter) w
    union all
    select v || ' ' || w, phraseto_tsquery('deutsch', v || ' ' || w), '(^|\n)[ \t]*(Dr\. )?' || v || ' ' || w || '[ \t]*(,|\n|$)'
      from unnest(p_woerter) with ordinality as erstes (v, nr)
      join unnest(p_woerter) with ordinality as zweites (w, nr) on zweites.nr = erstes.nr + 1)
  select distinct wort from muster
   where numnode(gesucht) > 1 and exists (
     select from abschnitt a
      where a.volltext @@ gesucht and a.text ~ genau and a.dokument_id in (select id from sichtbar))
$$;
revoke execute on function namen_in_dokumenten from public;
grant execute on function namen_in_dokumenten to wm_person;

-- Welche dieser kurzen Nummern in sichtbaren Dokumenten stehen. Reine Zahlen zählen nur hinter einem Wort wie
-- „Personalnummer“ oder „Aktenzeichen“, sonst fiele jede Zahl auf. Lange Nummern erkennt schon das Backend an ihrer Form.
-- p_nummern bestehen nur aus Buchstaben, Ziffern, Bindestrichen, Punkten und Schrägstrichen.
create function nummern_in_dokumenten(p_nummern text[]) returns setof text
language sql stable security definer
set search_path = public, pg_temp
set enable_seqscan = off
as $$
  with sichtbar as materialized (
    select id from suchbare_dokumente(null, null, null, null, null)),
  muster as materialized (
    select n as nummer, phraseto_tsquery('deutsch', n) as gesucht,
           case when n ~ '^[\d.]+$' then '(?i)(nummer|nr\.?|zeichen)[^\d\n]{0,20}\n?[ \t]*' else '(?i)(^|[^[:alnum:]])' end
             || replace(n, '.', '\.') || '($|[^[:alnum:]])' as genau
      from unnest(p_nummern) n)
  select distinct nummer from muster
   where numnode(gesucht) > 0 and exists (
     select from abschnitt a
      where a.volltext @@ gesucht and a.text ~ genau and a.dokument_id in (select id from sichtbar))
$$;
revoke execute on function nummern_in_dokumenten from public;
grant execute on function nummern_in_dokumenten to wm_person;
