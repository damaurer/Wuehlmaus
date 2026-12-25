-- Papierkorb für alle Dokumente, siehe docs/entwicklung.md, Abschnitt "Papierkorb"

-- Jemand hat es aus dem Papierkorb heraus gelöscht. Dann zählen die 30 Tage nicht mehr.
alter table dokument
  add column endgueltig boolean not null default false,
  add check (not endgueltig or geloescht_am is not null);
grant update (endgueltig) on dokument to wm_dienst;

-- Was hier steht, ist gelöscht, aber noch zu retten.
create function noch_im_papierkorb(p_geloescht_am timestamptz, p_endgueltig boolean) returns boolean
language sql stable as $$
  select p_geloescht_am is not null and not p_endgueltig and p_geloescht_am > now() - interval '30 days'
$$;

-- Ob die Person es löschen und zurückholen darf, wenn sie es sieht: Gemeinsames alle, sonst wem es gehört. Wer es nur
-- gebracht hat, darf das, solange es niemandem gehört. Eine Notiz darf auch löschen, wer sie geschrieben hat.
create function darf_loeschen(p_dokument uuid, p_person uuid) returns boolean
language sql stable set search_path = public, pg_temp as $$
  select coalesce((
    select d.gemeinsam
        or exists (select from dokument_besitzer b where b.dokument_id = d.id and b.person_id = p_person)
        or d.eingeliefert_von = p_person and (
             exists (select from notiz n where n.dokument_id = d.id)
             or not exists (select from dokument_besitzer b where b.dokument_id = d.id))
      from dokument d where d.id = p_dokument), false)
$$;

-- Wer was im Papierkorb findet: Es gelten dieselben Beschränkungen wie vor dem Löschen, vergleiche berechne_dokumente.
create view papierkorb as
  select d.id as dokument_id, p.id as person_id
    from dokument d left join ordner o on o.id = d.ordner_id cross join person p
   where d.geloescht_am is not null and noch_im_papierkorb(d.geloescht_am, d.endgueltig)
     and case when d.ordner_id is null then p.id = d.eingeliefert_von
              else not o.beschraenkt or exists (
                select from ordner_sichtbar s where s.ordner_id = o.id and s.person_id = p.id) end
     and (not d.beschraenkt_selbst or exists (
           select from zugriff_person z where z.dokument_id = d.id and z.person_id = p.id))
     and darf_loeschen(d.id, p.id);
grant select on papierkorb to wm_dienst;

-- Dateien, die außerhalb der eigenen Ablage liegen bleiben, obwohl ihr Dokument gelöscht ist. Ohne diesen Vermerk nähme
-- die nächste Durchsicht sie wieder auf. Er nennt weder Namen noch Inhalt.
create table geloeschte_datei (
  quelle_id uuid not null references quelle on delete cascade,
  pfad bytea not null check (length(pfad) = 32),        -- SHA-256 des Pfads
  sha256 bytea not null check (length(sha256) = 32),
  groesse bigint,
  geaendert_am timestamptz,
  primary key (quelle_id, pfad));
create index geloeschte_datei_inhalt on geloeschte_datei (sha256);
alter table geloeschte_datei enable row level security;
grant select, insert, update, delete on geloeschte_datei to wm_dienst;

-- Mit dem Dokument verschwindet auch die Nachricht, aus der es kam.
alter table email drop constraint email_check,
  add constraint email_check check (
    num_nonnulls(pfad, sha256, groesse) = 3 and ergebnis = 'aufgenommen'
    or num_nonnulls(pfad, sha256, groesse) = 0);

-- Der einzige Weg, auf dem etwas aus dem Protokoll verschwindet. Die Dateien sind dann schon weg.
drop function entferne_geloeschte();
create function entferne_dokument(p_dokument uuid) returns boolean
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
    union select e.pfad from email e join email_dokument x on x.email_id = e.id where x.dokument_id = p_dokument) p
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

  delete from dokument where id = p_dokument;

  if alt.absender_id is not null and not exists (select from dokument where absender_id = alt.absender_id) then
    delete from einordnungsregel where absender_id = alt.absender_id and not von_hand;
    delete from absender a where id = alt.absender_id
       and not exists (select from einordnungsregel r where r.absender_id = a.id);
  end if;
  return true;
end $$;
revoke all on function entferne_dokument from public;
grant execute on function entferne_dokument to wm_dienst;
