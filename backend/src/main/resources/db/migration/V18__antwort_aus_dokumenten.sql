-- Antworten aus Dokumenten: woher sie stammen, was daran nicht belegt ist und wer sie noch lesen darf

alter table nachricht
  add column beleglage text check (beleglage in ('belegt', 'ohne_quelle', 'nichts_gefunden')),
  -- Zahlen im Text, die in keiner Textstelle stehen: abwechselnd Anfang und Ende
  add column unbelegt int[] not null default '{}';
alter table nachricht_dokument
  add column quelle boolean not null default false; -- die Antwort beruft sich darauf

-- Alles, was das LLM für eine Antwort gelesen hat, auch über frühere Antworten im selben Gespräch.
-- Fehlt das Dokument, ist es gelöscht. Personen haben hier keine Rechte, sie sollen nicht sehen, dass es
-- Dokumente gibt oder gab.
create table nachricht_beleg (
  nachricht_id uuid not null references nachricht on delete cascade,
  dokument_id uuid references dokument on delete set null);
create index nachricht_beleg_nachricht on nachricht_beleg (nachricht_id);
create index nachricht_beleg_dokument on nachricht_beleg (dokument_id);
alter table nachricht_beleg enable row level security;

-- Vermerkt Dokumente und dazu alles, was für die früheren Antworten vermerkt ist.
create function merke_belege(p_nachricht uuid, p_dokumente uuid[], p_antworten uuid[]) returns void
language sql security definer set search_path = public, pg_temp as $$
  insert into nachricht_beleg (nachricht_id, dokument_id)
  select distinct p_nachricht, b.id
    from (select unnest(p_dokumente) as id
          union all
          select dokument_id from nachricht_beleg where nachricht_id = any (p_antworten)) b
   where exists (select from nachricht n join gespraech g on g.id = n.gespraech_id
                  where n.id = p_nachricht and g.person_id = (select ich()))
$$;

-- Der Text einer eigenen Nachricht. Leer (null), sobald die Person eines der Dokumente dahinter nicht mehr
-- sehen darf oder es gelöscht ist.
create function nachrichtentext(p_nachricht uuid) returns text
language sql stable security definer set search_path = public, pg_temp as $$
  select n.text from nachricht n join gespraech g on g.id = n.gespraech_id
   where n.id = p_nachricht and g.person_id = (select ich())
     and (n.text = '' or not exists (
       select from nachricht_beleg b where b.nachricht_id = n.id and not exists (
         select from suchbare_dokumente(null, null, null, null) d where d.id = b.dokument_id)))
$$;
revoke all on function merke_belege, nachrichtentext from public;
grant execute on function merke_belege, nachrichtentext to wm_person;

-- Den Text gibt es nur noch über nachrichtentext().
revoke select, update on nachricht from wm_person;
grant select (id, gespraech_id, rolle, zustand, hinweis, erstellt_am, beleglage, unbelegt),
  update (text, zustand, hinweis, beleglage, unbelegt) on nachricht to wm_person;
grant update (quelle) on nachricht_dokument to wm_person;
