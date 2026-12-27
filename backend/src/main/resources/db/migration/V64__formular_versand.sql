-- Ausgefüllte Formulare per E-Mail verschicken, siehe docs/entwicklung.md, Abschnitt "Formular verschicken"

-- Eine Fassung, die mit einer E-Mail hinausgehen soll und bis dahin nur ein Entwurf ist. Ohne Verweis auf versandkarte:
-- Fehlt die Karte, darf daraus keine gewöhnliche Fassung werden, die alle sehen.
alter table datei
  add column versandkarte_id uuid,
  add column vorlage_sha256 bytea check (length(vorlage_sha256) = 32), -- das leere Formular, aus dem sie entstand
  add check (versandkarte_id is null or fassung_am is not null),
  add check ((versandkarte_id is null) = (vorlage_sha256 is null));
create index datei_versandkarte on datei (versandkarte_id) where versandkarte_id is not null;
create policy vorbereitete on datei as restrictive to wm_person
  using (versandkarte_id is null or fassung_von = (select ich()));

-- Ein Anhang kann auch eine Fassung sein. Ohne Verweis: Ist sie gelöscht, fehlt der Anhang. Er darf nie zum leeren
-- Original werden.
alter table versandanhang
  add column fassung_id uuid,
  drop constraint versandanhang_pkey,
  add primary key (karte_id, nr);

-- Wie in V57. Dazu kommt: Was unterschrieben oder noch ein Entwurf ist, verschickt nur, von wem es stammt.
create or replace function bestaetige_versand(
  p_karte uuid, p_pruefwert text, p_sendung uuid, p_nachricht_id text, p_pfad text, p_sha256 bytea, p_groesse bigint)
returns boolean
language plpgsql security definer set search_path = public, pg_temp as $$
begin
  perform from versandkarte k join postfach p on p.id = k.postfach_id join quelle q on q.id = p.id
   where k.id = p_karte and k.person_id = ich() and q.person_id = ich() and q.getrennt_am is null
     and p.senden_erlaubt and p.zugang_id is not null
     for update of k;
  if not found or versand_pruefwert(p_karte) is distinct from p_pruefwert
     or exists (select from sendung where karte_id = p_karte and zustand <> 'gescheitert')
     or exists (select from versandanhang a
                 where a.karte_id = p_karte and a.fassung_id is not null and not exists (
                   select from datei f
                    where f.id = a.fassung_id and f.dokument_id = a.dokument_id and f.fassung_am is not null
                      and f.sha256 = a.sha256
                      and (f.fassung_von = ich() or not f.unterschrieben and f.versandkarte_id is null))) then
    return false;
  end if;
  insert into sendung (id, karte_id, person_id, pruefwert, nachricht_id, pfad, sha256, groesse)
  values (p_sendung, p_karte, ich(), p_pruefwert, p_nachricht_id, p_pfad, p_sha256, p_groesse);
  insert into protokoll (person_id, art, vorgang_id) values (ich(), 'email_bestaetigt', p_sendung);
  return true;
end $$;
