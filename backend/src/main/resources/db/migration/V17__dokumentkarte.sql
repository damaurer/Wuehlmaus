-- Die Dokumentkarte nennt den Absender. Sein Name verriete, dass es ein Dokument von ihm gibt,
-- deshalb sieht ihn nur, wer ein solches Dokument sehen darf.
create policy sichtbar on absender for select to wm_person
  using (exists (select from dokument d where d.absender_id = absender.id));
grant select on absender to wm_person;

-- Die Dokumente, die der Assistent zu einer Frage zeigt. Gespeichert ist nur, welche es sind: Alles andere
-- kommt beim Ansehen frisch aus der Datenbank. Darf die Person ein Dokument später nicht mehr sehen,
-- verschwindet es auch hier.
create table nachricht_dokument (
  nachricht_id uuid not null references nachricht on delete cascade,
  nr int not null,                                  -- 1 passt am besten
  dokument_id uuid not null references dokument on delete cascade,
  seite int not null,                               -- mit der Fundstelle
  primary key (nachricht_id, nr));
create index nachricht_dokument_dokument on nachricht_dokument (dokument_id);

-- Der Dienst hat keine Rechte, wie bei Gesprächen.
alter table nachricht_dokument enable row level security;
create policy eigene on nachricht_dokument to wm_person
  using (exists (select from nachricht n where n.id = nachricht_id)
    and exists (select from dokument d where d.id = dokument_id));
grant select, insert on nachricht_dokument to wm_person;
