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
export WUEHLMAUS_NETZE=docker WUEHLMAUS_NAMEN= # Hier geht alles über localhost. Wer sonst hineinkommt, prüft zugriff.sh.
export WUEHLMAUS_SICHERUNG= # noch keine, auch wenn die .env eine nennt
export WUEHLMAUS_ARCHIV= # zuerst in der Dateiablage
export WUEHLMAUS_ABHOLER=1
export COMPOSE_PROFILES=websuche,wecker
# Zuerst ohne Anmeldedienst, auch wenn die .env einen nennt
export WUEHLMAUS_ANBIETER_ADRESSE= WUEHLMAUS_ANBIETER_KENNUNG= WUEHLMAUS_ANBIETER_GEHEIMNIS= WUEHLMAUS_ANBIETER_NAME= WUEHLMAUS_EIGENE_ADRESSE=
eigene_ablage=$(mktemp -d)
sicherung=$(mktemp -d)
archiv=$(mktemp -d)
WUEHLMAUS_BESTAND=$(mktemp -d)
export WUEHLMAUS_BESTAND
mkdir "$WUEHLMAUS_BESTAND/Verträge"
echo 'erfundener Vertrag' >"$WUEHLMAUS_BESTAND/Verträge/Müller.txt"
echo 'erfundene Rechnung' >"$WUEHLMAUS_BESTAND/Rechnung.txt"
cp "$WUEHLMAUS_BESTAND/Rechnung.txt" "$WUEHLMAUS_BESTAND/Verträge/Kopie.txt"
cp ../backend/src/test/resources/dokumente/brief.pdf "$WUEHLMAUS_BESTAND/Bescheid.pdf"
cp ../backend/src/test/resources/dokumente/beleg.{tif,heic,jp2} "$WUEHLMAUS_BESTAND"
cp ../backend/src/test/resources/dokumente/{geschuetzt.pdf,steuerbescheid.png} "$WUEHLMAUS_BESTAND"
for breite in PC Handy; do # je eine beschädigte Datei mit eigenem Inhalt für den Browsertest
  { cat ../backend/src/test/resources/dokumente/kaputt.pdf && echo "% $breite"; } >"$WUEHLMAUS_BESTAND/kaputt-$breite.pdf"
done
touch -d '1 day ago' "$WUEHLMAUS_BESTAND"/kaputt-*.pdf # Ihnen fehlt das Ende, frische hielte die Wühlmaus für halb geschrieben.
WUEHLMAUS_QUELLEN=$(mktemp -d)
export WUEHLMAUS_QUELLEN
mkdir "$WUEHLMAUS_QUELLEN"/Downloads-{PC,Handy} # je einer für den Browsertest
chmod 755 "$WUEHLMAUS_SCHLUESSEL"
chmod -R u=rwX,go=rX "$WUEHLMAUS_QUELLEN"
chmod 777 "$sicherung" "$archiv"
chmod -R u=rwX,go=rX "$WUEHLMAUS_BESTAND"
cookies=$(mktemp)
adresse="http://127.0.0.1:$WUEHLMAUS_PORT"

# Statt grep -q, das nach dem ersten Treffer aufhört: Der Befehl davor scheitert dann manchmal am Schreiben, und mit
# pipefail gilt der Treffer als Fehler.
enthaelt() { grep "$@" >/dev/null; }
compose() { docker compose --project-name wuehlmaus-pruefung "$@"; }
sql() { compose exec -T datenbank psql -U wuehlmaus -d wuehlmaus -v ON_ERROR_STOP=1 -qtAc "$1"; }
angemeldet() { curl -sS --cookie "$cookies" --cookie-jar "$cookies" "$@"; }
sende() { # Methode, Adresse, Inhalt; gibt den Status aus
  angemeldet -o /dev/null -w '%{http_code}' -X "$1" -H 'Content-Type: application/json' --data "$3" \
    -H "X-XSRF-TOKEN: $(awk '$6 == "XSRF-TOKEN" { print $7 }' "$cookies")" "$adresse$2"
}
fehler() {
  echo "FEHLER: $1" >&2
  compose ps --all >&2
  compose logs --tail 50 >&2
  exit 1
}
# Vor fehler(), wenn eine Datei nicht umzieht. Die Dokumente sind erfunden, ihre Namen dürfen ins Protokoll.
zeige_umzuege() { # Nummer des Dokuments
  sql "SELECT 'Datei', f.id, f.pfad, f.quelle_id, f.duplikat, f.fassung_am, f.vermisst_seit
         FROM datei f JOIN dokument d ON d.id = f.dokument_id WHERE d.nummer = $1 ORDER BY f.id" >&2
  sql "SELECT 'Umzug', b.datei_id, b.zustand, b.von_pfad, b.nach_pfad, b.nimmt_zurueck, b.geplant_am, b.ausgefuehrt_am
         FROM dateibewegung b JOIN datei f ON f.id = b.datei_id JOIN dokument d ON d.id = f.dokument_id
        WHERE d.nummer = $1 ORDER BY b.geplant_am" >&2
  sql "SELECT 'Auftrag', a.id, a.art, a.zustand, a.versuche, a.beendet_am, a.letzter_fehler
         FROM auftrag a JOIN dokument d ON a.angaben ->> 'dokument' = d.id::text WHERE d.nummer = $1 ORDER BY a.id" >&2
  compose exec -T backend find ablage -type f -printf '%s %p\n' >&2
  find "$archiv" -type f -printf '%s %P\n' >&2
}

bestand_stand() { # Rechte, Größe, Zeitpunkt, Name und Inhalt von allem
  (cd "$WUEHLMAUS_BESTAND" && find . -printf '%M %s %T@ %p\n' | LC_ALL=C sort && find . -type f -exec sha256sum {} + | LC_ALL=C sort)
}
bestand_vorher=$(bestand_stand)

in_sicherung() { docker run --rm --user 0 --network none --entrypoint "$1" --volume "$sicherung:/sicherung" wuehlmaus-backend "${@:2}"; }
leere_sicherung() { in_sicherung find /sicherung -mindepth 1 -delete; } # gehört der Kennung des Backends
leere_archiv() {
  docker run --rm --user 0 --network none --entrypoint find --volume "$archiv:/archiv" wuehlmaus-backend /archiv -mindepth 1 -delete
}
mailserver=wuehlmaus-pruefung-mailserver
zertifikat=$(mktemp -d) # für den Mailserver
llm_pc=wuehlmaus-pruefung-llm-pc
keycloak=wuehlmaus-pruefung-keycloak
raeume_auf() {
  docker rm --force --volumes "$mailserver" "$llm_pc" "$llm_pc-karte" "$keycloak"
  compose down --volumes
} >/dev/null 2>&1
trap 'raeume_auf; leere_sicherung; leere_archiv; rm -rf "$archiv" "$zertifikat" "$sicherung" "$WUEHLMAUS_SCHLUESSEL" "$WUEHLMAUS_BESTAND" "$WUEHLMAUS_QUELLEN" "$cookies" "$eigene_ablage"' EXIT
raeume_auf || true
compose up --no-build --wait || fehler 'Die Container werden nicht bereit.'

curl -fsS "$adresse/" | enthaelt '<app-root>' || fehler 'Die Startseite fehlt.'
curl -fsS "$adresse/api/zustand" | enthaelt '"bereit":true' || fehler 'Der Zustand des Backends fehlt.'
if curl -sS "$adresse/actuator/health" | enthaelt '"status"'; then
  fehler 'nginx leitet mehr als /api an das Backend weiter.'
fi
compose exec -T backend grep -qx 'docker ja' /opt/wuehlmaus/zugriff/stand || fehler 'Das Backend erfährt nicht, wer hineindarf.'
echo 'Startseite und Zustand des Backends sind erreichbar.'

code_vom_geraet() { compose exec -T backend java -jar wuehlmaus.jar einrichtungscode | awk '/^Einrichtungscode:/ { print $NF }'; }
lege_schluessel_an() {
  echo "1:$(openssl rand -base64 32)" >"$WUEHLMAUS_SCHLUESSEL/hauptschluessel"
  chmod 644 "$WUEHLMAUS_SCHLUESSEL/hauptschluessel"
}
einrichtung() { # Breite, Teil
  (cd ../frontend && WUEHLMAUS_ADRESSE=$adresse WUEHLMAUS_CODE=${code:-} npm run test:einrichtung -- "$2" --project "$1") ||
    fehler "Die Einrichtung verhält sich im Browser nicht wie erwartet: $1, $2."
}
# Je Breite eine leere Installation. Am Handy liegt die Ablage in einem Ordner, den das Backend erst nicht
# beschreiben darf.
for breite in PC Handy; do
  if [ "$breite" = Handy ]; then
    export WUEHLMAUS_ABLAGE=$eigene_ablage
    compose up --no-build --wait || fehler 'Mit eigenem Ordner für die Ablage wird die Anwendung nicht bereit.'
  fi
  code=$(code_vom_geraet)
  einrichtung "$breite" beginn
  lege_schluessel_an
  chmod 777 "$eigene_ablage"
  export WUEHLMAUS_SICHERUNG=$sicherung
  compose restart backend
  compose up --no-build --wait || fehler 'Während der Einrichtung wird das Backend nach dem Neustart nicht bereit.'
  einrichtung "$breite" fortsetzung
  compose rm --stop --force backend datenbank
  docker volume rm --force wuehlmaus-pruefung_datenbank wuehlmaus-pruefung_ablage >/dev/null
  rm "$WUEHLMAUS_SCHLUESSEL/hauptschluessel"
  chmod 700 "$eigene_ablage"
  export WUEHLMAUS_SICHERUNG=
  leere_sicherung
