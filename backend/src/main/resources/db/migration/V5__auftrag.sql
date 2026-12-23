-- Hintergrundarbeit. Wer einen Auftrag ausführt, hält ihn für kurze Zeit gesperrt und verlängert
-- die Sperre laufend. Nach einem Absturz läuft sie ab, und der Auftrag ist wieder zu haben.
create table auftrag (
  id uuid primary key default uuidv7(),
  art text not null,
  angaben jsonb not null default '{}',
  vorrang int not null,                 -- kleinere Zahl zuerst
  braucht_llm boolean not null,         -- wartet, solange kein LLM bereit ist
  einmalig text unique,                 -- gegen doppeltes Einstellen, gilt auch nach dem Ende
  zustand text not null default 'bereit' check (zustand in ('bereit', 'laeuft', 'fertig', 'gescheitert')),
  versuche int not null default 0,
  fruehestens_am timestamptz not null,
  sperre uuid,                          -- je Ausführung neu: Nur wer sie hat, darf abschließen
  gesperrt_bis timestamptz,
  letzter_fehler text,                  -- kann Inhalte enthalten, nicht ungeprüft anzeigen
  beendet_am timestamptz,
  check ((zustand = 'laeuft') = (sperre is not null and gesperrt_bis is not null)),
  check ((zustand in ('fertig', 'gescheitert')) = (beendet_am is not null)));
create index auftrag_naechster on auftrag (vorrang, fruehestens_am) where zustand in ('bereit', 'laeuft');
create index auftrag_beendet on auftrag (zustand, beendet_am) where zustand in ('fertig', 'gescheitert');

-- Bewusst ohne Rechte für wm_person
alter table auftrag enable row level security;
grant select, insert, update, delete on auftrag to wm_dienst;
