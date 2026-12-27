-- E-Mails verschicken, siehe docs/entwicklung.md, Abschnitt "E-Mails verschicken"

-- Lesen allein erlaubt noch kein Senden. Das schaltet die Person für jedes Postfach eigens ein.
alter table postfach
  add column senden_erlaubt boolean not null default false,
  add column senden_rechner text,
  add column senden_port integer check (senden_port between 1 and 65535),
  add column senden_verschluesselung text check (senden_verschluesselung in ('tls', 'starttls')),
  add column senden_benutzer text,
  add check (not senden_erlaubt or zugang_id is not null
    and num_nonnulls(senden_rechner, senden_port, senden_verschluesselung, senden_benutzer) = 4);

-- Eine E-Mail in ihrer endgültigen Fassung, solange sie niemand bestätigt hat. Danach steht sie fest.
create table versandkarte (
  id uuid primary key default uuidv7(),
  person_id uuid not null references person,
  postfach_id uuid not null references postfach,
  antwort_auf uuid references email on delete set null,
  empfaenger text not null,
  betreff text not null,
  text text not null,
  warnungen jsonb not null default '[]',                -- Texte, die über „Senden“ stehen
  geaendert_am timestamptz not null default now());
create index versandkarte_person on versandkarte (person_id);
create index versandkarte_postfach on versandkarte (postfach_id);
create index versandkarte_antwort on versandkarte (antwort_auf);

create table versandanhang (
  karte_id uuid not null references versandkarte on delete cascade,
  dokument_id uuid not null references dokument on delete cascade,
  nr integer not null,
  name text not null,
  sha256 bytea not null check (length(sha256) = 32),    -- genau dieser Inhalt ist gemeint
  groesse bigint not null,
  primary key (karte_id, dokument_id));
create index versandanhang_dokument on versandanhang (dokument_id);

-- Eine bestätigte E-Mail. „laeuft“ heißt, dass ein Mailserver sie vielleicht gerade bekommt.
create table sendung (
  id uuid primary key,
  karte_id uuid not null references versandkarte on delete cascade,
  person_id uuid not null references person,
  pruefwert text not null,                              -- was die Person bestätigt hat
  nachricht_id text not null unique,                    -- Message-ID, daran erkennt man sie im Postfach
  zustand text not null default 'wartet'
    check (zustand in ('wartet', 'laeuft', 'gesendet', 'gescheitert', 'unklar')),
  bestaetigt_am timestamptz not null default now(),
  uebergabe_am timestamptz,                             -- ab jetzt kann sie beim Mailserver sein
  beendet_am timestamptz,
  fehler text,                                          -- nur, wenn sie sicher nicht hinausging
  nachsehen_am timestamptz,                             -- dann im Postfach nach ihr oder ihrer Kopie sehen
  versuche integer not null default 0,                  -- so oft wurde schon nachgesehen
  kopie_am timestamptz,                                 -- seitdem liegt sie dort unter „Gesendet“
  pfad text,                                            -- die Nachricht in der eigenen Ablage
  sha256 bytea check (length(sha256) = 32),
  groesse bigint,
  check (num_nonnulls(pfad, sha256, groesse) in (0, 3)),
  check ((fehler is not null) = (zustand = 'gescheitert')));
create index sendung_person on sendung (person_id);
create index sendung_nachsehen on sendung (nachsehen_am) where nachsehen_am is not null;
-- Ein zweites Mal bestätigen lässt sich nur, was sicher nicht hinausging.
create unique index sendung_einmal on sendung (karte_id) where zustand <> 'gescheitert';

alter table versandkarte enable row level security;
alter table versandanhang enable row level security;
alter table sendung enable row level security;
create policy eigene on versandkarte for select to wm_person using (person_id = (select ich()));
create policy eigene on versandanhang for select to wm_person
  using (exists (select from versandkarte k where k.id = karte_id));
create policy eigene on sendung for select to wm_person using (person_id = (select ich()));
grant select on versandkarte, versandanhang, sendung to wm_person;
grant select, insert, update, delete on versandkarte, versandanhang to wm_dienst;
-- Anlegen kann der Dienst keine, siehe bestaetige_versand. Was darin steht, ändert niemand.
grant select, update (zustand, uebergabe_am, beendet_am, fehler, nachsehen_am, versuche, kopie_am, pfad, sha256, groesse)
  on sendung to wm_dienst;