done
export WUEHLMAUS_ABLAGE=ablage
# Es ordnete sonst gleich die vorhandenen Dokumente ein. Mit dem Hauptschlüssel startet es wieder.
compose stop ersatzmodell
compose up --no-build --wait frontend || fehler 'Die Container werden nach der Einrichtung nicht wieder bereit.'
echo 'Eine leere Installation lässt sich im Browser einrichten, auch in Handybreite. Nach Abbruch und Neustart geht es weiter, fehlende Rechte und ein fehlender Hauptschlüssel werden erklärt. Die erste Sicherung gelingt schon dort.'

[ "$(curl -sS -o /dev/null -w '%{http_code}' "$adresse/api/personen")" = 401 ] ||
  fehler 'Ohne Anmeldung ist mehr als die Anmeldung erreichbar.'
curl -fsS "$adresse/api/zustand" | enthaelt '"hinweise":\[\]' || fehler 'Hinweise erscheinen auch ohne Anmeldung.'
konto() { echo "{\"code\": \"$1\", \"name\": \"Prüfung\", \"anmeldename\": \"pruefung\", \"passwort\": \"nur-fuer-die-pruefung\"}"; }
[ "$(sende POST /api/anmeldung/ersteinrichtung "$(konto egal)")" = 403 ] ||
  fehler 'Eine Änderung geht ohne Schutz gegen fremde Seiten.'
[ "$(sende POST /api/anmeldung/ersteinrichtung '{"name": "Fremd", "anmeldename": "fremd", "passwort": "nur-fuer-die-pruefung"}')" = 400 ] ||
  fehler 'Ohne Einrichtungscode wird die Ersteinrichtung nicht abgelehnt.'
