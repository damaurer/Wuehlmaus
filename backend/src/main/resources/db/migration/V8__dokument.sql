-- Ordner, Dokumente und wer sie sehen darf.
--
-- Eingestellt wird in beschraenkt_selbst und zugriff. Was daraus folgt, steht fertig ausgerechnet in
-- beschraenkt, ordner_sichtbar und dokument_sichtbar. Das schreiben nur die Trigger am Ende der Datei.

create table gruppe (
  id uuid primary key default uuidv7(),
  name text not null);
create unique index gruppe_name on gruppe (lower(name));

create table gruppe_person (
  gruppe_id uuid not null references gruppe on delete cascade,
  person_id uuid not null references person on delete cascade,
  primary key (gruppe_id, person_id));
create index gruppe_person_person on gruppe_person (person_id);

create table ordner (
  id uuid primary key default uuidv7(),
  eltern_id uuid references ordner,                  -- leer: oberste Ebene
  name text not null,
  beschraenkt_selbst boolean not null default false, -- hier eingestellt
  beschraenkt boolean not null default true,         -- berechnet, samt aller Ordner darüber
  unique nulls not distinct (eltern_id, name));

create table dokumenttyp (
  id uuid primary key default uuidv7(),
  name text not null);
create unique index dokumenttyp_name on dokumenttyp (lower(name));

create table dokument (
  id uuid primary key default uuidv7(),
  nummer bigint generated always as identity unique, -- bleibt gleich, auch wenn die Datei umzieht
  titel text not null,
  dokumenttyp_id uuid references dokumenttyp,
  ordner_id uuid references ordner,                  -- leer: noch im Eingang
  eingeliefert_von uuid references person on delete set null,
  gemeinsam boolean not null default false,          -- gehört allen, zählt für jede Person zu den eigenen
  beschraenkt_selbst boolean not null default false, -- hier eingestellt
  beschraenkt boolean not null default true,         -- berechnet, samt der Ordner darüber
  erstellt_am timestamptz not null default now());
create index dokument_ordner on dokument (ordner_id);

create table dokument_besitzer (
  dokument_id uuid not null references dokument on delete cascade,
  person_id uuid not null references person on delete cascade,
  primary key (dokument_id, person_id));
create index dokument_besitzer_person on dokument_besitzer (person_id);

-- Woher Dokumente kommen
create table quelle (
  id uuid primary key default uuidv7(),
  art text not null check (art in ('ordner')),
  name text not null,
  person_id uuid references person);                 -- leer: für alle

-- Eine Datei liegt in der eigenen Ablage oder noch dort, wo sie herkommt.
create table datei (
  id uuid primary key default uuidv7(),
  dokument_id uuid not null references dokument on delete cascade,
  ablage_id uuid references ablage,
  quelle_id uuid references quelle,
  pfad text not null,
  sha256 bytea not null check (length(sha256) = 32),
  groesse bigint not null,
  mime text not null,
  check (num_nonnulls(ablage_id, quelle_id) = 1),
  unique nulls not distinct (ablage_id, quelle_id, pfad));
create index datei_dokument on datei (dokument_id);
create index datei_sha256 on datei (sha256);

create table herkunft (
  id uuid primary key default uuidv7(),
  dokument_id uuid not null references dokument on delete cascade,
  quelle_id uuid not null references quelle,
  externer_schluessel text not null,                 -- woran die Quelle es wiedererkennt, etwa der Pfad
  eingegangen_am timestamptz not null default now(),
  unique (quelle_id, externer_schluessel));
create index herkunft_dokument on herkunft (dokument_id);

-- Wer trotz einer Beschränkung zugreifen darf. Ist etwas beschränkt und hier steht niemand, sieht es niemand.
create table zugriff (
  id uuid primary key default uuidv7(),
  ordner_id uuid references ordner on delete cascade,
  dokument_id uuid references dokument on delete cascade,
  person_id uuid references person on delete cascade,
  gruppe_id uuid references gruppe on delete restrict,
  check (num_nonnulls(ordner_id, dokument_id) = 1),
  check (num_nonnulls(person_id, gruppe_id) = 1),
  unique nulls not distinct (ordner_id, dokument_id, person_id, gruppe_id));
create index zugriff_dokument on zugriff (dokument_id) where dokument_id is not null;
create index zugriff_gruppe on zugriff (gruppe_id) where gruppe_id is not null;

-- Wer sich kümmert. Gibt keinen Zugriff.
create table verantwortung (
  id uuid primary key default uuidv7(),
  ordner_id uuid references ordner on delete cascade,
  dokumenttyp_id uuid references dokumenttyp on delete cascade,
  person_id uuid references person on delete cascade,
  gruppe_id uuid references gruppe on delete restrict,
  check (num_nonnulls(ordner_id, dokumenttyp_id) = 1),
  check (num_nonnulls(person_id, gruppe_id) = 1),
  unique nulls not distinct (ordner_id, dokumenttyp_id, person_id, gruppe_id));