-- Ändert sich, sobald sich irgendetwas auf der Karte ändert. Eine Bestätigung gilt nur für einen Prüfwert.
create function versand_pruefwert(p_karte uuid) returns text
language sql stable set search_path = public, pg_temp as $$
  select encode(sha256(convert_to(jsonb_build_object(
           'postfach', k.postfach_id, 'absender', q.name, 'antwort_auf', k.antwort_auf, 'empfaenger', k.empfaenger,
           'betreff', k.betreff, 'text', k.text, 'warnungen', k.warnungen,
           'anhaenge', (select jsonb_agg(jsonb_build_array(a.dokument_id, a.name, encode(a.sha256, 'hex')) order by a.nr)
                          from versandanhang a where a.karte_id = k.id))::text, 'UTF8')), 'hex')
    from versandkarte k join quelle q on q.id = k.postfach_id where k.id = p_karte
$$;

-- Der einzige Weg zu einer Sendung. Er steht nur Personen offen, also nie der Hintergrundarbeit, und nur für die eigene
-- Karte, das eigene Postfach und genau das, was auf der Karte steht.
create function bestaetige_versand(
  p_karte uuid, p_pruefwert text, p_sendung uuid, p_nachricht_id text, p_pfad text, p_sha256 bytea, p_groesse bigint)
returns boolean
language plpgsql security definer set search_path = public, pg_temp as $$
begin
  perform from versandkarte k join postfach p on p.id = k.postfach_id join quelle q on q.id = p.id
   where k.id = p_karte and k.person_id = ich() and q.person_id = ich() and q.getrennt_am is null
     and p.senden_erlaubt and p.zugang_id is not null
     for update of k;
  if not found or versand_pruefwert(p_karte) is distinct from p_pruefwert
     or exists (select from sendung where karte_id = p_karte and zustand <> 'gescheitert') then
    return false;
  end if;
  insert into sendung (id, karte_id, person_id, pruefwert, nachricht_id, pfad, sha256, groesse)
  values (p_sendung, p_karte, ich(), p_pruefwert, p_nachricht_id, p_pfad, p_sha256, p_groesse);
  insert into protokoll (person_id, art, vorgang_id) values (ich(), 'email_bestaetigt', p_sendung);
  return true;
end $$;
revoke all on function bestaetige_versand from public;
grant execute on function bestaetige_versand to wm_person;

-- Was bestätigt ist, bleibt, wie es war.
create function halte_bestaetigtes_fest() returns trigger
language plpgsql set search_path = public, pg_temp as $$
declare
  karte uuid := case when tg_table_name = 'versandkarte' then to_jsonb(coalesce(new, old))->>'id'
                     else to_jsonb(coalesce(new, old))->>'karte_id' end;
begin
  if exists (select from versandkarte k join sendung s on s.karte_id = k.id
              where k.id = karte and s.zustand <> 'gescheitert') then
    raise exception 'Diese E-Mail ist schon bestätigt';
  end if;
  return coalesce(new, old);
end $$;
create trigger fest before update of person_id, postfach_id, empfaenger, betreff, text, warnungen on versandkarte
  for each row execute function halte_bestaetigtes_fest();
create trigger fest before insert or update or delete on versandanhang
  for each row execute function halte_bestaetigtes_fest();

-- Beginnen kann eine Sendung nur einmal, und übergeben wird sie höchstens einmal. Kein Weg führt zurück.
create function pruefe_sendung() returns trigger language plpgsql as $$
begin
  if new.zustand <> old.zustand and old.zustand || ' ' || new.zustand not in (
       'wartet laeuft', 'wartet gescheitert', 'wartet unklar', 'laeuft gesendet', 'laeuft gescheitert', 'laeuft unklar',
       'unklar gesendet')
     or old.zustand = 'laeuft' and new.zustand = 'gesendet' and old.uebergabe_am is null
     or new.uebergabe_am is distinct from old.uebergabe_am
        and (old.uebergabe_am is not null or old.zustand <> 'laeuft' or new.zustand <> 'laeuft') then
    raise exception 'Von % nach % geht es nicht', old.zustand, new.zustand;
  end if;
  return new;
end $$;
create trigger ablauf before update on sendung for each row execute function pruefe_sendung();

-- Wie in V50. Dazu kommen E-Mails, mit denen jemand das Dokument verschickt hat.
create or replace function entferne_dokument(p_dokument uuid) returns boolean
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  alt dokument;
  pfade text[];
  antworten uuid[];
  mails uuid[];
