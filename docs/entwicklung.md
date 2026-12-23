# Entwicklung

So baust, startest und prüfst du die Wühlmaus auf deinem Rechner.

## Aufbau

| Verzeichnis | Inhalt |
| --- | --- |
| `backend/` | Spring Boot 4.2, Java 25, Maven |
| `frontend/` | Angular 22 |
| `deploy/` | Docker Compose für den Betrieb |

## Voraussetzungen

- Java 25 (JDK). Maven lädt sich beim ersten Aufruf von `./mvnw` selbst.
- Node.js 24 mit npm. Es geht auch mit Node.js 22 ab 22.22.3.
- Docker mit Compose, nur für `deploy/`. Es muss BuildKit enthalten, das ist seit Docker 23 der Standard.

## Starten

Backend, erreichbar unter <http://localhost:8080/actuator/health>:

```sh
cd backend
./mvnw spring-boot:run
```

Unter Windows heißt der Befehl `mvnw.cmd spring-boot:run`.

Frontend, erreichbar unter <http://localhost:4200>. `npm ci` ist nur beim ersten Mal und nach geänderten Abhängigkeiten nötig:

```sh
cd frontend
npm ci
npm start
```

Läuft das Backend, zeigt die Startseite dessen Zustand an. `npm start` leitet dafür `/api` an `localhost:8080` weiter. Die Datenbank braucht das Backend bisher nicht.

## Alles in Docker starten

```sh
cd deploy
cp .env.example .env   # danach in .env ein Passwort eintragen
docker compose up --build --wait
```

Danach ist die Wühlmaus unter <http://localhost:8080> und im Heimnetz unter der Adresse des Geräts erreichbar. Den Port legt `WUEHLMAUS_PORT` in der `.env` fest.

- `--build` baut die Images aus dem aktuellen Stand des Repositorys. Ohne die Angabe startet Docker vorhandene Images unverändert.
- Es laufen drei Container: Datenbank, dann Backend, dann Frontend. Jeder wartet, bis der vorige bereit ist.
- Nur das Frontend veröffentlicht einen Port. Es leitet `/api` an das Backend weiter, Backend und Datenbank hängen in einem Netz ohne Verbindung nach außen.
- Die Daten liegen im Volume `wuehlmaus_datenbank`. `docker compose down` lässt es stehen, `docker compose down --volumes` löscht es samt Inhalt.
- Das Datenbank-Passwort gilt ab dem ersten Start. Eine spätere Änderung in der `.env` ändert es in der Datenbank nicht.

## Prüfen

Diese Befehle laufen auch bei jedem Pull Request. Schlägt einer fehl, wird der Pull Request rot.

| Teil | Bauen und Tests | Format prüfen | Format herstellen |
| --- | --- | --- | --- |
| `backend/` | `./mvnw verify` | in `verify` enthalten | `./mvnw spotless:apply` |
| `frontend/` | `npm run test:einmal` und `npm run build` | `npm run format:pruefen` | `npm run format` |

Für Docker gibt es zwei Skripte. Sie prüfen die Images, die `docker compose build` in `deploy/` gebaut hat:

| Skript | Prüft |
| --- | --- |
| `deploy/pruefung/image-inhalt.sh` | In den Images liegt nur die fertige Anwendung, kein Quelltext, kein README, kein Wiki |
| `deploy/pruefung/betrieb.sh` | Startseite und Backend antworten, nur das Frontend hat einen Port, kein Container läuft als root, ein Neustart verliert keine Daten |

`betrieb.sh` startet ein eigenes Compose-Projekt auf Port 18080 und räumt es wieder ab. Eine laufende Installation bleibt unberührt.

`npm test` im Frontend lässt die Tests bei jeder Änderung neu laufen.

## Regeln

- **Zweige:** Ein Issue ergibt einen Pull Request, und zwar nach `develop`.
- **Sprache:** Fachbegriffe stehen im Code auf Deutsch und ohne Umlaute, zum Beispiel `ablageort` oder `empfaenger`. Übliche technische Begriffe wie `Controller` oder `Repository` bleiben englisch.
- **Ein Wort je Sache:** Dieselbe Sache heißt überall gleich, von der Tabelle über das Backend bis zur Oberfläche. In sichtbaren Texten stehen normale Umlaute.
- **Nur erfundene Daten:** Dieses Repository ist öffentlich. Echte Dokumente, Namen, Adressen und Zugangsdaten gehören nicht hinein, auch nicht in Tests und Bilder. Passwörter stehen nur in der `.env`, die Git ignoriert.