frueher=$(code_vom_geraet)
code=$(code_vom_geraet)
[ -n "$code" ] || fehler 'Der Befehl zeigt keinen Einrichtungscode.'
[ "$(sende POST /api/anmeldung/ersteinrichtung "$(konto "$frueher")")" = 400 ] || fehler 'Ein ersetzter Einrichtungscode gilt weiter.'
[ "$(sql 'SELECT count(*) FROM person')" = 0 ] || fehler 'Ohne gültigen Einrichtungscode ist ein Konto entstanden.'
[ "$(sende POST /api/anmeldung/ersteinrichtung "$(konto "$code")")" = 204 ] || fehler 'Das erste Konto lässt sich nicht anlegen.'
[ "$(sende POST /api/anmeldung/ersteinrichtung "$(konto "$code")")" = 409 ] || fehler 'Die Ersteinrichtung geht mehrmals.'
angemeldet -f "$adresse/api/personen" | enthaelt '"rolle":"VERWALTER"' || fehler 'Die Anmeldung gilt nicht.'
if code_vom_geraet | enthaelt .; then fehler 'Nach der Ersteinrichtung gibt es noch einen Einrichtungscode.'; fi
angemeldet -f "$adresse/api/anmeldung" | enthaelt '"einrichtungLaeuft":true' || fehler 'Nach dem ersten Konto beginnt keine Einrichtung.'
# Bis nach dem Browsertest ist ein LLM eingestellt, das fehlt. Dann wartet das Einordnen auf das LLM des Browsertests.
llm() { echo "{\"adresse\": \"$1\", \"modell\": \"probe\", \"ausserhalbBestaetigt\": false}"; }
[ "$(sende PUT /api/llm "$(llm http://host.docker.internal:1)")" = 204 ] || fehler 'Das LLM lässt sich nicht einstellen.'
nur_llm_fehlt='"hinweise":\[(?=[^]]*"llm\.nichtZuGebrauchen")((?!\},\{).)*?\]' # kein zweiter Hinweis dahinter
[ "$(sende POST /api/einrichtung/abschluss '')" = 204 ] || fehler 'Die Einrichtung lässt sich nicht abschließen.'
echo 'Ohne Anmeldung sind nur Anmeldung und Zustand erreichbar, das erste Konto entsteht einmal und nur mit dem Code vom Gerät.'

angemeldet -f "$adresse/api/zustand" | enthaelt '"zugang.hauptschluesselFehlt"' ||
  fehler 'Ohne Hauptschlüssel fehlt der Hinweis darauf.'
angemeldet -f "$adresse/api/zustand" | enthaelt '"sicherung.nichtEingerichtet"' ||
  fehler 'Ohne Sicherung fehlt der Hinweis darauf.'
lege_schluessel_an
export WUEHLMAUS_SICHERUNG=$sicherung
compose restart backend
compose up --no-build --wait || fehler 'Mit Hauptschlüssel wird das Backend nicht bereit.'
if angemeldet -f "$adresse/api/zustand" | enthaelt -i hauptschluessel; then fehler 'Der Hauptschlüssel wird nicht angenommen.'; fi
[ "$(sende PUT /api/sicherung/ziel '')" = 204 ] || fehler 'Die Sicherung lässt sich nicht einrichten.'
echo 'Ohne Hauptschlüssel startet die Anwendung mit einem Hinweis, mit ihm ohne.'

warte_auf_hinweise() { # Muster, Fehlertext, Sekunden; die Ablage wird alle 10 Sekunden geprüft
  for ((i = 0; i < ${3:-30}; i++)); do
    if angemeldet -f "$adresse/api/zustand" | enthaelt -P "$1"; then return; fi
    sleep 1
  done
  fehler "$2"
}
warte_auf_hinweise "$nur_llm_fehlt" 'Die eingebauten Modelle werden nicht bereit.' 600
compose exec -T modell-laden bash -c '! pidof java && [ ! -e /opt/wuehlmaus/ablage/.wuehlmaus-ablage ]' >/dev/null ||
  fehler 'Der Container, der die Modelle lädt, läuft danach weiter oder sieht die Dokumente.'
echo 'Die eingebauten Modelle werden einmal geladen und sind bereit, die Anwendung läuft schon vorher.'

java_angaben=$(compose exec -T backend java -XshowSettings:properties -version 2>&1)
grep -q 'sun.jnu.encoding = UTF-8' <<<"$java_angaben" ||
  fehler 'Das Backend kann keine Dateinamen mit Umlauten anlegen.'

[ "$(sende PUT /api/llm "$(llm https://192.0.2.1)")" = 409 ] ||
  fehler 'Ein LLM außerhalb des Heimnetzes geht ohne Bestätigung.'
warte_auf_hinweise '"bereit":true.*"llm.stoerung.nichtErreichbar"' 'Ohne erreichbares LLM fehlt der Hinweis.'
# Unter dieser Adresse antwortet die Wühlmaus selbst. Das Backend muss sie erreichen und merken, dass es kein LLM ist.
[ "$(sende PUT /api/llm "$(llm "http://host.docker.internal:$WUEHLMAUS_PORT")")" = 204 ] ||
  fehler 'Das LLM lässt sich nicht ändern.'
warte_auf_hinweise '"llm.stoerung.keinLlm"' 'Das Backend erreicht das Gerät nicht, auf dem es läuft.'

# Der Port des Frontends am Gerät dient als Ziel: Es gibt ihn sicher, und der Ausgang kommt dorthin.
geraet_in() { # Netz; die Adresse, die Docker dem Gerät darin gibt
  local netz
  netz=$(docker network inspect --format '{{(index .IPAM.Config 0).Subnet}}' "wuehlmaus-pruefung_$1")
  echo "${netz%.*}.1"
}
geraet=$(geraet_in aussen)
direkt() { # Dienst, Rechner, Port
  compose exec -T "$1" timeout 5 bash -c 'exec 3<>"/dev/tcp/$0/$1"' "$2" "$3" 2>/dev/null
}
ueber_ausgang() { # Rechner, Port; gibt die Antwort des Proxys aus, 0 heißt verbunden und 2 nicht erlaubt
  compose exec -T backend timeout 15 bash -c '
    exec 3<>/dev/tcp/ausgang/1080
    laenge=$(printf %02x "${#0}") port=$(printf "%04x" "$1")
    printf "\x05\x01\x00\x05\x01\x00\x03\x$laenge$0\x${port:0:2}\x${port:2:2}" >&3
    head -c 4 <&3 | od -An -tu1 | awk "{ print \$4 }"' "$1" "$2"
}
direkt ausgang "$geraet" "$WUEHLMAUS_PORT" || fehler 'Die Gegenprobe scheitert: Der Ausgang erreicht das Gerät nicht.'
[ "$(ueber_ausgang host.docker.internal "$WUEHLMAUS_PORT")" = 0 ] ||
  fehler 'Das eingestellte Ziel ist über den Ausgang nicht erreichbar.'
for rechner in "$geraet" 1.1.1.1 example.com; do
  [ "$(ueber_ausgang "$rechner" "$WUEHLMAUS_PORT")" = 2 ] || fehler "Der Ausgang lässt $rechner durch."
done
for dienst in datenbank backend modell ersatzmodell abholer; do
  for netz in aussen heimnetz intern ausgang modell abholung; do
    if direkt "$dienst" "$(geraet_in "$netz")" "$WUEHLMAUS_PORT"; then fehler "$dienst kommt am Ausgang vorbei zum Gerät."; fi
  done
  if direkt "$dienst" 1.1.1.1 443; then fehler "$dienst kommt am Ausgang vorbei ins Internet."; fi
done
for dienst in modell ersatzmodell abholer; do
  port=$([ "$dienst" = abholer ] && echo 1143 || echo 8080)
  direkt "$dienst" 127.0.0.1 "$port" || fehler "Die Gegenprobe scheitert: Im Container $dienst geht keine Verbindung."
  for rechner in datenbank ausgang $([ "$dienst" = abholer ] && echo modell ersatzmodell) example.com; do
    if compose exec -T "$dienst" getent hosts "$rechner" >/dev/null; then fehler "$dienst findet $rechner."; fi
  done
done
echo 'Die eingebauten Modelle und der Abholer haben keinen Weg ins Internet, zum Gerät, zur Datenbank und zum Ausgang.'
echo 'Das Backend erreicht ein LLM auf demselben Gerät. Fehlt es, läuft die Anwendung mit einem Hinweis weiter.'

if compose exec -T backend bash -c 'echo x >bestand/neu.txt || rm bestand/Rechnung.txt' 2>/dev/null; then
  fehler 'Das Backend kann den Bestand ändern.'
fi
for _ in {1..120}; do
  [ "$(sql 'SELECT count(*) FROM datei')" = 11 ] && break
  sleep 1
done
[ "$(sql 'SELECT count(*), count(DISTINCT dokument_id) FROM datei')" = '11|10' ] ||
  fehler 'Die vorhandenen Dokumente werden nicht vollständig eingelesen.'
for _ in {1..60}; do
  [ "$(sql 'SELECT count(*) FROM textstand')" = 10 ] && break
  sleep 1
done
bescheid="JOIN datei USING (dokument_id) WHERE pfad = 'Bescheid.pdf'"
[ "$(sql "SELECT count(*) FROM seite $bescheid AND text LIKE '%Gebührenbescheid für Grundstück%'")" = 1 ] ||
  fehler 'Der Text eines PDF fehlt.'
[ "$(sql "SELECT count(*) FROM vorschau $bescheid")" = 1 ] || fehler 'Das Vorschaubild eines PDF fehlt.'
for _ in {1..60}; do
  [ "$(sql 'SELECT count(*) FROM seite WHERE gewinnung IS NULL')" = 0 ] && break
  sleep 1
done
[ "$(sql "SELECT count(*) FROM seite JOIN datei USING (dokument_id)
           WHERE pfad LIKE 'beleg.%' AND text LIKE '%Rechnung Nummer 471%' AND NOT unsicher")" = 4 ] ||
  fehler 'Der Text von Scans und Fotos wird nicht erkannt.'
for _ in {1..90}; do
  # Mindestens ein Abschnitt je Seite mit Text, und jeder mit einem Vektor
  index=$(sql "SELECT count(DISTINCT (dokument_id, seite)) = (SELECT count(*) FROM seite WHERE text <> ''),
                      count(*) FILTER (WHERE vektor IS NULL OR vektor_modell <> 'bge-m3-q8_0') FROM abschnitt")
  [ "$index" = 't|0' ] && break
  sleep 1
done
[ "$index" = 't|0' ] || fehler "Der Suchindex ist nicht vollständig: $index"
[ "$(sql "SELECT count(*) FROM abschnitt JOIN datei USING (dokument_id)
           WHERE pfad = 'Bescheid.pdf' AND volltext @@ websearch_to_tsquery('deutsch', 'Grundstücke')")" -gt 0 ] ||
  fehler 'Der Volltext eines Abschnitts fehlt.'
echo 'Jeder Abschnitt hat Volltext und Vektor.'
# Im Bescheid kommt keines dieser Wörter vor, nur die Bedeutung führt dorthin.
gefunden=$(angemeldet -f --get --data-urlencode 'frage=Was kosten Müllabfuhr und Kehrdienst?' "$adresse/api/suche")
grep -q '"nurWortlaut":false,"treffer":\[{"dokument":{[^}]*"titel":"Bescheid"' <<<"$gefunden" || fehler 'Die Suche nach Bedeutung findet ein Dokument nicht.'
echo 'Die Suche findet Dokumente nach ihrer Bedeutung.'
# Je eine für jede Breite des Browsertests
compose exec -T backend bash -c 'for breite in PC Handy; do
  echo "Rechnung über einen Laubbläser, Breite $breite, Gartenhaus $breite" >"ablage/Eingang/Scan $breite.txt"; done' ||
  fehler 'Der Ordner "Eingang" fehlt in der Dateiablage.'
for _ in {1..120}; do
  # Aufgenommen, mit Text und im Suchindex
  [ "$(sql "SELECT count(DISTINCT dokument_id) FROM abschnitt JOIN datei USING (dokument_id)
             WHERE pfad LIKE 'Intern/Scan %.txt' AND text LIKE '%Laubbläser%'")" = 2 ] && break
  sleep 1
done
[ "$(compose exec -T backend bash -c 'cd ablage && find Eingang Intern -type f | LC_ALL=C sort')" = $'Intern/Scan Handy.txt\nIntern/Scan PC.txt' ] ||
  fehler 'Dateien im Eingang werden nicht in den internen Bereich geholt.'
echo 'Dateien im Eingang werden von selbst zu Dokumenten.'

# Erst jetzt: Solange es dort keine Dokumente gibt, richtet sich die Ablage einfach neu ein.
kennzeichen=ablage/.wuehlmaus-ablage
compose exec -T backend mv "$kennzeichen" ablage/verlegt
warte_auf_hinweise '"bereit":true.*"ablage.kennzeichenFehlt"' 'Ohne Dateiablage fehlt der Hinweis, oder die Anwendung steht still.'
compose exec -T backend mv ablage/verlegt "$kennzeichen"
warte_auf_hinweise "$nur_llm_fehlt" 'Die Dateiablage wird nicht wieder erkannt.'
echo 'Ohne Dateiablage läuft die Anwendung mit einem Hinweis weiter.'

sql "UPDATE dokument SET beschraenkt_selbst = true
       WHERE id = (SELECT dokument_id FROM datei WHERE pfad = 'Verträge/Müller.txt')"
verborgen=$(sql "SELECT nummer FROM dokument WHERE beschraenkt_selbst")
# Echte brauchen bis zum endgültigen Scheitern anderthalb Stunden. Das Dokument gibt es nicht, der Auftrag gelingt deshalb.
sql "INSERT INTO auftrag (art, angaben, vorrang, braucht_llm, zustand, versuche, fruehestens_am, beendet_am, letzter_fehler, ursache)
       SELECT 'abschnitte_bilden', jsonb_build_object('dokument', gen_random_uuid()), 100, false, 'gescheitert', 5, now(), now(),
              'java.io.IOException: Verträge/Geheim.pdf', 'kein_platz' FROM generate_series(1, 4)"
(cd ../frontend && WUEHLMAUS_ADRESSE=$adresse WUEHLMAUS_VERBORGEN=$verborgen npm run test:browser) ||
  fehler 'Im Browser verhalten sich Assistent, Dokumente, der Papierkorb, der Eingang, die Neuigkeiten, die Verantwortlichen, das Abheften, die Etiketten, das Hochladen, der Stand des Einlesens, die gescheiterten Aufgaben, die Quellen, die Sprachen oder der Zugriff nicht wie erwartet.'
echo 'Im Browser antwortet der Assistent Wort für Wort und nennt gespeicherte Nummern auch ohne LLM. Dokumente lassen sich suchen, öffnen, herunterladen und zurücklegen und unlesbare ergänzen, Vorschläge für ihren Ordner bestätigen und ändern, auch in Handybreite. Gelöschtes lässt sich zurückholen oder endgültig entfernen. Papier gilt erst als abgeheftet, wenn jemand es bestätigt. Etiketten für Ordner lassen sich drucken und scannen und verraten ohne Anmeldung nichts. Überwachte Ordner lassen sich hinzufügen und abschalten. Hochgeladene Dateien kommen an, auch nach einem Abriss der Verbindung. Wer sich um ein neues Dokument kümmert, erfährt das beim Öffnen der App genau einmal, und für Ordner lässt sich festlegen, wer das ist. Zwei Personen nutzen zugleich zwei Sprachen. Ein beschränktes Dokument gibt es für andere nicht.'
[ "$(bestand_stand)" = "$bestand_vorher" ] || fehler 'Das Einlesen hat den Bestand verändert.'
echo 'Vorhandene Dokumente werden samt Text und Vorschaubild eingelesen, auch Scans und Fotos, ihr Ordner bleibt unverändert.'

[ "$(sende PUT /api/llm "$(llm "http://host.docker.internal:$WUEHLMAUS_PORT")")" = 204 ] ||
  fehler 'Das LLM lässt sich nach dem Browsertest nicht einstellen.'
[ "$(ueber_ausgang host.docker.internal "$WUEHLMAUS_PORT")" = 0 ] || fehler 'Ein neues Ziel ist nicht erreichbar.'
[ "$(sende DELETE /api/llm '')" = 204 ] || fehler 'Das LLM lässt sich nicht entfernen.'
[ "$(ueber_ausgang host.docker.internal "$WUEHLMAUS_PORT")" = 2 ] ||
  fehler 'Ein entferntes Ziel bleibt über den Ausgang erreichbar.'
echo 'Das Backend erreicht nur eingestellte Ziele, Änderungen gelten ohne Neustart.'

[ "$(ueber_ausgang websuche 8080)" = 2 ] || fehler 'Der Ausgang lässt zur Websuche durch, bevor sie eingestellt ist.'
[ "$(sende PUT /api/websuche '{"anbieter": "SEARXNG", "adresse": "http://websuche:8080", "bestaetigt": false}')" = 204 ] ||
  fehler 'Die eigene Websuche lässt sich nicht ohne Bestätigung einstellen.'
# Hier erreicht der Container womöglich keine Suchmaschine. Dann muss das Backend genau das melden.
probesuche=$(angemeldet -X POST -H "X-XSRF-TOKEN: $(awk '$6 == "XSRF-TOKEN" { print $7 }' "$cookies")" \
  "$adresse/api/websuche/probe")
enthaelt -E '"treffer":|"websuche.stoerung.suchmaschinen"' <<<"$probesuche" ||
  fehler "SearXNG antwortet nicht wie erwartet: $probesuche"
[ "$(sende DELETE /api/websuche '')" = 204 ] || fehler 'Die Websuche lässt sich nicht ausschalten.'
[ "$(ueber_ausgang websuche 8080)" = 2 ] || fehler 'Ausgeschaltet bleibt die Websuche erreichbar.'
echo 'Die eigene Websuche läuft in einem Container ohne Zugang zu Dokumenten und ist nur erreichbar, solange sie eingestellt ist.'
echo "Suche nach „Wikipedia“ über SearXNG: $probesuche"

# Ein PC, der nur angeht, wenn das Wecksignal wirklich im Netz des Geräts ankommt. Ihn einschalten muss hier das Skript.
schlafender_pc() { # Name, Netz, Angaben
  docker run --detach --name "$1" --network "$2" --volume "$PWD/pruefung/schlafender-pc.py:/pc.py:ro" --user 0 \
    --entrypoint python3 wuehlmaus-websuche /pc.py "${@:3}" >/dev/null
}
wecken_stand() { angemeldet -f "$adresse/api/llm/wecken"; }
mac=3c:7c:3f:12:a4:9e
schlafender_pc "$llm_pc" wuehlmaus-pruefung_aussen llm
[ "$(sende PUT /api/llm "$(llm "http://$llm_pc:8080")")" = 204 ] || fehler 'Das LLM auf dem PC lässt sich nicht einstellen.'
for _ in {1..60}; do
  if angemeldet -f "$adresse/api/llm" | enthaelt '"zustand":"BEREIT"'; then break; fi
  sleep 1
done
wecken_stand | enthaelt '"weckerDa":true' || fehler 'Das Backend erreicht den Wecker nicht.'
[ "$(sende PUT /api/llm/wecken "{\"mac\": \"$mac\", \"hoechstensMinuten\": 3}")" = 204 ] ||
  fehler 'Das Wecken lässt sich nicht einstellen.'
# Das Programm auf dem PC hat kein Konto, nur seinen Schlüssel.
schluessel=$(angemeldet -X POST -H "X-XSRF-TOKEN: $(awk '$6 == "XSRF-TOKEN" { print $7 }' "$cookies")" \
  "$adresse/api/llm/wecken/programm" | sed -n 's/.*"schluessel":"\([0-9a-f]*\)".*/\1/p')
bedarf() { curl -sS --header "X-Wuehlmaus-Schluessel: $1" "$adresse/api/llm/bedarf"; }
bedarf "$schluessel" | enthaelt '"gebraucht":true' || fehler 'Der LLM-PC erfährt nicht, ob er gebraucht wird.'
if bedarf falsch | enthaelt gebraucht; then fehler 'Ohne Schlüssel ist zu erfahren, ob jemand das LLM benutzt.'; fi
curl -fsS "$adresse/llm-pc/wuehlmaus-wachhalten.ps1" | enthaelt '{{SCHLUESSEL}}' || fehler 'Das Programm für den LLM-PC fehlt.'
docker stop --time 1 "$llm_pc" >/dev/null
# Fragt das Backend den PC gerade, während er ausgeht, weist er die Verbindung noch ab und gilt als wach. Das klärt sich
# erst mit der nächsten Prüfung des LLM (30 Sekunden) und dem nächsten Nachsehen (eine Minute).
warte_auf_hinweise '"llmPc":\{"faehrtHoch":false' 'Dass der PC schläft, fällt nicht auf.' 120
schlafender_pc "$llm_pc-karte" host netzwerkkarte "$mac"
for _ in {1..30}; do
  if docker logs "$llm_pc-karte" | enthaelt 'hört zu'; then break; fi
  sleep 1
done
[ "$(sende POST /api/gespraeche '{"text": "Was steht im erfundenen Vertrag über die Müllabfuhr?"}')" = 200 ] ||
  fehler 'Eine Frage an den schlafenden PC wird nicht angenommen.'
timeout 60 docker wait "$llm_pc-karte" >/dev/null || fehler "Das Wecksignal kommt nicht an: $(wecken_stand)"
docker start "$llm_pc" >/dev/null
antwort_vom_pc() { sql "SELECT count(*) FROM nachricht WHERE text LIKE 'Vom geweckten PC.%' AND NOT ersatzmodell"; }
for _ in {1..90}; do
  [ "$(antwort_vom_pc)" = 0 ] || break
  sleep 1
done
[ "$(antwort_vom_pc)" = 1 ] || fehler "Der geweckte PC beantwortet die Frage nicht: $(wecken_stand)"
wecken_stand | enthaelt '"ergebnis":"BEREIT"' || fehler "Der Versuch gilt nicht als gelungen: $(wecken_stand)"
[ "$(sende DELETE /api/llm '')" = 204 ] || fehler 'Das LLM auf dem PC lässt sich nicht entfernen.'
docker rm --force "$llm_pc" "$llm_pc-karte" >/dev/null
[ "$(docker inspect --format '{{range .Mounts}}{{.Name}} {{end}}' "$(compose ps --quiet wecker)")" = 'wuehlmaus-pruefung_wecker ' ] ||
  fehler 'Der Wecker sieht mehr als den Ordner für seinen Socket.'
if compose exec -T wecker bash -c 'getent hosts datenbank || getent hosts backend' >/dev/null; then
  fehler 'Der Wecker findet Datenbank oder Backend.'
fi
echo 'Eine Frage im Chat weckt einen schlafenden PC über das Netz des Geräts, und er beantwortet sie. Der Wecker sieht weder Dokumente noch Datenbank.'

warte_auf_hinweise '"hinweise":\[\]' 'Nach dem Entfernen des LLM bleibt der Hinweis stehen.'
compose exec -T backend bash -c 'echo "Stadtwerke Musterstadt. Rechnung über Strom vom 14.03.2025, zu zahlen sind 84,20 EUR." >ablage/Eingang/Strom.txt'
for _ in {1..300}; do
  [ "$(sql 'SELECT count(*) FROM zuordnung WHERE ersatzmodell AND unsicher')" -gt 0 ] && break
  sleep 1
done
[ "$(sql "SELECT count(*) FROM zuordnung JOIN auftrag ON angaben ->> 'dokument' = dokument_id::text
           WHERE ersatzmodell AND unsicher AND art = 'einordnung_nachpruefen'")" -gt 0 ] ||
  fehler 'Ohne LLM ordnet das Ersatzmodell nicht ein, oder das LLM soll später nicht nachprüfen.'
echo 'Ohne LLM ordnet das Ersatzmodell neue Dokumente ein, gekennzeichnet und zum Nachprüfen vorgemerkt.'

umsortierung() { angemeldet -f "$adresse/api/umsortierung" | sed -n "s/$1/\\1/p"; }
warte_auf_umsortierung() { # Muster, Fehlertext
  for _ in {1..60}; do
    if umsortierung '\(.*\)' | enthaelt "$1"; then return; fi
    sleep 1
  done
  umsortierung '\(.*\)' >&2
  fehler "$2"
}
gib_frei() {
  sende POST "/api/umsortierung/$(umsortierung '.*"aktuell":{"id":"\([^"]*\)".*')/freigabe" \
    "{\"dateien\": $(umsortierung '.*"aktuell":{[^}]*"offen":\([0-9]*\).*')}"
}
# Die Zeitpunkte der Ordner ändern sich mit jeder Datei, die hinein- oder hinausgeht.
bestand_dateien() { bestand_stand | sed -E 's/^(d[^ ]*) [0-9]+ [0-9.]+ /\1 /'; }
sql "UPDATE dokument SET ordner_id = (SELECT id FROM ordner WHERE NOT beschraenkt ORDER BY id DESC LIMIT 1)
       WHERE ordner_id IS NULL AND id IN (SELECT dokument_id FROM datei WHERE pfad IN ('Rechnung.txt', 'Bescheid.pdf'))"
[ "$(sende POST /api/umsortierung '')" = 204 ] || fehler 'Die Vorschau zum Umsortieren beginnt nicht.'
warte_auf_umsortierung '"beschreibbar":false.*"phase":"VORSCHAU"' 'Die Vorschau zum Umsortieren entsteht nicht.'
[ "$(gib_frei)" = 409 ] || fehler 'Umsortieren geht ohne Schreibrecht.'
chmod -R a+rwX "$WUEHLMAUS_BESTAND"
bestand_vorher=$(bestand_dateien)
WUEHLMAUS_BESTAND_RECHTE=rw compose up --no-build --wait || fehler 'Mit Schreibrecht im Bestand wird das Backend nicht bereit.'
warte_auf_umsortierung '"beschreibbar":true.*"phase":"VORSCHAU"' 'Das Schreibrecht im Bestand kommt nicht an.'
[ "$(bestand_dateien)" = "$bestand_vorher" ] || fehler 'Ohne Freigabe ändert sich der Bestand.'
[ "$(gib_frei)" = 204 ] || fehler 'Die Vorschau lässt sich nicht freigeben.'
warte_auf_umsortierung '"phase":"FERTIG"' 'Die vorhandenen Dokumente ziehen nicht um.'
[ ! -e "$WUEHLMAUS_BESTAND/Rechnung.txt" ] || fehler 'Eine freigegebene Datei ist nicht umgezogen.'
[ -e "$WUEHLMAUS_BESTAND/Verträge/Müller.txt" ] || fehler 'Eine Datei ist umgezogen, die der Verwalter nicht sehen darf.'
[ "$(sende POST "/api/umsortierung/$(umsortierung '.*"aktuell":{"id":"\([^"]*\)".*')/ruecknahme" '')" = 204 ] ||
  fehler 'Das Umsortieren lässt sich nicht zurücknehmen.'
warte_auf_umsortierung '"phase":"ZURUECKGENOMMEN"' 'Die vorhandenen Dokumente kommen nicht zurück.'
[ "$(bestand_dateien)" = "$bestand_vorher" ] || {
  diff <(echo "$bestand_vorher") <(bestand_dateien) >&2
  fehler 'Nach dem Zurücknehmen ist der Bestand anders als vorher.'
}
echo 'Vorhandene Dokumente ziehen erst mit Schreibrecht und Freigabe um und liegen nach dem Zurücknehmen Datei für Datei wie vorher.'

kopfzeilen() { curl -fsS -o /dev/null -D - "$adresse$1" | tr -d '\r'; }
kopfzeilen /api/zustand | enthaelt -ix 'cache-control: no-store' || fehler 'Geräte dürfen API-Antworten aufheben.'
kopfzeilen /manifest.webmanifest | enthaelt -i '^content-type: application/manifest+json' ||
  fehler 'Die Angaben zur Installation als App fehlen.'
curl -fsS "$adresse/ngsw.json" | enthaelt '"dataGroups": \[\]' || fehler 'Der Service Worker speichert Daten.'
stile=$(curl -fsS "$adresse/" | grep -o 'styles-[A-Za-z0-9_-]*\.css' | head -n 1)
if curl -fsS "$adresse/" "$adresse/$stile" | grep -E '(src|href)="(https?:)?//|(url\(|@import )["'"'"']?(https?:)?//'; then
  fehler 'Die Oberfläche lädt etwas von fremden Servern.'
fi
echo 'Die Oberfläche lädt nichts von fremden Servern, Geräte speichern keine API-Antworten.'

angemeldet "$adresse/api/gibt-es-nicht?suche=geheim-eins" | enthaelt '"schluessel":"fehler.nichtGefunden"' ||
  fehler 'Eine unbekannte Adresse bekommt nicht die einheitliche Fehlerantwort.'
[ "$(sende POST /api/anmeldung '{"anmeldename": "geheim-vier", "passwort": "geheim-fuenf"}')" = 400 ] ||
  fehler 'Eine falsche Anmeldung wird nicht abgelehnt.'
if sql "SELECT 'geheim-zwei'::int" 2>/dev/null; then fehler 'Der falsche Befehl wurde angenommen.'; fi
compose stop backend
curl -sS "$adresse/api/zustand?suche=geheim-drei" >/dev/null
compose up --no-build --wait || fehler 'Das Backend wird nicht wieder bereit.'
protokoll=$(compose logs)
grep -q '/api/gibt-es-nicht' <<<"$protokoll" || fehler 'nginx schreibt keine Aufrufe ins Protokoll.'
if grep -E 'geheim-(eins|zwei|drei|vier|fuenf)' <<<"$protokoll"; then fehler 'Im Protokoll stehen Inhalte.'; fi
if grep -qF -e "$code" -e "$frueher" <<<"$protokoll"; then fehler 'Der Einrichtungscode steht im Protokoll.'; fi
echo 'Fehlerantworten sind einheitlich, das Protokoll enthält keine Inhalte.'

for dienst in datenbank backend ausgang abholer websuche wecker modell ersatzmodell modell-laden heimnetz-ipv6 frontend; do
  container=$(compose ps --quiet "$dienst")
  ports=$(docker port "$container")
  netze=$(docker inspect --format '{{range $name, $_ := .NetworkSettings.Networks}}{{$name}} {{end}}' "$container")
  if [ "$dienst" = frontend ]; then
    [ -n "$ports" ] || fehler 'Das Frontend veröffentlicht keinen Port.'
  else
    [ -z "$ports" ] || fehler "$dienst veröffentlicht einen Port: $ports"
    case $dienst in
      datenbank) erlaubt='wuehlmaus-pruefung_intern ' ;;
      backend) erlaubt='wuehlmaus-pruefung_abholung wuehlmaus-pruefung_ausgang wuehlmaus-pruefung_intern wuehlmaus-pruefung_modell ' ;;
      ausgang) erlaubt='wuehlmaus-pruefung_ausgang wuehlmaus-pruefung_aussen ' ;;
      abholer) erlaubt='wuehlmaus-pruefung_abholung ' ;;
      modell | ersatzmodell) erlaubt='wuehlmaus-pruefung_modell ' ;;
      modell-laden | websuche) erlaubt='wuehlmaus-pruefung_aussen ' ;;
      heimnetz-ipv6) erlaubt='none ' ;;
      wecker) erlaubt='host ' ;;
    esac
    [ "$netze" = "$erlaubt" ] || fehler "$dienst hängt in anderen Netzen: $netze"
  fi
  [ "$(compose exec -T "$dienst" id -u)" != 0 ] || fehler "$dienst läuft als root."
done
for netz in intern ausgang modell abholung; do
  [ "$(docker network inspect --format '{{.Internal}}' "wuehlmaus-pruefung_$netz")" = true ] ||
    fehler "Das Netz \"$netz\" ist nicht abgeschottet."
done
echo 'Nur das Frontend veröffentlicht einen Port, kein Container läuft als root.'

sichere() { # Muster für die Hinweise danach, Fehlertext
  [ "$(sende POST /api/sicherung '')" = 204 ] || fehler 'Eine Sicherung lässt sich nicht starten.'
  warte_auf_hinweise "$1" "$2" 120
  warte_auf_ruhe
}
warte_auf_ruhe() {
  for _ in {1..60}; do
    if angemeldet -f "$adresse/api/sicherung" | enthaelt '"laeuft":false'; then return; fi
    sleep 1
  done
  fehler 'Die Sicherung wird nicht fertig.'
}
# Das Ersatzmodell ordnet noch ein, was die Browsertests hochgeladen haben. Was sich nach der Sicherung ändert, fehlt darin.
warte_auf_hintergrund() {
  for _ in {1..900}; do # auf langsamen Rechnern über 8 Minuten
    offen=$(sql "SELECT count(*) FROM auftrag WHERE zustand IN ('bereit', 'laeuft') AND fruehestens_am <= now()
             AND (NOT braucht_llm OR art = 'dokument_einordnen')")
    if [ "$offen" = 0 ]; then return; fi
    sleep 1
  done
  fehler "Die Hintergrundarbeit wird nicht fertig, offen sind noch $offen Aufträge."
}
warte_auf_ruhe
gelungen=$(sql 'SELECT count(*) FROM sicherung WHERE gelungen')
sichere '"hinweise":\[\]' 'Eine Sicherung im Betrieb scheitert.'
[ "$(sql 'SELECT count(*) FROM sicherung WHERE gelungen')" -gt "$gelungen" ] || fehler 'Es entsteht keine neue Sicherung.'
[ "$(sql 'SELECT dateien FROM sicherung ORDER BY beendet_am DESC LIMIT 1')" -ge 2 ] || fehler 'In der Sicherung fehlen Dateien.'
in_sicherung find /sicherung -name '*.verzeichnis' | enthaelt . || fehler 'Am Ziel liegt keine Sicherung.'
schluessel=$(cut -d : -f 2 "$WUEHLMAUS_SCHLUESSEL/hauptschluessel")
if in_sicherung grep -raqF -e "$schluessel" -e PGDMP -e Laubbläser -e pruefung /sicherung ||
  in_sicherung find /sicherung | grep -E 'Archiv|Intern|Scan|Rechnung'; then
  fehler 'Am Ziel der Sicherung ist etwas ohne Schlüssel lesbar.'
fi
echo 'Die Sicherung ist ohne Schlüssel nicht lesbar, und der Hauptschlüssel ist nicht dabei.'

# Eine Installation, in der es schon Dokumente gibt, bekommt einen eigenen Ordner für das offene Archiv.
offene=$(sql "SELECT count(*) FROM datei WHERE ablage_id IS NOT NULL AND starts_with(pfad, 'Archiv/')")
[ "$offene" -gt 0 ] || fehler 'Die Gegenprobe scheitert: Im offenen Archiv liegt nichts.'
export WUEHLMAUS_ARCHIV=$archiv
compose up --no-build --wait || fehler 'Mit eigenem Ordner für das offene Archiv wird die Anwendung nicht bereit.'
warte_auf_hinweise '"hinweise":\[\]' 'Das offene Archiv zieht nicht in seinen eigenen Ordner um.' 60
# Ein Umzug dauert Sekunden. Ist einer länger offen, kommt er nicht voran, und mit ihm das ganze Dokument.
haengende_umzuege() {
  sql "SELECT DISTINCT d.nummer FROM dateibewegung b JOIN datei f ON f.id = b.datei_id JOIN dokument d ON d.id = f.dokument_id
        WHERE b.zustand = 'geplant' AND b.geplant_am < now() - interval '10 seconds'"
}
for _ in {1..30}; do
  haengend=$(haengende_umzuege)
  [ -n "$haengend" ] || break
  sleep 1
done
[ -z "$haengend" ] || {
  for nummer in $haengend; do zeige_umzuege "$nummer"; done
  fehler 'Eine Datei kommt bei ihrem Umzug nicht voran.'
}
im_archiv() { find "$archiv" -type f ! -name '.wuehlmaus-*' -printf 'Archiv/%P\n' | LC_ALL=C sort; }
[ "$(im_archiv)" = "$(sql "SELECT pfad FROM datei WHERE ablage_id IS NOT NULL AND starts_with(pfad, 'Archiv/')" | LC_ALL=C sort)" ] ||
  fehler 'Im eigenen Ordner liegt nicht genau das offene Archiv.'
IFS='|' read -r nummer datei ich < <(sql "SELECT d.nummer, f.pfad, p.id FROM dokument d JOIN datei f ON f.dokument_id = d.id, person p
  WHERE p.anmeldename = 'pruefung' AND NOT d.beschraenkt AND starts_with(f.pfad, 'Archiv/') AND f.ablage_id IS NOT NULL
    AND NOT EXISTS (SELECT FROM dokument_besitzer b WHERE b.dokument_id = d.id AND b.person_id <> p.id) LIMIT 1")
offen='{"beschraenkt": false, "personen": [], "gruppen": []}'
nur_ich="{\"beschraenkt\": true, \"personen\": [\"$ich\"], \"gruppen\": []}"
[ "$(sende PUT "/api/dokumente/$nummer/beschraenkung" "{\"vorher\": $offen, \"nachher\": $nur_ich}")" = 204 ] ||
  fehler 'Ein Dokument lässt sich nicht beschränken.'
for _ in {1..30}; do
  [ -e "$archiv/${datei#Archiv/}" ] || break
  sleep 1
done
[ ! -e "$archiv/${datei#Archiv/}" ] || {
  zeige_umzuege "$nummer"
  fehler 'Eine beschränkte Datei bleibt im offenen Archiv.'
}
[ -z "$(find "$archiv" -mindepth 1 -type d -empty)" ] || fehler 'Im offenen Archiv bleiben leere Ordner stehen.'
[ -z "$(find "$archiv" -mindepth 1 -type d -perm /022)" ] || fehler 'Im offenen Archiv dürfen auch andere Konten schreiben.'
[ "$(compose exec -T backend stat -c %a ablage/Beschränkt)" = 700 ] || fehler 'Andere Konten auf dem Gerät kommen an beschränkte Dateien.'
echo 'Das offene Archiv zieht in seinen eigenen Ordner um. Wird ein Dokument beschränkt, verschwindet es daraus samt Namen.'

# Ein Ziel, auf das fast nichts passt. Zuerst fehlt dort das Kennzeichen, wie bei einer Freigabe, die nicht eingehängt ist.
export WUEHLMAUS_SICHERUNG=sicherung
compose rm --stop --force backend
docker volume rm --force wuehlmaus-pruefung_sicherung >/dev/null
docker volume create --driver local --opt type=tmpfs --opt device=tmpfs --opt o=size=64k,uid=10001 \
  wuehlmaus-pruefung_sicherung >/dev/null
compose up --no-build --wait || fehler 'Mit einem anderen Ziel für die Sicherung wird die Anwendung nicht bereit.'
sichere '"sicherung.gescheitert".*"sicherung.ziel.kennzeichenFehlt"' 'Ist das Ziel der Sicherung nicht da, fehlt die Warnung.'
[ "$(sende PUT /api/sicherung/ziel '')" = 204 ] || fehler 'Ein neues Ziel für die Sicherung lässt sich nicht bestätigen.'
warte_auf_hinweise '"sicherung.gescheitert".*"sicherung.grund.voll"' 'Ist das Ziel der Sicherung voll, fehlt die Warnung.' 120
warte_auf_ruhe
export WUEHLMAUS_SICHERUNG=$sicherung
compose up --no-build --wait || fehler 'Mit dem früheren Ziel für die Sicherung wird die Anwendung nicht bereit.'
warte_auf_hintergrund
sichere '"hinweise":\[\]' 'Nach einer gelungenen Sicherung bleibt die Warnung stehen.'
echo 'Ist das Ziel der Sicherung voll oder nicht da, erscheint eine Warnung, bis wieder eine gelingt.'

# Wie auf einem neuen Gerät: Datenbank und Dateiablage sind weg, es bleiben Sicherung, Hauptschlüssel und .env.
inhalt() {
  for tabelle in person ordner dokument datei zugriff dokument_sichtbar abschnitt; do
    sql "SELECT '$tabelle', count(*), md5(string_agg(t::text, '' ORDER BY t::text)) FROM $tabelle t"
  done
  docker run --rm --network none --entrypoint bash --volume wuehlmaus-pruefung_ablage:/ablage:ro \
    --volume "$archiv:/archiv:ro" wuehlmaus-backend \
    -c 'cd / && find ablage archiv -type f -print0 | LC_ALL=C sort -z | xargs -0 sha256sum'
}
spiele_zurueck() { compose run --rm -T backend sicherung-zurueckspielen <<<1; }
if spiele_zurueck; then fehler 'Zurückspielen geht, während das Backend läuft.'; fi
compose stop backend
inhalt_vorher=$(inhalt)
grep -q 'archiv/.*/' <<<"$inhalt_vorher" || fehler 'Die Gegenprobe scheitert: In der Ablage liegt nichts.'
if spiele_zurueck; then fehler 'Zurückspielen überschreibt eine eingerichtete Installation.'; fi
[ "$(inhalt)" = "$inhalt_vorher" ] || fehler 'Ein abgelehntes Zurückspielen hat etwas geändert.'
compose down
docker volume rm wuehlmaus-pruefung_datenbank wuehlmaus-pruefung_ablage >/dev/null
leere_archiv
bericht=$(spiele_zurueck) || fehler 'Die Sicherung lässt sich nicht auf ein leeres System zurückspielen.'
echo "$bericht"
grep -q 'jede Tabelle hat so viele Zeilen' <<<"$bericht" || fehler 'Nach dem Zurückspielen fehlt der Bericht.'
inhalt_nachher=$(inhalt)
[ "$inhalt_nachher" = "$inhalt_vorher" ] || {
  diff <(echo "$inhalt_vorher") <(echo "$inhalt_nachher") >&2
  fehler 'Nach dem Zurückspielen ist nicht alles wie vorher.'
}
compose up --no-build --wait || fehler 'Nach dem Zurückspielen wird die Anwendung nicht bereit.'
warte_auf_hinweise '"hinweise":\[\]' 'Nach dem Zurückspielen ist etwas nicht zu gebrauchen.' 60
gefunden=$(angemeldet -f --get --data-urlencode 'frage=Was kosten Müllabfuhr und Kehrdienst?' "$adresse/api/suche")
grep -q '"titel":"Bescheid"' <<<"$gefunden" || fehler 'Nach dem Zurückspielen findet die Suche nichts.'
echo 'Eine Sicherung lässt sich auf ein leeres System zurückspielen, danach ist alles wie vorher. Was eingerichtet ist, bleibt dabei unberührt.'

sql "CREATE TABLE neustart_pruefung AS SELECT 'noch da' AS inhalt"
compose down
compose up --no-build --wait || fehler 'Die Container werden nach dem Neustart nicht bereit.'
[ "$(sql 'SELECT inhalt FROM neustart_pruefung')" = 'noch da' ] || fehler 'Der Neustart hat Daten verloren.'
warte_auf_hinweise '"hinweise":\[\]' 'Nach dem Neustart fehlt die Dateiablage oder ein eingebautes Modell.' 60
if compose logs modell-laden | enthaelt 'geladen von'; then fehler 'Die Modelle werden bei jedem Start neu geladen.'; fi
angemeldet -f "$adresse/api/personen" >/dev/null || fehler 'Der Neustart hat Geräte abgemeldet.'
[ "$(sende POST /api/anmeldung/ersteinrichtung "$(konto "$code")")" = 409 ] || fehler 'Nach dem Neustart ist die Ersteinrichtung wieder offen.'
echo 'Die Daten sind nach dem Neustart noch da, Geräte bleiben angemeldet.'

# Beide Ordner hat der Browsertest unter „Quellen“ hinzugefügt. Der Scanner bleibt mitten in der Datei stehen.
scanner=$(sql "SELECT pfad FROM quelle WHERE art = 'eingangsordner' AND aktiv LIMIT 1")
[ -n "$scanner" ] || fehler 'Die Gegenprobe scheitert: Es gibt keinen Ordner für den Scanner.'
scan=$(mktemp)
{ cat ../backend/src/test/resources/dokumente/brief.pdf && echo '% vom Scanner'; } >"$scan"
scanne() { compose exec -T backend bash -c 'cat >>"ablage/$0/Scan.pdf"' "$scanner"; }
head -c 9000 "$scan" | scanne
echo 'Erfundene Rechnung aus den Downloads' >"$WUEHLMAUS_QUELLEN/Downloads-PC/Rechnung.txt"
aus_quelle() { # Art; so viele Dokumente kamen von dort
  sql "SELECT count(DISTINCT dokument_id) FROM herkunft JOIN quelle ON quelle.id = quelle_id WHERE art = '$1'"
}
warte_auf_quelle() {
  for _ in {1..120}; do
    [ "$(aus_quelle "$1")" = 1 ] && return
    sleep 1
  done
  fehler "$2"
}
warte_auf_quelle ordner 'Aus einem überwachten Ordner entsteht kein Dokument.'
[ -e "$WUEHLMAUS_QUELLEN/Downloads-PC/Rechnung.txt" ] || fehler 'Die Datei im überwachten Ordner ist weg.'
if compose exec -T backend bash -c 'echo x >quellen/Downloads-PC/neu.txt' 2>/dev/null; then
  fehler 'Das Backend kann in überwachte Ordner schreiben.'
fi
sleep 20 # Eine vollständige Datei wäre jetzt sicher eingelesen.
[ "$(aus_quelle eingangsordner)" = 0 ] || fehler 'Eine halb geschriebene Datei wird eingelesen.'
tail -c +9001 "$scan" | scanne
rm "$scan"
warte_auf_quelle eingangsordner 'Was der Scanner in seinen Ordner schreibt, wird nicht eingelesen.'
echo 'Überwachte Ordner liefern von selbst Dokumente, eine halb geschriebene Datei erst, wenn sie fertig ist.'

# Ein erfundenes Postfach mit einem Zertifikat, dem nur der Abholer dieser Prüfung vertraut
chmod 777 "$zertifikat"
docker run --rm --network none --entrypoint bash --volume "$zertifikat:/zertifikat" --workdir /zertifikat wuehlmaus-backend -c '
  keytool -genkeypair -alias pruefung -keyalg RSA -dname CN=mail.example.org -ext san=dns:mail.example.org \
    -keystore server.p12 -storepass pruefung &&
    keytool -exportcert -rfc -alias pruefung -keystore server.p12 -storepass pruefung -file server.pem &&
    keytool -importcert -noprompt -alias pruefung -file server.pem -keystore vertrauen.p12 -storepass pruefung &&
    chmod 644 server.p12 vertrauen.p12' 2>/dev/null || fehler 'Das Zertifikat für den Mailserver entsteht nicht.'
docker run --detach --name "$mailserver" --network wuehlmaus-pruefung_aussen --network-alias mail.example.org \
  --volume "$zertifikat:/zertifikat:ro" \
  --env GREENMAIL_OPTS='-Dgreenmail.setup.test.smtp -Dgreenmail.setup.test.smtps -Dgreenmail.setup.test.imap -Dgreenmail.setup.test.imaps
    -Dgreenmail.hostname=0.0.0.0 -Dgreenmail.users=erika:nur-erfunden@example.org -Dgreenmail.users.login=email
    -Dgreenmail.tls.keystore.file=/zertifikat/server.p12 -Dgreenmail.tls.keystore.password=pruefung' \
  greenmail/standalone:2.1.8 >/dev/null || fehler 'Der erfundene Mailserver startet nicht.'
post=$(docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$mailserver")
anmeldung=erika@example.org:nur-erfunden
postfach_stand() { # Anzahl und ungelesene
  curl -sS --max-time 10 --user "$anmeldung" --request 'STATUS INBOX (MESSAGES UNSEEN)' \
    "imap://$post:3143" | tr -d '\r'
}
schicke_werbung() {
  printf '%s\r\n' 'From: Laden <neues@example.com>' 'To: erika@example.org' 'Subject: Neues im Herbst' \
    'List-Unsubscribe: <https://example.com/ab>' 'Message-ID: <werbung@example.com>' '' 'Bunte Schuhe' |
    curl -sS --max-time 10 --mail-from neues@example.com --mail-rcpt erika@example.org \
      --upload-file - "smtp://$post:3025" || fehler 'Der erfundene Mailserver nimmt keine Werbung an.'
}
schicke() { # Betreff; mit einem PDF und einem Bild, das ein fremder Server nachladen ließe
  {
    printf '%s\n' 'From: Stadtwerke <rechnung@example.com>' 'To: erika@example.org' "Subject: $1" \
      'Date: Fri, 02 Jan 2026 10:00:00 +0100' "Message-ID: <$RANDOM$RANDOM@example.com>" 'MIME-Version: 1.0' \
      'Content-Type: multipart/mixed; boundary=grenze' '' '--grenze' 'Content-Type: text/html' '' \
      "<p>Im Anhang.</p><img src=\"http://mail.example.org:3025/zaehler\">" \
      '--grenze' 'Content-Type: application/pdf; name="Beleg.pdf"' 'Content-Disposition: attachment; filename="Beleg.pdf"' \
      'Content-Transfer-Encoding: base64' ''
    { cat ../backend/src/test/resources/dokumente/brief.pdf && echo "% $1"; } | base64
    echo '--grenze--'
  } | sed 's/$/\r/' | curl -sS --max-time 10 --mail-from rechnung@example.com --mail-rcpt erika@example.org \
    --upload-file - "smtp://$post:3025" || fehler 'Der erfundene Mailserver nimmt keine E-Mail an.'
}
for _ in {1..60}; do
  [ -n "$(postfach_stand 2>/dev/null)" ] && break
  sleep 1
done
postfach='{"adresse": "erika@example.org", "passwort": "nur-erfunden", "nurFuerMich": true, "rechner": "mail.example.org",
  "port": 3993, "verschluesselung": "TLS", "benutzer": ""}'
verbinde() { sende POST /api/postfaecher "$postfach"; }
[ "$(verbinde)" = 422 ] || fehler 'Ein Mailserver mit unbekanntem Zertifikat bekommt die Anmeldung.'
[ "$(sql 'SELECT count(*) FROM postfach')" = 0 ] || fehler 'Ein Postfach ist trotz Fehler gespeichert.'
cat >"$zertifikat/compose.yaml" <<ENDE
services:
  abholer:
    environment:
      JAVA_TOOL_OPTIONS: -Djavax.net.ssl.trustStore=/zertifikat/vertrauen.p12 -Djavax.net.ssl.trustStorePassword=pruefung
    volumes: ['$zertifikat:/zertifikat:ro']
ENDE
compose --file compose.yaml --file "$zertifikat/compose.yaml" up --no-build --no-deps --wait abholer ||
  fehler 'Der Abholer startet nicht neu.'
[ "$(verbinde)" = 204 ] || fehler 'Ein Postfach lässt sich nicht verbinden.'
schicke_werbung
schicke 'Deine Rechnung'
postfach_vorher=$(postfach_stand)
rufe_ab() {
  [ "$(sende POST "/api/postfaecher/$(sql 'SELECT id FROM postfach')/abruf" '')" = 204 ] ||
    fehler 'Das Postfach lässt sich nicht abrufen.'
}
rufe_ab
warte_auf_quelle postfach 'Aus einer E-Mail entsteht kein Dokument.'
rufe_ab
sleep 15 # Der zweite Abruf ist jetzt sicher vorbei.
[ "$(sql "SELECT string_agg(betreff, ',') FROM email WHERE ergebnis = 'aufgenommen'")" = 'Deine Rechnung' ] ||
  fehler 'Eine E-Mail fehlt oder kommt doppelt.'
[ "$(aus_quelle postfach)" = 1 ] || fehler 'Eine E-Mail wird zweimal eingelesen.'
angemeldet -f "$adresse/api/postfaecher" | enthaelt '"aeltere":{[^}]*"fertig":true' ||
  fehler 'Ältere E-Mails werden nicht fertig nachgeholt.'
uebersprungen=/api/postfaecher/$(sql 'SELECT id FROM postfach')/uebersprungen
angemeldet -f "$adresse$uebersprungen" | enthaelt '"betreff":"Neues im Herbst".*"grund":"NEWSLETTER"' ||
  fehler 'Werbung steht nicht in der Liste der übersprungenen E-Mails.'
[ "$(sende POST "$uebersprungen/$(sql 'SELECT id FROM email WHERE uid IS NOT NULL')/einlesen" '')" = 204 ] ||
  fehler 'Eine übersprungene E-Mail lässt sich nicht doch einlesen.'
for _ in {1..60}; do
  [ "$(aus_quelle postfach)" = 2 ] && break
  sleep 1
done
[ "$(aus_quelle postfach)" = 2 ] || fehler 'Eine übersprungene E-Mail wird auch auf Wunsch nicht eingelesen.'
grep -q 'MESSAGES 2 UNSEEN 2' <<<"$postfach_vorher" || fehler "Die Gegenprobe scheitert, im Postfach steht: $postfach_vorher"
[ "$(postfach_stand)" = "$postfach_vorher" ] || fehler 'Der Abruf hat das Postfach verändert.'

# Verschicken: erst erlauben, dann bestätigen. Das Postfach des Empfängers legt der erfundene Mailserver selbst an.
curl -sS --max-time 10 --user "$anmeldung" --request 'CREATE Sent' "imap://$post:3143" >/dev/null ||
  fehler 'Der erfundene Mailserver legt keinen Ordner an.'
eigenes=$(sql 'SELECT id FROM postfach')
rechnung=$(sql "SELECT min(nummer) FROM dokument d JOIN herkunft h ON h.dokument_id = d.id WHERE h.quelle_id = '$eigenes'")
neue_email() {
  sende POST /api/versand "{\"postfach\": \"$eigenes\", \"empfaenger\": \"max@example.org\", \"betreff\": \"Für die Steuer\",
    \"text\": \"Hallo Max\", \"dokumente\": [$rechnung]}"
}
[ "$(neue_email)" = 409 ] || fehler 'Ein Postfach verschickt, ohne dass es jemand erlaubt hat.'
[ "$(sende PUT "/api/postfaecher/$eigenes/senden" '{"erlaubt": true, "rechner": "mail.example.org", "port": 3465,
  "verschluesselung": "TLS", "benutzer": ""}')" = 204 ] || fehler 'Das Senden lässt sich nicht erlauben.'
[ "$(neue_email)" = 200 ] || fehler 'Eine E-Mail lässt sich nicht vorbereiten.'
karte=$(sql 'SELECT id FROM versandkarte')
[ "$(sende POST "/api/versand/$karte/bestaetigung" '{"pruefwert": "falsch"}')" = 409 ] ||
  fehler 'Eine E-Mail lässt sich bestätigen, ohne dass ihre letzte Fassung zu sehen war.'
[ "$(sql 'SELECT count(*) FROM sendung')" = 0 ] || fehler 'Ohne gültige Bestätigung ist eine Sendung gespeichert.'
bestaetigung="{\"pruefwert\": \"$(sql 'SELECT versand_pruefwert(id) FROM versandkarte')\"}"
[ "$(sende POST "/api/versand/$karte/bestaetigung" "$bestaetigung")" = 204 ] ||
  fehler 'Eine E-Mail lässt sich nicht bestätigen.'
[ "$(sende POST "/api/versand/$karte/bestaetigung" "$bestaetigung")" = 409 ] ||
  fehler 'Dieselbe E-Mail lässt sich zweimal bestätigen.'
for _ in {1..60}; do
  [ "$(sql 'SELECT count(*) FROM sendung WHERE kopie_am IS NOT NULL')" = 1 ] && break
  sleep 1
done
anzahl_in() { # Anmeldung, Ordner
  curl -sS --max-time 10 --user "$1" --request "STATUS $2 (MESSAGES)" "imap://$post:3143" | tr -dc '0-9'
}
[ "$(anzahl_in max@example.org:max@example.org INBOX)" = 1 ] || fehler 'Eine bestätigte E-Mail kommt nicht genau einmal an.'
[ "$(anzahl_in "$anmeldung" Sent)" = 1 ] || fehler 'Unter „Gesendet“ liegt nicht genau eine Kopie.'
if compose logs | grep -E 'nur-erfunden|Deine Rechnung|Neues im Herbst|Für die Steuer|erika@|neues@|max@'; then fehler 'Im Protokoll steht etwas aus dem Postfach.'; fi
export WUEHLMAUS_ABHOLER=0
compose up --no-build --wait || fehler 'Ohne Abholer wird die Anwendung nicht bereit.'
[ -z "$(compose ps --quiet abholer)" ] || fehler 'Der Abholer läuft, obwohl er abgeschaltet ist.'
angemeldet -f "$adresse/api/postfaecher" | enthaelt '"moeglich":false' || fehler 'Ohne Abholer erscheint kein Hinweis.'
export WUEHLMAUS_ABHOLER=1
compose up --no-build --wait || fehler 'Mit Abholer wird die Anwendung nicht wieder bereit.'
docker rm --force --volumes "$mailserver" >/dev/null
echo 'Eine Rechnung aus einem Postfach wird genau einmal zum Dokument, Werbung steht in der Liste und lässt sich doch einlesen, das Postfach bleibt unverändert, und ohne geprüftes Zertifikat bekommt der Mailserver keine Anmeldung. Eine E-Mail geht erst nach der Bestätigung hinaus, genau einmal, und ihre Kopie liegt unter „Gesendet“. Der Abholer lässt sich abschalten.'

# Browser und Ausgang erreichen Keycloak unter derselben Adresse am Gerät. Für den Browser ist es eine fremde Seite.
keycloak_port=${PRUEF_KEYCLOAK_PORT:-18081}
keycloak_realm=$zertifikat/realm.json
sed "s/localhost:18080/localhost:$WUEHLMAUS_PORT/" pruefung/keycloak-realm.json >"$keycloak_realm"
chmod 755 "$zertifikat" && chmod 644 "$keycloak_realm"
docker run --detach --name "$keycloak" --publish "$keycloak_port:8080" \
  --volume "$keycloak_realm:/opt/keycloak/data/import/realm.json:ro" \
  keycloak/keycloak:26.8.4 start-dev --import-realm >/dev/null
export WUEHLMAUS_ANBIETER_ADRESSE="http://$(geraet_in aussen):$keycloak_port/realms/haushalt"
export WUEHLMAUS_ANBIETER_KENNUNG=wuehlmaus WUEHLMAUS_ANBIETER_GEHEIMNIS=nur-fuer-die-pruefung WUEHLMAUS_ANBIETER_NAME=Keycloak
compose up --no-build --wait || fehler 'Mit unvollständigen Angaben zum Anmeldedienst wird die Anwendung nicht bereit.'
angemeldet -f "$adresse/api/zustand" | enthaelt '"anbieter.fehlt"' || fehler 'Unvollständige Angaben zum Anmeldedienst fallen nicht auf.'
[ "$(angemeldet -o /dev/null -w '%{http_code}' "$adresse/api/anmeldung/anbieter")" = 404 ] ||
  fehler 'Mit unvollständigen Angaben gibt es die Adressen für den Anmeldedienst.'
export WUEHLMAUS_EIGENE_ADRESSE="http://localhost:$WUEHLMAUS_PORT"
for _ in {1..120}; do
  curl -fsS "$WUEHLMAUS_ANBIETER_ADRESSE/.well-known/openid-configuration" >/dev/null 2>&1 && break
  sleep 1
done
compose up --no-build --wait || fehler 'Mit Anmeldedienst wird die Anwendung nicht bereit.'
(cd ../frontend && WUEHLMAUS_ADRESSE=$WUEHLMAUS_EIGENE_ADRESSE WUEHLMAUS_KEYCLOAK=1 npm run test:browser -- anmeldedienst) ||
  fehler 'Die Anmeldung über Keycloak verhält sich im Browser nicht wie erwartet.'
docker rm --force --volumes "$keycloak" >/dev/null
for _ in {1..90}; do
  angemeldet -f "$adresse/api/zustand" | enthaelt '"anbieter.stoerung.nichtErreichbar"' && break
  sleep 1
done
angemeldet -f "$adresse/api/zustand" | enthaelt '"anbieter.stoerung.nichtErreichbar"' ||
  fehler 'Fällt der Anmeldedienst aus, fehlt der Hinweis.'
[ "$(sende POST /api/anmeldung '{"anmeldename": "pruefung", "passwort": "nur-fuer-die-pruefung"}')" = 204 ] ||
  fehler 'Ohne Anmeldedienst kommt der Verwalter nicht mit seinem Passwort hinein.'
if compose logs | enthaelt -E 'eyJ[A-Za-z0-9_-]{20}|[?&](code|state)='; then fehler 'Im Protokoll steht etwas aus der Anmeldung über Keycloak.'; fi
export WUEHLMAUS_ANBIETER_ADRESSE= WUEHLMAUS_ANBIETER_KENNUNG= WUEHLMAUS_ANBIETER_GEHEIMNIS= WUEHLMAUS_ANBIETER_NAME= WUEHLMAUS_EIGENE_ADRESSE=
compose up --no-build --wait || fehler 'Ohne Anmeldedienst wird die Anwendung nicht wieder bereit.'
echo 'Über ein echtes Keycloak kann man sich im Browser anmelden, sobald das Konto verknüpft ist. Fehlt eine Angabe oder fällt es aus, steht da ein Hinweis, und das Passwort gilt weiter.'

# Die Prüfung hat das erste Konto angelegt, es steht deshalb in der Liste oben.
sql "UPDATE person SET aktiv = false WHERE anmeldename = 'pruefung'"
uebrige="SELECT md5(string_agg(p::text, '' ORDER BY id)) FROM person p WHERE anmeldename <> 'pruefung'"
uebrige_vorher=$(sql "$uebrige")
ausgabe=$(compose exec -T backend java -jar wuehlmaus.jar zugang-wiederherstellen <<<1) ||
  fehler 'Der Befehl für einen ausgesperrten Verwalter scheitert.'
vorlaeufig=$(awk '/^Vorläufiges Passwort:/ { print $NF }' <<<"$ausgabe")
[ -n "$vorlaeufig" ] || fehler 'Der Befehl zeigt kein vorläufiges Passwort.'
[ "$(angemeldet -o /dev/null -w '%{http_code}' "$adresse/api/personen")" = 401 ] ||
  fehler 'Nach dem Zurücksetzen am Gerät gilt die alte Sitzung weiter.'
[ "$(sende POST /api/anmeldung '{"anmeldename": "pruefung", "passwort": "nur-fuer-die-pruefung"}')" = 400 ] ||
  fehler 'Nach dem Zurücksetzen am Gerät gilt das alte Passwort weiter.'
[ "$(sende POST /api/anmeldung "{\"anmeldename\": \"pruefung\", \"passwort\": \"$vorlaeufig\"}")" = 204 ] ||
  fehler 'Das vorläufige Passwort vom Gerät gilt nicht.'
[ "$(sende PUT /api/ich/passwort "{\"bisher\": \"$vorlaeufig\", \"neu\": \"wieder-ein-eigenes\"}")" = 204 ] ||
  fehler 'Nach dem Zurücksetzen am Gerät lässt sich kein eigenes Passwort festlegen.'
angemeldet -f "$adresse/api/personen" >/dev/null || fehler 'Der Verwalter kommt nicht wieder hinein.'
[ "$(sql "$uebrige")" = "$uebrige_vorher" ] || fehler 'Der Befehl hat andere Konten verändert.'
if compose logs | enthaelt -F -- "$vorlaeufig"; then fehler 'Das vorläufige Passwort steht im Protokoll.'; fi
echo 'Ein ausgesperrter Verwalter kommt mit dem Befehl am Gerät wieder hinein.'
