-- Schlüssel und Passwörter für fremde Dienste, verschlüsselt mit AES-256-GCM. Der Hauptschlüssel
-- steht in einer eigenen Datei und nie in der Datenbank.
create table zugang (
  id uuid primary key default uuidv7(),
  geheimnis bytea not null,
  nonce bytea not null,
  schluessel_version int not null); -- mit welchem Schlüssel aus der Datei verschlüsselt wurde

-- Bewusst ohne Rechte für wm_person
alter table zugang enable row level security;
grant select, insert, update, delete on zugang to wm_dienst;
