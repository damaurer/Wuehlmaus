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
- Docker mit Compose. Das Backend braucht es für seine Tests und für die Datenbank beim Entwickeln. Es muss BuildKit enthalten, das ist seit Docker 23 der Standard.

## Starten

Backend, erreichbar unter <http://localhost:8080/actuator/health>:

```sh
cd backend
./mvnw spring-boot:test-run
```

Der Befehl startet dazu eine leere PostgreSQL in Docker und wirft sie beim Beenden weg. Unter Windows heißt er `mvnw.cmd spring-boot:test-run`.

Frontend, erreichbar unter <http://localhost:4200>. `npm ci` ist nur beim ersten Mal und nach geänderten Abhängigkeiten nötig:

```sh
cd frontend
npm ci
npm start
```

Läuft das Backend, steht dessen Zustand unter „Einstellungen“. `npm start` leitet dafür `/api` an `localhost:8080` weiter.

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
- Das Datenbank-Passwort gilt ab dem ersten Start. Wird es später nur in der `.env` geändert, kann sich das Backend nicht mehr anmelden.

## Module im Backend

Jedes Paket direkt unter `io.github.damaurer.wuehlmaus` ist ein Modul. Wofür es da ist, steht in seiner `package-info.java`.

| Modul | Inhalt |
| --- | --- |
| `personen` | Wer zum Haushalt gehört und sich anmelden darf |
| `zugaenge` | Zugangsdaten für fremde Dienste und erlaubte Ziele, noch leer |
| `modelle` | Eingestelltes LLM und Ersatzmodell, noch leer |
| `betrieb` | Zustand der Anwendung und Protokolldateien |
| `datenbank`, `api` | Grundlage für alle anderen |

- **Von außen nutzbar** ist nur, was öffentlich direkt im Paket des Moduls liegt. Unterpakete sind sein Inneres. `ModulgrenzenTest` lässt den Build scheitern, wenn ein Modul in das Innere eines anderen greift oder zwei Module im Kreis voneinander abhängen.
- **Eine Funktion, ein Ort:** Was ein Klick, der Chat und ein Hintergrundauftrag auslösen können, steht in einer Klasse des Moduls. Controller rufen sie nur auf.

## API

- **Adressen:** Alle Controller liegen automatisch unter `/api`. Im Code steht nur der Rest, zum Beispiel `@GetMapping("/zustand")`.
- **Beschreibung:** `frontend/api/openapi.json` beschreibt die API. Ändert sie sich, schreibt `ApiBeschreibungTest` die Datei neu und schlägt einmal fehl. Die neue Datei gehört in denselben Commit: `./mvnw test -Dtest=ApiBeschreibungTest`.
- **Typen im Frontend:** `npm start`, `npm run build` und die Tests erzeugen daraus `src/app/api/beschreibung.ts`. Gelesen wird mit `lies('/api/…')`. Passt der Aufruf nicht mehr zur API, scheitert der Build.
- **Leere Angaben** fehlen in der Antwort. Im Record sind sie mit `@Nullable` (JSpecify) gekennzeichnet, alle anderen gelten als immer vorhanden.
- **Fehler** haben immer die Form von RFC 9457 mit deutschem `title` und `detail`. Fehlt etwas oder ist es für die Person gesperrt, wirft das Backend in beiden Fällen `NichtGefunden`. Die Antwort verrät den Unterschied nicht.

## Oberfläche

| Ort in `frontend/src/` | Inhalt |
| --- | --- |
| `styles.css` | Farben, Schrift und Maße als Variablen. Ansichten nennen keine eigenen Farben |
| `app/bausteine/` | Wiederverwendbare Teile: `app-seite` (Überschrift und Inhalt), `app-knopf`, `app-symbol` |
| `app/rahmen/` | Menü, Hinweis ohne Heimnetz, Installation als App, neue Version |

