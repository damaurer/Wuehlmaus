-- Der Suchindex: Text in Abschnitten, je Abschnitt Volltext und Vektor

create table abschnitt (
  id uuid primary key default uuidv7(),
  dokument_id uuid not null,
  seite int not null,
  nr int not null check (nr > 0),                    -- zählt auf jeder Seite ab 1
  text text not null,                                -- steht genau so in seite.text
  volltext tsvector generated always as (to_tsvector('deutsch', text)) stored,
  vektor vector(1024),
  vektor_modell text,                                -- damit ist vektor berechnet. Leer: steht noch aus
  unique (dokument_id, seite, nr),
  -- Wird eine Seite neu gelesen, verschwinden auch ihre Abschnitte.
  foreign key (dokument_id, seite) references seite (dokument_id, nr) on delete cascade,
  check (vektor is null or vektor_modell is not null));
create index abschnitt_volltext on abschnitt using gin (volltext);
create index abschnitt_vektor on abschnitt using hnsw (vektor vector_cosine_ops);
-- Findet, was noch keinen Vektor des jetzigen Modells hat, von allen Dokumenten zuerst den Anfang
create index abschnitt_vektor_modell on abschnitt (vektor_modell, seite, nr);

alter table abschnitt enable row level security;
create policy sichtbar on abschnitt for select to wm_person
  using (exists (select from dokument d where d.id = dokument_id));
grant select on abschnitt to wm_person;
grant select, insert, update, delete on abschnitt to wm_dienst;

-- Dokumente, die schon gelesen sind
insert into auftrag (art, angaben, vorrang, braucht_llm, fruehestens_am)
select 'abschnitte_bilden', jsonb_build_object('dokument', dokument_id), 200, false, now() from textstand;
