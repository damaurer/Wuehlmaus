-- Wer sich um was kümmert, siehe docs/entwicklung.md, Abschnitt "Verantwortliche". Die Tabelle verantwortung gibt es
-- seit V8. Personen lesen sie nicht selbst, die Funktionen verraten ihnen nur, was die Bedingung in Verantwortliche.java
-- für sichtbare Dokumente braucht.

create index verantwortung_je_typ on verantwortung (dokumenttyp_id) where dokumenttyp_id is not null;
create index verantwortung_je_person on verantwortung (person_id) where person_id is not null;
create index verantwortung_je_gruppe on verantwortung (gruppe_id) where gruppe_id is not null;

-- Gruppen aufgelöst, ohne gesperrte Konten: Um etwas kümmern kann sich nur, wer hineinkommt.
create view verantwortung_person as
  select v.ordner_id, v.dokumenttyp_id, p.id as person_id
    from verantwortung v
    left join gruppe_person g on g.gruppe_id = v.gruppe_id
    join person p on p.id = coalesce(v.person_id, g.person_id)
   where p.aktiv;
grant select on verantwortung_person to wm_dienst;

-- Je Ordner mit eigener oder geerbter Regel. Eine eigene ersetzt die des Ordners darüber ganz, auch wenn darin gerade
-- niemand übrig ist.
create function ordner_verantwortliche() returns table (ordner_id uuid, person_id uuid)
language sql stable security definer set search_path = public, pg_temp as $$
  with recursive geltung as (
    select distinct v.ordner_id, v.ordner_id as regel_id from verantwortung v where v.ordner_id is not null
    union all
    select o.id, g.regel_id from geltung g join ordner o on o.eltern_id = g.ordner_id
     where not exists (select from verantwortung v where v.ordner_id = o.id))
  select distinct g.ordner_id, p.person_id from geltung g join verantwortung_person p on p.ordner_id = g.regel_id
$$;

create function typ_verantwortliche() returns table (dokumenttyp_id uuid, person_id uuid)
language sql stable security definer set search_path = public, pg_temp as $$
  select distinct dokumenttyp_id, person_id from verantwortung_person where dokumenttyp_id is not null
$$;

-- Beschränkte Dokumente, die mindestens eine der verantwortlichen Personen sehen darf. Bei allen anderen
-- beschränkten kümmern sich die, die sie sehen dürfen.
create function beschraenkte_mit_verantwortlichen() returns table (dokument_id uuid)
language sql stable security definer set search_path = public, pg_temp as $$
  select s.dokument_id
    from dokument_sichtbar s join dokument d on d.id = s.dokument_id
    join ordner_verantwortliche() v on v.ordner_id = d.ordner_id and v.person_id = s.person_id
  union
  select s.dokument_id
    from dokument_sichtbar s join dokument d on d.id = s.dokument_id
    join typ_verantwortliche() v on v.dokumenttyp_id = d.dokumenttyp_id and v.person_id = s.person_id
$$;

revoke all on function ordner_verantwortliche, typ_verantwortliche, beschraenkte_mit_verantwortlichen from public;
grant execute on function ordner_verantwortliche, typ_verantwortliche, beschraenkte_mit_verantwortlichen
  to wm_person, wm_dienst;
