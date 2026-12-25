-- Ältere E-Mails nachholen, siehe docs/entwicklung.md, Abschnitt "Ältere E-Mails"

alter table postfach
  add column aeltere_bis timestamptz not null default now(),       -- was danach ankam, ist gelesen
  add column aeltere_fertig_am timestamptz,                        -- es gibt keine älteren mehr
  add column aeltere_angehalten boolean not null default false,
  add column aeltere_weiter_am timestamptz not null default now(), -- vorher kommt kein weiterer Schub
  add column aeltere_gesehen bigint not null default 0,
  add column aeltere_gesamt bigint;                                -- so viele lagen beim ersten Schub im Postfach

-- Auch schon verbundene Postfächer holen alles davor nach.
update postfach set aeltere_bis = verbunden_am;

-- Der Mailserver gibt den Inhalt nicht heraus. Eine solche Nachricht hielte sonst alle davor auf.
alter table email drop constraint email_ergebnis_check,
  add constraint email_ergebnis_check
    check (ergebnis in ('aufgenommen', 'kein_beleg', 'newsletter', 'werbung', 'absender', 'zu_gross', 'unlesbar'));

-- Die Liste beginnt mit der neuesten Nachricht, auch wenn ältere erst danach gelesen wurden.
drop index email_uebersprungen;
create index email_uebersprungen on email (postfach_id, least(gesendet_am, gelesen_am), id) where uid is not null;

-- Eigene Postfächer, deren ältere E-Mails seitdem fertig gelesen sind, und wie viele Dokumente daraus kamen
create function nachgeholte_postfaecher(p_seit timestamptz)
returns table (adresse text, dokumente bigint, am timestamptz)
language sql stable security definer set search_path = public, pg_temp as $$
  select q.name, (select count(distinct h.dokument_id) from herkunft h join dokument d on d.id = h.dokument_id
                   where h.quelle_id = q.id and d.altbestand), p.aeltere_fertig_am
    from postfach p join quelle q on q.id = p.id
   where q.person_id = (select ich()) and q.getrennt_am is null and p.aeltere_fertig_am > p_seit
$$;
revoke all on function nachgeholte_postfaecher from public;
grant execute on function nachgeholte_postfaecher to wm_person;