- **Neuer Bereich:** `app/rahmen/bereiche.ts` nennt alle Bereiche des Menüs. Fehlt `laden`, ist der Bereich noch leer und bleibt ausgeblendet. Mit `laden` erscheint er in Menü und Leiste und bekommt seine Adresse.
- **Bausteine:** Was Tastatur und Vorleseprogramm betrifft, kommt aus `@angular/aria` und `@angular/cdk`, zum Beispiel das Menü oben rechts am Handy. Jede Ansicht beginnt mit `app-seite`, denn nach einem Wechsel springt der Fokus auf deren Überschrift.
- **Breite:** Ab 800 Pixeln steht das Menü an der Seite, darunter am unteren Rand. Alles muss bei 360 Pixeln bedienbar sein.
- **Nichts von fremden Servern:** Schriften und Bilder liegen in der Anwendung. `betrieb.sh` prüft Startseite und Stile darauf.
- **Nichts auf dem Gerät:** Der Service Worker (`ngsw-config.json`) speichert nur die Oberfläche. Aufrufe an `/api` gehen an ihm vorbei, und nginx verbietet dem Browser, Antworten aufzuheben. Daten gehören deshalb auch nicht in `localStorage` oder ähnliche Speicher.
- **Ohne Heimnetz** erscheint der Hinweis von selbst, sobald ein Aufruf keine Antwort bekommt. Was mit `lies()` geladen wurde, lädt nach der Rückkehr neu.
- **Als App installieren** lässt der Browser nur über HTTPS oder `localhost` zu. Unter `npm start` ist der Service Worker aus, zum Ausprobieren dient die Fassung in Docker.
- **Logo:** `public/logo.svg` und die Bilder in `public/symbole/` sind vorläufig.

## Protokolldateien

In den Protokolldateien der Container stehen keine Dokumentinhalte, keine Fragen und keine Geheimnisse. Das gilt auch für eigene Meldungen: Kennungen und Anzahlen ja, Namen, Texte und Werte nein.

- **Backend:** Ausnahmen erscheinen mit Art und Fundstelle, aber ohne ihre Meldung, denn darin stecken oft Werte. Nur wenn der Start scheitert, bleibt die Meldung stehen.
- **nginx** schreibt Adressen ohne den Teil hinter dem Fragezeichen.
- **PostgreSQL** schreibt keine abgelehnten Befehle.

## Datenbank

Die Struktur entsteht aus den Migrationen in `backend/src/main/resources/db/migration`. Das Backend führt fehlende beim Start aus.

- **Neue Tabellen:** Jedes Issue bringt eine eigene Datei mit der nächsten freien Nummer mit, zum Beispiel `V4__ordner.sql`. Eine übernommene Migration wird nicht mehr geändert, eine Korrektur ist eine neue Migration.
- **Zugriff:** Spring Data JDBC, für die Suche reines SQL. Enums stehen kleingeschrieben in der Tabelle, `VERWALTER` also als `verwalter`.
- **Tests** laufen mit `@Import(Datenbankcontainer.class)` gegen das PostgreSQL-Image aus `deploy/compose.yaml`.

Die Anwendung meldet sich mit einer von zwei Rollen an. Welche gilt, legt `Zugriff` fest:

| Aufruf | Rolle | Sieht |
| --- | --- | --- |
| `Zugriff.alsPerson(id, …)` | `wm_person` | Nur, was die Regeln der Tabelle dieser Person erlauben |
| `Zugriff.alsDienst(…)` | `wm_dienst` | Alles, für Hintergrundarbeit und die Anmeldung |
| ohne Angabe | `wm_person` | Keine geschützten Zeilen |

- `Zugriff` steht außen, die Transaktion innen. Ein Wechsel innerhalb einer Transaktion wird abgelehnt.
- Der Zugriff gilt nur im selben Thread. Neue Threads beginnen ohne Person.
- Jede neue Tabelle braucht `enable row level security`, ausdrückliche Rechte (`grant`) für die Rollen und eine Regel (`policy`) für `wm_person`, wenn Personen sie lesen dürfen. Ein Test prüft, dass keine Tabelle ohne Zeilenschutz ist.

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
| `deploy/pruefung/betrieb.sh` | Startseite und Backend antworten, nichts kommt von fremden Servern, Geräte speichern keine Antworten, nur das Frontend hat einen Port, kein Container läuft als root, ein Neustart verliert keine Daten, das Protokoll enthält keine Inhalte |

`betrieb.sh` startet ein eigenes Compose-Projekt auf Port 18080 und räumt es wieder ab. Eine laufende Installation bleibt unberührt.

`npm test` im Frontend lässt die Tests bei jeder Änderung neu laufen.

## Regeln

- **Zweige:** Ein Issue ergibt einen Pull Request, und zwar nach `develop`.
- **Sprache:** Fachbegriffe stehen im Code auf Deutsch und ohne Umlaute, zum Beispiel `ablageort` oder `empfaenger`. Übliche technische Begriffe wie `Controller` oder `Repository` bleiben englisch.
- **Ein Wort je Sache:** Dieselbe Sache heißt überall gleich, von der Tabelle über das Backend bis zur Oberfläche. In sichtbaren Texten stehen normale Umlaute.
- **Nur erfundene Daten:** Dieses Repository ist öffentlich. Echte Dokumente, Namen, Adressen und Zugangsdaten gehören nicht hinein, auch nicht in Tests und Bilder. Passwörter stehen nur in der `.env`, die Git ignoriert.