-- Die fertigen Listen. Nur für Beschränktes, alles andere sehen alle.
create table ordner_sichtbar (
  ordner_id uuid not null references ordner on delete cascade,
  person_id uuid not null references person on delete cascade,
  primary key (ordner_id, person_id));
create index ordner_sichtbar_person on ordner_sichtbar (person_id);

create table dokument_sichtbar (
  dokument_id uuid not null references dokument on delete cascade,
  person_id uuid not null references person on delete cascade,
  primary key (dokument_id, person_id));
create index dokument_sichtbar_person on dokument_sichtbar (person_id);

-- Sichtbarkeit berechnen ----------------------------------------------------------------------------

-- Gruppen aufgelöst in Personen
create view zugriff_person as
  select ordner_id, dokument_id, person_id from zugriff where person_id is not null
  union
  select z.ordner_id, z.dokument_id, g.person_id from zugriff z join gruppe_person g using (gruppe_id);

-- Jeder Ordner mit sich selbst und allen darüber. "union" statt "union all" endet auch bei einem Kreis.
create view ordner_kette as
  with recursive kette as (
    select id as ordner_id, id as darueber_id, eltern_id, beschraenkt_selbst from ordner
    union
    select k.ordner_id, o.id, o.eltern_id, o.beschraenkt_selbst from kette k join ordner o on o.id = k.eltern_id)
  select ordner_id, darueber_id, beschraenkt_selbst from kette;

-- Ändert jemand Regeln, während ein anderer Vorgang ein Dokument ablegt, sähe keiner von beiden die
-- Änderung des anderen, und das Dokument bliebe offen. Deshalb warten sie aufeinander: Dokumente
-- laufen nebeneinander, Änderungen an Ordnern und Gruppen allein. Jeder Befehl nach dem Warten sieht
-- den neuen Stand, das setzt "read committed" voraus.
create function sperre_regeln(allein boolean) returns void language plpgsql as $$
begin
  if current_setting('transaction_isolation') <> 'read committed' then
    raise exception 'Rechte lassen sich nur mit read committed ändern';
  end if;
  if allein then
    perform pg_advisory_xact_lock(hashtext('wuehlmaus.rechte'));
  else
    perform pg_advisory_xact_lock_shared(hashtext('wuehlmaus.rechte'));
  end if;
end $$;

create function berechne_dokumente(ids uuid[]) returns void language plpgsql as $$
begin
  perform from dokument where id = any (ids) order by id for no key update;
  update dokument d set beschraenkt = neu.beschraenkt
    from (select d.id, d.ordner_id is null or d.beschraenkt_selbst or o.beschraenkt as beschraenkt
            from dokument d left join ordner o on o.id = d.ordner_id
           where d.id = any (ids)) neu
   where d.id = neu.id and d.beschraenkt <> neu.beschraenkt;
  delete from dokument_sichtbar where dokument_id = any (ids);
  insert into dokument_sichtbar (dokument_id, person_id)
  select d.id, p.id
    from dokument d left join ordner o on o.id = d.ordner_id cross join person p
   where d.id = any (ids) and d.beschraenkt
     and case when d.ordner_id is null then p.id = d.eingeliefert_von
              else not o.beschraenkt or exists (
                select from ordner_sichtbar s where s.ordner_id = o.id and s.person_id = p.id) end
     and (not d.beschraenkt_selbst or exists (
           select from zugriff_person z where z.dokument_id = d.id and z.person_id = p.id));
end $$;

-- Auch alles, was in diesen Ordnern liegt
create function berechne_ordner(ids uuid[]) returns void language plpgsql as $$
declare
  baum uuid[];
begin
  select array_agg(distinct ordner_id) into baum from ordner_kette where darueber_id = any (ids);
  update ordner o set beschraenkt = neu.beschraenkt
    from (select ordner_id, bool_or(beschraenkt_selbst) as beschraenkt
            from ordner_kette where ordner_id = any (baum) group by ordner_id) neu
   where o.id = neu.ordner_id and o.beschraenkt <> neu.beschraenkt;
  delete from ordner_sichtbar where ordner_id = any (baum);
  insert into ordner_sichtbar (ordner_id, person_id)
  select o.id, p.id
    from ordner o cross join person p
   where o.id = any (baum) and o.beschraenkt
     and not exists (
       select from ordner_kette k
        where k.ordner_id = o.id and k.beschraenkt_selbst and not exists (
          select from zugriff_person z where z.ordner_id = k.darueber_id and z.person_id = p.id));
  perform berechne_dokumente(array(select id from dokument where ordner_id = any (baum)));
end $$;

