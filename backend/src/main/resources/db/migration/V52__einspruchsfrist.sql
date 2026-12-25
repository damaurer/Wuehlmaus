-- Einspruchsfrist bei Steuerbescheiden, siehe docs/entwicklung.md, Abschnitt "Einspruchsfrist"

alter table fakt
  drop constraint fakt_art_check,
  add constraint fakt_art_check check (art in (
    'iban', 'steuer_id', 'steuernummer', 'nummer', 'betrag', 'frist', 'datum', 'bescheiddatum', 'sonstiges'));

alter table frist_erledigt
  drop constraint frist_erledigt_art_check,
  add constraint frist_erledigt_art_check check (art in ('kuendigung', 'zahlung', 'einspruch', 'sonstige'));

-- An welchem Tag ein Bescheid zum Datenabruf bereitstand. Das sagt eine Person, im Bescheid steht es nicht.
create table bescheid_bereitstellung (
  dokument_id uuid primary key references dokument on delete cascade,
  tag date not null,
  person_id uuid references person on delete set null);
create index bescheid_bereitstellung_person on bescheid_bereitstellung (person_id);

alter table bescheid_bereitstellung enable row level security;
create policy sichtbar on bescheid_bereitstellung for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on bescheid_bereitstellung to wm_person;
grant select, insert, update, delete on bescheid_bereitstellung to wm_dienst;

-- Das Bundesland gilt für alle, ohne Auswahl keine Zeile. An die übrigen Einstellungen kommen Personen nicht heran.
create function bundesland() returns setof text
language sql stable security definer set search_path = public, pg_temp as $$
  select wert #>> '{}' from einstellung where schluessel = 'bundesland'
$$;
revoke all on function bundesland from public;
grant execute on function bundesland to wm_person, wm_dienst;

-- Schon gelesene Bescheide. Was das LLM darin gefunden hat, bleibt, deshalb nur die Muster. Vorrang wie in der Klasse
-- Mustersuche.
insert into auftrag (art, angaben, vorrang, braucht_llm, einmalig, fruehestens_am)
select 'fakten_muster', jsonb_build_object('dokument', d.id, 'nur_muster', 'ja'),
       case when d.altbestand then 1200 else 200 end, false, 'bescheiddatum:' || d.id, now()
  from dokument d
 where exists (select from seite s where s.dokument_id = d.id and s.text ~* 'einspruch')
   and exists (select from seite s where s.dokument_id = d.id
                and s.text ~* 'finanzamt|hauptzollamt|familienkasse|bundeszentralamt');