begin
  select * into alt from dokument
   where id = p_dokument and geloescht_am is not null and not noch_im_papierkorb(geloescht_am, endgueltig) for update;
  if not found then
    return false;
  end if;
  -- Auch frühere Pfade: Fehlermeldungen nennen den, unter dem die Datei damals lag.
  select coalesce(array_agg(pfad), '{}') into pfade from (
    select pfad from datei where dokument_id = p_dokument
    union select unnest(array[b.von_pfad, b.nach_pfad]) from dateibewegung b join datei f on f.id = b.datei_id
           where f.dokument_id = p_dokument
    union select e.pfad from email e join email_dokument x on x.email_id = e.id where x.dokument_id = p_dokument
    union select s.pfad from sendung s join versandanhang a on a.karte_id = s.karte_id where a.dokument_id = p_dokument) p
   where pfad is not null;

  -- Im Chat bleiben die Fragen stehen, die jemand selbst geschrieben hat. Alles, was daraus entstand, geht.
  delete from aktion where p_dokument = any (dokumente) or angaben::text like '%' || p_dokument || '%';
  select coalesce(array_agg(n.id), '{}') into antworten from nachricht n
   where n.id in (select nachricht_id from nachricht_beleg where dokument_id = p_dokument
                  union select nachricht_id from nachricht_dokument where dokument_id = p_dokument
                  union select nachricht_id from nachricht_fakt where dokument_id = p_dokument);
  insert into nachricht_beleg (nachricht_id, dokument_id)
  select a, p_dokument from unnest(antworten) a
   where not exists (select from nachricht_beleg b where b.nachricht_id = a and b.dokument_id = p_dokument);
  -- Nicht leer, denn eine leere Antwort gilt als eine, die gerade erst beginnt.
  update nachricht set text = '–', unbelegt = '{}' where id = any (antworten) and rolle = 'wuehlmaus' and text <> '';

  update protokoll set vorher = null, nachher = null where dokument_id = p_dokument;
  delete from auftrag where art <> 'dokument_entfernen'
     and (angaben::text like '%' || p_dokument || '%' or einmalig like '%' || p_dokument || '%');
  update auftrag set letzter_fehler = null where exists (select from unnest(pfade) p where strpos(letzter_fehler, p) > 0);

  -- Von einem Archiv bleibt der Name, solange noch etwas anderes daraus da ist.
  with weg as (delete from hochladung_datei where dokument_id = p_dokument returning hochladung_id, nr)
  delete from hochladung h using weg w
   where h.id = w.hochladung_id and h.zustand = 'fertig' and (w.nr = 0 or not exists (
     select from hochladung_datei f where f.hochladung_id = h.id and f.dokument_id is not null
        and f.dokument_id <> p_dokument));

  insert into geloeschte_datei (quelle_id, pfad, sha256, groesse, geaendert_am)
  select quelle_id, sha256(convert_to(pfad, 'UTF8')), sha256, groesse, geaendert_am
    from datei where dokument_id = p_dokument and quelle_id is not null
  union
  select b.nach_quelle_id, sha256(convert_to(b.nach_pfad, 'UTF8')), f.sha256, f.groesse, f.geaendert_am
    from dateibewegung b join datei f on f.id = b.datei_id
   where f.dokument_id = p_dokument and b.zustand = 'geplant' and b.nach_quelle_id is not null
  on conflict (quelle_id, pfad) do update
    set sha256 = excluded.sha256, groesse = excluded.groesse, geaendert_am = excluded.geaendert_am;

  -- Absender und Betreff bleiben nur, solange es noch einen anderen Anhang gibt.
  select coalesce(array_agg(email_id), '{}') into mails from email_dokument where dokument_id = p_dokument;
  update email set pfad = null, sha256 = null, groesse = null where id = any (mails);
  update email e set absender = null, adresse = null, betreff = null, nachricht_id = null, gesendet_am = null
   where id = any (mails) and not exists (
     select from email_dokument x where x.email_id = e.id and x.dokument_id <> p_dokument);

  -- In einer verschickten E-Mail steckt es ganz. Eine offene Karte verliert nur diesen Anhang.
  delete from versandkarte k
   where exists (select from versandanhang a where a.karte_id = k.id and a.dokument_id = p_dokument)
     and exists (select from sendung s where s.karte_id = k.id and s.zustand <> 'gescheitert');

  delete from dokument where id = p_dokument;

  if alt.absender_id is not null and not exists (select from dokument where absender_id = alt.absender_id) then
    delete from einordnungsregel where absender_id = alt.absender_id and not von_hand;
    delete from absender a where id = alt.absender_id
       and not exists (select from einordnungsregel r where r.absender_id = a.id);
  end if;
  return true;
end $$;