create function bei_dokument() returns trigger language plpgsql
security definer set search_path = public, pg_temp as $$
begin
  perform sperre_regeln(false);
  perform berechne_dokumente(array[new.id]);
  return null;
end $$;
create trigger rechte_neu after insert on dokument for each row execute function bei_dokument();
create trigger rechte_geaendert after update of ordner_id, eingeliefert_von, beschraenkt_selbst on dokument
  for each row execute function bei_dokument();

create function bei_ordner() returns trigger language plpgsql
security definer set search_path = public, pg_temp as $$
begin
  perform sperre_regeln(true);
  if exists (select from ordner_kette k join ordner o on o.id = k.darueber_id
              where k.ordner_id = new.id and o.eltern_id = new.id) then
    raise exception 'Ein Ordner kann nicht in sich selbst liegen' using errcode = 'check_violation';
  end if;
  perform berechne_ordner(array[new.id]);
  return null;
end $$;
create trigger rechte_neu after insert on ordner for each row execute function bei_ordner();
create trigger rechte_geaendert after update of eltern_id, beschraenkt_selbst on ordner
  for each row execute function bei_ordner();

create function bei_zugriff() returns trigger language plpgsql
security definer set search_path = public, pg_temp as $$
declare
  o uuid[] := array_remove(array[old.ordner_id, new.ordner_id], null);
  d uuid[] := array_remove(array[old.dokument_id, new.dokument_id], null);
begin
  perform sperre_regeln(o <> '{}');
  if o <> '{}' then
    perform berechne_ordner(o);
  end if;
  if d <> '{}' then
    perform berechne_dokumente(d);
  end if;
  return null;
end $$;
create trigger rechte_geaendert after insert or update or delete on zugriff
  for each row execute function bei_zugriff();

create function bei_gruppe_person() returns trigger language plpgsql
security definer set search_path = public, pg_temp as $$
declare
  gruppen uuid[] := array_remove(array[old.gruppe_id, new.gruppe_id], null);
begin
  perform sperre_regeln(true);
  perform berechne_ordner(array(select ordner_id from zugriff
                                 where gruppe_id = any (gruppen) and ordner_id is not null));
  perform berechne_dokumente(array(select dokument_id from zugriff
                                    where gruppe_id = any (gruppen) and dokument_id is not null));
  return null;
end $$;
create trigger rechte_geaendert after insert or update or delete on gruppe_person
  for each row execute function bei_gruppe_person();

revoke all on function sperre_regeln, berechne_dokumente, berechne_ordner,
  bei_dokument, bei_ordner, bei_zugriff, bei_gruppe_person from public;

-- Zeilenschutz --------------------------------------------------------------------------------------

alter table dokument_sichtbar enable row level security;
create policy eigene on dokument_sichtbar for select to wm_person using (person_id = (select ich()));
alter table ordner_sichtbar enable row level security;
create policy eigene on ordner_sichtbar for select to wm_person using (person_id = (select ich()));

alter table dokument enable row level security;
create policy sichtbar on dokument for select to wm_person using (
  (select ich()) is not null and (not beschraenkt
    or exists (select from dokument_sichtbar s where s.dokument_id = id and s.person_id = (select ich()))));
alter table ordner enable row level security;
create policy sichtbar on ordner for select to wm_person using (
  (select ich()) is not null and (not beschraenkt
    or exists (select from ordner_sichtbar s where s.ordner_id = id and s.person_id = (select ich()))));

-- Was zu einem Dokument gehört, sieht nur, wer das Dokument sieht.
alter table dokument_besitzer enable row level security;
create policy sichtbar on dokument_besitzer for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
alter table datei enable row level security;
create policy sichtbar on datei for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
alter table herkunft enable row level security;
create policy sichtbar on herkunft for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));

grant select on dokument, ordner, dokument_besitzer, datei, herkunft, dokument_sichtbar, ordner_sichtbar
  to wm_person;

-- Bewusst ohne Rechte für wm_person
alter table gruppe enable row level security;
alter table gruppe_person enable row level security;
alter table dokumenttyp enable row level security;
alter table quelle enable row level security;
alter table zugriff enable row level security;
alter table verantwortung enable row level security;

grant select, insert, update, delete
  on gruppe, gruppe_person, dokumenttyp, dokument_besitzer, quelle, datei, herkunft, zugriff, verantwortung
  to wm_dienst;
-- Berechnetes ändert auch der Dienst nicht. Neue Spalten brauchen hier ein eigenes Recht zum Ändern.
grant select on dokument_sichtbar, ordner_sichtbar to wm_dienst;
grant select, insert, delete on dokument, ordner to wm_dienst;
grant update (titel, dokumenttyp_id, ordner_id, eingeliefert_von, gemeinsam, beschraenkt_selbst)
  on dokument to wm_dienst;
grant update (eltern_id, name, beschraenkt_selbst) on ordner to wm_dienst;
