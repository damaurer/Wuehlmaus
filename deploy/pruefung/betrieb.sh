#!/usr/bin/env bash
# Startet die gebauten Images als eigenes Compose-Projekt und prüft das Zusammenspiel.
# Eine echte Installation auf demselben Gerät bleibt unberührt.
set -euo pipefail
cd "$(dirname "$0")/.."

export DATENBANK_PASSWORT=nur-fuer-die-pruefung
export WUEHLMAUS_PORT=${PRUEF_PORT:-18080}
WUEHLMAUS_SCHLUESSEL=$(mktemp -d)
export WUEHLMAUS_SCHLUESSEL
export WUEHLMAUS_ABLAGE=ablage # das Volume, auch wenn die .env einen echten Ordner nennt
chmod 755 "$WUEHLMAUS_SCHLUESSEL"
adresse="http://127.0.0.1:$WUEHLMAUS_PORT"

compose() { docker compose --project-name wuehlmaus-pruefung "$@"; }
sql() { compose exec -T datenbank psql -U wuehlmaus -d wuehlmaus -v ON_ERROR_STOP=1 -qtAc "$1"; }
fehler() {
  echo "FEHLER: $1" >&2
  compose ps --all >&2
  compose logs --tail 50 >&2
  exit 1
}

trap 'compose down --volumes >/dev/null 2>&1; rm -rf "$WUEHLMAUS_SCHLUESSEL"' EXIT
compose down --volumes >/dev/null 2>&1
compose up --no-build --wait || fehler 'Die Container werden nicht bereit.'

curl -fsS "$adresse/" | grep -q '<app-root>' || fehler 'Die Startseite fehlt.'
curl -fsS "$adresse/api/zustand" | grep -q '"bereit":true' || fehler 'Der Zustand des Backends fehlt.'
if curl -sS "$adresse/actuator/health" | grep -q '"status"'; then
  fehler 'nginx leitet mehr als /api an das Backend weiter.'
fi
echo 'Startseite und Zustand des Backends sind erreichbar.'

curl -fsS "$adresse/api/zustand" | grep -q 'Der Hauptschlüssel fehlt' ||
  fehler 'Ohne Hauptschlüssel fehlt der Hinweis darauf.'
echo "1:$(openssl rand -base64 32)" >"$WUEHLMAUS_SCHLUESSEL/hauptschluessel"
chmod 644 "$WUEHLMAUS_SCHLUESSEL/hauptschluessel"
compose restart backend
compose up --no-build --wait || fehler 'Mit Hauptschlüssel wird das Backend nicht bereit.'
curl -fsS "$adresse/api/zustand" | grep -q '"hinweise":\[\]' || fehler 'Der Hauptschlüssel wird nicht angenommen.'
echo 'Ohne Hauptschlüssel startet die Anwendung mit einem Hinweis, mit ihm ohne.'

warte_auf_hinweise() { # Muster; die Ablage wird alle 10 Sekunden geprüft
  for _ in {1..30}; do
    if curl -fsS "$adresse/api/zustand" | grep -q "$1"; then return; fi
    sleep 1
  done
  fehler "$2"
}
java_angaben=$(compose exec -T backend java -XshowSettings:properties -version 2>&1)
grep -q 'sun.jnu.encoding = UTF-8' <<<"$java_angaben" ||
  fehler 'Das Backend kann keine Dateinamen mit Umlauten anlegen.'
kennzeichen=ablage/.wuehlmaus-ablage
compose exec -T backend mv "$kennzeichen" ablage/verlegt
warte_auf_hinweise '"bereit":true.*Kennzeichen' 'Ohne Dateiablage fehlt der Hinweis, oder die Anwendung steht still.'
compose exec -T backend mv ablage/verlegt "$kennzeichen"
warte_auf_hinweise '"hinweise":\[\]' 'Die Dateiablage wird nicht wieder erkannt.'
echo 'Ohne Dateiablage läuft die Anwendung mit einem Hinweis weiter.'

kopfzeilen() { curl -fsS -o /dev/null -D - "$adresse$1" | tr -d '\r'; }
kopfzeilen /api/zustand | grep -qix 'cache-control: no-store' || fehler 'Geräte dürfen API-Antworten aufheben.'
kopfzeilen /manifest.webmanifest | grep -qi '^content-type: application/manifest+json' ||
  fehler 'Die Angaben zur Installation als App fehlen.'
curl -fsS "$adresse/ngsw.json" | grep -q '"dataGroups": \[\]' || fehler 'Der Service Worker speichert Daten.'
stile=$(curl -fsS "$adresse/" | grep -o 'styles-[A-Za-z0-9_-]*\.css' | head -n 1)
if curl -fsS "$adresse/" "$adresse/$stile" | grep -E '(src|href)="(https?:)?//|(url\(|@import )["'"'"']?(https?:)?//'; then
  fehler 'Die Oberfläche lädt etwas von fremden Servern.'
fi
echo 'Die Oberfläche lädt nichts von fremden Servern, Geräte speichern keine API-Antworten.'

curl -sS "$adresse/api/gibt-es-nicht?suche=geheim-eins" | grep -q '"title":"Nicht gefunden"' ||
  fehler 'Eine unbekannte Adresse bekommt nicht die einheitliche Fehlerantwort.'
if sql "SELECT 'geheim-zwei'::int" 2>/dev/null; then fehler 'Der falsche Befehl wurde angenommen.'; fi
compose stop backend
curl -sS "$adresse/api/zustand?suche=geheim-drei" >/dev/null
compose up --no-build --wait || fehler 'Das Backend wird nicht wieder bereit.'
protokoll=$(compose logs)
grep -q '/api/gibt-es-nicht' <<<"$protokoll" || fehler 'nginx schreibt keine Aufrufe ins Protokoll.'
if grep -E 'geheim-(eins|zwei|drei)' <<<"$protokoll"; then fehler 'Im Protokoll stehen Inhalte.'; fi
echo 'Fehlerantworten sind einheitlich, das Protokoll enthält keine Inhalte.'

for dienst in datenbank backend frontend; do
  container=$(compose ps --quiet "$dienst")
  ports=$(docker port "$container")
  netze=$(docker inspect --format '{{range $name, $_ := .NetworkSettings.Networks}}{{$name}} {{end}}' "$container")
  if [ "$dienst" = frontend ]; then
    [ -n "$ports" ] || fehler 'Das Frontend veröffentlicht keinen Port.'
  else
    [ -z "$ports" ] || fehler "$dienst veröffentlicht einen Port: $ports"
    [ "$netze" = 'wuehlmaus-pruefung_intern ' ] || fehler "$dienst hängt in anderen Netzen: $netze"
  fi
  [ "$(compose exec -T "$dienst" id -u)" != 0 ] || fehler "$dienst läuft als root."
done
[ "$(docker network inspect --format '{{.Internal}}' wuehlmaus-pruefung_intern)" = true ] ||
  fehler 'Das Netz "intern" ist nicht abgeschottet.'
echo 'Nur das Frontend veröffentlicht einen Port, kein Container läuft als root.'

sql "CREATE TABLE neustart_pruefung AS SELECT 'noch da' AS inhalt"
compose down
compose up --no-build --wait || fehler 'Die Container werden nach dem Neustart nicht bereit.'
[ "$(sql 'SELECT inhalt FROM neustart_pruefung')" = 'noch da' ] || fehler 'Der Neustart hat Daten verloren.'
warte_auf_hinweise '"hinweise":\[\]' 'Die Dateiablage wird nach dem Neustart nicht erkannt.'
echo 'Die Daten sind nach dem Neustart noch da.'
