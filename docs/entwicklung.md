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
- Docker mit Compose, nur für `deploy/`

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

Backend und Frontend brauchen die Datenbank bisher nicht. So startet sie in Docker:

```sh
cd deploy
cp .env.example .env   # danach in .env ein Passwort eintragen
docker compose up --wait
```

## Prüfen

Diese Befehle laufen auch bei jedem Pull Request. Schlägt einer fehl, wird der Pull Request rot.

| Teil | Bauen und Tests | Format prüfen | Format herstellen |
| --- | --- | --- | --- |
| `backend/` | `./mvnw verify` | in `verify` enthalten | `./mvnw spotless:apply` |
| `frontend/` | `npm run test:einmal` und `npm run build` | `npm run format:pruefen` | `npm run format` |

`npm test` im Frontend lässt die Tests bei jeder Änderung neu laufen.

## Regeln

- **Zweige:** Ein Issue ergibt einen Pull Request, und zwar nach `develop`.
- **Sprache:** Fachbegriffe stehen im Code auf Deutsch und ohne Umlaute, zum Beispiel `ablageort` oder `empfaenger`. Übliche technische Begriffe wie `Controller` oder `Repository` bleiben englisch.
- **Ein Wort je Sache:** Dieselbe Sache heißt überall gleich, von der Tabelle über das Backend bis zur Oberfläche. In sichtbaren Texten stehen normale Umlaute.
- **Nur erfundene Daten:** Dieses Repository ist öffentlich. Echte Dokumente, Namen, Adressen und Zugangsdaten gehören nicht hinein, auch nicht in Tests und Bilder. Passwörter stehen nur in der `.env`, die Git ignoriert.
