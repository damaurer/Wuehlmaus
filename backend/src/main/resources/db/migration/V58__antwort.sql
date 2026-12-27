-- E-Mails beantworten, siehe docs/entwicklung.md, Abschnitt "E-Mails beantworten"

-- Was eine Antwort braucht. Eigene Tabelle, denn den Text liest nur die Person, der das Postfach gehört.
create table email_inhalt (
  email_id uuid primary key references email on delete cascade,
  nachricht_id text,                                    -- Message-ID samt spitzer Klammern
  verweise text[] not null default '{}',                -- die Nachrichten davor im Verlauf (References)
  antwort_an text,                                      -- Reply-To, wenn der Absender eine nennt
  text text);                                           -- der Anfang der Nachricht, ohne Anhänge

alter table email_inhalt enable row level security;
create policy eigene on email_inhalt for select to wm_person
  using (exists (select from email e where e.id = email_id and e.person_id = (select ich())));
grant select on email_inhalt to wm_person;
grant select, insert, update, delete on email_inhalt to wm_dienst;

-- Bisher nur, solange ein Dokument daraus zu sehen ist. Beantworten lässt sich eine E-Mail auch danach noch.
create policy eigene on quelle for select to wm_person using (person_id = (select ich()));

-- Mit der Originalnachricht geht auch ihr Text und mit dem Absender der Rest. Siehe entferne_dokument.
create function vergiss_email_inhalt() returns trigger
language plpgsql set search_path = public, pg_temp as $$
begin
  if new.absender is null and new.adresse is null and new.betreff is null then
    delete from email_inhalt where email_id = new.id;
  else
    update email_inhalt set text = null where email_id = new.id;
  end if;
  return null;
end $$;
create trigger inhalt after update of pfad, absender, adresse, betreff on email
  for each row when (new.pfad is null) execute function vergiss_email_inhalt();

-- Sätze, die ein Modell geschrieben hat und die nicht aus dem Auftrag der Person stammen
alter table versandkarte add column ergaenzt text[] not null default '{}';

-- Was die Seite wissen muss, zu der eine Antwort führt
alter table nachricht add column sprung_angaben jsonb;
grant select (sprung_angaben), update (sprung_angaben) on nachricht to wm_person;
