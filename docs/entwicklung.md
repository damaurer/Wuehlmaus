# Entwicklung

So baust, startest und prüfst du die Wühlmaus auf deinem Rechner.

## Aufbau

| Verzeichnis | Inhalt                          |
| ----------- | ------------------------------- |
| `backend/`  | Spring Boot 4.2, Java 25, Maven |
| `frontend/` | Angular 22                      |
| `deploy/`   | Docker Compose für den Betrieb  |

## Voraussetzungen

- Java 25 (JDK). Maven lädt sich beim ersten Aufruf von `./mvnw` selbst.
- Node.js 24 mit npm. Es geht auch mit Node.js 22 ab 22.22.3.
- Zum Erkennen von Text auf Scans und Fotos unter Ubuntu oder Debian: `sudo apt install tesseract-ocr tesseract-ocr-deu libheif-examples libheif-plugin-libde265 libopenjp2-tools`. Ohne diese Programme warten solche Seiten, und die Tests dazu werden übersprungen. Das Image enthält sie.
- Docker mit Compose. Das Backend braucht es für seine Tests und für die Datenbank beim Entwickeln. Empfohlen ist Docker 28 oder neuer: Erst damit sind Backend und Datenbank auch von den anderen Diensten des Geräts getrennt. Docker 27 lehnt die Einstellung dafür ab, und die Container starten nicht.

## Starten

Backend, erreichbar unter <http://localhost:8080/actuator/health>:

```sh
cd backend
./mvnw spring-boot:test-run
```

Der Befehl startet dazu eine leere PostgreSQL in Docker und wirft sie beim Beenden weg. Das erste Konto legst du deshalb nach jedem Start neu an. Den Einrichtungscode dafür schreibt er am Ende des Starts in die Ausgabe. Er gilt 30 Minuten, danach hilft ein Neustart. Unter Windows heißt er `mvnw.cmd spring-boot:test-run`.

Frontend, erreichbar unter <http://localhost:4200>. `npm ci` ist nur beim ersten Mal und nach geänderten Abhängigkeiten nötig:

```sh
cd frontend
npm ci
npm start
```

`npm start` leitet `/api` an `localhost:8080` weiter. Läuft das Backend, fragt die Oberfläche nach dem ersten Konto.

## Alles in Docker starten

```sh
cd deploy
cp .env.example .env   # danach in .env ein Passwort eintragen
(set -C; umask 077; echo "1:$(openssl rand -base64 32)" > schluessel/hauptschluessel)
sudo chown 10001 schluessel/hauptschluessel   # nur unter Linux: Das Backend läuft mit dieser Kennung
docker compose up --build --wait
```

Danach ist die Wühlmaus im Heimnetz unter der Adresse des Geräts erreichbar, zum Beispiel <http://192.168.178.20:8080>. Unter `localhost` und unter Windows und macOS braucht es dafür eine Zeile mehr, siehe [Wer hineinkommt](#wer-hineinkommt). Den Port legt `WUEHLMAUS_PORT` in der `.env` fest.

Lege dort das erste Konto an. Es gehört dem Verwalter. Damit das niemand sonst im WLAN tun kann, fragt die Wühlmaus nach einem Einrichtungscode. Ihn zeigt dieser Befehl im Ordner `deploy`:

```sh
docker compose exec backend java -jar wuehlmaus.jar einrichtungscode
```

Der Code gilt 30 Minuten und nur einmal. Ist er abgelaufen, führe den Befehl noch einmal aus. Der vorige Code gilt dann nicht mehr. Bietet dein NAS ein Terminal für einzelne Container an, genügt dort im Container `backend` der Teil ab `java`.

Danach führt dich die Wühlmaus durch die übrige [Einrichtung](#einrichtung).

Solange die Wühlmaus nur über HTTP läuft, gehen auch Passwörter unverschlüsselt durch das Heimnetz.

- `--build` baut die Images aus dem aktuellen Stand des Repositorys. Ohne die Angabe startet Docker vorhandene Images unverändert.
- `docker compose build --pull --no-cache` holt vor dem Start auch Korrekturen für die Pakete in den Images. Sonst nimmt Docker dafür den Stand vom ersten Bauen.
- Es laufen neun Container, dazu auf Wunsch je einer für die [Websuche](#websuche-einschalten) und zum [Wecken des LLM-PCs](#llm-pc-einschalten): Datenbank, dann Backend, dann Frontend, und daneben der Ausgang, der Abholer für [Postfächer](#postfächer-verbinden), das eingebaute Modell für die Suche, das Ersatzmodell, der Container, der beide Modelle lädt, und einer, der die IPv6-Netze des Geräts kennt. Das Backend wartet auf die Datenbank, das Frontend auf das Backend.
- Beim ersten Start lädt die Wühlmaus rund 4 GB aus dem Internet, 0,6 GB für das [eingebaute Modell](#eingebautes-modell) und 3,3 GB für das [Ersatzmodell](#ersatzmodell). Sie läuft währenddessen schon.
- Nur das Frontend veröffentlicht einen Port. Es leitet `/api` an das Backend weiter. Nach außen kommen nur der Ausgang, einmalig der Container `modell-laden` und, falls eingeschaltet, `websuche` und `wecker`, siehe [Verbindungen nach außen](#verbindungen-nach-außen).
- Die Daten liegen im Volume `wuehlmaus_datenbank`. `docker compose down` lässt es stehen, `docker compose down --volumes` löscht es samt Inhalt.
- Das Datenbank-Passwort gilt ab dem ersten Start. Wird es später nur in der `.env` geändert, kann sich das Backend nicht mehr anmelden.
- Unter Windows laufen die Befehle in Git Bash.

### Einrichtung

Nach dem ersten Konto geht es Schritt für Schritt weiter:

1. **Gerät:** Prüft Dateiablage, offenes Archiv, vorhandene Dokumente, Hauptschlüssel, HTTPS und wer [hineinkommt](#wer-hineinkommt). Fehlt etwas, stehen dort die Zeile für die `.env` und die Befehle. Die Seite prüft von selbst immer wieder, auch nach einem Neustart der Container.
2. **LLM:** Dieselben Angaben wie unter [LLM anbinden](#llm-anbinden).
3. **Personen:** Konten für den Haushalt.
4. **Sicherung:** Wohin die Wühlmaus sichert, siehe [Sicherung](#sicherung-einrichten).
5. **Abschluss:** Was eingerichtet und was noch offen ist.

Jeder Schritt lässt sich überspringen. „Später weitermachen“ führt sofort in die App. Beim nächsten Öffnen geht es beim nächsten offenen Schritt weiter, bis du am Ende auf „Wühlmaus benutzen“ klickst. Was offen blieb, steht danach unter „Einstellungen“ im Abschnitt „Einrichtung“. Von dort lässt sie sich jederzeit wieder öffnen. Nur Verwalter sehen sie.

### Wer hineinkommt

Die Wühlmaus antwortet nur Geräten im Heimnetz und solchen, die über ein VPN dort sind. Alle anderen bekommen keine Antwort, auch nicht die Anmeldeseite.

- **Keine Portfreigabe:** Gib die Wühlmaus am Router nicht frei und stell keinen Tunnel davor. Die Sperre ist ein zusätzliches Netz und ersetzt keinen geschlossenen Router: Hinter einem Tunnel oder einem fremden Reverse-Proxy sieht die Wühlmaus nur dessen Adresse.
- **Unterwegs:** Richte ein VPN in dein Heimnetz ein, zum Beispiel mit WireGuard. Viele Router können das selbst. Mit eingeschaltetem VPN rufst du dieselbe Adresse auf wie zu Hause.
- **Erlaubt sind** die privaten Adressen für IPv4 und IPv6 und dazu das öffentliche IPv6-Netz, in dem das Gerät gerade steht. Vergibt dein Anbieter ein neues, gilt es nach wenigen Sekunden von selbst.
- **Warnung:** Kommen Zugriffe von außerhalb, sieht der Verwalter beim Öffnen der App und unter „Einstellungen“ einen Hinweis. Er verschwindet sieben Tage nach dem letzten Zugriff.

In der `.env` lässt sich das anpassen, danach `docker compose up --detach --wait`:

| Zeile             | Wofür                                                                                                                                                                                                                                                                         |
| ----------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `WUEHLMAUS_NETZE` | Weitere Netze, mit Leerzeichen getrennt, zum Beispiel `100.64.0.0/10` für Tailscale. IPv4-Netze größer als `/8` und IPv6-Netze größer als `/16` nimmt die Wühlmaus nicht an                                                                                                   |
| `WUEHLMAUS_NAMEN` | Eigene Namen, unter denen du das Gerät im Browser aufrufst, zum Beispiel `wuehlmaus.example`. Private Adressen, einfache Namen wie `nas` und Namen, die auf `.local`, `.lan`, `.home`, `.internal`, `.home.arpa`, `.localdomain` oder `.fritz.box` enden, gelten ohne Eintrag |
| `WUEHLMAUS_IPV6`  | `false`, wenn Docker beim Start das Netz `heimnetz` nicht anlegen kann, weil das Gerät kein IPv6 hat. Die Meldung nennt dann `IPv6`                                                                                                                                           |

**Docker verdeckt den Absender:** Unter Windows und macOS, bei Docker ohne Root-Rechte und überall bei `localhost` sieht die Wühlmaus statt des Absenders eine Adresse von Docker. Sie kann dann nicht erkennen, ob jemand von außerhalb kommt, lehnt ab und erklärt das im Browser. Mit `WUEHLMAUS_NETZE=docker` lässt du solche Zugriffe zu. Tu das nur, wenn dein Router keinen Zugriff aus dem Internet auf das Gerät erlaubt.

**Ausgesperrt?** Die Sperre lässt sich nur in der `.env` einstellen, der Weg zurück führt deshalb immer über das Gerät:

1. Rufe die Wühlmaus über die IPv4-Adresse des Geräts auf, nicht über einen Namen.
2. Sieh mit `docker compose logs frontend` nach, welche Adresse abgelehnt wurde. Sie steht am Anfang der Zeile, der Status ist 444 oder 403. Ungültige Angaben aus der `.env` stehen dort auch.
3. Berichtige oder entferne `WUEHLMAUS_NETZE` und `WUEHLMAUS_NAMEN` in der `.env` und führe `docker compose up --detach --wait` aus. Ohne beide Zeilen gilt wieder die Voreinstellung.

### Anmeldedienst anbinden

Wer schon Keycloak oder einen anderen Dienst mit OpenID Connect betreibt, kann sich damit [anmelden](#anmeldedienst). Ohne die Zeilen in der `.env` ist das ganz aus, und Passwörter gelten immer weiter.

1. Im Dienst einen Client mit Geheimnis anlegen. In Keycloak heißt das „Client authentication“ einschalten, als „Authentication flow“ genügt „Standard flow“. Als „Valid redirect URI“ genau die eigene Adresse mit `/api/anmeldung/anbieter/antwort` eintragen, zum Beispiel `http://wuehlmaus.example:8080/api/anmeldung/anbieter/antwort`.
2. In der `.env` diese Zeilen setzen und `docker compose up --detach --wait` ausführen:
   - `WUEHLMAUS_ANBIETER_ADRESSE`: Adresse des Dienstes, bei Keycloak samt Realm, zum Beispiel `https://keycloak.example/realms/haushalt`. Ohne `https` geht es nur im Heimnetz. Bei `https` braucht der Dienst ein Zertifikat einer anerkannten Stelle.
   - `WUEHLMAUS_ANBIETER_KENNUNG` und `WUEHLMAUS_ANBIETER_GEHEIMNIS`: „Client ID“ und „Client secret“
   - `WUEHLMAUS_EIGENE_ADRESSE`: So ruft ihr die Wühlmaus im Browser auf, mit Port und ohne Pfad. Ein eigener Name gehört auch in `WUEHLMAUS_NAMEN`.
   - `WUEHLMAUS_ANBIETER_NAME`: Steht auf dem Knopf „Anmelden mit …“. Ohne Angabe ist es der Name des Rechners.
3. Jede Person verknüpft ihr Konto einmal unter „Einstellungen“.

Fehlt eine Angabe oder antwortet der Dienst nicht, sagt ein Hinweis unter „Einstellungen“ dem Verwalter, was zu tun ist. Ausführlich steht alles im [Wiki](../wiki/seiten/einstellungen/anmeldedienst.md).

### Dateiablage wählen

Ohne weitere Angabe liegen die Dokumente im Volume `wuehlmaus_ablage`. Auch dieses löscht `docker compose down --volumes`. Einen eigenen Ordner legt `WUEHLMAUS_ABLAGE` in der `.env` fest, zum Beispiel `/mnt/nas/wuehlmaus`:

- **Rechte:** Unter Linux läuft das Backend mit der Kennung 10001 und muss den Ordner beschreiben dürfen, zum Beispiel nach `sudo chown 10001 /mnt/nas/wuehlmaus`. Bei einer Windows-Freigabe (SMB) legen das die Optionen `uid=10001,gid=10001` beim Einhängen fest.
- **Reihenfolge:** Hänge eine Freigabe ein, bevor die Container starten. Kommt sie erst später dazu, sieht das Backend sie nach `docker compose restart backend`.
- **Noch keine Dokumente:** Solange keine Datei in der Ablage aufgenommen ist, genügt es, die `.env` zu ändern und `docker compose up --detach --wait` auszuführen. Dateien, die noch im alten Ordner `Eingang` liegen, legst du selbst in den neuen.
- **Umzug:** Danach halte die Container an und kopiere den ganzen Inhalt samt der versteckten Datei `.wuehlmaus-ablage` in den neuen Ordner. Ändere erst dann die `.env`.

An der Datei `.wuehlmaus-ablage` erkennt die Wühlmaus ihre Ablage wieder. Fehlt sie, ist meistens die Freigabe nicht eingehängt. Dann schreibt und liest die Wühlmaus dort nichts und zeigt unter „Einstellungen“ einen Hinweis. Alles, was in der Datenbank steht, bleibt nutzbar.

### Ablage freigeben

Sollen alle im Haushalt auch ohne die App in den Dokumenten blättern und sie kopieren können, bekommt das offene Archiv einen eigenen Ordner. Nur diesen gibst du im Heimnetz frei:

| Ordner auf dem Gerät | Beispiel             | Inhalt                                                        | Freigabe                            |
| -------------------- | -------------------- | ------------------------------------------------------------- | ----------------------------------- |
| `WUEHLMAUS_ARCHIV`   | `/mnt/nas/archiv`    | Fertig eingeordnete Dokumente, die alle sehen dürfen          | Für alle im Haushalt, **nur lesen** |
| `WUEHLMAUS_ABLAGE`   | `/mnt/nas/wuehlmaus` | Beschränkte Dokumente, Ungelesenes, Duplikate und der Eingang | Keine, höchstens `Eingang`          |

1. Lege auf der NAS zwei gemeinsame Ordner an. Keiner darf im anderen liegen.
2. Gib beide der Kennung 10001, wie bei der [Dateiablage](#dateiablage-wählen): `sudo chown 10001 /mnt/nas/archiv`
3. Trage beide in die `.env` ein und führe `docker compose up --detach --wait` aus.
4. Stelle in der Verwaltung der NAS die Rechte ein:
   - **Archiv:** Alle Personen des Haushalts bekommen „nur lesen“, niemand „lesen und schreiben“. Kopieren geht damit, Ändern und Löschen nicht. Gastzugang aus.
   - **Dateiablage:** Kein Zugriff für alle anderen Konten. Auch Verwalter der NAS sollten sie nicht im Alltag einhängen, sie sähen darin alles.
   - **Bei beiden aus:** Papierkorb der Freigabe, Vorgängerversionen und Schnappschüsse, soweit Personen darin blättern können, und Vorschaubilder oder Suchindex der NAS. Sonst bleibt dort eine Kopie oder der Name, wenn ein Dokument beschränkt wird.
5. Probiere es mit dem Konto einer anderen Person aus: Eine Datei im Archiv öffnen muss gehen, eine neue anlegen nicht, und die Dateiablage darf nicht zu sehen sein.

- **Es gibt schon Dokumente:** Die Wühlmaus bringt das bisherige Archiv nach dem Neustart von selbst in den neuen Ordner. Bis sie fertig ist, lassen sich Dateien weder ablegen noch öffnen, und ein Hinweis sagt das.
- **Beschränken und Öffnen:** Wird ein Dokument beschränkt, zieht die Datei meist nach wenigen Sekunden aus dem Archiv aus, samt Ordnern, die dadurch leer sind. Beim Öffnen kommt sie zurück. Was jemand vorher kopiert hat, bleibt natürlich dessen Kopie.
- **Nicht dabei** sind Dateien, die noch in `WUEHLMAUS_BESTAND` oder `WUEHLMAUS_QUELLEN` liegen. Für sie gelten die Rechte dort. Die App sagt das beim Beschränken. Mit [Bestand umsortieren](#bestand-umsortieren) ziehen sie in die eigene Ablage.
- **Freigabe nicht eingehängt:** Auch im Archiv liegt eine Datei `.wuehlmaus-ablage`. Fehlt sie und fehlen die Dokumente, schreibt die Wühlmaus dort nichts und zeigt einen Hinweis.
- **Wieder zusammenlegen:** Halte die Container an, kopiere den Inhalt des Archivs in den Ordner `Archiv` der Dateiablage und entferne dann `WUEHLMAUS_ARCHIV` aus der `.env`. Gib danach die Dateiablage nicht als Ganzes frei.
- **Ohne `WUEHLMAUS_ARCHIV`** liegt das Archiv im Ordner `Archiv` der Dateiablage. Kann deine NAS einzelne Unterordner freigeben, genügt es, nur diesen zum Lesen freizugeben.
- **Doppelter Boden:** Die Ordner `Beschränkt`, `Intern` und `Duplikate` darf nur die Kennung 10001 öffnen, falls doch jemand die ganze Ablage freigibt. Auf Freigaben, die keine Linux-Rechte kennen, wirkt das nicht.

### Neue Dokumente in den Eingang legen

In der Dateiablage legt die Wühlmaus den Ordner `Eingang` an. Was darin landet, zum Beispiel vom Scanner, holt sie nach etwa einer halben Minute heraus, liest es und legt es richtig benannt ins Archiv:

| Ordner                 | Inhalt                                                                                                           |
| ---------------------- | ---------------------------------------------------------------------------------------------------------------- |
| `Eingang`              | Hier hinein mit neuen Dateien, auch in Unterordnern. Die Unterordner bleiben stehen                              |
| `Intern`               | Dateien, die noch gelesen und eingeordnet werden, und solche ohne lesbaren Text                                  |
| `Archiv`, `Beschränkt` | Fertig eingeordnete Dateien, siehe [Ordner und Dateinamen](#ordner-und-dateinamen)                               |
| `Duplikate`            | Dateien, deren Inhalt es schon gab. Die Wühlmaus löscht sie erst, wenn jemand das [Dokument löscht](#papierkorb) |

- **Freigabe für andere Geräte:** Damit ein Scanner oder PC dort hineinschreiben kann, muss `WUEHLMAUS_ABLAGE` ein eigener Ordner sein. Gib nur den Unterordner `Eingang` frei.
- **Rechte:** Das Backend muss die Dateien lesen und aus ihrem Ordner entfernen dürfen. Unter Linux heißt das Schreibrecht der Kennung 10001 auch auf Unterordner, die ein anderes Programm anlegt. Ordner, die sich nicht lesen lassen, zählt ein Hinweis unter „Einstellungen“.
- **Mehrere Scanner oder Personen:** Leg unter „Quellen“ je einen Ordner an, siehe [Überwachte Ordner](#überwachte-ordner).
- **Einordnen braucht ein Modell.** Ist kein LLM eingestellt, macht es das [Ersatzmodell](#ersatzmodell). Fällt das eingestellte aus, bleiben die Dateien bis zu 24 Stunden in `Intern`, danach übernimmt ebenfalls das Ersatzmodell. Suchen und öffnen lassen sie sich trotzdem.
- **Rückgängig machen:** Was sich sonst an einem Dokument geändert hat, steht dort unter „Verlauf“, siehe [Verlauf](#verlauf). Unter „Umzüge der Datei“ steht jeder alte und neue Ort. Mit „Zurücklegen“ kommt die Datei an den vorigen Ort, unter ihrem alten Namen.

### Dateien im Browser hochladen

In der App geht es unter „Eingang“ und im Chat: Dateien ins Fenster ziehen oder „Dateien hochladen“ antippen. Im Eingang lassen sich auch ganze Ordner auswählen. ZIP-Archive packt die Wühlmaus aus, aus jeder Datei darin wird ein Dokument.

- **Wer es sieht:** Bis zur Einordnung nur, wer die Datei hochgeladen hat. Wem das Dokument danach gehört, sagt sein Inhalt.
- **Reißt die Verbindung ab,** geht es von selbst dort weiter, wo es aufgehört hat. Ist die Seite geschlossen, wähle dieselben Dateien innerhalb von drei Tagen noch einmal aus.
- **Schon vorhanden:** Gleicher Inhalt kommt nicht doppelt ins Archiv.
- **Grenzen:** Eine Datei darf 2 GB groß sein, ein Archiv entpackt 10 GB mit 10.000 Einträgen. Archive in Archiven und solche mit Passwort packt die Wühlmaus nicht aus. 2 GB Speicherplatz lässt sie immer frei.
- **Ein ganzes Archiv oder nichts:** Ist ein ZIP-Archiv beschädigt oder zu groß, entsteht daraus kein Dokument.
- **Abschalten** kann es der Verwalter unter „Quellen“.

### Vorhandene Dokumente einlesen

`WUEHLMAUS_BESTAND` in der `.env` nennt einen Ordner mit Dokumenten, die es schon gibt, zum Beispiel `/mnt/nas/dokumente`. Die Wühlmaus liest ihn samt Unterordnern ein, sobald das erste Konto angelegt ist. Danach bemerkt sie neue und geänderte Dateien spätestens nach einigen Minuten.

- **Nur lesend:** Docker hängt den Ordner ohne Schreibrecht ein. Die Wühlmaus kann dort nichts ändern, verschieben oder löschen, solange du ihr das nicht zum [Umsortieren](#bestand-umsortieren) erlaubst.
- **Rechte:** Unter Linux muss die Kennung 10001 die Ordner und Dateien lesen dürfen. Unterordner, bei denen das nicht geht, zählt ein Hinweis unter „Einstellungen“.
- **Wer die Dokumente sieht:** Bis sie einem Ordner zugeordnet sind, nur der Verwalter mit dem ältesten Konto.
- **Doppelte Dateien** ergeben ein einziges Dokument, auch wenn sie anders heißen.
- **Übergangen** werden leere und versteckte Dateien, Verknüpfungen, Papierkörbe und Hilfsdateien von Systemen, halbe Downloads und Sperrdateien von Office.
- **Text lesen kann sie** aus PDF, Word, Excel, PowerPoint, LibreOffice, RTF, E-Mail-Dateien (`.eml`, `.msg`), HTML und reinem Text. Mit Passwort geschützte und beschädigte Dateien nimmt sie auf, aber ohne Text. Sie stehen unter „Dokumente“ beim [Stand des Einlesens](#stand-des-einlesens).
- **Scans und Fotos** liest sie mit Texterkennung, auch schief oder verkehrt herum: PDF, JPEG, PNG, TIFF, WebP und HEIC (iPhone). Das dauert einige Sekunden je Seite, bei vielen Dokumenten also Stunden. Neue Dokumente und Fragen im Chat gehen vor. Gedrucktes erkennt sie, Handschrift nicht.
- **Freigabe:** Hänge sie ein, bevor die Container starten. Ist der Ordner leer, zeigt die Wühlmaus unter „Einstellungen“ einen Hinweis.

### Überwachte Ordner

Alles, was Dateien in einen Ordner schreiben kann, ist damit angebunden: Scanner, Fax, Fotosicherung, Downloads. Der Verwalter richtet das in der App unter „Quellen“ mit „Quelle hinzufügen“ ein. Es gibt zwei Arten:

| Art                     | Wofür                                     | Was mit den Dateien geschieht                                                                                          |
| ----------------------- | ----------------------------------------- | ---------------------------------------------------------------------------------------------------------------------- |
| Neuer Ordner im Eingang | Scanner, Fax und alles, was nur abliefert | Die Wühlmaus legt den Ordner unter `Eingang` an und holt jede Datei von dort ins Archiv                                |
| Vorhandener Ordner      | Fotosicherung, Downloads                  | Die Wühlmaus liest nur. Die Dateien bleiben, wo sie sind, und gehören **nicht** zur [Sicherung](#sicherung-einrichten) |

**Scanner anschließen:**

1. Leg unter „Quellen“ einen neuen Ordner im Eingang an, zum Beispiel „Scanner von Erika“. Am sichersten ist ein Ordner je Person: Dann gehört ihr alles, was dort ankommt, und niemand sonst sieht es vor dem Einordnen.
2. Gib diesen Ordner im Heimnetz frei, wie [beim Eingang](#neue-dokumente-in-den-eingang-legen) beschrieben.
3. Trage die Freigabe am Scanner als Ziel ein. Mehr ist nicht nötig, jede neue Datei kommt nach etwa einer halben Minute an.

**Vorhandene Ordner anbinden:** `WUEHLMAUS_QUELLEN` in der `.env` nennt einen Ordner, unter dem sie alle liegen, zum Beispiel `/mnt/nas/quellen`. Docker hängt ihn nur lesend ein. Nach `docker compose up --detach --wait` wählst du unter „Quellen“ den Unterordner aus. Unter Linux muss ihn die Kennung 10001 lesen dürfen.

- **Wem etwas gehört:** einer Person, allen gemeinsam, oder der Inhalt entscheidet wie sonst auch. Eine Änderung gilt für alles, was danach ankommt.
- **Kontoexporte** gehören am besten in einen Ordner im Eingang, je Person einen. Lade die Umsätze bei der Bank als CAMT oder CSV herunter und lege die Datei dort hinein, Überschneidungen schaden nicht. Bei CSV fragt die Wühlmaus einmal je Bank, welche Spalte was bedeutet. Mehr dazu unter [Kontobewegungen](#kontobewegungen).
- **Halb geschriebene Dateien** liest die Wühlmaus nicht. Sie wartet, bis eine Datei 30 Sekunden unverändert ist. Fehlt ihr dann noch das Ende, etwa weil der Scanner zwischen zwei Seiten steht, wartet sie bis zu einer Stunde. Danach gilt die Datei als beschädigt.
- **Abschalten** geht unter „Quellen“ und im Chat („Schalte den Scanner von Erika ab“). Neue Dateien bleiben dann liegen, bis die Quelle wieder an ist. Was eingelesen ist, bleibt.
- **Störungen** stehen bei der Quelle und als Hinweis unter „Einstellungen“. Ist ein vorhandener Ordner plötzlich leer, fehlt meist die Freigabe. Die Wühlmaus hält die Dateien dann nicht für gelöscht.

### Postfächer verbinden

Jede Person verbindet ihre Postfächer selbst, in der App unter „Quellen“ mit „Postfach verbinden“. Rechnungen und andere Belege liegen danach ohne Zutun im Archiv. Im Postfach bleibt alles, wie es ist, auch ungelesene Nachrichten bleiben ungelesen.

1. Schalte beim Anbieter IMAP ein, wenn es dort einen Schalter dafür gibt.
2. Erzeuge dort ein App-Passwort, meist unter „Sicherheit“. Das ist ein eigenes Passwort nur für die Wühlmaus. Anbieter ohne App-Passwörter nehmen das normale.
3. Trage Adresse und Passwort in der App ein und wähle, wer die Dokumente aus dem Postfach sieht. Eine Vorauswahl gibt es absichtlich nicht.

- **Anbieter:** Bei GMX, WEB.DE, Gmail, Telekom, Freenet, iCloud, Yahoo, AOL, Posteo und mailbox.org genügen Adresse und Passwort. Bei allen anderen trägst du den IMAP-Server selbst ein. Microsoft nimmt keine Passwörter mehr an, Outlook und Hotmail gehen deshalb noch nicht.
- **Was ins Archiv kommt:** Anhänge, die die Wühlmaus lesen kann, und Nachrichten, die selbst ein Beleg sind, etwa eine Bestellbestätigung mit Betrag. Alles andere überspringt sie.
- **Übersprungen:** Unter „Quellen“ steht bei jedem Postfach, wie viele E-Mails übersprungen sind. Die Liste dahinter nennt den Grund, etwa „Newsletter“. Mit „Doch einlesen“ holst du eine nach, solange sie noch im Postfach liegt. Nach 90 Tagen verschwinden sie aus der Liste.
- **Absender merken:** Dort legst du auch fest, dass E-Mails von einer Adresse immer eingelesen oder immer übersprungen werden. Überspringen geht auch beim Dokument, unter „E-Mail dazu“.
- **Ältere E-Mails** holt die Wühlmaus nach und nach im Hintergrund nach, die neuesten zuerst. Was neu ankommt, liest sie trotzdem gleich. Bei großen Postfächern dauert das Tage. Unter „Quellen“ steht, wie weit sie ist, dort lässt es sich anhalten und fortsetzen. Ist ein Postfach fertig, steht das einmal beim Öffnen der App. Die Vorschläge dazu lassen sich im „Eingang“ Ordner für Ordner durchsehen.
- **Nicht gelesen** werden Spam, Papierkorb und Entwürfe.
- **Wer was sieht:** Das Postfach selbst sieht nur die Person, der es gehört, auch der Verwalter sieht es nicht. Bei „Alle Personen“ sehen die anderen beim Dokument auch Absender, Betreff und Datum, die ganze Nachricht nie.
- **Verschicken:** Mit „Senden erlauben“ darf die Wühlmaus das Postfach auch zum Verschicken benutzen, siehe [E-Mails verschicken](#e-mails-verschicken). Ab Werk ist das aus. Damit lassen sich E-Mails auch [beantworten](#e-mails-beantworten). Kennt sie den SMTP-Server deines Anbieters nicht, fragt sie danach.
- **Abschalten** geht unter „Quellen“ und im Chat. Was inzwischen ankommt, wird nach dem Einschalten gelesen. **Trennen** löscht das Passwort, die Dokumente bleiben.
- **Für den ganzen Haushalt abschalten:** `WUEHLMAUS_ABHOLER=0` in der `.env`, danach `docker compose up --detach --wait`. Dann läuft der Container dafür nicht mehr.

### Bestand umsortieren

Auf Wunsch bringt die Wühlmaus die vorhandenen Dokumente in dieselbe Ordnung wie neue. Das kann nur ein Verwalter unter „Dokumente“, „Stand des Einlesens“, „Vorhandene Dokumente umsortieren“:

1. **Vorschau erstellen.** Sie zeigt nach Ordnern zusammengefasst, wo jede Datei liegt und wo sie danach läge. Einzelne Dateien und ganze Ordner lassen sich ausnehmen, auch in der nächsten Vorschau bleiben sie es. Bis zur Freigabe ändert sich keine Datei.
2. **Schreibrecht geben,** einmalig. Trage in der `.env` die Zeile `WUEHLMAUS_BESTAND_RECHTE=rw` ein und führe die Befehle aus, die auf der Seite stehen. Unter Linux darf danach die Kennung 10001 dort schreiben, und der Besitzer des Ordners behält seine Rechte auch an Dateien, die später zurückkommen.
3. **Freigeben.** Die Dateien ziehen nach und nach in die eigene Ablage nach `Archiv` oder `Beschränkt`, zusätzliche Exemplare nach `Duplikate`. In ihrem alten Ordner liegen sie danach nicht mehr, leere Ordner bleiben stehen. Das lässt sich anhalten und fortsetzen, auch nach einem Neustart.

- **Alles zurücknehmen** geht jederzeit, auch mittendrin. Danach liegt jede Datei wieder unter ihrem alten Namen am alten Ort, mit demselben Inhalt, Zeitpunkt und denselben Rechten. Nur ihr Besitzer ist dann die Kennung 10001. Liegt am alten Ort inzwischen etwas anderes oder ist das Dokument erst seitdem beschränkt, bleibt die Datei in der Ablage. Die Seite nennt den Grund, und der Rest lässt sich später zurücknehmen.
- **Nicht dabei** sind Dokumente, die noch keinem Ordner zugeordnet sind, und solche, die der Verwalter nicht sehen darf. Von den ersten steht die Anzahl auf der Seite.
- **Was sich seit der Vorschau geändert hat,** bleibt liegen: Dateien mit neuem Inhalt und Dokumente, die inzwischen in einen anderen Ordner gehören. Sie stehen in der nächsten Vorschau.
- **Speicherplatz:** Jede Datei wird erst kopiert und geprüft, dann verschwindet das Original. Die Ablage braucht Platz für alles, was umzieht.
- **Sicherung:** Was umgezogen ist, gehört zur Dateiablage und kommt ab der nächsten Nacht in die [Sicherung](#sicherung-einrichten). Nach dem Zurücknehmen ist es dort nicht mehr dabei.
- **`.wuehlmaus-bestand`** liegt im alten Ordner, solange Dateien daraus umgezogen sind. Fehlt sie, ist womöglich ein anderer Ordner eingehängt. Dann hält die Wühlmaus an, statt Dateien am falschen Ort zurückzulegen.
- **Danach wieder sperren:** Nimm die Zeile aus der `.env` und führe `docker compose up --detach --wait` aus. Zum Zurücknehmen brauchst du sie wieder.

### LLM anbinden

Für den vollen Umfang braucht die Wühlmaus ein eigenes LLM auf einem Gerät deiner Wahl. Mitgeliefert ist nur ein kleines [Ersatzmodell](#ersatzmodell). Sie nutzt einen Server mit OpenAI-kompatibler Schnittstelle, zum Beispiel Ollama oder llama.cpp. Der Verwalter trägt ihn unter „Einstellungen“ ein:

- **Adresse:** Meist genügen IP-Adresse und Port, zum Beispiel `192.168.178.20:11434`. Fehlt der Pfad, ergänzt die Wühlmaus `/v1`. Läuft das LLM auf demselben Gerät wie die Container, heißt es `host.docker.internal` und nicht `localhost`.
- **Von anderen Geräten erreichbar:** Beide Server antworten zunächst nur dem eigenen Gerät. Bei Ollama ändert das die Umgebungsvariable `OLLAMA_HOST=0.0.0.0`, bei llama.cpp die Angabe `--host 0.0.0.0`.
- **Kontextlänge:** Mindestens 8.000 Token. Bei Ollama legt das `OLLAMA_CONTEXT_LENGTH` fest, bei llama.cpp `--ctx-size`. Ollama schneidet längere Texte ab, ohne es zu melden.
- **Funktionsaufrufe:** llama.cpp braucht dafür `--jinja`.
- **Schlüssel:** Nur nötig, wenn der Server einen verlangt. Er gehört zu genau diesem Server: Zeigt die Adresse auf einen anderen, wird er gelöscht.

Nach dem Speichern prüft ein Verbindungstest, ob das Modell antwortet, ein festes Format einhält, Funktionen aufruft und wie lange Texte es wirklich ganz liest. Das kann ohne Grafikkarte einige Minuten dauern. Liegt die Adresse nicht im Heimnetz, verlangt die Wühlmaus eine Bestätigung, denn dann verlassen Textstellen aus Dokumenten das Haus. Unter „Verbindungen nach außen“ steht danach, was wohin geht.

Fällt das LLM aus, erscheint unter „Einstellungen“ ein Hinweis. Im Chat antwortet dann das Ersatzmodell. Neue Dokumente warten auf ihren Ordner, und im „Eingang“ steht, seit wann das LLM fehlt und wie viele es sind. Nach 24 Stunden ordnet das [Ersatzmodell](#ersatzmodell) sie ein.

### Eingebautes Modell

Für die Suche nach Bedeutung bringt die Wühlmaus ein eigenes kleines Modell mit, BGE-M3 (MIT-Lizenz). Es macht aus Textstellen Vektoren, braucht keine Grafikkarte und hängt nicht davon ab, welches LLM eingestellt ist. Einzustellen gibt es nichts.

- **Einmal laden:** Der Container `modell-laden` holt die Datei beim ersten Start von huggingface.co, prüft sie und legt sie ins Volume `modelle`. Danach schläft er. Eine neue Version der Wühlmaus lädt sie nicht noch einmal.
- **Kein Internet:** Das Modell selbst läuft im Container `modell`. Der erreicht nur das Backend, kein anderes Gerät und kein Internet.
- **Arbeitsspeicher:** rund 1,2 GB.
- **Solange es fehlt,** steht unter „Einstellungen“ ein Hinweis. Dokumente werden trotzdem eingelesen, ihre Vektoren holt die Wühlmaus nach. Ob das Laden klappt, zeigt `docker compose logs modell-laden`.
- **Dauer:** Auf vier Prozessorkernen etwa eine halbe Sekunde je Seite, auf einer NAS eher mehr. Das läuft im Hintergrund, nachdem der Text aller Dokumente gelesen ist.

### Ersatzmodell

Ist kein LLM eingestellt oder das eingestellte nicht zu gebrauchen, antwortet im Chat ein kleines Modell, das die Wühlmaus mitbringt: Gemma 4 E2B von Google (Apache 2.0). Es braucht keine Grafikkarte. Einzustellen gibt es nichts, umgeschaltet wird in beide Richtungen von selbst.

- **Einmal laden:** wie beim [eingebauten Modell](#eingebautes-modell), rund 3,3 GB. Solange es fehlt, steht unter „Einstellungen“ ein Hinweis.
- **Kein Internet:** Es läuft im Container `ersatzmodell`, der nur das Backend erreicht.
- **Arbeitsspeicher:** rund 4,7 GB, während es antwortet. Nach zehn Minuten ohne Frage schläft es und belegt unter 0,2 GB, die nächste Frage weckt es in Sekunden.
- **Was es kann:** kurze Antworten aus Dokumenten und Dokumente einordnen. Beträge, Fristen und wem eine Nummer gehört, liest nur ein richtiges LLM aus. Eine IBAN oder Steuernummer findet die Wühlmaus ganz ohne Modell.
- **Einordnen:** Ohne eingestelltes LLM beginnt es sofort. Fällt ein eingestelltes aus, wartet die Wühlmaus erst 24 Stunden. Alles, was das Ersatzmodell einordnet, ist als unsicher gekennzeichnet.
- **Nachprüfen:** Ist das LLM zurück, sieht es diese Dokumente noch einmal an. Hält es einen anderen Ordner für richtig, schlägt es ihn vor. Verschoben wird erst, wenn jemand zustimmt.
- **Erkennbar:** Im Chat und unter „Einstellungen“ steht „Ersatzmodell aktiv“, und jede seiner Antworten nennt es.

### Websuche einschalten

Ohne diese Schritte ist die [Websuche](#websuche) aus.

1. In der `.env` die Zeile `COMPOSE_PROFILES=websuche` eintragen und `docker compose up --build --detach --wait` ausführen. Das startet SearXNG als eigenen Container. Er braucht rund 100 MB Arbeitsspeicher und veröffentlicht keinen Port.
2. Unter „Einstellungen“, „Websuche“ die vorgeschlagene Adresse `http://websuche:8080` speichern und „Suche ausprobieren“ antippen.

Wer schon ein SearXNG im Heimnetz hat, trägt nur dessen Adresse ein. In seiner `settings.yml` muss unter `search`, `formats` auch `json` stehen. Statt SearXNG geht Brave Search mit einem Schlüssel von <https://api-dashboard.search.brave.com>, dann ist kein Container nötig.

### LLM-PC einschalten

Läuft das LLM auf einem eigenen PC, darf der schlafen. Die Wühlmaus [weckt ihn](#llm-pc-wecken) per Wake-on-LAN. Das geht nur, wenn sie unter Linux läuft, also auch auf einer NAS. Docker Desktop unter Windows und macOS steckt in einer virtuellen Maschine, aus der der Rundruf voraussichtlich nicht ins Heimnetz kommt.

1. In der `.env` die Zeile `COMPOSE_PROFILES=wecker` eintragen, mit der Websuche zusammen `COMPOSE_PROFILES=websuche,wecker`, und `docker compose up --build --detach --wait` ausführen.
2. Den PC vorbereiten. Was in BIOS, Netzwerkkarte und Energieoptionen einzustellen ist, steht in der App und ausführlich im [Wiki](../wiki/seiten/einstellungen/llm-pc.md).
3. Unter „Einstellungen“, „LLM-PC einschalten“ die MAC-Adresse der Netzwerkkarte eintragen, den PC in den Energiesparmodus schicken und „Jetzt testen“ antippen.
4. Dort das Programm für Windows oder Linux herunterladen und auf dem PC einrichten. Es [hält ihn wach](#llm-pc-wach-halten), solange das LLM rechnet.

### Passwort des Verwalters vergessen

Das Passwort einer Person setzt der Verwalter unter „Einstellungen“ zurück. Kommt kein Verwalter mehr hinein, geht es auf dem Gerät, auf dem die Wühlmaus läuft. Führe im Ordner `deploy` aus, während sie läuft:

```sh
docker compose exec backend java -jar wuehlmaus.jar zugang-wiederherstellen
```

1. Der Befehl zeigt alle Konten mit der Rolle Verwalter. Gib die Nummer deines Kontos ein. Nur die Eingabetaste bricht ab.
2. Er zeigt einmal ein vorläufiges Passwort. Melde dich damit im Browser an und lege ein eigenes fest.

Eine Sperre des Kontos ist damit aufgehoben, und es ist auf allen Geräten abgemeldet. Dokumente, Einstellungen und andere Konten ändern sich nicht. Bei der Anmeldung steht, wann das Passwort am Gerät zurückgesetzt wurde. Bietet dein NAS ein Terminal für einzelne Container an, genügt dort im Container `backend` der Teil ab `java`.

### Sicherung einrichten

Jede Nacht um 3:30 Uhr sichert die Wühlmaus Datenbank und Dateiablage verschlüsselt in einen zweiten Ordner. Nimm dafür ein anderes Gerät, zum Beispiel eine zweite NAS oder eine USB-Festplatte:

1. Hänge die Freigabe oder Festplatte am Gerät ein und lege darin einen Ordner an. Unter Linux muss ihn die Kennung 10001 beschreiben dürfen, wie bei der [Dateiablage](#dateiablage-wählen).
2. Trage ihn als `WUEHLMAUS_SICHERUNG` in die `.env` ein, zum Beispiel `/mnt/sicherung/wuehlmaus`, und führe `docker compose up --detach --wait` aus.
3. Bestätige ihn unter „Einstellungen“ im Abschnitt „Sicherung“ mit „Hierhin sichern“. Die erste Sicherung beginnt sofort.
4. Hebe eine Kopie des Hauptschlüssels getrennt auf, siehe [Hauptschlüssel aufbewahren](#hauptschlüssel-aufbewahren). **Ohne ihn lässt sich keine Sicherung lesen.** Er ist absichtlich nicht dabei.

- **Nicht dabei** sind die Dokumente in den Ordnern `WUEHLMAUS_BESTAND` und `WUEHLMAUS_QUELLEN` und Dateien, die jemand von Hand ins Archiv gelegt hat. Sichere beide Ordner selbst.
- **Aufgehoben** wird die jeweils neueste Sicherung der letzten 7 Tage, 4 Wochen und 12 Monate. Unveränderte Dateien liegen nur einmal da. Was du in der Wühlmaus [löschst](#papierkorb), bleibt also meistens bis zu einem Jahr in älteren Sicherungen. War das Gerät zwischendurch monatelang aus, dauert es länger, denn gezählt werden Monate mit einer Sicherung.
- **Warnung:** Unter „Einstellungen“ steht, wenn keine Sicherung eingerichtet ist, die letzte gescheitert ist oder die letzte gelungene mehr als 3 Tage zurückliegt. Verwalter erfahren die letzten beiden Fälle auch beim Öffnen der App. Scheitert eine, versucht es die Wühlmaus bis zu fünfmal im Abstand von einer Stunde erneut.
- **Freigabe nicht eingehängt:** Am Ziel liegt die Datei `.wuehlmaus-sicherung`. Fehlt sie, sichert die Wühlmaus nicht, sonst landete die Sicherung unbemerkt auf demselben Gerät. Hänge die Freigabe ein und starte das Backend mit `docker compose restart backend` neu.
- **Mehrere Festplatten im Wechsel** gehen: Bestätige jede einmal.
- **Ausprobieren:** Eine Sicherung zählt erst, wenn sie sich zurückspielen lässt. Übe das einmal, bevor du sie brauchst, siehe [Sicherung zurückspielen](#sicherung-zurückspielen).

### Sicherung zurückspielen

Gedacht für ein neues oder leeres Gerät. Du brauchst den Ordner mit den Sicherungen, deine Kopie des Hauptschlüssels und dieses Repository, mindestens in der Version von damals.

1. Hänge die Freigabe oder Festplatte mit den Sicherungen ein. Das Backend läuft mit der Kennung 10001 und muss darin lesen dürfen.
2. Lege in `deploy` die `.env` an wie beim [ersten Start](#alles-in-docker-starten). `WUEHLMAUS_SICHERUNG` nennt den Ordner mit den Sicherungen, `WUEHLMAUS_ABLAGE` einen leeren Ordner für die Dokumente, falls du kein Docker-Volume nimmst, und `WUEHLMAUS_ARCHIV` einen zweiten, falls du das offene Archiv [freigibst](#ablage-freigeben). Das Passwort der Datenbank darf ein neues sein. Trage auch `WUEHLMAUS_BESTAND` wieder ein, wenn du es benutzt hast.
3. Lege deine Kopie des Hauptschlüssels als `schluessel/hauptschluessel` ab, mit allen Zeilen und der Nummer davor. **Erzeuge keinen neuen.** Unter Linux: `sudo chown 10001 schluessel/hauptschluessel`
4. Baue die Images und starte das Zurückspielen:

   ```sh
   docker compose build
   docker compose run --rm backend sicherung-zurueckspielen
   ```

5. Wähle eine Sicherung aus der Liste. Am Ende steht ein Bericht, und du startest die Wühlmaus mit `docker compose up --detach --wait`. Es gelten die Konten und Passwörter von damals.

Bevor die Wühlmaus die zurückgespielte Datenbank benutzt, prüft der Befehl:

- **Anzahl:** Jede Tabelle hat so viele Zeilen wie beim Sichern, also auch alle Dokumente.
- **Prüfsummen:** Jede Datei wird nach dem Kopieren noch einmal gelesen und verglichen.
- **Rechte:** Zeilenschutz, Regeln und Rechte sind dieselben wie in einer neuen Installation. Beschränkte Dokumente bleiben beschränkt.

Stimmen Anzahl oder Rechte nicht, bricht er ab, und die Datenbank bleibt leer. Einzelne beschädigte Dateien halten ihn nicht auf, der Bericht nennt sie.

- **Abgebrochen?** Führe den Befehl einfach noch einmal aus. Schon kopierte Dateien erkennt er wieder.
- **Die Dokumente sind noch da,** nur die Datenbank ist verloren: Lass `WUEHLMAUS_ABLAGE`, wie es ist. Der Befehl ergänzt, was fehlt. Liegt unter einem Namen inzwischen etwas anderes, bricht er ab und nennt es. Überschrieben wird nie etwas.
- **Die Wühlmaus läuft hier schon ohne Konto:** Halte vorher das Backend mit `docker compose stop backend` an.
- **Zurück auf einen früheren Stand,** obwohl hier alles läuft: Der Befehl lehnt das ab, solange es Konten gibt. Halte alles mit `docker compose down` an und lösche dann die Datenbank mit `docker volume rm wuehlmaus_datenbank`. **Damit ist alles seit der letzten Sicherung weg.** Sichere deshalb vorher noch einmal.
- **Nur eine von beiden:** Lass das alte und das neue Gerät nicht gleichzeitig in denselben Ordner sichern.
- **Nicht dabei** ist, was auch die Sicherung nicht enthält, vor allem die Ordner `WUEHLMAUS_BESTAND` und `WUEHLMAUS_QUELLEN`. Das [eingebaute Modell](#eingebautes-modell) lädt sich beim Start neu.

**Gemessen** am 24.12.2026 auf vier Prozessorkernen, alles auf einer SSD. Danach waren Datenbank und Dateien Zeile für Zeile und Byte für Byte gleich:

| Dokumente                              | Dateien | Datenbank | Zurückspielen |
| -------------------------------------- | ------- | --------- | ------------- |
| 100 aus den Testdokumenten             | 30 MB   | 17 MB     | 3 s           |
| 10.100, davon 10.000 künstlich erzeugt | 3 GB    | 540 MB    | 1 min 29 s    |

Von einer Festplatte oder über WLAN dauert es länger, weil dann das Lesen der Dateien die Zeit bestimmt. Dazu kommt auf einem neuen Gerät das Bauen der Images.

### Hauptschlüssel verloren

Gemeint ist: Die Datei `hauptschluessel` und alle Kopien sind weg.

| Was                                                     | Die Wühlmaus läuft noch                      | Auch das Gerät ist kaputt                                                       |
| ------------------------------------------------------- | -------------------------------------------- | ------------------------------------------------------------------------------- |
| Dokumente in der Ablage                                 | Unverändert da, sie sind nicht verschlüsselt | Nur da, wenn die Ablage auf einem anderen Gerät liegt, zum Beispiel auf der NAS |
| Konten, Ordner, bestätigte Angaben, Verlauf             | Unverändert da                               | Verloren                                                                        |
| Zugangsdaten für fremde Dienste (zum Beispiel fürs LLM) | Neu eingeben                                 | Neu eingeben                                                                    |
| Bisherige Sicherungen                                   | Für immer unlesbar                           | Für immer unlesbar                                                              |

- **Die Wühlmaus läuft noch:** Lege einen neuen Schlüssel an wie beim [ersten Start](#alles-in-docker-starten), mit der Nummer 1, und starte das Backend mit `docker compose restart backend` neu. Gib unter „Einstellungen“ die Zugangsdaten neu ein und klicke im Abschnitt „Sicherung“ auf „Jetzt sichern“. Die alten Sicherungen räumt die Wühlmaus nach und nach weg.
- **Auch das Gerät ist kaputt, die Dokumente gibt es noch:** Richte die Wühlmaus neu ein, mit neuem Schlüssel und einer leeren Ablage. Trage den Ordner `Archiv` der alten Ablage oder den Ordner aus `WUEHLMAUS_ARCHIV` als `WUEHLMAUS_BESTAND` ein, dann liest sie alles neu ein. Den Ordner `Beschränkt` gibst du so nicht dazu, ohne vorher zu überlegen, wer die Dokumente darin sehen darf: Die alten Beschränkungen kennt sie nicht mehr.

Hebe danach gleich eine Kopie des neuen Schlüssels auf.

### Hauptschlüssel aufbewahren

Passwörter und Schlüssel für fremde Dienste (LLM, Postfächer, Speicher) stehen verschlüsselt in der Datenbank. Auch die [Sicherungen](#sicherung-einrichten) sind verschlüsselt. Lesen lässt sich beides nur zusammen mit der Datei `deploy/schluessel/hauptschluessel`. Einen anderen Ordner legt `WUEHLMAUS_SCHLUESSEL` in der `.env` fest.

- **Kopie anlegen:** Hebe den Inhalt der Datei gleich nach dem Anlegen im Passwortmanager oder ausgedruckt auf.
- **Getrennt von den Sicherungen:** Lege die Kopie nicht zu ihnen. Wer beides hat, kann alles lesen.
- **Fehlt die Datei,** startet die Wühlmaus trotzdem und zeigt unter „Einstellungen“ und im Protokoll des Backends einen Hinweis. Zugangsdaten lassen sich dann weder speichern noch verwenden, und es entsteht keine Sicherung. Spiele die Kopie zurück und starte das Backend mit `docker compose restart backend` neu.
- **Ist auch die Kopie weg,** steht unter [Hauptschlüssel verloren](#hauptschlüssel-verloren), was noch geht.

So wechselst du den Schlüssel, ohne Zugangsdaten neu einzugeben:

1. Hänge eine Zeile mit der nächsten Nummer an, die bisherige bleibt stehen: `echo "2:$(openssl rand -base64 32)" | sudo tee -a schluessel/hauptschluessel >/dev/null`
2. Starte das Backend neu. Es verschlüsselt alles mit der höchsten Nummer und meldet die Anzahl im Protokoll.
3. Entferne die alte Zeile aus der Datei und erneuere deine Kopie. Ältere Sicherungen brauchen weiterhin den alten Schlüssel, hebe ihn so lange auf wie sie, also bis zu 12 Monate. Die nächste Sicherung schreibt einmal alles neu und braucht dafür vorübergehend den doppelten Platz.

## Module im Backend

Jedes Paket direkt unter `io.github.damaurer.wuehlmaus` ist ein Modul. Wofür es da ist, steht in seiner `package-info.java`.

| Modul              | Inhalt                                                                                                                                                                                                                                                                                                                                    |
| ------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `personen`         | Konten, Gruppen, Anmeldung, [Anmeldedienst](#anmeldedienst) und Sitzungen. Hier steht auch, welche Adressen ohne Anmeldung gehen                                                                                                                                                                                                          |
| `dokumente`        | Dokumente, [Notizen](#notizen), Kategorien, Ordner und Dateinamen, das Verschieben und Umsortieren der Dateien, wer was sehen darf, wer sich worum [kümmert](#verantwortliche), der [Verlauf](#verlauf), der [Papierkorb](#papierkorb), wo das [Original auf Papier](#original-auf-papier) liegt und was noch [abzuheften](#abheften) ist |
| `zugaenge`         | Verschlüsselte Zugangsdaten für fremde Dienste, erlaubte Ziele und der Weg nach außen                                                                                                                                                                                                                                                     |
| `modelle`          | Eingestelltes LLM samt Verbindungstest, das eingebaute Modell für die Suche und das Ersatzmodell                                                                                                                                                                                                                                          |
| `auftraege`        | Warteschlange für Hintergrundarbeit und tägliche Aufgaben                                                                                                                                                                                                                                                                                 |
| `ablage`           | Wo die Dateien liegen: auflisten, lesen, schreiben, verschieben, löschen                                                                                                                                                                                                                                                                  |
| `einlesen`         | Dateien in Quellen finden und zu Dokumenten machen                                                                                                                                                                                                                                                                                        |
| `hochladen`        | Dateien aus dem Browser annehmen, ZIP-Archive entpacken und [Dokumente daraus machen](#hochladen)                                                                                                                                                                                                                                         |
| `postfaecher`      | Postfächer verbinden, nur lesend abrufen, aus ihren Nachrichten [Dokumente machen](#postfächer), Nachrichten übergeben                                                                                                                                                                                                                    |
| `versand`          | E-Mails als Karte zeigen, einzeln bestätigen lassen und [verschicken](#e-mails-verschicken)                                                                                                                                                                                                                                               |
| `texte`            | Text je Seite, Vorschaubild und die Daten von E-Rechnungen aus den Dateien gewinnen, Seiten als Bild zeigen                                                                                                                                                                                                                               |
| `suche`            | Suchindex, also Text in Abschnitten mit Volltext und Vektor, und die Suche darin                                                                                                                                                                                                                                                          |
| `einordnung`       | Bestimmt mit dem LLM oder notfalls dem Ersatzmodell Art, Absender, Datum, Titel und Ordner jedes Dokuments                                                                                                                                                                                                                                |
| `fakten`           | Liest Nummern, Beträge und Fristen aus den Dokumenten, jeweils mit Fundstelle, und sagt, welcher Wert heute gilt. Daraus entstehen auch die [Fristen](#überblick)                                                                                                                                                                         |
| `aktionen`         | Bestätigungskarten: Änderungen aus dem Chat vorbereiten, ausführen und zurücknehmen                                                                                                                                                                                                                                                       |
| `neuigkeiten`      | Was eine Person beim Öffnen der App erfährt und was davon sie schon kennt                                                                                                                                                                                                                                                                 |
| `vertraege`        | [Verträge](#verträge) aus den Dokumenten zusammentragen, Kosten und Kündigungstag ausrechnen, eigene Angaben dazu                                                                                                                                                                                                                         |
| `zahlungen`        | [Rechnungen bezahlen](#rechnungen-bezahlen): Angaben zusammentragen, Konto vergleichen, GiroCode                                                                                                                                                                                                                                          |
| `kontobewegungen`  | [Kontobewegungen](#kontobewegungen): Kontoexporte einlesen, doppelte Buchungen erkennen, Rechnungen als bezahlt abhaken                                                                                                                                                                                                                   |
| `formulare`        | [Formulare](#formulare): Felder zuordnen, mit den eigenen Angaben füllen, prüfen, als Kopie speichern, fertigstellen und [verschicken](#formular-verschicken)                                                                                                                                                                             |
| `schreiben`        | [Schreiben](#schreiben): Kündigung, Reklamation und Änderungsmitteilung aus den Dokumenten entwerfen, mit Herkunft jeder Angabe, als PDF und [E-Mail](#e-mails-verschicken)                                                                                                                                                               |
| `erwartungen`      | [Regelmäßige Dokumente](#regelmäßige-dokumente): Reihen erkennen und melden, was ausbleibt                                                                                                                                                                                                                                                |
| `vergleiche`       | [Vergleich mit dem Vorjahr](#vergleich-mit-dem-vorjahr): Abrechnungen ihrem Vorgänger gegenüberstellen und Preiserhöhungen bei Verträgen melden                                                                                                                                                                                           |
| `steuern`          | [Steuermappe](#steuermappe): Belege je Jahr erkennen, nach Themen ordnen und als Paket ausgeben, melden, was im Vergleich zum Vorjahr fehlt                                                                                                                                                                                               |
| `kaeufe`           | [Käufe und Garantien](#käufe-und-garantien): Gegenstände aus Belegen erkennen, Garantieende, Anleitung und Garantiekarte dazulegen                                                                                                                                                                                                        |
| `notfall`          | [Notfallmappe](#notfallmappe): Konten, Versicherungen, Vollmachten und Verträge einer Person sammeln, sagen, wo die Originale liegen, und als PDF für Angehörige ausgeben                                                                                                                                                                 |
| `mitteilungen`     | [Umzug und neue Bankverbindung](#umzug-und-neue-bankverbindung): wer es erfahren muss und warum, und wer schon Bescheid weiß                                                                                                                                                                                                              |
| `stammdaten`       | [Meine Angaben](#meine-angaben): Anschrift, Geburtsdatum und Nummern je Person mit Verlauf, Vorschläge aus Dokumenten                                                                                                                                                                                                                     |
| `websuche`         | [Websuche](#websuche): Suchdienst einstellen, Suchtext auf Persönliches prüfen und erst nach dem Tippen der Person suchen                                                                                                                                                                                                                 |
| `ueberblick`       | Der [Überblick](#überblick): die nächsten Fristen und die Bereiche, in denen etwas offen ist                                                                                                                                                                                                                                              |
| `assistent`        | Gespräche mit dem Assistenten und die Antworten des LLM                                                                                                                                                                                                                                                                                   |
| `einrichtung`      | Schritte nach dem ersten Konto und was davon offen ist                                                                                                                                                                                                                                                                                    |
| `sicherung`        | Tägliche verschlüsselte [Sicherung](#sicherung) von Datenbank und Dateiablage                                                                                                                                                                                                                                                             |
| `betrieb`          | Zustand der Anwendung, Prüfung des Geräts und Protokolldateien                                                                                                                                                                                                                                                                            |
| `datenbank`, `api` | Grundlage für alle anderen                                                                                                                                                                                                                                                                                                                |

- **Von außen nutzbar** ist nur, was öffentlich direkt im Paket des Moduls liegt. Unterpakete sind sein Inneres. `ModulgrenzenTest` lässt den Build scheitern, wenn ein Modul in das Innere eines anderen greift oder zwei Module im Kreis voneinander abhängen.
- **Eine Funktion, ein Ort:** Was ein Klick, der Chat und ein Hintergrundauftrag auslösen können, steht in einer Klasse des Moduls. Controller rufen sie nur auf.

## API

- **Adressen:** Alle Controller liegen automatisch unter `/api`. Im Code steht nur der Rest, zum Beispiel `@GetMapping("/zustand")`.
- **Beschreibung:** `frontend/api/openapi.json` beschreibt die API. Ändert sie sich, schreibt `ApiBeschreibungTest` die Datei neu und schlägt einmal fehl. Die neue Datei gehört in denselben Commit: `./mvnw test -Dtest=ApiBeschreibungTest`.
- **Typen im Frontend:** `npm start`, `npm run build` und die Tests erzeugen daraus `src/app/api/beschreibung.ts`. Gelesen wird mit `lies('/api/…')`, bei Adressen mit Werten mit `lies('/api/…/{nummer}', () => ({ pfad: { nummer: … } }))`, geändert mit `Aenderung.sende('put', '/api/…', …)`. Passt der Aufruf nicht mehr zur API, scheitert der Build.
- **Leere Angaben** fehlen in der Antwort. Im Record sind sie mit `@Nullable` (JSpecify) gekennzeichnet, alle anderen gelten als immer vorhanden.
- **Fehler** haben immer die Form von RFC 9457. Was die Person liest, steht als Schlüssel und Werte in `text`, siehe [Texte und Sprachen](#texte-und-sprachen). Fehlt etwas oder ist es für die Person gesperrt, wirft das Backend in beiden Fällen `NichtGefunden`. Die Antwort verrät den Unterschied nicht. Mit `Abgelehnt` bekommt die Person einen eigenen Text, etwa zu einer ungültigen Eingabe.

## Anmeldung und Rechte

- **Geschützt von selbst:** Jede neue Adresse verlangt eine Sitzung. Ausnahmen stehen in `Absicherung` und in `AdressschutzTest`, der alle Adressen durchgeht.
- **Wer fragt:** Controller bekommen die Person mit `@AuthenticationPrincipal Angemeldet ich`. Alle Datenbankzugriffe der Anfrage laufen schon in `Zugriff.alsPerson`.
- **Nur für den Verwalter:** `@PreAuthorize("hasRole('VERWALTER')")` steht an der Methode, die etwas tut, nicht am Controller. So gilt es auch für den Chat.
- **Sitzung:** Im Cookie steckt ein Zufallswert, in der Tabelle `sitzung` nur dessen SHA-256. Jede Anfrage liest dort nach, deshalb wirken Abmelden und Sperren sofort. Nach 30 Tagen ohne Nutzung endet die Sitzung.
- **Rolle ändern:** `PUT /api/personen/{id}/rolle` gilt ab der nächsten Anfrage der Person, abgemeldet wird sie nicht. Die eigene Rolle kann niemand ändern. Beim Sperren und beim Ändern der Rolle prüft `Konten` nach dem Sperren der Tabelle noch einmal, ob die handelnde Person selbst noch Verwalter ist. So bleibt immer einer übrig, auch wenn sich zwei gleichzeitig entmachten. Im Protokoll steht `rolle_geaendert` mit alter und neuer Rolle. Die Oberfläche liest die Rolle neu, wenn jemand die Einstellungen öffnet oder eine Anfrage mit 403 abgelehnt wird.
- **Ändern** geht nur mit dem Wert aus dem Cookie `XSRF-TOKEN` im Kopf `X-XSRF-TOKEN`. Angular schickt ihn von selbst mit.
- **Vorläufiges Passwort:** Vergibt der Verwalter ein Passwort, kann die Person damit nur ein eigenes festlegen. Bis dahin hat sie keine Rolle.
- **Protokoll:** Einträge zu einem Dokument liest jeder, der das Dokument sieht, siehe [Verlauf](#verlauf). Kontoänderungen nennen, wer gehandelt hat (`person_id`) und wen es betrifft (`betroffene_person_id`). Beide dürfen den Eintrag lesen. Fehlt `person_id` bei einer Kontoänderung, geschah sie mit einem Befehl am Gerät.
- **Gruppen** verwaltet nur der Verwalter, unter „Einstellungen“, „Gruppen“ oder mit `/api/gruppen`. Lesen dürfen alle, wer dazugehört (`/api/gruppen/namen`), sonst ließe sich beim [Beschränken](#beschränken) keine auswählen. Beim Ändern nennt der Aufruf nur, wer dazukommt (`dazu`) und wer geht (`weg`), damit sich zwei Verwalter nicht gegenseitig etwas zurückdrehen. Jede Änderung steht mit der Id der Gruppe als `vorgang_id` im Protokoll. Wie Gruppen wirken, steht unter [Wer welches Dokument sieht](#wer-welches-dokument-sieht).
- **Durchprobieren:** Ab dem fünften falschen Versuch für ein Konto wächst die Wartezeit von 30 Sekunden auf höchstens 5 Minuten. Ein neues Passwort oder ein Neustart des Backends setzt sie zurück. Für den Einrichtungscode gilt dasselbe, dort setzt ein neuer Code sie zurück.
- **Befehle am Gerät** laufen als eigener Prozess neben dem Backend: `WuehlmausAnwendung.main` erkennt ihren Namen, bevor Spring startet. Ihre Klassen sind keine Komponenten, damit weder API noch Chat sie erreichen. Beispiele sind `Zugangsbefehl` und `Einrichtungsbefehl`, die Datenbank bekommen sie über `Geraetebefehl`. Nur `Rueckspielbefehl` läuft statt des Backends und als Besitzer der Datenbank. Geheimnisse stehen nur in ihrer Ausgabe, nie in der Befehlszeile oder im Protokoll.
- **Erstes Konto:** `/api/anmeldung/ersteinrichtung` verlangt den Einrichtungscode, den der Befehl `einrichtungscode` am Gerät zeigt. In der Datenbank steht nur sein SHA-256. Eingelöst wird er zusammen mit dem Anlegen des Kontos, danach bleibt die Ersteinrichtung geschlossen. In Tests liefert ihn `Testeinrichtung.code`.
- **Einrichtung:** Bis zum Abschluss sagt `einrichtungLaeuft` in `/api/anmeldung` der Oberfläche, dass sie den Verwalter zuerst dorthin führt. Den Stand hält die Zeile `einrichtung` in der Tabelle `einstellung` fest. Sie entsteht mit dem ersten Konto. Ohne sie, also bei älteren Installationen, läuft keine Einrichtung.
- **Neuer Schritt der Einrichtung:** `Einrichtungsschritt.Art` ergänzen und im Modul der Einstellung eine Bean vom Typ `Einrichtungsschritt` anlegen. Im Frontend kommt der Name in `einrichtung/schritte.ts` und die Ansicht, dieselbe wie in den Einstellungen, in `einrichtung.html` dazu. Fehlt eines davon, scheitert der Start oder der Build.
- **Tests** anderer Module melden sich mit `.with(Testanmeldung.angemeldet())` an. Ändernde Aufrufe brauchen dazu `.with(csrf())`.

### Anmeldedienst

Ist beim Start ein fremder Dienst mit OpenID Connect angegeben, siehe [Anmeldedienst anbinden](#anmeldedienst-anbinden), geht die Anmeldung auch darüber. Konten, Rollen, Sperren und Sitzungen bleiben die der Wühlmaus, der Dienst sagt nur, wer da ist.

- **Nur mit Angaben:** `AnbieterController` entsteht erst mit vollständigen Angaben (`Anbietereinstellung.Vollstaendig`). Sonst gibt es seine Adressen nicht, und `anbieter` fehlt in `/api/anmeldung`. `ApiBeschreibungTest` setzt Angaben, damit sie in der `openapi.json` stehen.
- **Verknüpfen:** Die Tabelle `anbieterkonto` ordnet der festen Kennung beim Dienst (`sub`) samt Aussteller ein Konto zu. Name und E-Mail-Adresse zählen nie, denn die kann dort womöglich jeder selbst ändern. Verknüpfen kann nur die angemeldete Person und nur mit ihrem Passwort. Konten entstehen dabei nicht. Setzt jemand das Passwort zurück, auch mit dem Befehl am Gerät, ist die Verknüpfung gelöst.
- **Ablauf:** Authorization Code mit PKCE, `state` und `nonce`, angefragt wird nur `openid`. Eine offene Anmeldung gilt 10 Minuten und einmal, nur im selben Browser (Cookie `wuehlmaus_anbieter`) und liegt nur im Speicher. Nach einem Neustart beginnt die Person noch einmal.
- **Prüfung:** Unterschrift, Aussteller, Empfänger, Ablauf und `nonce` prüft Nimbus. Erlaubt sind nur Verfahren, bei denen allein der Dienst unterschreiben kann (RS, PS, ES). Adressen für Token und Schlüssel müssen auf demselben Rechner liegen wie der Dienst.
- **Nach dem Abmelden** fragt der Dienst beim nächsten Mal wieder nach dem Passwort (`prompt=login`). Sonst käme am gemeinsamen Gerät die nächste Person ohne Passwort hinein. Beim Dienst selbst meldet die Wühlmaus niemanden ab.
- **Störung:** `Anbieter` sieht jede Minute nach dem Dienst und nennt dem Verwalter in `/api/zustand` die Ursache. Die Anmeldung mit Passwort hängt nie davon ab.
- **Geheim** bleiben Kennung und Geheimnis der Wühlmaus und jedes Token. Tokens werden nicht gespeichert, im Protokoll steht nur, welche Prüfung scheiterte.
- **Testen:** `KeycloakTest` meldet sich an einem echten Keycloak im Container an, `AnbieterTest` spielt mit `Probedienst` falsche, abgelaufene und wiederverwendete Antworten durch. `betrieb.sh` macht die Anmeldung im Browser und schaltet Keycloak dann ab. Das Realm für beide steht in `deploy/pruefung/keycloak-realm.json`.

## Wer welches Dokument sieht

Alle sehen alles, außer etwas ist beschränkt. Eingestellt wird das in `ordner.beschraenkt_selbst`, `dokument.beschraenkt_selbst` und `zugriff` (Person oder Gruppe):

- **Vererbung:** Eine Beschränkung gilt für alles, was darunter liegt. Weiter unten lässt sie sich verschärfen, nie lockern: Wer ein Dokument sehen will, muss auf jeder beschränkten Ebene berechtigt sein.
- **Im Eingang** (`ordner_id` leer) sieht ein Dokument nur, wer es eingeliefert hat.
- **Im Zweifel zu:** Ist etwas beschränkt und niemand mehr berechtigt, sieht es niemand.
- **Gelöschtes** (`geloescht_am`) sieht niemand, auch nicht in Suche und Chat. Zu finden ist es nur im [Papierkorb](#papierkorb).
- **Gruppen** wirken sofort und ohne neue Anmeldung: Wer entfernt wird, verliert den Zugriff in derselben Transaktion. Eine Gruppe, an der noch eine Beschränkung oder [Verantwortung](#verantwortliche) hängt, lässt sich nicht löschen, das verhindert der Fremdschlüssel. Eine neue Tabelle mit `gruppe_id` braucht deshalb ebenfalls `on delete restrict`. Wer gesperrt wird, bleibt in seinen Gruppen.
- **Besitzer und [Verantwortung](#verantwortliche) geben keinen Zugriff.** Besitzer bestimmen nur den Vorfilter „eigene“, Verantwortung nur, wer Hinweise bekommt. Beim Einstellen sind sie trotzdem geschützt, siehe unten.

Was daraus folgt, rechnen Trigger bei jeder Änderung aus. Das Ergebnis steht in `beschraenkt`, `ordner_sichtbar` und `dokument_sichtbar` und lässt sich von Hand nicht ändern. Deshalb hat `wm_dienst` an `dokument` und `ordner` nur Rechte auf einzelne Spalten: Eine neue Spalte braucht `grant update (spalte)`.

- **Abfragen** prüfen die Rechte selbst, mit der Bedingung `Dokumente.SICHTBAR`. Der Zeilenschutz ist das zweite Netz.
- **Neue Tabelle mit `dokument_id`:** Die Regel für `wm_person` lautet `using (exists (select from dokument d where d.id = dokument_id))`.
- **Reihenfolge:** Wer in einer Transaktion Ordner, Gruppen oder Beschränkungen von Ordnern ändert und Dokumente ablegt, ändert zuerst die Ordner. Umgekehrt können sich zwei Vorgänge gegenseitig blockieren, dann bricht PostgreSQL einen davon ab.
- **Dokumentnummern** steigen fortlaufend. Aus einer Lücke lässt sich ahnen, dass es dort etwas gab oder gibt, aber nicht was.

### Beschränken

Eingestellt wird es am Dokument unter „Wer es sieht“, für Ordner auch unter „Dokumente“, „Zugriff auf Ordner“, und im Chat. Überall gilt dasselbe, es steht in `Beschraenkungen`:

- **Ändern** darf jeder, der das Dokument oder den Ordner sieht. Für alle anderen gibt es ihn nicht, die API antwortet mit 404.
- **Niemand sperrt sich selbst aus.** Auch vor jemandem, dem ein Dokument oder Ordner gehört, lässt es sich nicht verbergen, außer diese Person tut es selbst. Beides lehnt die API mit 400 ab. Liegt im Ordner etwas, das die ändernde Person nicht sieht, erfährt sie davon nichts.
- **Vorschau:** Sie führt die Änderung in einer Transaktion aus, liest das Ergebnis der Trigger und verwirft alles. So kann sie nichts anderes sagen, als danach gilt.
- **Mehr Personen als vorher:** Die API fragt mit 409 nach und führt erst mit `sichtBestaetigt` aus. Hat inzwischen jemand etwas anderes eingestellt (`vorher` passt nicht), kommt 412.
- **Ordnerliste:** Sie nennt nur Ordner, in denen die Person ein Dokument sieht, und selbst beschränkte, in die sie hineinsehen darf. Die Anzahl zählt nur Sichtbares.
- **Dateien** ziehen zwischen `Archiv` und `Beschränkt` um, sobald sich `beschraenkt` ändert, siehe [Offen und beschränkt](#offen-und-beschränkt). Solange das dauert und bei Dateien außerhalb der eigenen Ablage nennt `ausserhalb` am Dokument, wie jemand ohne die App noch herankommt.
- **Verlauf:** Änderungen am Dokument stehen dort und lassen sich zurücknehmen. Änderungen an Ordnern stehen nur im Protokoll (`ordner_beschraenkung_geaendert`).

| Adresse unter `/api`                                                                          | Zweck                                                              |
| --------------------------------------------------------------------------------------------- | ------------------------------------------------------------------ |
| `GET /dokumente/{nummer}/beschraenkung`                                                       | Wer es sieht und auf welcher Ebene das eingestellt ist             |
| `GET /ordner`                                                                                 | Alle Ordner, von denen die Person wissen darf, und wer sie sieht   |
| `POST /dokumente/{nummer}/beschraenkung/vorschau`, `POST /ordner/{id}/beschraenkung/vorschau` | Was eine Änderung bewirken würde                                   |
| `PUT /dokumente/{nummer}/beschraenkung`, `PUT /ordner/{id}/beschraenkung`                     | Einstellen, `vorher` und `nachher` sind vollständige Einstellungen |
| `GET /gruppen/namen`                                                                          | Gruppen samt Mitgliedern zum Auswählen, für alle Angemeldeten      |

`RechteTest` ist Pflicht für alles Neue. Er schlägt fehl, solange eine neue Adresse in keiner seiner beiden Listen steht. Adressen, die von Dokumenten abhängen, müssen Unbefugten genauso antworten, als gäbe es das Dokument nicht. Lesbare Tabellen findet er selbst und verlangt für jede einen Testdatensatz. Testdaten legt `Testdokumente` an.

### Verantwortliche

Wer sich um ein Dokument kümmert, bekommt dazu die [Neuigkeiten](#neuigkeiten), die [Vorschläge](#vorschläge) im Eingang samt Zähler und was [abzuheften](#abheften) ist. Eingestellt wird es unter „Eingang“, „Verantwortliche“ für Ordner und für Arten von Dokumenten, gespeichert in `verantwortung`. Alles dazu steht in `Verantwortliche`.

- **Ohne Regel** kümmern sich alle, die das Dokument sehen. Besitzer zählen dabei nicht.
- **Ordner:** Eine Regel gilt auch für alles darunter. Hat ein Unterordner eine eigene, zählt dort nur diese. Sagen Ordner und Art Verschiedenes, kümmern sich alle Genannten.
- **Kein Einblick:** Wer verantwortlich ist, sieht deshalb nicht mehr. Darf keine der genannten Personen ein Dokument sehen, kümmern sich alle, die es sehen dürfen. Gesperrte Konten und leere Gruppen zählen wie niemand.
- **Ändern** darf für einen Ordner jeder, der ihn sieht, für eine Art nur der Verwalter. Die Seite nennt nur Ordner und Arten, zu denen die Person ein Dokument sieht. Von anderen erfährt auch der Verwalter nichts.
- **Warnung:** Dürfen Genannte den Ordner oder ein Dokument dieser Art nicht sehen, fragt die API mit 409 nach und speichert erst mit `bestaetigt`. Bei einer Art zählt nur, was die Person selbst sieht. Hat inzwischen jemand etwas anderes eingestellt, kommt 412.
- **Neuer Hinweis:** Er wählt Dokumente mit `Vorfilter.FUER_MICH` aus, immer zusammen mit `Dokumente.SICHTBAR`. Für jede Person zugleich rechnet es `Verantwortliche.jePerson`.
- **Geschwindigkeit:** Die Bedingung rechnet die Regeln je Abfrage einmal aus, nicht je Dokument. Bei 20.000 offenen Vorschlägen dauert der Zähler etwa 0,1 Sekunden.

| Adresse unter `/api`               | Zweck                                                                          |
| ---------------------------------- | ------------------------------------------------------------------------------ |
| `GET /verantwortliche`             | Ordner und Arten mit ihren Regeln und wer von den Genannten keinen Zugriff hat |
| `PUT /verantwortliche/ordner/{id}` | Für einen Ordner einstellen, `vorher` und `nachher` sind vollständige Regeln   |
| `PUT /verantwortliche/arten/{id}`  | Dasselbe für eine Art                                                          |

## Ordner und Dateinamen

Für jedes zugeordnete Dokument gibt es genau einen Ort. Dorthin kommt seine Datei, wenn sie in der eigenen Ablage liegt, siehe [Dateien verschieben](#dateien-verschieben):

```text
Archiv/Erika/Steuern/2024/2025-08-14 Finanzamt Musterhausen - Einkommensteuerbescheid.pdf
Bereich/Besitzer/Kategorie/Jahr/Datum Absender - Titel
```

| Teil      | Regel                                                                                                                                                                                                                                                                      |
| --------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Bereich   | `Beschränkt`, wenn nicht alle das Dokument sehen dürfen, sonst `Archiv`. Er steht nicht in der Tabelle `ordner`, sondern folgt aus `dokument.beschraenkt`. Ändert sich die Beschränkung, muss die Datei umziehen (`Archivierung.veranlasse`), der Ordner in der App bleibt |
| Besitzer  | die eine Person, der es gehört, sonst `Gemeinsam`. Der Ordner behält seinen Namen, auch wenn die Person später anders heißt                                                                                                                                                |
| Kategorie | eine aus der Tabelle `kategorie`. 15 sind vorgegeben, `umfasst` sagt, was dazugehört                                                                                                                                                                                       |
| Jahr      | bei Steuern das Jahr, das sie betreffen, sonst das des Datums im Dokument, `Ohne Jahr`, wenn es keines gibt                                                                                                                                                                |

- **Ordner:** `Ordnerschema.ordner` findet den passenden und legt an, was fehlt. `Ordnerschema.verzeichnis` nennt den Ort in der Ablage.
- **Neue Kategorien** legt die Wühlmaus nie von selbst an, denn jede wäre ein neuer Ordner neben den anderen. Wer von Hand eine neue einträgt, muss sie bestätigen und bekommt ähnliche genannt (`Kategorien.aehnliche`). Passt keine, bleibt `Sonstiges`.
- **Dateinamen** kommen immer aus `Namen.datei`. Gleiche Namen im selben Ordner bekommen eine Nummer: `… (2).pdf`. Als gleich gilt auch, was sich nur in Groß- und Kleinschreibung unterscheidet, weil Windows und macOS das so halten.
- **Zeichen:** Umlaute bleiben. Was Windows nicht erlaubt, wird ersetzt oder entfällt, ebenso Punkte am Ende und Unsichtbares. Dateinamen haben höchstens 140 Byte, Ordnernamen 40, damit der ganze Pfad unter Windows geht.
- **Geprüft** wird das mit allen Testdokumenten (`OrdnerschemaTest`), und `NamenTest` legt Dateien auch unter Windows und macOS an.
- **Ordner anzeigen:** Eine Liste aller Ordner verriete, dass es Dokumente gibt, die jemand nicht sehen darf. Zeig nur Ordner mit sichtbaren Dokumenten.

## Oberfläche

| Ort in `frontend/src/`      | Inhalt                                                                                                                                                                                                                                                                                                                                                                                                           |
| --------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `styles.css`                | Farben, Schrift und Maße als Variablen. Ansichten nennen keine eigenen Farben                                                                                                                                                                                                                                                                                                                                    |
| `app/bausteine/`            | Wiederverwendbare Teile: `app-seite` (Überschrift und Inhalt), `app-knopf`, `app-symbol`, `app-formular` und `app-eingabe`                                                                                                                                                                                                                                                                                       |
| `app/anmeldung/`            | Wer angemeldet ist, und alles, was vor dem Menü steht                                                                                                                                                                                                                                                                                                                                                            |
| `app/einrichtung/`          | Die [Einrichtung](#einrichtung) nach dem ersten Konto, die Prüfung des Geräts und die offenen Punkte in den Einstellungen                                                                                                                                                                                                                                                                                        |
| `app/dokumente/`            | Suche, Trefferliste, die Karte eines gefundenen Dokuments (`app-dokumentkarte`), die eines ausgelesenen Werts (`app-faktkarte`) mit seinem Ausschnitt aus dem Bild und der Auswahl, wem eine Nummer gehört (`app-inhaberwahl`), Betrachter, die Seite eines Dokuments, der [Verlauf](#verlauf) (`app-verlaufsliste`), [wer etwas sieht](#beschränken) (`app-beschraenkung-formular`) und der Stand des Einlesens |
| `app/ablageorte/`           | Orte anlegen und ändern, an denen [Papier](#original-auf-papier) liegt, und was [wohin gehört](#abheften), [Etiketten](#etiketten) drucken und scannen (`app-etikett-leser`, `app-ortswahl`) und was an einem Ort liegt                                                                                                                                                                                          |
| `app/eingang/`              | Offene [Vorschläge](#vorschläge), ihr Zähler im Menü, die [gelernten Regeln](#gelernte-regeln) und was noch [abzuheften](#abheften) ist. Das Formular für einen anderen Ordner (`app-ordnerwahl`) liegt bei den Dokumenten                                                                                                                                                                                       |
| `app/hochladen/`            | Dateien auswählen, hineinziehen und [übertragen](#hochladen), für Eingang und Chat                                                                                                                                                                                                                                                                                                                               |
| `app/neuigkeiten/`          | Die Zeilen über jeder Ansicht mit dem, was [seit dem letzten Besuch](#neuigkeiten) dazukam                                                                                                                                                                                                                                                                                                                       |
| `app/ueberblick/`           | Der [Überblick](#überblick), die Listen der Fristen (`app-fristenliste`), die [Verträge](#verträge), die [regelmäßigen Dokumente](#regelmäßige-dokumente) und die [Käufe](#käufe-und-garantien)                                                                                                                                                                                                                  |
| `app/assistent/`            | Gespräche, Eingabefeld, die Antwort, während sie entsteht, und die Bestätigungskarte (`app-aktionskarte`)                                                                                                                                                                                                                                                                                                        |
| `sprachen/`, `app/sprache/` | [Texte und Sprachen](#texte-und-sprachen)                                                                                                                                                                                                                                                                                                                                                                        |
| `app/rahmen/`               | Menü, Hinweis ohne Heimnetz, Installation als App, neue Version                                                                                                                                                                                                                                                                                                                                                  |

- **Neuer Bereich:** `app/rahmen/bereiche.ts` nennt alle Bereiche des Menüs. Fehlt `laden`, ist der Bereich noch leer und bleibt ausgeblendet. Mit `laden` erscheint er in Menü und Leiste und bekommt seine Adresse, `unterseiten` ergänzt weitere.
- **Bausteine:** Was Tastatur und Vorleseprogramm betrifft, kommt aus `@angular/aria` und `@angular/cdk`, zum Beispiel das Menü oben rechts am Handy. Jede Ansicht beginnt mit `app-seite`, denn nach einem Wechsel springt der Fokus auf deren Überschrift. Ändert sich nur der Teil hinter dem Fragezeichen, bleibt er, wo er ist.
- **Formulare:** `app-formular` sammelt die Werte seiner Felder ein, zeigt den Grund einer Ablehnung und verhindert doppeltes Abschicken.
- **Ohne Anmeldung** zeigt die Oberfläche nur den Zugang. Endet eine Sitzung, erscheint er von selbst, und die Ansicht verschwindet samt Inhalt.
- **Breite:** Ab 800 Pixeln steht das Menü an der Seite, darunter am unteren Rand. Alles muss bei 360 Pixeln bedienbar sein.
- **Richtung:** Manche Sprachen laufen von rechts nach links. Abstände und Ränder heißen deshalb `inline-start` und `inline-end` statt `left` und `right`. Namen, Titel und Pfade stehen in `<bdi>`.
- **Nichts von fremden Servern:** Schriften und Bilder liegen in der Anwendung. `betrieb.sh` prüft Startseite und Stile darauf.
- **Nichts auf dem Gerät:** Der Service Worker (`ngsw-config.json`) speichert nur die Oberfläche. Aufrufe an `/api` gehen an ihm vorbei, und nginx verbietet dem Browser, Antworten aufzuheben. Daten gehören deshalb auch nicht in `localStorage` oder ähnliche Speicher.
- **Zustand in der Adresse:** Frage, Vorfilter, Ordner und Seite der Dokumente stehen hinter dem Fragezeichen. So führt „Zurück“ dorthin, wo man war.
- **Bilder und Dateien aus der API** holt der Browser selbst, ohne `lies()`. Ihre Adressen brauchen `?ngsw-bypass`, sonst nimmt der Service Worker sie an.
- **Ohne Heimnetz** erscheint der Hinweis von selbst, sobald ein Aufruf keine Antwort bekommt. Was mit `lies()` geladen wurde, lädt nach der Rückkehr neu.
- **Als App installieren** lässt der Browser nur über HTTPS oder `localhost` zu. Unter `npm start` ist der Service Worker aus, zum Ausprobieren dient die Fassung in Docker.
- **Logo:** `public/logo.svg` und die Bilder in `public/symbole/` sind vorläufig.

## Texte und Sprachen

Kein sichtbarer oder vorgelesener Text steht im Code. Alle stehen auf Deutsch in `frontend/src/sprachen/de.json`, Übersetzungen daneben. Das Backend schickt und speichert Schlüssel und Werte (`Text`), den Satz bildet die Oberfläche. So wechseln auch ältere Hinweise, Chatantworten der App und Bestätigungskarten die Sprache mit.

**Neuer Text:**

1. In `de.json` eintragen, zum Beispiel `"suche.anzahl": "{anzahl, plural, one {# Dokument} other {# Dokumente}}"`. Das Format ist ICU MessageFormat.
2. Verwenden:
   - in der Oberfläche `t('suche.anzahl', { anzahl })` mit `t = inject(Texte).t`
   - in einem Signal `angabe('suche.anzahl', { anzahl })`, erst die Vorlage macht daraus mit `t(…)` den Satz. Sonst bleibt er nach einem Wechsel in der alten Sprache stehen
   - im Backend `Text.von("suche.anzahl", "anzahl", anzahl)`, der Schlüssel immer als Zeichenkette
3. In vorhandene Übersetzungen eintragen. Bis dahin erscheint dort der deutsche Text.

- **Ganze Sätze:** Nie aus Teilen zusammensetzen, die Reihenfolge ist in jeder Sprache anders. Mitten im Satz ein Link oder ein Feld: `Texte.teile`.
- **Zahlen:** `{n, number}` schreibt 1.200, `{n}` lässt die Zahl, wie sie ist, zum Beispiel für die Nummer eines Dokuments. Zeitpunkte, Tage, Zahlen und Aufzählungen außerhalb von Sätzen bildet `Texte`.
- **Mehrzahl:** `one` gilt in manchen Sprachen auch für 21 oder 0. Steht im Text statt der Zahl ein Wort wie „Ein“, dann mit `=1`.
- **Bleibt deutsch:** Protokolldateien, Ausnahmen, die Ausgabe der Befehle am Gerät, die Seiten zu einem [abgelehnten Zugriff](#zugriff-aus-dem-heimnetz), Anweisungen an das LLM und seine Antworten, Aufträge an den Chat, Ordnernamen und Kategorien. Sätze, die vor V25 gespeichert wurden, bleiben es auch (`allgemein.wortlaut`).
- **Prüfung:** `feste-texte.spec.ts` und `SprachschluesselTest` schlagen fehl, wenn ein Text fest im Code steht oder in `de.json` fehlt, `sprachen.spec.ts`, wenn eine Übersetzung andere Platzhalter hat als das Original oder der Hinweis auf KI fehlt.

**Neue Sprache:**

1. `frontend/src/sprachen/<Kürzel>.json` mit denselben Schlüsseln wie `de.json` anlegen
2. in `SPRACHEN` in `sprachen.ts` eintragen: Kürzel, Name in der eigenen Schreibweise, bei Bedarf `richtung: 'rtl'` und weitere Kürzel (`auch`)

Mehr ist nicht nötig. Auswahl, Hinweis auf KI, Schreibrichtung, `lang` der Seite und die Regeln für Daten und Mehrzahl folgen daraus. Die Datei lädt der Browser erst, wenn jemand die Sprache wählt.

- **Wessen Sprache:** Sie gehört zum Konto (`person.sprache`), gewählt wird sie unter „Mein Konto“. Ohne Wahl und vor der Anmeldung gilt die des Browsers. Wer sie dort umstellt, nimmt sie ins Konto mit, wenn es noch keine hat. Die Auswahl erscheint, sobald es zwei Sprachen gibt.
- **Hinweis auf KI:** `app-ki-hinweis` steht bei der Anmeldung, neben der Auswahl und im Menü, außer auf Deutsch.
- **Schrift:** IBM Plex Sans kann lateinische und kyrillische Schrift. Braucht eine Sprache eine andere, kommt das passende Paket von `@fontsource` in `styles` in `angular.json` und in `--schrift` in `styles.css`. Der Browser lädt sie erst, wenn ein Zeichen daraus vorkommt, und zwar aus dem eigenen Image.
- **Zum Ausprobieren** gibt es zwei erfundene Sprachen in `probesprachen.ts`: `en-XA` ist rund 40 Prozent länger als Deutsch, `ar-XB` läuft von rechts nach links. Sie erscheinen nur, wenn der Browser eine davon als Sprache nennt. `sprachen.test.ts` geht damit durch jede Ansicht. Eine neue Ansicht kommt dort dazu.

## Protokolldateien

In den Protokolldateien der Container stehen keine Dokumentinhalte, keine Fragen und keine Geheimnisse. Das gilt auch für eigene Meldungen: Kennungen und Anzahlen ja, Namen, Texte und Werte nein.

- **Backend:** Ausnahmen erscheinen mit Art und Fundstelle, aber ohne ihre Meldung, denn darin stecken oft Werte. Nur wenn der Start scheitert, bleibt die Meldung stehen.
- **nginx** schreibt Adressen ohne den Teil hinter dem Fragezeichen.
- **PostgreSQL** schreibt keine abgelehnten Befehle.

## Datenbank

Die Struktur entsteht aus den Migrationen in `backend/src/main/resources/db/migration`. Das Backend führt fehlende beim Start aus.

- **Neue Tabellen:** Jedes Issue bringt eine eigene Datei mit der nächsten freien Nummer mit, zum Beispiel `V4__ordner.sql`. Eine übernommene Migration wird nicht mehr geändert, eine Korrektur ist eine neue Migration.
- **Zugriff:** Spring Data JDBC, für die Suche reines SQL. Enums stehen kleingeschrieben in der Tabelle, `VERWALTER` also als `verwalter`.
- **Tests** laufen mit `@Import(Datenbankcontainer.class)` gegen das PostgreSQL-Image aus `deploy/datenbank/Dockerfile`.

Die Anwendung meldet sich mit einer von zwei Rollen an. Welche gilt, legt `Zugriff` fest:

| Aufruf                     | Rolle       | Sieht                                                  |
| -------------------------- | ----------- | ------------------------------------------------------ |
| `Zugriff.alsPerson(id, …)` | `wm_person` | Nur, was die Regeln der Tabelle dieser Person erlauben |
| `Zugriff.alsDienst(…)`     | `wm_dienst` | Alles, für Hintergrundarbeit und die Anmeldung         |
| ohne Angabe                | `wm_person` | Keine geschützten Zeilen                               |

- `Zugriff` steht außen, die Transaktion innen. Ein Wechsel innerhalb einer Transaktion wird abgelehnt.
- Der Zugriff gilt nur im selben Thread. Neue Threads beginnen ohne Person.
- Jede neue Tabelle braucht `enable row level security`, ausdrückliche Rechte (`grant`) für die Rollen und eine Regel (`policy`) für `wm_person`, wenn Personen sie lesen dürfen. Ein Test prüft, dass keine Tabelle ohne Zeilenschutz ist.

## Zugangsdaten

Passwörter und Schlüssel für fremde Dienste speichert nur die Klasse `Zugaenge`. Andere Tabellen merken sich die Id aus `zugang`, nie den Wert.

- **Eingeben:** Der Controller macht aus der Eingabe sofort ein `Geheimnis`. Dessen Wert erscheint weder in `toString` noch in API-Antworten.
- **Anzeigen:** Die Oberfläche erfährt nur, ob etwas hinterlegt ist. Das Eingabefeld bleibt leer und ersetzt den gespeicherten Wert, wenn jemand etwas einträgt.
- **Verwenden:** `Zugaenge.lies` ruft nur der Code auf, der sich beim fremden Dienst anmeldet, und immer in `Zugriff.alsDienst`.
- **Beim Entwickeln** erzeugt `spring-boot:test-run` einen Wegwerf-Schlüssel, in den Tests fehlt er.

## Zugriff aus dem Heimnetz

Wer hineinkommt, entscheidet nginx im Frontend, vor jeder Seite und jedem Aufruf der API. Was Verwalter wissen müssen, steht unter [Wer hineinkommt](#wer-hineinkommt).

- **Regeln:** `frontend/zugriff.sh` schreibt sie beim Start und immer dann neu, wenn sich etwas ändert. Jede Anfrage ist `eigen`, `verdeckt` (Docker hat den Absender ersetzt) oder `fremd`. Fremde bekommen keine Antwort (444), bei den übrigen Ablehnungen steht im Browser, was hilft.
- **Welche Adresse ankommt:** Unter Linux reicht Docker die echte Adresse weiter, bei IPv6 nur, wenn das Netz `heimnetz` selbst IPv6 hat. Sonst nimmt Docker den Umweg über ein eigenes Programm und setzt die Adresse aus seinem Netz ein. Adressen aus den Netzen, in denen das Frontend selbst hängt, gelten deshalb als verdeckt.
- **IPv6:** Der Container `heimnetz-ipv6` liest die Netzdaten des Geräts, ohne selbst ein Netz zu haben, und nennt dem Frontend die öffentlichen `/64`, in denen es steht. Netze mit veralteter Adresse fallen heraus, denn sie können inzwischen jemand anderem gehören.
- **Eigene Namen:** Eine fremde Webseite kann ihren Namen auf das Gerät zeigen lassen und dann im Browser eines Haushaltsmitglieds mit der App sprechen (DNS-Rebinding). Deshalb gelten im Kopf `Host` nur private Adressen, Namen, die im Internet niemand anderes bekommt, und die aus der `.env`. Bei IPv6 gilt jede Adresse, weil dieser Angriff einen Namen braucht.
- **Kopfzeilen:** nginx überschreibt oder entfernt, was ein Gerät selbst über seine Herkunft behauptet, etwa `X-Forwarded-For`.
- **Tippfehler** in der `.env` gelten nicht und halten nichts an. Jedes Netz prüft nginx beim Start einzeln.
- **Übergabe:** Das Frontend zählt Ablehnungen in der Datei `stand` im Volume `zugriff`, `Zugriffssperre` liest sie. Eine Adresse dafür gibt es nicht. Beim Entwickeln fehlt die Datei, und niemand wird abgelehnt.
- **Texte:** Die beiden Seiten zu einer Ablehnung stehen in `nginx.conf` und bleiben deutsch wie die Ausgabe der Befehle am Gerät.
- **Prüfung:** `deploy/pruefung/zugriff.sh` stellt einen erfundenen Rechner mit Adressen aus Heimnetz und Internet neben das Gerät.

## Verbindungen nach außen

Das Backend hat keinen eigenen Weg nach außen. Jede Verbindung geht über den Container `ausgang`, einen kleinen SOCKS5-Proxy (`Ausgangsproxy`), der nur eingestellte Ziele durchlässt. Er steckt im Image des Backends und braucht rund 25 MB Arbeitsspeicher.

- **Neues Ziel:** Das Modul, dem die Einstellung gehört, stellt eine Bean vom Typ `Zielquelle` bereit. Sie nennt Rechner, Port und in einem `Text`, was dorthin fließt. Nach jeder Änderung und nach dem Ende der Transaktion ruft das Modul `Ausgang.aktualisiere()` auf. Das gilt sofort, ohne Neustart, und trennt auch offene Verbindungen zu entfernten Zielen, sobald etwas dorthin gehen soll.
- **Verbinden:** Bibliotheken bekommen `Ausgang.proxy()`. Ohne ihn scheitern sie im Betrieb, beim Entwickeln aber nicht: Dort läuft der Proxy im Backend mit, und der Rechner hat weiterhin selbst Internet. Sicher zeigt es erst `betrieb.sh`.
- **Namen auflösen** kann im Betrieb nur der Ausgang. `Ausgang.lage(…)` sagt, ob ein Rechner im Heimnetz steht.
- **Heimnetz:** Ohne Bestätigung des Verwalters (`ausserhalbErlaubt`) lässt der Ausgang nur private Adressen zu. Er prüft das bei jeder Verbindung und verbindet genau mit der geprüften Adresse, weil ein Name später auf einen anderen Rechner zeigen kann. Weiterleitungen eines Servers auf ein anderes Ziel scheitern.
- **Anzeige:** Ziele, die außerhalb liegen dürfen, erscheinen von selbst unter „Einstellungen“ im Abschnitt „Verbindungen nach außen“.
- **Übergabe:** Das Backend schreibt die Ziele in eine Datei im Volume `ziele`, der Ausgang liest sie bei jeder Verbindung. Er schützt vor Bibliotheken und Servern, die ungefragt andere Ziele ansprechen, nicht vor jemandem, der das Backend selbst übernommen hat.
- **Mailserver:** Jede Person darf ihre Postfächer ohne den Verwalter verbinden, er sieht unter „Verbindungen nach außen“ nur die Server. Mit ihnen spricht der Container `abholer`, und auch er hat kein Internet, siehe [Postfächer](#postfächer). SMTP-Server kommen dazu, sobald jemand das Senden erlaubt.
- **Zwei Ausnahmen:** `modell-laden` lädt das eingebaute Modell am Ausgang vorbei, `websuche` fragt die Suchmaschinen. Beide sehen weder Dokumente noch Datenbank und teilen mit Backend und Modell kein Netz. `websuche` läuft nur mit `COMPOSE_PROFILES=websuche`, das Backend erreicht den Container nur über den Ausgang und nur, wenn der Verwalter ihn eingestellt hat.
- **Anmeldedienst:** Sein Rechner kommt aus der `.env`. Außerhalb des Heimnetzes liegen darf er nur mit `https`, siehe [Anmeldedienst](#anmeldedienst).
- **Wecker:** Er hängt als einziger direkt am Netz des Geräts und sendet nur [Wecksignale](#llm-pc-wecken). Er öffnet keinen Port und sieht weder Dokumente noch Datenbank.
- **Eingebautes Modell:** Backend und Modell teilen ein eigenes Netz ohne Internet. `EingebautesModell` verbindet deshalb direkt.
- **Frontend:** nginx muss im Heimnetz erreichbar sein und lässt sich deshalb nicht ganz abschotten. Es bekommt von außerhalb des Geräts keine Antworten.
- **Keine Telemetrie:** Kein Baustein meldet Nutzungsdaten an seinen Hersteller. Neue Bausteine werden darauf geprüft.

## Dateiablage

Dateien liest und schreibt nur das Modul `ablage`. `Dateiablage.ablage()` liefert die eingestellte Ablage, andere Module kennen nur die Schnittstelle `Ablage` und Pfade vom Typ `Ablagepfad`. Bisher gibt es eine Umsetzung, `OrdnerAblage`, für Ordner, Volumes und eingehängte Freigaben.

- **Nichts wird ersetzt:** `schreibe` und `verschiebe` werfen `FileAlreadyExistsException`, wenn es das Ziel schon gibt, auch wenn mehrere gleichzeitig dasselbe Ziel wollen.
- **Gelöscht wird nur aus dem [Papierkorb](#papierkorb):** `loesche` ruft allein `Dateibewegungen` auf, wenn ein Dokument endgültig verschwindet. Fehlt die Datei schon, ist das kein Fehler.
- **Nach einem Absturz** ist eine Datei beim Wiederholen womöglich schon da. Ob es dieselbe ist, zeigt der Vergleich mit `pruefsumme`. Ein abgebrochenes Verschieben bringt `vollende` zu Ende. Nur dabei fällt etwas weg: ein leerer Platzhalter am Ziel oder die Quelle, wenn ihr Inhalt nachweislich schon am Ziel liegt.
- **Nicht erreichbar ist nicht gelöscht:** Fehlt die Ablage als Ganzes, werfen alle Methoden `AblageNichtErreichbar`. `NoSuchFileException` heißt dagegen, dass die Ablage da ist und die Datei darin fehlt.
- **Nicht in Anfragen warten:** Eine Freigabe ohne Gegenstelle kann einen Zugriff minutenlang anhalten. Was ohne die Datei auskommt, fragt die Ablage nicht.
- **Änderungen bemerken:** `beobachte` meldet Änderungen schnell, aber nicht verlässlich. Sicher ist nur regelmäßiges Auflisten und der Vergleich von Größe und Zeitpunkt.
- **Nur lesen:** `Dateiquelle` ist der Teil von `Ablage`, der nichts ändern kann. `Bestandsordner` und `Quellenordner` liefern nur ihn. Im Bestand schreibt allein `Bestandsumzug`, siehe [Umsortieren](#umsortieren).
- **Neue Art von Ablage:** Ihr Test erbt von `AblageTestsatz` und muss ihn vollständig bestehen.

### Offen und beschränkt

`Archiv` lesen alle auch ohne die App, siehe [Ablage freigeben](#ablage-freigeben). Darin darf deshalb nie etwas Beschränktes liegen, auch kein Name:

- **Eigener Ordner:** `OrdnerAblage` legt alles unter `Archiv/` in den Ordner aus `WUEHLMAUS_ARCHIV`, wenn es einen gibt. Die Pfade in der Datenbank ändern sich dadurch nicht, und außerhalb des Moduls merkt es niemand.
- **Kennzeichen:** Im eigenen Ordner steht in `.wuehlmaus-ablage` die Kennung mit dem Zusatz `archiv`, in der Ablage liegt dazu `.wuehlmaus-archiv-getrennt`. Passt eines nicht zur Einstellung, gilt die ganze Ablage als nicht erreichbar. `Dateiablage` richtet beide ein, `Archivumzug` bringt vorher das bisherige Archiv hinüber.
- **Leere Ordner** verschwinden unter `Archiv` und `Beschränkt` mit ihrer letzten Datei, denn auch ihr Name verrät etwas.
- **Im falschen Bereich** (`Archivierung.IM_FALSCHEN_BEREICH`) bleibt keine Datei, auch keine zurückgelegte. Ist ein Umzug gescheitert, stellt `Bereichsabgleich` ihn jeden Tag um 3:50 Uhr neu ein.
- **Neuer oberster Ordner,** in dem Beschränktes liegen kann: in `Bereiche.NUR_FUER_UNS` aufnehmen, dann darf ihn nur die Kennung des Backends öffnen.

### Dateien verschieben

In der eigenen Ablage verschiebt nur `Dateibewegungen` im Modul `dokumente`. Jede Bewegung steht mit altem und neuem Pfad und der Prüfsumme in der Tabelle `dateibewegung`:

1. **Eintragen:** Die Bewegung wird als `geplant` gespeichert. Ihr Ziel gilt ab jetzt als vergeben.
2. **Ausführen und prüfen:** Die Datei zieht um, danach muss am neuen Ort die erwartete Prüfsumme stehen.
3. **Abschließen:** Zustand `ausgefuehrt`, neuer Pfad in `datei` und der Eintrag `datei_verschoben` im Protokoll entstehen in einer Transaktion.

Bricht das ab, sagt `geplant`, wo die Datei liegen kann: am alten Ort, am neuen oder an beiden. Der wiederholte Auftrag macht mit `setzeFort` dort weiter. `EingangTest` stellt jeden dieser Zustände her, `EingangAbsturzTest` beendet ein Backend mehrmals mitten in der Arbeit.

Zwei Aufträge können dieselbe Datei gleichzeitig bewegen wollen, etwa wenn ein Dokument beschränkt und gleich wieder geöffnet wird. Planen und Abschließen sperren deshalb zuerst die Zeile in `datei`. Wer zu spät kommt, plant nichts und sieht mit einem neuen Auftrag noch einmal nach.

- **Anlass:** `Archivierung.veranlasse(dokument)` nach allem, was den Ort ändert, in derselben Transaktion. Der Auftrag `dokument_ablegen` bestimmt das Ziel erst beim Ausführen. Ein anderer Titel allein benennt die Datei nicht um.
- **Nur die eigene Ablage:** Was im Ordner mit vorhandenen Dokumenten liegt, bleibt dort, bis es jemand [umsortiert](#umsortieren).
- **Zurücknehmen** (`Archivierung.nimmZurueck`) ist selbst eine Bewegung und lässt sich ebenso zurücknehmen. Es geht nur, solange die Datei noch dort liegt, wohin diese Bewegung sie gebracht hat, nicht mit einem beschränkten Dokument in den offenen Bereich oder umgekehrt, und darf jeder, der das Dokument sieht. Danach bleibt die Datei dort, bis das Dokument neu eingeordnet wird. Sein Ordner in der App ändert sich dadurch nicht.
- **Am Ziel liegt schon etwas:** Die Datei bekommt eine Nummer. Beim Zurücklegen bleibt sie dagegen, wo sie ist, und die Bewegung gilt als `gescheitert`.
- **Während des Umzugs** findet `Originale` die Datei an beiden Orten.
- **Duplikate:** Gibt es den Inhalt schon, kommt die Datei nach `Duplikate` (`datei.duplikat`) und gehört zum selben Dokument. Sind alle anderen verschwunden, rückt sie bei der nächsten Einordnung ins Archiv nach.
- **Vermutlich dasselbe:** `Aehnliche` nennt beim Dokument andere mit gleichem Datum, ähnlichem Text und gleichen Zahlen, etwa den Scan zu einem PDF. Das ist nur ein Hinweis, zusammengeführt wird nie etwas. Auf das Datum kommt es an: Gehaltsabrechnungen aus zwei Monaten gleichen sich sonst fast ganz.

### Umsortieren

`Umsortierung` im Modul `dokumente` nimmt Vorschau, Auswahl, Freigabe und Rücknahme entgegen, der Auftrag `bestand_umsortieren` (`Umsortierungslauf`) erledigt die Arbeit in Schüben von 50 Dateien. Ein Durchgang steht in `umsortierung`, jede seiner Dateien mit altem und neuem Ort in `umsortierung_datei`.

- **Freigegeben ist nur, was in der Vorschau stand.** Vor jedem Umzug prüft der Lauf Pfad, Prüfsumme und Ordner noch einmal. Passt etwas nicht mehr, bleibt die Datei, und `grund` sagt, warum. Die Freigabe nennt die Anzahl, die die Person vor sich hat, sonst kommt 412.
- **Zwischen zwei Datenträgern:** `Bestandsumzug` kopiert, vergleicht die Prüfsumme und entfernt erst dann das Original. Die Bewegungen stehen wie alle anderen in `dateibewegung`, mit `von_quelle_id` oder `nach_quelle_id` für die Seite im Bestand. Nach einem Abbruch macht `setzeFort` weiter.
- **Knöpfe und Auftrag:** Es ist immer höchstens ein Auftrag offen. Beide Seiten sperren die Tabelle `umsortierung`, und am Ende jedes Auftrags sieht `machWeiter` nach, was jetzt zu tun ist. Sonst ginge verloren, was jemand währenddessen drückt.
- **Von selbst anhalten:** nach fünf Fehlern hintereinander und wenn einer der Ordner nicht erreichbar ist. Fortsetzen muss es dann ein Mensch.
- **Wer was sieht:** Jede Abfrage prüft, ob der Verwalter das Dokument sehen darf. Was er nicht sieht, fehlt in der Vorschau, in jeder Anzahl und beim Umzug.
- **Prüfen:** `UmsortierungTest` vergleicht den Testbestand Datei für Datei vor und nach allem und stellt jeden Abbruch her. `betrieb.sh` macht dasselbe mit den Containern.

| Adresse unter `/api/umsortierung`            | Zweck                                                                                     |
| -------------------------------------------- | ----------------------------------------------------------------------------------------- |
| `GET`, `POST`, `DELETE`                      | Stand lesen, Vorschau beginnen, Vorschau verwerfen                                        |
| `GET /ordner`, `GET /dateien`                | Die Vorschau, zusammengefasst nach neuem (`nach=NEU`) oder bisherigem Ordner (`nach=ALT`) |
| `PUT /auswahl`                               | Eine Datei oder einen Ordner ausnehmen oder wieder aufnehmen                              |
| `POST /{durchgang}/freigabe`, `…/ruecknahme` | Umziehen und alles zurück                                                                 |
| `POST /anhalten`, `POST /fortsetzen`         | Unterbrechen und weitermachen                                                             |
| `GET /{durchgang}/gebliebene`                | Was nicht umgezogen oder nicht zurückgekommen ist, mit Grund                              |

## Sicherung

Der Auftrag `sicherung_erstellen` ruft `Sicherungslauf` auf. Am Ziel liegt je Schlüssel ein Ordner:

| Datei                        | Inhalt                                                                                          |
| ---------------------------- | ----------------------------------------------------------------------------------------------- |
| `dateien/…`                  | Jeder Inhalt einmal, unter einem Namen, der sich nur mit dem Schlüssel aus der Prüfsumme ergibt |
| `staende/<Zeit>.datenbank`   | Ausgabe von `pg_dump --format=custom`                                                           |
| `staende/<Zeit>.verzeichnis` | Welcher Pfad welchen Inhalt hat. Entsteht zuletzt, ohne diese Datei zählt die Sicherung nicht   |

- **Datenbank und Dateien passen zusammen:** `pg_dump` und die Liste der Dateien sehen denselben Snapshot. Die Dateien folgen danach und dürfen inzwischen umgezogen sein, gesucht wird der Inhalt mit der Prüfsumme aus der Datenbank. Deshalb darf nichts Dateien in der Ablage ersetzen. Fehlt ein Inhalt, nennt ihn das Verzeichnis unter `fehlende`, und es erscheint eine Warnung. Hat ihn während der Sicherung jemand [endgültig gelöscht](#papierkorb), steht er im Verzeichnis, aber ohne Warnung.
- **Verschlüsselung:** `Chiffre`, AES-256-GCM in Stücken von 64 KB. Der Schlüssel entsteht mit HKDF aus der neuesten Zeile des Hauptschlüssels (`Zugaenge.ableitung`). Abgeschnittene, vertauschte oder veränderte Dateien fallen beim Lesen auf. `Sicherungslauf.SCHLUESSELZWECK` und das Format ändern sich nicht mehr, sonst sind vorhandene Sicherungen verloren. Ein neues Format bekommt eine neue `FASSUNG`.
- **Neue Tabellen** sind von selbst dabei, denn gesichert wird die ganze Datenbank. Dateien, die nicht in der Tabelle `datei` stehen, sind es nicht, außer im `Eingang` und Originale von E-Mails (`email.pfad`, `sendung.pfad`).
- **`pg_dump` im Image des Backends** darf nicht älter sein als die Datenbank. Wer die Hauptversion in `deploy/datenbank` anhebt, hebt sie auch in `backend/Dockerfile` an. In den Tests und bei `spring-boot:test-run` läuft das Programm aus dem Container der Datenbank.
- **Zurückspielen:** `Rueckspielbefehl` spielt den Abzug in eine zweite Datenbank ein, prüft sie, kopiert die Dateien und gibt ihr erst zuletzt den Namen der eigentlichen. Bis dahin ist jeder Abbruch folgenlos.
  - Die Rollen stehen in keinem Abzug. Sie entstehen, indem zuerst die leere Datenbank ihre Migrationen bekommt. Diese ist zugleich das Vorbild für `Rechtevergleich`. Ein neuer Schutz, der weder Tabelle, Sicht, Funktion noch Auslöser ist, muss dort dazu.
  - Eine ältere Sicherung kommt mit den Migrationen auf den heutigen Stand, eine neuere lehnt der Befehl ab.
  - Die Zeilenzahlen stehen im Verzeichnis (`zeilen`). In Sicherungen, die vor dem Befehl entstanden sind, fehlen sie.
  - `RueckspielbefehlTest` und `betrieb.sh` spielen eine Sicherung auf ein leeres System zurück und vergleichen alles.
- **Beim Entwickeln:** `WUEHLMAUS_SICHERUNG_ORDNER=/pfad ./mvnw spring-boot:test-run`

## Einlesen

Aus dem Bestandsordner werden Dokumente in zwei Arten von Aufträgen:

1. **`bestand_durchsehen`** geht den Ordner durch und vergleicht Größe und Zeitpunkt mit der Tabelle `datei`. Was neu oder geändert ist, kommt in die Tabelle `fund`, zusammen mit einem Auftrag je Datei.
2. **`datei_aufnehmen`** wartet, bis die Datei 30 Sekunden unverändert ist und nicht halb geschrieben aussieht, bildet die Prüfsumme und legt das Dokument an.

- **Eingang:** `Eingangsueberwachung` sieht alle zehn Sekunden im Ordner `Eingang` nach. Von dort geht es genauso weiter, nur kommt die Datei in Schritt 2 zuerst nach `Intern`, siehe [Dateien verschieben](#dateien-verschieben). Bis zur Einordnung sieht das Dokument nur der Verwalter mit dem ältesten Konto.
- **Quellen:** Jede Zeile in `quelle` ist eine. `Quellen` ist die Funktion dahinter, für die Seite und für den Chat. Ordner unter dem Eingang (`eingangsordner`) übernimmt die `Eingangsueberwachung`. Für jeden eingehängten (`ordner`) startet `Ordnerueberwachung` einen eigenen `Ordnerwaechter`. Hängt eine Freigabe, hält sie so keine andere Quelle auf.
- **Vollständig:** `Vollstaendigkeit` erkennt an PDF, Office-Dateien und Bildern, ob das Ende fehlt. Solche Dateien warten bis zu `wuehlmaus.bestand.unvollstaendig`, gerechnet ab der letzten Änderung (`fund.unveraendert_seit`). Was kein erkennbares Ende hat, etwa Text, gilt nach der Ruhezeit als fertig.
- **Vor der Einordnung** sieht ein Dokument nur die Person, der die Quelle gehört, sonst der Verwalter mit dem ältesten Konto. Es zählt die Quelle, über die es zuerst kam.
- **Anlass:** `Bestandsueberwachung` stellt alle fünf Minuten eine vollständige Durchsicht ein und nach Meldungen des Dateisystems eine für den betroffenen Ordner.
- **Nachts um 2 Uhr** folgt ein Abgleich in beide Richtungen: Dateien, die fehlen, bekommen `vermisst_seit`, ihr Dokument bleibt. Gescheiterte Aufnahmen und Umzüge beginnen von vorn, auch ohne Bestandsordner.
- **Altbestand** ist, was die Durchsicht findet, bis sie den Ordner zum ersten Mal ganz gesehen hat (`quelle.erfasst_am`). Was danach dazukommt oder sich ändert, ist neu und wird in jedem Schritt zuerst bearbeitet. `dokument.altbestand` hält das fest.
- **Nach einem Abbruch** beginnt die Durchsicht von vorn. Was schon in `fund` oder `datei` steht, übergeht sie.
- **Speicher:** Die Durchsicht hält höchstens 500 Dateien gleichzeitig. Neue Schritte dürfen nie alle Dateien in eine Liste laden.
- **Dokumente anlegen** geht nur mit `Dokumentaufnahme.nimmAuf`. Alle Dateien eines Dokuments haben dieselbe Prüfsumme. Ändert sich eine Datei, bekommt ihr Dokument den neuen Inhalt. Liegt der bisherige noch woanders, entsteht ein eigenes Dokument.
- **Nicht erkannt** wird ein neuer Inhalt, wenn Größe und Zeitpunkt gleich bleiben.
- **`mime`** richtet sich nach der Endung, bis das Modul `texte` in den Inhalt gesehen hat.
- **Danach** meldet `nimmAuf` das Ereignis `DateiAufgenommen`, in derselben Transaktion. Darauf reagieren andere Module.
- **Beim Entwickeln:** `WUEHLMAUS_BESTAND_ORDNER=/pfad WUEHLMAUS_QUELLEN_ORDNER=/pfad ./mvnw spring-boot:test-run`

## Hochladen

`Hochladungen` nimmt Dateien aus dem Browser in Stücken von 4 MB an, `Hochladungsaufnahme` macht daraus Dokumente.

| Adresse unter `/api/hochladungen` | Zweck                                                                                                       |
| --------------------------------- | ----------------------------------------------------------------------------------------------------------- |
| `POST`                            | Eine Datei ankündigen. Hat dieselbe Person sie (`kennung`) schon angefangen, steht da, wie viel da ist      |
| `PUT /{id}/inhalt?ab=`            | Ein Stück ab dieser Stelle. Gehört es nicht dorthin, verfällt es, und die Antwort nennt die richtige        |
| `GET /stapel/{stapel}`            | Was aus allem wurde, das die Person zusammen ausgewählt hat, samt Gründen für alles, was nicht geklappt hat |
| `DELETE /stapel/{stapel}`         | Verwerfen, was noch nicht ganz übertragen ist                                                               |

1. **Zwischenlager:** Was noch nicht vollständig ist, liegt unter `.wuehlmaus-zwischenlager` in der Dateiablage, denn `/tmp` belegt im Container den Arbeitsspeicher. In die Sicherung kommt es nicht.
2. **`hochladung_aufnehmen`** beginnt, sobald alles da ist. `Anlagenaufnahme` legt Datei und Dokument an, wie bei [Postfächern](#postfächer). Das Ergebnis je Datei steht in `hochladung_datei`, in derselben Transaktion wie das Dokument. Nach einem Abbruch geht es mit der nächsten weiter.
3. **`hochladungen_aufraeumen`** entfernt täglich, was drei Tage niemand fortgesetzt hat.

- **ZIP-Archive** liest nur `Archivleser`, Eintrag für Eintrag von vorn. Zuerst entpackt er alles ins Leere und zählt mit. Erst wenn das Archiv heil ist und in die Grenzen passt, entstehen Dokumente. Was das Archiv über seine Größe behauptet, zählt nicht.
- **Namen aus dem Browser und aus Archiven** gehen nur durch `Pfadname`. Vom Pfad bleibt der letzte Teil, die Ordner davor dienen nur zum Anzeigen.
- **Grenzen** stehen in `application.yaml` unter `wuehlmaus.hochladen`. Die Größe eines Stücks muss in `client_max_body_size` in `frontend/nginx.conf` passen.
- **Verschwiegen:** Gibt es ein Dokument schon, das die hochladende Person nicht sehen darf, meldet der Stand es trotzdem als neu.
- **Im Browser** überträgt der Dienst `Hochladen` drei Dateien zugleich und läuft beim Wechsel der Ansicht weiter. Endet die Sitzung, hört er auf, damit nichts unter einem anderen Konto ankommt.

## Postfächer

Eine E-Mail kann jeder schicken. Deshalb spricht das Backend nicht selbst mit Mailservern und zerlegt keine Nachrichten:

| Teil                  | Aufgabe                                                                                                                                                     |
| --------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `Postfachabruf`       | Sieht im Backend nach, welches Postfach an der Reihe ist (`postfach.naechster_abruf_am`), höchstens zwei zugleich                                           |
| `Abholung`            | Öffnet für einen Abruf zwei Verbindungen zum Abholer: über eine laufen Auftrag und Ergebnisse, durch die andere reicht sie die Bytes des Mailservers        |
| `Abholer`             | Eigener Container mit demselben Image. Prüft das Zertifikat, meldet sich an, liest und zerlegt. Er teilt nur mit dem Backend ein Netz und merkt sich nichts |
| `Nachrichtenaufnahme` | Macht im Backend aus dem Ergebnis Dokumente, in einer Transaktion je Nachricht                                                                              |

- **Weg nach außen:** Der Abholer hat keinen. Das Backend verbindet über den [Ausgang](#verbindungen-nach-außen) und reicht nur Verschlüsseltes weiter. Es sieht nicht, was darin steht, und der Abholer erreicht nichts als diesen einen Server.
- **Zugangsdaten** bekommt der Abholer für jeden Abruf neu. Gespeichert sind sie nur in `Zugaenge`.
- **Nichts verändern:** Ordner werden mit `EXAMINE` geöffnet, Nachrichten mit `BODY.PEEK` geholt. Beides ändert auch den Lesestatus nicht. Einzige Ausnahme ist die Kopie einer [verschickten E-Mail](#e-mails-verschicken). `PostfaecherTest` und `betrieb.sh` vergleichen das Postfach vor und nach dem Abruf.
- **Nie zweimal:** Je Ordner steht fest, bis zu welcher UID gelesen ist (`postfach_ordner`). Dazu hat jede Nachricht einen Schlüssel (`email.schluessel`), den sie behält, wenn sie in einen anderen Ordner umzieht oder der Server neu zählt.
- **Nichts öffnen:** Anhänge werden nur gespeichert und wie jede Datei gelesen. HTML wird mit jsoup zu Text, das nichts nachlädt.
- **Beleg oder nicht** entscheidet `Belegerkennung` mit festen Regeln: ein Wort wie „Rechnung“ im Betreff und dazu Betrag oder Nummer, oder beides im Text. Ein LLM ist nicht beteiligt. Was keiner ist, steht unter [Übersprungene E-Mails](#übersprungene-e-mails).
- **Original:** Die ganze Nachricht liegt als `.eml` in `Intern/Nachrichten` der Ablage. Herunterladen darf sie nur die Person, der das Postfach gehört.
- **Fehler** stehen als `Fehlerart` beim Postfach. Nach einer abgelehnten Anmeldung wartet die Wühlmaus sechs Stunden, sonst sperrt mancher Anbieter das Konto.
- **Schnelle Wechsel:** Alle Verbindungen auf dem Weg zum Mailserver senden sofort (`TCP_NODELAY`). Ohne das wartet jede Antwort auf eine Bestätigung, und ein großes Postfach dauert ein Vielfaches.
- **Neuer Anbieter:** eine Zeile in `Anbieter`.
- **Beim Entwickeln** läuft der Abholer im Backend mit, solange `wuehlmaus.abholer.adresse` leer ist.

### Ältere E-Mails

Was schon vor dem Verbinden im Postfach lag, kommt in Schüben, von neu nach alt und aus allen Ordnern zugleich. Jeder Abruf liest zuerst das Neue und danach höchstens einen Schub: 200 Nachrichten, 50 MB oder zwei Minuten (`Postfachleser.liesAeltere`).

- **Fortschritt:** `postfach.aeltere_bis` sagt, bis wohin alles gelesen ist. Es zählt, wann der Mailserver eine Nachricht bekam, nicht ihre UID, denn die ändert sich beim Verschieben. Der Stand rückt erst vor, wenn alles bis dahin gespeichert ist. Nach einer Unterbrechung liest der nächste Schub ein Stück doppelt, und `email.schluessel` verhindert Doppeltes. `PostfaecherTest` prüft das mit 10.000 Nachrichten.
- **Zwischendurch verschoben:** Neu in einem Ordner ist auch, was ihm jemand aus noch nicht nachgeholten Ordnern oder dem Papierkorb hinzufügt. So geht nichts verloren.
- **Vorrang:** Während einer Chatfrage wartet das Nachholen. Dokumente daraus sind `altbestand` und kommen in der [Warteschlange](#hintergrundarbeit) nach allen anderen dran.
- **Pause:** Nach einem Schub wartet das Postfach so lange, dass am Tag höchstens `wuehlmaus.abholer.aeltere-je-tag` zusammenkommt. Gmail sperrt den Zugang für bis zu einen Tag, wenn jemand mehr als 2.500 MB lädt.
- **Anhalten** wirkt sofort, auch mitten im Schub (`postfach.aeltere_angehalten`). Neues kommt weiter.
- **Eine Meldung statt vieler:** Diese Dokumente gelten nicht als neu (`dokument_neu.seit` ist `-infinity`) und erinnern nicht an endende Vorschläge. Ist ein Postfach fertig, meldet `NachgeholtePostfaecher` das in einer Zeile.
- **Frist:** Die sieben Tage eines [Vorschlags](#vorschläge) beginnen, wenn das Dokument eingeordnet ist, also mit seinem Schub und nicht beim Verbinden.
- **Von vorn** beginnt das Nachholen nach dem Trennen und neu Verbinden und mit einem anderen Server oder Benutzer.
- **Unlesbar:** Gibt der Mailserver eine Nachricht nicht heraus, steht sie mit dem Grund `UNLESBAR` in der Liste der übersprungenen, und es geht weiter.

### Übersprungene E-Mails

`Werbeerkennung` entscheidet, was übersprungen wird, `Uebersprungene` führt die Liste je Postfach. Der Grund steht in `email.ergebnis`.

1. Was die Person festgelegt hat (`absenderregel`), geht allem vor. Von übersprungenen Absendern holt der Abholer nicht einmal den Inhalt.
2. Dann zählen technische Kennzeichen: `List-Unsubscribe`, `List-Id` und `Precedence`.
3. Zuletzt zählt der Inhalt. Auch Rechnungen tragen oft einen Abmeldelink oder werben am Ende. Weist etwas auf einen Beleg hin, wird die Nachricht deshalb eingelesen. Ein Anhang wird nur übersprungen, wenn etwas nach Werbung klingt und nichts nach einer Unterlage.

- **Keine Testrechnung geht verloren:** `WerbeerkennungTest` schickt alle Dokumente des [Testsatzes](#testdokumente) mit den Kennzeichen eines Newsletters. Wer die Regeln ändert, ergänzt dort Beispiele.
- **Gemerkt** werden Absender, Betreff, Datum und wo die Nachricht liegt, nie der Inhalt. Nach 90 Tagen und beim Trennen löscht die Wühlmaus auch das. Übrig bleibt der Schlüssel.
- **Doch einlesen** setzt `email.wunsch`. Der nächste Abruf beginnt sofort und holt die Nachricht zuerst: von ihrem Fundort oder, wenn sie dort nicht mehr liegt, über ihre Message-ID aus einem anderen Ordner, auch aus dem Papierkorb. Wie weit ein Ordner gelesen ist, ändert das nicht.
- **Wer was sieht:** Liste und Absender sieht nur die Person, der das Postfach gehört, auch wenn alle die Dokumente daraus sehen.

| Adresse unter `/api/postfaecher/{id}`  | Zweck                                                  |
| -------------------------------------- | ------------------------------------------------------ |
| `GET /uebersprungen`                   | Die Liste, mit `vor` ältere                            |
| `POST /uebersprungen/{email}/einlesen` | Eine Nachricht doch einlesen                           |
| `GET /absender`, `PUT /absender`       | Gemerkte Absender, einen zulassen oder überspringen    |
| `PUT /aeltere`                         | Das Nachholen älterer E-Mails anhalten oder fortsetzen |
| `DELETE /absender/{regel}`             | Für diesen Absender entscheidet wieder die Wühlmaus    |

## E-Mails verschicken

**Nichts geht hinaus, was nicht jemand einzeln angesehen und bestätigt hat.** Das gilt für jede Funktion, die etwas verschickt. Alle benutzen deshalb das Modul `versand`, eine Sammel- oder Dauerfreigabe gibt es nicht.

1. **Karte** (`Versandkarten`, Tabelle `versandkarte`): Postfach, genau ein Empfänger, Betreff, Text und Anhänge, so wie sie hinausgehen. Beim Speichern entstehen auch die Warnungen: andere Adresse als die, von der die beantwortete E-Mail kam, unbekannter Empfänger, bei einer Antwort ein anderer Betreff und Sätze, die nicht aus dem Auftrag stammen, beschränkter Anhang, ein gespeicherter Wert wie eine IBAN im Text.
2. **Bestätigung** (`Bestaetigung`): Die App schickt den Prüfwert der Karte mit, die zu sehen war. Anhänge und Warnungen werden dabei noch einmal geprüft. Ist etwas anders als auf der Karte, gibt es keine Sendung, und die Person sieht die Karte neu.
3. **Sendung** (`Zustellung`, Tabelle `sendung`): übergibt die Nachricht dem Mailserver und sorgt für die Kopie unter „Gesendet“.

- **Die Datenbank hält die Regel ein, nicht der Code darüber:** Eine Zeile in `sendung` entsteht nur mit `bestaetige_versand()`. Aufrufen darf das nur die Rolle der angemeldeten Person, nie die des Dienstes. Die Funktion prüft, ob ihr das Postfach gehört, ob es senden darf und ob der Prüfwert zur Karte passt. Danach lassen Auslöser an Karte und Anhängen keine Änderung mehr zu.
- **Nie zweimal:** Vor dem Punkt, mit dem der Mailserver eine Nachricht annimmt, fragt der Abholer beim Backend nach. Das vermerkt erst `uebergabe_am` und erlaubt es dann. Bricht es vorher ab, ging sicher nichts hinaus, und die Karte ist wieder offen. Bricht es danach ohne Antwort ab, ist die Sendung `unklar`. Dann sieht die Wühlmaus im Postfach nach der Message-ID, sie schickt nie von selbst noch einmal. `VersandTest` bricht an jeder Stelle ab.
- **Kopie:** Sie liegt als `.eml` unter `Intern/Verschickt` in der Ablage und steht beim Dokument, zu sehen nur für die Person, die sie verschickt hat. Ins Postfach legt `Gesendetes` sie nur, wenn sie dort noch fehlt. Gmail macht das selbst.
- **Erlauben:** Ab Werk darf kein Postfach senden (`postfach.senden_erlaubt`). Beim Einschalten meldet sich die Wühlmaus erst beim SMTP-Server an. Das hinterlegte Passwort geht nur an den Anbieter und den IMAP-Server. Für jeden anderen Server gibt es die Person noch einmal ein.
- **Eine Bestätigung gilt eine Stunde.** War die Wühlmaus so lange aus, muss die Person noch einmal bestätigen. Nach dem Zurückspielen einer Sicherung ist unklar, was seitdem hinausging, deshalb wird dann nichts Wartendes verschickt.
- **Fassungen als Anhang:** Ein Anhang ist das Original oder eine ausgefüllte Fassung (`versandanhang.fassung_id`). Fehlt die Fassung inzwischen, fehlt der Anhang, er wird nie zum leeren Original.
- **Andere Module** warnen auf der Karte mit einer `Anhangpruefung` und erfahren mit `Versandfolge`, was sicher hinausging. So machen es [Formular verschicken](#formular-verschicken) und [Schreiben](#schreiben).
- **Neue Funktion, die etwas verschickt:** eine Karte anlegen und zu `/versand/{id}` führen. Den Rest macht dieses Modul.

| Adresse unter `/api`                 | Zweck                                                        |
| ------------------------------------ | ------------------------------------------------------------ |
| `PUT /postfaecher/{id}/senden`       | Senden erlauben oder verbieten                               |
| `GET /versand`, `POST /versand`      | Eigene E-Mails, eine Karte anlegen                           |
| `GET`, `PUT`, `DELETE /versand/{id}` | Karte ansehen, ändern, verwerfen                             |
| `POST /versand/{id}/bestaetigung`    | Mit dem Prüfwert bestätigen. Nur damit geht etwas hinaus     |
| `POST /versand/{id}/suche`           | Gleich im Postfach nach der Nachricht oder ihrer Kopie sehen |
| `GET /versand/{id}/datei`            | Die verschickte Nachricht herunterladen                      |
| `GET /dokumente/{nummer}/versand`    | Womit die Person dieses Dokument verschickt hat              |

## E-Mails beantworten

„Antworten“ steht beim Dokument an der E-Mail, mit der es kam. Im Chat genügt „Antworte der Versicherung, dass die Unterlagen nächste Woche kommen“ (`EmailBeantworten`). Beides führt zu `/versand/antwort`. Dort entsteht der Entwurf, danach geht es weiter wie bei jeder anderen [E-Mail](#e-mails-verschicken).

- **Worauf sich antworten lässt,** entscheidet `Posteingang`: eigene eingelesene E-Mails, solange ihr Postfach verbunden ist. Übersprungene muss die Person vorher „doch einlesen“. Hinaus geht die Antwort nur aus dem Postfach, in dem die E-Mail ankam, das prüft `Versandkarten`.
- **Im richtigen Verlauf** landet sie durch die Kopfzeilen `In-Reply-To` und `References` und den Betreff (`Antwortbetreff`). Message-ID, Verweise, `Reply-To` und die ersten 20.000 Zeichen Text liest der Abholer. Sie stehen in `email_inhalt`, zu sehen nur für die Person, der das Postfach gehört, und verschwinden mit der Originalnachricht. In E-Mails, die vor V58 kamen, fehlt der Text.
- **Den Entwurf** schreibt das eingestellte LLM (`Antwortentwurf`), nie das Ersatzmodell. Er entsteht im Hintergrund und nur im Arbeitsspeicher, je Person einer. Das LLM liefert einzelne Sätze, Anrede und Gruß ergänzt die App. Ohne LLM schreibt die Person selbst, ohne Sendeerlaubnis kopiert sie den Text.
- **Was in der E-Mail steht, kann das LLM zu Zusagen verleiten.** Verhindern lässt sich das nicht sicher, deshalb vergleicht `Entwurfspruefung` jeden Satz mit dem Auftrag, ohne LLM. Enthält er ein Wort oder eine Zahl mehr, steht er unter „Das steht nicht in deinem Auftrag“, mit seiner Herkunft. Auf der Versandkarte wird daraus eine Warnung, solange der Satz unverändert im Text steht. Sie meldet lieber zu viel. Vertauschte Rollen („ich zahle“ statt „Sie zahlen“) erkennt sie nicht.
- **Nummern aus Dokumenten** bekommt das LLM nur, wenn die Person sie im Auftrag nennt („meine IBAN“), nie weil die E-Mail danach fragt. Kundennummern und Ähnliches kommen nur aus Dokumenten desselben Absenders. Bei der eigenen IBAN, Steuernummer und Ähnlichem gilt [dieselbe Regel wie in Formularen](#welcher-wert-gilt), ihr Hinweis steht beim Entwurf. Gibt es sonst mehrere Werte, trägt die Person ihn selbst ein.
- **Der Auftrag aus dem Chat** steht nicht in der Adresse der Seite, sonst läge er im Verlauf des Browsers und im Protokoll des Servers.

| Adresse unter `/api`        | Zweck                                               |
| --------------------------- | --------------------------------------------------- |
| `GET /emails/{id}/antwort`  | Was für die Antwort feststeht und die E-Mail selbst |
| `POST /emails/{id}/entwurf` | Einen Entwurf beginnen, wartet nicht darauf         |
| `GET /emails/{id}/entwurf`  | Sein Stand, am Ende samt der ergänzten Sätze        |

## Text gewinnen

Nach jeder Aufnahme stellt das Modul `texte` den Auftrag `text_gewinnen` ein, wenn der Inhalt des Dokuments noch nicht gelesen ist. PDF-Dateien liest es mit PDFBox, alles andere mit Apache Tika. Das Format bestimmt der Inhalt, die Endung hilft nur im Zweifel.

| Tabelle       | Inhalt                                                              |
| ------------- | ------------------------------------------------------------------- |
| `textstand`   | Ergebnis des letzten Lesens und die Prüfsumme des gelesenen Inhalts |
| `seite`       | Text je Seite und wie er gewonnen wurde                             |
| `vorschau`    | Erste Seite als JPEG, bei PDF und Bildern                           |
| `kontoexport` | Die Zeilen eines [Kontoexports](#kontobewegungen)                   |
| `erechnung`   | Was eine [E-Rechnung](#e-rechnungen) in ihren Daten sagt            |

- **Unlesbar ist ein Ergebnis, kein Fehler:** Dateien mit Passwort, beschädigte, zu große und solche ohne Text stehen mit ihrem Grund in `textstand.ergebnis`. Der Auftrag gilt als fertig. `gescheitert` heißt dagegen, dass sich die Datei nicht holen ließ.
- **`unvollstaendig`** heißt: Es gibt Text, aber eine Grenze war erreicht, oder ein Anhang ließ sich nicht lesen.
- **`textebene_scan`** heißt: Der Text liegt unsichtbar über einem Bild. Ein anderes Programm hat ihn abgelesen, er kann also falsch sein.
- **Seiten ohne `gewinnung`** sind Bilder, die noch auf die [Texterkennung](#text-von-scans-und-fotos) warten: Fotos, Scans und PDF-Seiten, deren Text nicht zu gebrauchen ist. Das entscheidet `Seitenurteil`, im Zweifel für die Texterkennung.
- **Was eine Seite ist:** bei PDF und TIFF die Seite, sonst eine Folie oder ein Tabellenblatt. Word speichert keine festen Seiten, dort steht alles auf der ersten. Jeder Anhang beginnt am Ende auf einer neuen, mit seinem Namen in der ersten Zeile.
- **Eigener Prozess:** Gelesen wird im `Leseprogramm`, das `Leseprozesse` startet, mit höchstens 512 MB Heap und ohne die Umgebung des Backends. Füllt eine Datei den Speicher oder dauert sie länger als 5 Minuten, endet nur dieser Prozess. Es laufen höchstens so viele wie Aufträge gleichzeitig, und ohne Arbeit enden sie nach einer Minute.
- **Grenzen:** 200 MB je Datei, 10 Millionen Zeichen, 5.000 Seiten, Anhänge bis zur dritten Ebene und höchstens 200. Während des Lesens liegt eine Kopie der Datei in `/tmp`, im Container also im Arbeitsspeicher.
- **Nichts wird ausgeführt:** Makros und Skripte sind für beide Bibliotheken nur Daten.
- **Neues Format:** das passende Modul von Tika in die `pom.xml` und eine Testdatei nach `backend/src/test/resources/dokumente`. Ihr Inhalt ist erfunden.

### Text von Scans und Fotos

Hat ein Dokument Seiten, die nur ein Bild sind, folgt der Auftrag `text_erkennen` (`Scanlesung`). Er liest im selben eigenen Prozess Seite für Seite:

1. `Seitenbild` holt die Seite als Bild in Graustufen, so wie ein Betrachter sie zeigt.
2. `Bildvorbereitung` und `Schriftbild` machen das Papier überall weiß, verstärken blasse Schrift, entfernen Flecken, Streifen und dunkle Ränder und richten die Zeilen waagerecht aus.
3. `Tesseract` bestimmt, wo oben ist, und liest die Wörter. Es steckt hinter der Schnittstelle `Texterkennung` und lässt sich dort austauschen.
4. `Seitenerkennung` macht daraus Text. Ist die Güte schlecht, probiert sie auch die anderen Drehungen.

| Spalte in `seite` | Inhalt                                                                                          |
| ----------------- | ----------------------------------------------------------------------------------------------- |
| `guete`           | Wie sicher der Text stimmt, von 0 bis 100. Leer, wenn nichts auf der Seite ist                  |
| `unsicher`        | Die Güte liegt unter 88. Dann ist oft mehr als jedes zwanzigste Wort falsch                     |
| `drehung`         | So viel Grad im Uhrzeigersinn ist die Seite zu drehen, damit die Schrift aufrecht steht         |
| `woerter`         | Je Wort eine Liste: Anfang und Ende in `text`, dann links, oben, rechts, unten, dann seine Güte |

- **`woerter` gibt es auch bei PDF mit Text,** dort ist die Güte immer 100.
- **Lage der Wörter:** in Zehntausendsteln der Breite und Höhe der Seite, nachdem sie um `drehung` gedreht ist. Bei Fotos gilt sie nach der Drehung aus EXIF, die ein Browser von selbst anwendet.
- **Lange Dokumente:** Nach 3 Minuten speichert der Auftrag, was er hat, und stellt den Rest neu ein.
- **Bricht eine Seite zweimal ab,** gilt sie als unlesbar, mit Güte 0. Die übrigen gehen weiter.
- **Kein Text:** Bei einer Güte unter 30 wird nichts gespeichert, etwa bei einem Landschaftsfoto. Handschrift wird nicht erkannt.
- **HEIC und JPEG 2000** wandelt `Umwandler` mit kleinen Programmen aus dem Image um. Danach lesen sie auch `ImageIO` und PDFBox.
- **Ergebnis messen:** `TestsatzErkennungTest` prüft alle Scans und Fotos des Testsatzes. Die Bewertung steht in [messungen/texterkennung.md](messungen/texterkennung.md). Wer etwas an der Vorbereitung ändert, misst neu und passt sie an.

### E-Rechnungen

XRechnung und ZUGFeRD enthalten ihre Angaben als Daten. Die übernimmt die Wühlmaus, statt sie vom Bild oder mit dem LLM abzulesen:

1. `ERechnungLeser` erkennt eine Rechnung an der Wurzel des XML, egal wie die Datei heißt. Bei PDF sucht er in den Anhängen. `UblRechnung` und `CiiRechnung` lesen die beiden Sprachen, die es dafür gibt, und machen daraus denselben `Rechnungsinhalt`. `CiiRechnung` liest auch ZUGFeRD 1.
2. `Rechnungsansicht` schreibt daraus einen Text zum Lesen. Er ist bei XML die einzige Seite, bei PDF folgt er auf die sichtbaren. So finden ihn auch Suche und LLM, und jede Angabe hat ihre Fundstelle.
3. Die Tabelle `erechnung` hält fest, welche Seite das ist und wo darin welche Angabe steht. `ERechnungen` liest sie.

- **Fakten:** `Rechnungsfakten` übernimmt die Angaben in die [Fakten](#fakten). Die lesbare Ansicht bekommt das LLM dafür nicht. Eine reine XML-Rechnung braucht also keines, bei PDF liest es die sichtbaren Seiten und ergänzt nur, was die Daten nicht nennen.
- **Einordnung:** Art, Absender und Datum kommen aus den Daten, egal was das LLM sagt. Ordner, Besitzer und Titel bestimmt es wie sonst.
- **Wem eine Nummer gehört:** Konto und Steuernummern des Ausstellers sind fremd, außer der Aussteller ist mit ganzem Namen eine Person mit Konto. Wird abgebucht, gehört das belastete Konto dem Empfänger, wenn das genau eine Person ist.
- **Widersprüche:** `Rechnungsvergleich` vergleicht Rechnungsnummer, Beträge, Tage und IBAN mit dem Text der sichtbaren Seiten, jedes Mal neu, wenn jemand das Dokument öffnet. Er vergleicht nur Text aus der Datei, nie vom Bild abgelesenen. Tage und Konten widersprechen sich nur, wenn auf den Seiten ausdrücklich andere stehen.
- **Fremdes XML:** `XmlKnoten` lehnt jede Datei mit `DOCTYPE` ab und folgt keinem Verweis nach außen. Solche Dateien gelten nicht als E-Rechnung, ihr Text wird trotzdem gelesen. Adressen in der Rechnung erscheinen nur als Text.
- **Anlagen,** die in den Daten selbst stecken, nennt die Ansicht mit Namen. Gelesen werden sie nicht, das Dokument gilt deshalb als `unvollstaendig`.
- **Schon eingelesene Dokumente:** `V41__erechnung.sql` lässt XML-Dateien neu lesen, PDF-Dateien nicht. Deren Daten kommen erst dazu, wenn sich die Datei ändert.
- **Neue Angabe:** in `Rechnungsinhalt`, beiden Sprachen und `Rechnungsansicht`. Soll sie auch Fakt werden, braucht sie ein `ERechnung.Feld`. Vorhandene Felder behalten ihren Namen, denn er steht in der Datenbank.
- **Testen:** `ERechnungLeserTest` vergleicht jede Angabe aus dem XML mit der Ansicht. Woher die Beispiele stammen, steht in `backend/src/test/resources/erechnung/HERKUNFT.txt`. Weitere, die nicht ins Repository dürfen, prüft `WUEHLMAUS_TEST_ERECHNUNGEN=/pfad/zum/ordner ./mvnw test -Dtest=ERechnungLeserTest,RechnungsvergleichTest`. Brauchbar sind die Beispiele von [FeRD](https://www.ferd-net.de/) und der [KoSIT](https://github.com/itplr-kosit/xrechnung-testsuite).

### Stand des Einlesens

`Einlesestand` im Modul `einlesen` zählt, was gelesen ist, wartet oder gescheitert ist, und nennt zu allem Gescheiterten den Grund. Beides kommt aus der Datenbankfunktion `einlesestand` (`V15__einlesestand.sql`). Dort steht jedes Dokument in genau einem Zustand, dazu jede Datei, die noch kein Dokument ist.

| Zustand       | Heißt                                                                                                   |
| ------------- | ------------------------------------------------------------------------------------------------------- |
| `gelesen`     | Der jetzige Inhalt ist gelesen und enthält Text                                                         |
| `wartend`     | Noch aufzunehmen, zu lesen oder vom Bild abzulesen                                                      |
| `gescheitert` | Kein Text, oder ein Auftrag dazu ist nach allen Versuchen gescheitert, oder die Datei verschwand vorher |
| `von_hand`    | Wie `gescheitert`, aber jemand hat Titel und Kategorie angegeben                                        |

- **Unlesbare stehen nur dort:** `dokument.unlesbar` heißt, dass das Lesen gar keinen Text ergab. Solche Dokumente fehlen in der Liste der Dokumente, bis `Dokumente.ergaenze` Titel und Kategorie bekommt. Über ihre Nummer sind sie immer zu öffnen.
- **Rechte:** Die Funktion umgeht den Zeilenschutz, weil Personen weder `fund` noch `auftrag` lesen dürfen, und prüft selbst. Dateien ohne Dokument sieht nur der Verwalter, der das Dokument bekäme.
- **Erneut versuchen** verwirft den Stand und beginnt von vorn, vor allem, was von selbst läuft. Das darf jeder, der das Dokument sieht. Dasselbe gilt für Titel und Kategorie.
- **Kategorien** stehen in der Tabelle `kategorie`. Vorgegebene sehen alle, selbst vergebene nur, wer ein Dokument damit sehen darf.
- **Live:** Die Oberfläche fragt alle fünf Sekunden nach, solange etwas wartet, sonst alle zwanzig. Im Hintergrund ruht das. Bei 100.000 Dokumenten dauert eine Antwort rund 0,6 Sekunden.
- **Neuer Grund:** in die Funktion, in `Einlesestand.Grund` und in `GRUENDE` in `frontend/src/app/dokumente/einlesen.ts`, sein Satz in `de.json`.

### Seiten ansehen

Der Browser bekommt nie die Datei selbst zu sehen, sondern Seiten als JPEG, die der eigene Prozess zeichnet (`Seitenansicht`). So sehen PDF, Scans, HEIC und TIFF überall gleich aus, und nichts aus einer fremden Datei läuft im Browser.

| Adresse unter `/api/dokumente/{nummer}` | Antwort                                                                                                                                    |
| --------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| `/inhalt`                               | Ergebnis des Lesens, Zahl der Seiten, ob es Bilder davon gibt und auf welcher Seite Rechnungsdaten stehen                                  |
| `/vorschau`                             | Erste Seite in klein                                                                                                                       |
| `/seiten/{nr}`                          | Text und Lage der Wörter                                                                                                                   |
| `/seiten/{nr}/bild`                     | Die Seite als JPEG, aufrecht gedreht. Es werden höchstens zwei gleichzeitig gezeichnet, weitere warten bis zu einer Minute, dann kommt 503 |
| `/widersprueche`                        | Was in einer [E-Rechnung](#e-rechnungen) anders in den Daten steht als auf ihren Seiten                                                    |
| `/datei`                                | Das Original, immer als Download                                                                                                           |

- **Text auf dem Bild:** Der Betrachter legt jedes Wort unsichtbar an seine Lage aus `seite.woerter`. So lässt sich Text auswählen, kopieren und markieren, auch auf Scans.
- **An einer Stelle öffnen:** `/dokumente/7?frage=…` springt zur besten Fundstelle, `/dokumente/7?seite=2&stelle=120-134` zu diesen Zeichen im Text der Seite.
- **Ohne Bild** bleiben Office-Dateien, E-Mails und Textdateien. Von ihnen zeigt der Betrachter den Text.
- **Rechnungsdaten** haben eine eigene Seite ohne Bild, auch in einer PDF-Datei. `app-rechnungsansicht` zerlegt ihren Text wieder in Abschnitte und Angaben. Ändert sich die Form in `Rechnungsansicht.java`, muss sie mitgehen.

## Suchindex

Hat ein Dokument neuen Text, meldet das Modul `texte` das Ereignis `TextGelesen`. Das Modul `suche` macht daraus Zeilen der Tabelle `abschnitt`:

1. **`abschnitte_bilden`** teilt jede Seite in Abschnitte (`Zerlegung`): höchstens 1.200 Zeichen, bis zu 200 davon auch im nächsten. Ein Abschnitt ist ein unverändertes Stück aus `seite.text` und reicht nie über eine Seite hinaus. Der Volltext entsteht dabei von selbst.
2. **`suchindex_ergaenzen`** berechnet die Vektoren mit dem eingebauten Modell, einen nach dem anderen, neue Dokumente vor dem Altbestand und jeweils zuerst den Anfang aller Dokumente. Nach 3 Minuten kommt andere Arbeit an die Reihe.

- **Was fehlt, steht in der Tabelle:** Ist `vektor_modell` leer oder ein anderer Name als der des laufenden Modells, ist der Vektor noch zu berechnen. `Modellwaechter` sieht alle 30 Sekunden nach. Deshalb scheitert nichts, solange das Modell nicht bereit ist.
- **Neu gelesene Seiten** verlieren ihre Abschnitte von selbst, dafür sorgt der Fremdschlüssel auf `seite`.
- **Ohne Vektor, aber mit Modellname** steht ein Abschnitt da, den das Modell zweimal abgelehnt hat. Der Volltext findet ihn trotzdem.
- **Anderes Modell:** In `deploy/compose.yaml` Dateiname, Adresse, Prüfsumme und `--alias` ändern. Der Index baut sich danach im Hintergrund neu auf, bis dahin findet die Suche nach Bedeutung weniger. Liefert das Modell nicht 1.024 Werte, braucht es eine neue Spalte, und bis dahin gilt es als nicht bereit.
- **Beim Entwickeln** fehlt das Modell, es gibt dann nur den Volltext. Mit einem eigenen llama.cpp: `llama-server --model bge-m3-q8_0.gguf --alias bge-m3-q8_0 --embeddings --pooling cls --ubatch-size 2048 --port 8090`, dann `WUEHLMAUS_EINGEBAUTES_MODELL_ADRESSE=http://localhost:8090/v1 ./mvnw spring-boot:test-run`.

## Suche

`Suche.suche` findet Dokumente zu einer Frage oder zu Stichwörtern, von außen über `GET /api/suche`. Dahinter stehen zwei Funktionen in der Datenbank (`V13__suche.sql`):

| Funktion          | Findet                                                              | Stark bei      |
| ----------------- | ------------------------------------------------------------------- | -------------- |
| `suche_wortlaut`  | Abschnitte mit möglichst vielen Wörtern der Frage, in jeder Beugung | Nummern, Namen |
| `suche_bedeutung` | Abschnitte, deren Vektor dem der Frage ähnlich ist                  | Umschreibungen |

- **Rangfolge:** Punkte eines Abschnitts sind die Ähnlichkeit (1 heißt gleich) plus 0,3 mal der Anteil der Wörter, die darin stehen. Ein Dokument zählt so viel wie sein bester Abschnitt. Es kommen höchstens 20 Dokumente mit je drei Stellen.
- **Treffer gibt es fast immer,** denn irgendein Vektor ist immer der ähnlichste. Ob die Antwort darin steht, sagt die Suche nicht.
- **Nur Passendes** liefert `Suche.passende`: Abschnitte, deren Ähnlichkeit mindestens 0,5 ist oder in denen alle Wörter der Frage stehen. Damit bleiben Plauderei und Grüße ohne Treffer. Passen Jahr, Absender oder Kategorie zur Frage, stehen bis zu drei solche Dokumente vorn. Andere fallen deshalb nicht weg.
- **Fundstellen:** `Suche.fundstellen` (`GET /api/suche/{nummer}`) nennt bis zu drei Stellen in einem Dokument. `marken` sind die Wörter der Frage, in jeder Beugung. Passt nur die Bedeutung, fehlen sie, und der Betrachter hebt die ganze Stelle blasser hervor.
- **Rechte:** Beide Funktionen umgehen den Zeilenschutz, weil er den Index für den Volltext abschaltet. Sie prüfen selbst, und zwar für die Person der Verbindung. Dokumente lesen sie nur über `suchbare_dokumente`, dort stehen auch die Filter. Neue Bedingungen, etwa für den Papierkorb, gehören dorthin.
- **Filter:** Besitzer, Jahr, Art, Kategorie und Absender, jeweils mehrere Werte (`V19__suchauftrag.sql`). Jahr, Art und Absender bekommt ein Dokument erst mit der [Einordnung](#einordnung), bis dahin finden diese Filter es nicht. `dokument.jahr` ist das Jahr, dem es zugeordnet ist, beim Steuerbescheid für 2023 also 2023.
- **Enger Filter:** Bleiben höchstens 5.000 Abschnitte übrig, vergleicht `suche_bedeutung` alle. Sonst sucht sie im Vektorindex schrittweise weiter (`hnsw.iterative_scan`), bis genug Treffer den Filter überstehen.
- **Ohne eingebautes Modell,** oder wenn es nicht in fünf Sekunden rechnet, zählt nur der Wortlaut. Im Ergebnis steht dann `nurWortlaut`.
- **Messen:** `SuchgueteTest` prüft jeden Pull Request mit dem Testsatz, `VieleDokumenteTest` mit 20.000 Dokumenten. Die Bewertung steht in [messungen/suche.md](messungen/suche.md).
- **Testvektoren:** `SuchgueteTest` braucht das Modell nicht, seine Vektoren sind aufgezeichnet. Ändern sich Testdokumente, Fragen, die Zerlegung oder das Modell, zeichnet dieser Befehl sie neu auf, mit einem eigenen llama.cpp wie oben: `WUEHLMAUS_TEST_EINGEBAUTES_MODELL=http://localhost:8090/v1 ./mvnw test -Dtest=TestvektorenSchreiben`

## Einordnung

Sobald ein Dokument gelesen ist, stellt das Modul `einordnung` den Auftrag `dokument_einordnen` ein. Bei Scans reicht dafür der Text der ersten zehn Seiten. Ohne Zutun entstehen Art, Absender, Datum, Titel, Besitzer und Ordner:

1. **`Auszug`** wählt den Text aus: bei kurzen Dokumenten alles, sonst bis zu 6.000 Zeichen, also den Anfang und danach nur Überschriften. Zeilen, die sich an eine KI wenden, fallen weg.
2. **`Anfrage`** stellt dem LLM eine einzige Frage mit festem Schema, notfalls dem [Ersatzmodell](#wenn-das-llm-fehlt). Zur Wahl stehen nur vorhandene Arten, Kategorien und die Namen der Konten. Dateiname, Ordner und Quelle erfährt es nicht.
3. **`Pruefung`** übernimmt nur, was die Regeln zulassen, und macht daraus einen `Vorschlag`.
4. **`Zuordnungen.ordneZu`** im Modul `dokumente` speichert ihn und findet den Ordner nach dem [Schema](#ordner-und-dateinamen). Danach zieht die Datei um, siehe [Dateien verschieben](#dateien-verschieben).

| Angabe          | Regel                                                                                                                                                                 |
| --------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Besitzer        | Nur eine Person, die im Text steht. Richtet er sich an mehrere zusammen („Jonas und Mira Beispiel“), gehört das Dokument allen. Steht niemand mit Konto darin, ebenso |
| Kategorie       | Nur eine vorhandene, sonst `Sonstiges`                                                                                                                                |
| Datum           | Muss im Text stehen, nicht weiter als 31 Tage in der Zukunft. Steht nur sein Jahr da, gilt es als unsicher                                                            |
| Absender, Titel | Mindestens die Hälfte der Wörter muss im Text stehen, Zahlen im Titel alle. Sonst bleibt der Absender leer und der Titel der alte                                     |

- **Quelle geht vor:** Ist für die Quelle ein Besitzer festgelegt, gilt er, egal was LLM, Regeln und ähnliche Dokumente sagen (`Grundart.QUELLE`).
- **Immer ein Ziel:** Auch unsichere Dokumente werden eingeordnet. `zuordnung` hält `unsicher`, die Gründe (`Grundart`) und `teilweise_gelesen` fest, `zuordnung_alternative` die anderen möglichen Orte. Danach ist die Einordnung eine Woche lang ein [Vorschlag](#vorschläge).
- **Im Zweifel beschränkt:** Kommt auch eine Alternative infrage und ist nur ihr Ordner beschränkt, gewinnt sie.
- **Regeln gehen vor:** Gibt es zu Absender und Art eine [gelernte Regel](#gelernte-regeln), zählt sie mehr als das LLM und ähnliche Dokumente. Wohin diese es gelegt hätten, bleibt als Alternative stehen.
- **Ähnliche Dokumente:** Liegen die ähnlichsten, die ein Mensch bestätigt hat (`zuordnung.zustand` ist `bestaetigt` oder `geaendert`), alle am selben Ort, zählt das mehr als die Antwort des LLM. Einzeln beschränkte zählen nicht mit, sonst verriete die Einordnung, dass es sie gibt. Von selbst angenommene zählen auch nicht, denn niemand hat sie angesehen.
- **Was ein Mensch angibt, bleibt:** ein bestätigter Ort, ein geänderter Titel (`dokument.titel_von_hand`) und eine nachgetragene Kategorie.
- **Unbrauchbare Antwort:** Nach dem zweiten Versuch kommt das Dokument ohne Hilfe des LLM nach `Sonstiges` und gilt als unsicher.
- **Ohne Text** bleibt ein Dokument ohne Ordner und seine Datei in `Intern`, auch wenn jemand Titel und Kategorie nachgetragen hat.
- **Bösartiger Text:** Was in einem Dokument steht, kann es höchstens an einen Ort bringen, der ohnehin erlaubt ist: im Schema, in einer vorhandenen Kategorie und bei einer Person, die im übrigen Text genannt ist. Das setzen `Pruefung` und `Zuordnungen` durch, egal was das LLM antwortet. Zwischen diesen Orten kann geschickter Text noch lenken, denn `Auszug` erkennt nicht jeden Versuch. Mehr Rechte bekommt dadurch niemand.
- **Messen:** `WUEHLMAUS_TEST_LLM='http://localhost:11434 gemma4:e4b' ./mvnw test -Dtest=EinordnungsgueteLauf` ordnet alle Testdokumente ein. Der Bericht liegt danach unter `backend/target/testsatz/<Modell>/einordnung.md`. `WUEHLMAUS_TEST_DOKUMENTE=mietvertrag,hoffest-2025` nimmt nur diese. Die Bewertung steht in [messungen/einordnung.md](messungen/einordnung.md).

## Vorschläge

Eine Einordnung wirkt sofort und bleibt sieben Tage ein Vorschlag (`Zuordnungen.FRIST`). Bis dahin steht sie im Bereich „Eingang“, niemand muss etwas tun. Eine Entscheidung gilt für alle, die Frist läuft je Dokument (`zuordnung.frist_bis`).

| `zuordnung.zustand` | Bedeutung                                                                            |
| ------------------- | ------------------------------------------------------------------------------------ |
| `vorgeschlagen`     | Die Wühlmaus hat den Ordner gewählt, die Frist läuft                                 |
| `bestaetigt`        | Jemand hat zugestimmt (`Vorschlaege.bestaetige`)                                     |
| `geaendert`         | Jemand hat einen anderen Ordner gewählt (`Verschieben`)                              |
| `automatisch`       | Die Frist ist vorbei, niemand hat etwas geändert                                     |
| `ersetzt`           | Danach kam eine andere. Diese bleiben, damit sich das Verschieben zurücknehmen lässt |

- **Ablauf:** Jede Abfrage behandelt einen Vorschlag mit abgelaufener Frist als `automatisch`. Der tägliche Auftrag `vorschlaege_annehmen` trägt das nur nach und schreibt es ins Protokoll. Die Zeit kommt aus der Bean `Clock`, `VorschlaegeTest` stellt sie vor.
- **Verschieben geht immer,** auch nach der Frist und bevor es einen Vorschlag gibt. Jeder darf es, der das Dokument sieht. Gewählt werden Besitzer, vorhandene Kategorie und Jahr, was fehlt, bleibt. In einer anderen Kategorie ergibt sich das Jahr aus dem Datum.
- **Hat ein Mensch vor der Wühlmaus entschieden,** trägt sie später nur noch Titel, Absender, Datum und Art nach.
- **Wer es danach sieht:** Die Änderung wird in ihrer Transaktion ausprobiert, und die Datenbank rechnet aus, wer das Dokument vorher und nachher sieht. Kommt jemand dazu oder verliert die Person selbst den Zugriff, antwortet die API mit 409 und sagt das. Erst mit `sichtBestaetigt` geschieht es. Auch das erste Einordnen eines Dokuments im Eingang gehört dazu.
- **Gleichzeitig:** Jede Entscheidung nennt die Id der Einordnung, die die Person vor sich hat. Gilt inzwischen eine andere, kommt 412 und nichts ändert sich. Bei mehreren Dokumenten gilt alles oder nichts.
- **Ordnerweise:** Die Liste nennt jeden Ordner mit offenen Vorschlägen und wie viele es sind. Mit `ordner` zeigt sie nur einen davon.
- **Rückgängig** gehen Verschieben und Bestätigen im [Verlauf](#verlauf), das Verschieben auch auf der Karte im Chat. Der frühere Stand kommt als Kopie zurück, samt laufender Frist.

| Adresse unter `/api`             | Zweck                                                                                                                                    |
| -------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------- |
| `GET /vorschlaege`               | Offene Vorschläge, ohne Angabe die, um die sich die Person [kümmert](#verantwortliche), erst unsichere, dann die mit der kürzesten Frist |
| `GET /vorschlaege/anzahl`        | Zähler im Menü, nur worum sich die Person [kümmert](#verantwortliche)                                                                    |
| `POST /vorschlaege/bestaetigung` | Einen oder mehrere bestätigen                                                                                                            |
| `POST /dokumente/verschiebung`   | Ein oder mehrere Dokumente in einen anderen Ordner legen                                                                                 |

## Wenn das LLM fehlt

Im Chat wartet niemand, dort antwortet sofort das [Ersatzmodell](#wenn-das-ersatzmodell-antwortet). Hintergrundarbeit wartet lieber. Welches Modell sie bekommt, sagt `Ersatzbetrieb` im Modul `modelle`:

| LLM                               | Einordnen                                  | Fakten auslesen |
| --------------------------------- | ------------------------------------------ | --------------- |
| bereit                            | LLM                                        | LLM             |
| wird gerade geprüft               | wartet                                     | wartet          |
| fehlt seit weniger als 24 Stunden | wartet                                     | wartet          |
| fehlt länger                      | Ersatzmodell, danach prüft das LLM es nach | wartet          |
| nicht eingestellt                 | Ersatzmodell, sofort                       | wartet          |
| schläft und wird geweckt          | wartet, bis der PC wach ist                | wartet          |

- **Wartezeit:** `wuehlmaus.ersatzmodell.wartezeit`. Sie zählt ab dem Ausfall und nicht je Dokument. `Ausfall` merkt sich den Beginn in der Tabelle `einstellung`, ein Neustart setzt ihn also nicht zurück.
- **Schlafender PC:** Weckt ihn auch [wartende Arbeit](#llm-pc-wecken), zählt die Wartezeit erst ab einem gescheiterten Versuch.
- **Ein Auftrag, ein Modell:** `Ersatzbetrieb.waehle()` legt es für den ganzen Auftrag fest. Fällt es dabei aus, scheitert der Versuch, und erst der nächste nimmt vielleicht ein anderes. Was mit dem Ersatzmodell auskommt, setzt in seiner `Auftragsart` `gehtMitErsatzmodell`.
- **Immer unsicher:** Eine Einordnung vom Ersatzmodell trägt `zuordnung.ersatzmodell` und den Grund `ERSATZMODELL`. Regeln, ähnliche Dokumente und die [Prüfung](#einordnung) gelten wie sonst. Wie immer kommt die Datei gleich in den gewählten Ordner. Bringt es auch im letzten Versuch nichts Brauchbares zustande, wartet das Dokument auf das LLM.
- **Nachprüfen:** Mit jeder solchen Einordnung entsteht der Auftrag `einordnung_nachpruefen`, der auf das LLM wartet. `Zuordnungen.pruefeNach` verschiebt nie etwas und benennt keine Datei um. Titel, Absender, Datum und Art des LLM gelten sofort, sie waren vorher nur die Angaben des kleineren Modells. Findet das LLM eine davon nicht, bleibt die bisherige.
- **Gleicher Ordner:** Vorschlag und Frist bleiben, die Kennzeichnung verschwindet.
- **Anderer Ordner:** Es entsteht ein neuer Vorschlag mit neuer Frist. Er behält den bisherigen Ordner und nennt den des LLM als erste Alternative, mit dem Grund `ANDERS_NACHGEPRUEFT`. Verstreicht die Frist, bleibt das Dokument, wo es ist. Das gilt auch, wenn das LLM einen beschränkten Ordner für richtig hält.
- **Was ein Mensch entschieden hat,** prüft niemand nach.
- **Zu sehen** ist das im „Eingang“ und unter „Einstellungen“: `GET /api/zustand` nennt unter `ersatzbetrieb`, seit wann das LLM fehlt, ab wann das Ersatzmodell übernimmt und wie viele Dokumente warten. `Wartende` zählt nur, was die Person sehen darf.
- **Testen:** `ErsatzbetriebTest` stellt die Uhr vor und spielt Ausfall, Übernahme, Rückkehr und Nachprüfen durch.

## Original auf Papier

Zu jedem Dokument kann stehen, wo das Papier liegt. Die Orte dafür bilden einen Baum, den alle gemeinsam unter „Ablageorte“ pflegen. Welche Arten von Orten ineinander liegen, ist frei, höchstens zehn Ebenen.

| Tabelle oder Sicht | Inhalt                                                                                                                      |
| ------------------ | --------------------------------------------------------------------------------------------------------------------------- |
| `ort`              | Der Baum, jeder Ort mit Name, Art und der Nummer für sein [Etikett](#etiketten). Entferntes bleibt mit `entfernt_am` stehen |
| `original`         | Was ein Mensch zu einem Dokument gesagt hat, höchstens eine Zeile je Dokument                                               |
| `papierregel`      | Was wohin gehört, siehe [Abheften](#abheften)                                                                               |
| `papierart`        | Ob es nach Datei und Herkunft Papier gibt                                                                                   |
| `original_geltung` | Was gilt, auch wenn niemand etwas gesagt hat. Nur hier liest die App                                                        |

| Zustand                       | Bedeutung                                                                                           |
| ----------------------------- | --------------------------------------------------------------------------------------------------- |
| `unbekannt`                   | Es gibt vermutlich Papier, aber keinen Ort dazu. Mit `fragen` ist auch das Papier noch nicht sicher |
| `nur_digital`                 | Es gibt kein Papier                                                                                 |
| `vorgeschlagen`, `zugewiesen` | Dort soll es liegen, niemand hat es bestätigt, siehe [Abheften](#abheften)                          |
| `bestaetigt`                  | Ein Mensch hat gesagt, dass es dort liegt. Ohne Name und Zeitpunkt nimmt die Datenbank das nicht an |
| `entliehen`                   | Jemand hat es mitgenommen, der Ort sagt, wohin es zurückgehört. Stellt noch nichts in der App ein   |
| `vernichtet`                  | Das Papier gibt es nicht mehr                                                                       |

- **Ohne Angabe** folgt der Zustand aus der Datei (`seite.gewinnung`): Hat sie nur eigenen Text, ist sie digital entstanden. Scans und Fotos gibt es auf Papier. Was nur mit E-Mails kam, ist immer digital. Kommt beides vor oder ließ sich die Datei nicht lesen, fragt die Seite des Dokuments, bis jemand geantwortet hat.
- **Wer einen Ort wählt, bestätigt ihn** damit (`Papieroriginale.gibAn`). Das darf jeder, der das Dokument sieht. Es steht im [Verlauf](#verlauf) und lässt sich zurücknehmen, dann gilt auch die frühere Bestätigung mit Name und Zeitpunkt wieder.
- **Orte verraten nichts:** `GET /orte` nennt nur Orte und nie, ob dort etwas liegt. Beim Entfernen zählt die Rückfrage nur Dokumente, die die Person sieht. Liegt dort nur Verborgenes, klappt es ohne Hinweis. Deshalb bleibt die Zeile stehen, und wer das Dokument sieht, liest dort weiterhin den alten Ort mit dem Zusatz, dass es ihn nicht mehr gibt. Wer an Orten etwas ergänzt, darf diese Regel nicht brechen (`PapieroriginaleTest`).
- **Reihenfolge der Sperren:** erst das Dokument, dann der Ort.

| Adresse unter `/api`               | Zweck                                                                                                        |
| ---------------------------------- | ------------------------------------------------------------------------------------------------------------ |
| `GET /orte`                        | Alle Orte, jeder mit der Id dessen, worin er liegt                                                           |
| `POST /orte`, `PUT /orte/{id}`     | Anlegen, Name und Art ändern. Darf jede Person                                                               |
| `POST /orte/{id}/entfernung`       | Entfernen. 409 fragt nach, wenn dort noch sichtbare Dokumente liegen, 412 heißt, dass darin noch Orte liegen |
| `PUT /dokumente/{nummer}/original` | Angeben, wo es liegt, oder dass es nur digital, ohne bekannten Ort oder vernichtet ist                       |

## Abheften

„Steuern 2026 gehört in den Ordner Steuern 2026“: Solche Regeln legt jede Person unter „Ablageorte“ beim Ort an. Sie gelten für eine Kategorie, auf Wunsch nur für ein Jahr und für das, was einer Person oder allen gemeinsam gehört. Die genauere gewinnt, erst nach Person, dann nach Jahr. Für dieselben Dokumente gilt immer nur eine. Was abzuheften ist, steht unter „Eingang“, „Noch abzuheften“, und lässt sich als Laufzettel drucken.

- **Bestätigen kann nur ein Mensch.** Die Tabelle `original` nimmt `vorgeschlagen` und `zugewiesen` gar nicht an. Beide folgen in `original_geltung` jedes Mal neu aus der Regel: `vorgeschlagen`, solange der Ordner in der App ein [Vorschlag](#vorschläge) ist, danach `zugewiesen`. Auch wer den Ordner in der App bestätigt, sagt damit nichts über das Papier.
- **Welche Dokumente:** Scans und Fotos sowie alles, von dem jemand sagt, dass es Papier dazu gibt, aber nicht, wo es liegt. Bei unklarer Herkunft fragt zuerst die Seite des Dokuments.
- **Geänderte Regeln** gelten sofort auch für Älteres. Was bestätigt ist, bleibt es. Mit einem Ort verschwinden seine Regeln.
- **Dieselbe Bedingung:** `Abheften.WELCHE` wählt aus, was in `original_geltung` `vorgeschlagen` oder `zugewiesen` ist, rechnet die Regeln aber nur einmal je Ordner aus. Bei 22.500 offenen Dokumenten dauert das so etwa 0,1 statt 9 Sekunden.
- **Eine Bestätigung gilt für alle.** Bestätigen darf jeder, der das Dokument sieht, auch mehrere auf einmal und im Chat. Hat inzwischen jemand etwas anderes gesagt, lehnt die API alles ab.
- **Rechte:** Die Liste und ihre Anzahl enthalten nur Sichtbares. Eine Regel zu einer Kategorie, die es für die Person nicht gibt, sieht sie nicht.
- **Der Laufzettel** ist dieselbe Seite, gedruckt. `nur-am-bildschirm` und `nur-gedruckt` in `abheften.css` sagen, was wo steht. Menü und Hinweise blendet `app.css` beim Drucken überall aus.

| Adresse unter `/api`                 | Zweck                                                                                                              |
| ------------------------------------ | ------------------------------------------------------------------------------------------------------------------ |
| `GET /abheften`                      | Was noch abzuheften ist, die ersten 200 nach Orten. Ohne Angabe, worum sich die Person [kümmert](#verantwortliche) |
| `POST /abheften`                     | Sagen, wo mehrere liegen oder dass sie vernichtet sind                                                             |
| `GET /papierregeln`                  | Alle Regeln, die die Person sehen darf                                                                             |
| `POST /papierregeln`                 | Anlegen. 409 fragt nach, wenn dasselbe bisher woandershin gehört, `ersetzen` ändert es dann                        |
| `POST /papierregeln/{id}/entfernung` | Entfernen                                                                                                          |

## Etiketten

Jeder Ort hat eine Nummer, und die steht als QR-Code auf seinem Etikett. Wer ihn mit dem Handy scannt, kommt nach der Anmeldung zu `/ablageorte/{nummer}`: Dort steht, was laut Wühlmaus in dem Ordner liegt, auch in Registern darin, und was noch hineingehört. Mehrere Blätter lassen sich dort auf einmal bestätigen.

- **Der Code enthält nur** die Adresse der Wühlmaus und die Nummer. Ohne Anmeldung sieht jede Nummer gleich aus, auch eine, die es nicht gibt (`EtikettenTest`, `etiketten.test.ts`).
- **Gedruckt bleibt gedruckt:** Der Weg `/ablageorte/{nummer}` darf sich nie ändern, und `ort.nummer` wird nie neu vergeben. Das Etikett eines entfernten Orts sagt, dass es ihn nicht mehr gibt.
- **Adresse:** Im Code steht die, unter der die Wühlmaus beim Drucken geöffnet ist. Die Ansicht zeigt sie und warnt bei `localhost`. Ändert sie sich später, etwa von HTTP auf HTTPS oder auf einen Namen, muss die alte dorthin weiterleiten, sonst findet die Kamera-App nicht mehr hin.
- **In der Wühlmaus scannen** geht unter „Ablageorte“ und überall, wo sich ein Ort wählen lässt (`app-ortswahl`). Dort zählt nur die Nummer, deshalb gehen auch Etiketten mit einer alten Adresse. Die Kamera gibt der Browser nur über HTTPS oder auf `localhost` frei. Sonst liest die App ein Foto. Bilder verlassen das Gerät dabei nicht (`QrLeser`).
- **Das PDF** schreibt `Etiketten` mit 16 Etiketten je Blatt, 46 mal 66 Millimeter mit Schnittmarken, damit sie auch auf schmale Ordnerrücken passen. Die Schrift kann lateinische, griechische und kyrillische Zeichen, andere werden zu Fragezeichen.
- **Rechte:** Liste und Anzahl enthalten nur Sichtbares. Zuerst stehen dort nur eigene und gemeinsame Dokumente, darunter, wie viele es noch gibt.

| Adresse unter `/api`          | Zweck                                                                          |
| ----------------------------- | ------------------------------------------------------------------------------ |
| `GET /orte/{nummer}/inhalt`   | Was dort und darin liegt, je Seite 50, und was hingehört, aber unbestätigt ist |
| `GET /orte/etiketten?ort=1,2` | Das PDF, höchstens 320 Etiketten in dieser Reihenfolge                         |

## Notizen

„Merke dir: Der Fahrzeugbrief liegt im Tresor.“ Was in keinem Dokument steht, lässt sich als Notiz festhalten, im Chat oder unter „Dokumente“, „Neue Notiz“. Eine Notiz ist ein Dokument ohne `datei`, ihr Text steht in der Tabelle `notiz`. Besitzer, Suche, Beschränkung, Ordner und Verlauf gelten deshalb ohne eigene Regeln.

- **Wem sie gehört:** der Person, die sie schreibt. „Merke dir für alle: …“ macht sie gemeinsam, „für Anna“ gibt sie Anna. Ein unbekanntes „für …“ bleibt Teil des Textes. Sie liegt im Ordner „Sonstiges“, „Ohne Jahr“. Wer sie danach selbst nicht sähe, kann sie nicht anlegen.
- **Finden:** `Notizen` meldet jeden neuen Text als `NotizGespeichert`. `Texte` macht daraus eine Seite, danach geht es weiter wie bei Dateien. `Dokument.notiz` ist nur bei Notizen gesetzt, daran erkennt sie die Oberfläche. Auch das LLM erfährt, dass es eine Notiz liest. Einordnung und Fakten lassen Notizen aus.
- **„Wo liegt das Original?“** kann eine Notiz beantworten. `PapierortZeigen` zeigt passende deshalb neben den Ablageorten.
- **Ändern** darf, wer sie sieht. Der Aufruf nennt den Text davor (`bisher`). Hat ihn inzwischen jemand geändert, lehnt die API mit 409 ab.
- **Löschen** geht wie bei jedem Dokument über den [Papierkorb](#papierkorb). Zusätzlich darf es, wer sie geschrieben hat.
- **Passwörter** nimmt der Chat nicht an.
- **Neue Wendung:** ein Beispiel in `NotizauftragTest`, ganze Gespräche in `NotizenImChatTest`.

| Adresse unter `/api`    | Zweck                       |
| ----------------------- | --------------------------- |
| `POST /notizen`         | Anlegen, liefert die Nummer |
| `PUT /notizen/{nummer}` | Text ändern                 |

## Papierkorb

Löschen geht nur in der App: auf der Seite des Dokuments oder im Chat („Lösche Dokument 12“). Es liegt dann 30 Tage unter „Dokumente“, „Papierkorb“ und lässt sich zurückholen. Danach, oder wenn es dort jemand endgültig löscht, bleibt nichts davon übrig.

- **Wer darf:** wem es gehört, bei gemeinsamen jeder, der es sieht. Gehört es noch niemandem, darf es, wer es gebracht hat. Dasselbe Recht gilt fürs Zurückholen und fürs endgültige Löschen. Es steht in `darf_loeschen()`, wer was im Papierkorb findet, in der Sicht `papierkorb`. Beschränkungen gelten dort weiter.
- **Im Papierkorb** hat das Dokument `geloescht_am`, und `berechne_dokumente` verbirgt es vor allen. Neue Abfragen mit `Dokumente.SICHTBAR` oder als Person brauchen deshalb keine eigene Bedingung, solche als Dienst schon. Die Datei zieht aus dem offenen `Archiv` nach `Beschränkt`, denn das Archiv lesen alle auch ohne die App.
- **Endgültig** entfernt `Dokumententfernung`, erst die Dateien, dann mit `entferne_dokument()` alles in der Datenbank. Scheitert es, etwa weil die NAS aus ist, stellt `Papierkorbleerung` es jede Nacht um 3:40 Uhr neu ein. Zurückholen lässt es sich dann schon nicht mehr.
- **Was mitgeht:** Datei samt Duplikaten, Text, Vektoren, Fakten, Vorschaubild, Bestätigungskarten, Werte im Protokoll, Aufträge, die Nachricht einer E-Mail, der Absender, wenn sonst nichts von ihm kam, und jede Antwort im Chat, die daraus stammt. Auch die Kopie einer E-Mail, mit der es verschickt wurde, verschwindet hier, im Postfach nicht. Was jemand selbst im Chat geschrieben hat, bleibt stehen, ebenso im Protokoll, wer wann etwas gelöscht hat.
- **Neue Tabelle mit Inhalten aus Dokumenten:** `on delete cascade` auf `dokument` oder eine Zeile in `entferne_dokument()`. `PapierkorbTest` füllt Tabellen und Ablage mit einem Kennwort und sucht es danach in jeder Spalte und Datei. Eine neue Tabelle gehört dort in `verteileUeberall`.
- **Außerhalb der eigenen Ablage,** also im Bestand und in überwachten Ordnern, löscht die Wühlmaus keine Dateien. Der Papierkorb nennt sie. Damit die nächste Durchsicht sie nicht wieder aufnimmt, merkt sich `geloeschte_datei` Prüfsummen von Pfad und Inhalt. Lädt jemand denselben Inhalt hoch oder legt ihn in den Eingang, wird er ein neues Dokument.
- **E-Mails:** Gelöscht wird die Nachricht in der Ablage auch dann, wenn andere Anhänge bleiben, denn sie enthält den gelöschten. Im Postfach ändert sich nichts, und der nächste Abruf liest sie nicht noch einmal ein.
- **[Sicherungen](#sicherung-einrichten)** enthalten das Dokument, bis sie ablaufen. Das sagt die App vor dem endgültigen Löschen. Wer eine ältere zurückspielt, hat es wieder.

| Adresse unter `/api`                          | Zweck                                                   |
| --------------------------------------------- | ------------------------------------------------------- |
| `DELETE /dokumente/{nummer}`                  | In den Papierkorb, auch Notizen                         |
| `GET /papierkorb`                             | Was die Person zurückholen darf, das neueste zuerst     |
| `POST /papierkorb/{nummer}/wiederherstellung` | Zurückholen                                             |
| `DELETE /papierkorb/{nummer}`                 | Endgültig löschen, die Dateien verschwinden kurz danach |

## Verlauf

Was mit einem Dokument geschieht, steht im Protokoll und erscheint unter „Dokumente“, „Verlauf“ und beim Dokument selbst. Geändertes lässt sich dort rückgängig machen. Verschieben, Umbenennen, Bestätigen und alles andere trägt die Änderung in ihrer eigenen Transaktion mit `Protokoll.schreibe` ein, samt dem Stand davor und danach als JSON.

- **Neue Änderung an Dokumenten:** eine Bean vom Typ `Verlaufsart` in dem Modul, dem die Änderung gehört, Beispiele in `Verlaufsarten`, `Faktenverlauf` und `Fristerledigung`. Sie sagt, wie der Eintrag lautet, ob er sich zurücknehmen lässt und was dagegen spricht. `VerlaufTest` verlangt ein Beispiel für jede `Aktionsart` und jede Adresse, die etwas ändert.
- **Wer was sieht:** Einen Eintrag liest nur, wer das Dokument jetzt sieht. Das prüft die Datenbank (Regel `lesen`), auch bei eigenen Änderungen von früher. Führte ein Verschieben in einen Ordner, den die Person nicht sehen darf, fehlt der Eintrag ganz. Darf sie nur den Ordner davor nicht sehen, steht allein der neue da. Werte aus dem Dokument gehören nicht in den Text eines Eintrags.
- **Rückgängig** darf jeder, der das Dokument sieht. Einträge zum selben Gegenstand, etwa dem Titel oder dem Ordner, bauen aufeinander auf und gehen nur vom neuesten an zurück. Außerdem muss noch gelten, was der Eintrag bewirkt hat. Sonst nennt die Liste den Grund, und die API antwortet mit 412.
- **Auch das steht im Verlauf:** Ein Zurücknehmen ist selbst ein Eintrag mit `nimmt_zurueck` und lässt sich ebenso zurücknehmen. Das gilt auch, wenn es auf der Karte im Chat geschah.
- **Wer es danach sieht:** Sehen danach andere das Dokument, fragt die API wie beim Verschieben mit 409 nach.
- **Nicht rückgängig** geht, was die Wühlmaus selbst entscheidet, also Einordnung, Annahme nach sieben Tagen und Nachgetragenes. Dafür gibt es am Dokument „Anderen Ordner wählen“.
- **Vor V34** fehlte im Protokoll der Stand davor. Diese Einträge stehen im Verlauf, nur Umzüge der Datei gehen noch zurück.
- **Nicht im Verlauf** stehen Konten, Gruppen, das LLM und Regeln, weil sie kein Dokument betreffen.

| Adresse unter `/api`                                    | Zweck                                                                                                                                                                                   |
| ------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `GET /verlauf`                                          | Das Neueste zuerst, je 50 Einträge. Ohne Angabe zu den eigenen Dokumenten, sonst mit `besitzer`, `alle` oder `dokument`, auf Wunsch `nurPersonen`. Mit `vor` geht es bei älteren weiter |
| `POST /dokumente/{nummer}/verlauf/{eintrag}/ruecknahme` | Rückgängig machen                                                                                                                                                                       |

## Gelernte Regeln

Legt jemand ein Dokument in einen anderen Ordner, entsteht daraus eine Regel, zum Beispiel „Rechnungen der Stadtwerke gehören zu Energie“ (`Regeln.lerne`, Tabelle `einordnungsregel`). Unter „Eingang“ führt „Gelernte Regeln“ zu allen.

- **Eine Regel, eine Aussage:** Sie nennt entweder die Kategorie oder den Besitzer. Gelernt wird nur, was sich geändert hat, ein anderes Jahr also nicht.
- **Für Absender und Art:** Eine Steuerbescheinigung der Bank sagt nichts über deren Kontoauszüge. Auf alle Dokumente eines Absenders weitet sie nur ein Mensch aus. Die Regel für die Art geht dann vor.
- **Ohne Absender oder Art** entsteht keine Regel, ebenso wenn es vor der Änderung noch keine Einordnung gab.
- **Vorbilder** (Sicht `vorbild`) sind Dokumente, deren Ort ein Mensch bestätigt oder gewählt hat. Von selbst angenommene zählen nicht.
- **Ob eine Regel wirkt,** rechnet die Sicht `regel_geltung` jedes Mal neu aus. Eine gelernte wirkt, solange ihr Dokument noch so liegt und kein anderes Vorbild widerspricht. Wird die Änderung zurückgenommen, verschwindet sie. Widersprechen sich Vorbilder, ruht sie, und die Seite sagt das.
- **Von Hand festgelegt** ist eine Regel, sobald sie jemand ändert oder wieder einschaltet. Sie gilt dann auch gegen Vorbilder, und keine spätere Änderung überschreibt sie.
- **Abgeschaltet** bleibt abgeschaltet. Auch als ähnliche Dokumente zählen die Vorbilder dieses Absenders dann nicht mehr, sonst käme das nächste trotzdem dorthin.
- **Besitzer:** Einer Person gibt eine Regel nur, was sie nennt oder was niemanden aus dem Haushalt nennt.
- **Beschränktes:** Aus beschränkten Dokumenten lernt die Wühlmaus nichts, auch nicht, wenn sie es erst später werden. Eine Regel sieht nur, wer Absender, Art und Kategorie aus Dokumenten kennt. Im Zweifel gewinnt weiterhin der beschränkte Ordner, auch gegen eine Regel.

| Adresse unter `/api`     | Zweck                                                        |
| ------------------------ | ------------------------------------------------------------ |
| `GET /regeln`            | Alle Regeln und ob sie wirken                                |
| `PUT /regeln/{id}`       | Kategorie oder Besitzer festlegen, auf Wunsch für alle Arten |
| `PUT /regeln/{id}/aktiv` | Ab- und einschalten                                          |

## Neuigkeiten

Wer die App öffnet oder zu ihr zurückkehrt, sieht oben je Bereich höchstens eine Zeile, zum Beispiel „5 neue Dokumente seit deinem letzten Besuch, 1 davon unsicher.“ Antippen führt zur Liste. Mitteilungen über das Internet gibt es nicht.

| Quelle                   | Zählt                                                                                              | Führt zu                                      |
| ------------------------ | -------------------------------------------------------------------------------------------------- | --------------------------------------------- |
| `NeueDokumente`          | Dokumente, die dazukamen und um die sich die Person [kümmert](#verantwortliche)                    | `/dokumente?neuSeit=…`                        |
| `EndendeVorschlaege`     | offene [Vorschläge](#vorschläge), die in höchstens zwei Tagen als angenommen gelten                | `/eingang`                                    |
| `EndendeFristen`         | [Fristen](#überblick), die in höchstens sieben Tagen enden, jede einmal                            | `/ueberblick?wer=verantwortlich`              |
| `FehlendeDokumente`      | [regelmäßige Dokumente](#regelmäßige-dokumente), die ausgeblieben sind, jedes einmal               | `/ueberblick/regelmaessig?wer=verantwortlich` |
| `NeueKontoexporte`       | [Kontoexporte](#kontobewegungen), bei denen noch niemand die Spalten zugeordnet hat                | `/ueberblick/konten?wer=verantwortlich`       |
| `NeueFristen`            | neue [Fristen](#überblick), die später als in sieben Tagen enden                                   | `/ueberblick/fristen?neuSeit=…`               |
| `NeueErwartungen`        | Dokumente, die regelmäßig kommen und auf die noch niemand achten lässt, je Reihe einmal            | `/ueberblick/regelmaessig?wer=verantwortlich` |
| `AuffaelligeVergleiche`  | auffällige Abweichungen zum [Vorjahr](#vergleich-mit-dem-vorjahr) und Preiserhöhungen, jede einmal | `/ueberblick/vergleich?wer=verantwortlich`    |
| `NeueAngaben`            | Vorschläge aus neuen Dokumenten zu [Meine Angaben](#meine-angaben)                                 | `/einstellungen/angaben`                      |
| `AbzuheftendesPapier`    | alles, was noch [abzuheften](#abheften) ist, sobald ein Ordner dazu feststeht und dann wöchentlich | `/eingang/abheften`                           |
| `NachgeholtePostfaecher` | [ältere E-Mails](#ältere-e-mails), sobald ein Postfach damit fertig ist                            | `/quellen`                                    |
| `ZugriffVonAussen`       | nichts, sagt nur dem Verwalter, dass die App von außen erreichbar sein könnte                      | `/einstellungen`                              |

- **Neuer Bereich:** eine Bean vom Typ `Neuigkeitenquelle` in dem Modul, dem die Daten gehören. Sie liefert Satz, Adresse und Zeitpunkt, mehr ist nicht nötig. Sie zählt nur, was die Person sehen darf, und nennt keine Titel.
- **Gesehen:** Antippen oder Schließen merkt sich in `neuigkeit_gesehen` je Person und Art, bis wohin sie alles kennt. Den Zeitpunkt nennt die Zeile selbst (`bis`). Was zwischen Anzeige und Antippen dazukam, erscheint deshalb noch. Anzeigen allein ändert nichts, denn wer die App nur kurz öffnet, hat vielleicht nicht hingesehen. Ohne Eintrag gilt `person.angelegt_am`.
- **Neu für wen:** `dokument_neu` hält fest, seit wann sich eine Person um ein Dokument [kümmert](#verantwortliche). Der Eintrag entsteht, wenn sie es einliefert, wenn es eingeordnet wird und wenn sie später durch Verschieben oder eine andere Art dazukommt. Je Person gibt es ihn nur einmal, danach meldet die App das Dokument nicht noch einmal. Wer es selbst verschiebt, bekommt keine Meldung darüber. Eine neue Regel macht ältere Dokumente nicht neu, offene Vorschläge und Abzuheftendes erscheinen aber sofort.
- **Rechte** gelten beim Lesen: Darf die Person ein Dokument nicht mehr sehen oder kümmert sie sich nicht mehr darum, zählt es nicht mit.
- **Dieselbe Bedingung:** `NeueDokumente` und `Dokumente.liste` mit `neuSeit` müssen dasselbe auswählen, sonst stimmt die Zahl nicht mit der Liste überein.

| Adresse unter `/api`        | Zweck                        |
| --------------------------- | ---------------------------- |
| `GET /neuigkeiten`          | Alle Zeilen für diese Person |
| `POST /neuigkeiten/gesehen` | Merkt sich, was sie kennt    |

## Fakten

Steht der ganze Text eines Dokuments fest, sucht das Modul `fakten` darin nach Angaben, die man später nachschlagen will. Jede liegt mit Seite und Stelle in der Tabelle `fakt`:

1. **`Mustersuche`** (Auftrag `fakten_muster`) findet IBAN, Steuer-Identifikationsnummer und Steuernummer mit festen Mustern (`Muster`) und rechnet die Prüfziffern nach (`Pruefziffern`). Das geht ohne LLM. In Steuerbescheiden findet `Bescheiddatum` ebenso den Tag, an dem die [Einspruchsfrist](#einspruchsfrist) hängt. Bei einer [E-Rechnung](#e-rechnungen) übernimmt sie hier auch deren Daten. Kosten, Laufzeit und Kündigungsfrist von [Verträgen](#verträge) findet `Vertragsmuster`. Anschrift und Geburtsdatum findet `Personenangaben`, aber nur, wenn direkt darüber oder davor der ganze Name einer Person mit Konto steht.
2. **`Auslesen`** (Auftrag `fakten_auslesen`) legt den Text dem LLM vor, nie dem Ersatzmodell, bis zu 4.000 Zeichen je Auftrag und höchstens 25 Teile. Es nennt weitere Nummern, Beträge und Fristen und schreibt ab, wem die gefundenen Nummern gehören.
3. **`Pruefung`** übernimmt davon nur, was wörtlich im Text steht. `Fakten` vergleicht das beim Speichern noch einmal mit der Seite.

| Spalte in `fakt`            | Inhalt                                                                                                                                     |
| --------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| `seite`, `anfang`, `ende`   | Fundstelle: Dort steht in `seite.text` genau `wert`                                                                                        |
| `vergleichswert`            | Unabhängig von der Schreibweise: Beträge als `1234.50`, Tage als `2025-02-13`, sonst nur Buchstaben und Ziffern                            |
| `pruefung`                  | `pruefziffer`: Sie stimmt. `text`: Der Wert stand als Text in der Datei. `offen`: von einem Bild abgelesen, oder die Prüfziffer ist falsch |
| `fremd`                     | Die Nummer gehört dem Absender oder sonst jemandem. Leer heißt, dass es nicht feststeht                                                    |
| `person_id`                 | Nur, wenn der Fakt eine bestimmte Person betrifft. Sonst gilt er für die Besitzer des Dokuments                                            |
| `gueltig_ab`, `gueltig_bis` | Nur, wenn das Dokument sie zum Wert nennt                                                                                                  |

- **Lesen über `fakt_geltung`:** Diese Sicht ergänzt, wen ein Fakt betrifft (`personen`, `gemeinsam`) und ab wann er gilt (`gilt_ab`). Sagt der Fakt selbst nichts dazu, zählen Besitzer und Datum des Dokuments, auch nach einer Berichtigung. Ist das Datum unbekannt, bleibt `gilt_ab` leer. Der Tag des Einlesens steht dort nie.
- **Verlauf:** Jedes Dokument behält seine Fakten. Was heute gilt, ergibt sich aus `gilt_ab`, ältere Werte bleiben stehen.
- **Falsche Prüfziffer:** Solche Nummern bleiben gespeichert, aber immer `offen`. Bei einer IBAN lehnt auch die Datenbank alles andere ab (`iban_stimmt`).
- **Bilder:** Scanner und Apps legen oft selbst erkannten Text unsichtbar über das Bild. `PdfLeser` merkt das, `seite.gewinnung` ist dann `textebene_scan`, und die Werte sind `offen` wie nach der eigenen Texterkennung.
- **Wem eine Nummer gehört:** Eine IBAN ist immer fremd, wenn man laut demselben Satz dorthin zahlen soll oder wenn sie in einer Zeile mit einer Adresse im Internet steht, wie im Fuß eines Briefs. Sonst entscheidet der Name, den das LLM als Inhaber abschreibt. Einer Person gehört eine Nummer nur, wenn deren Name im Dokument steht.
- **Neu gelesen:** Ändert sich der Text einer Seite, verschwinden ihre Fakten und entstehen neu. Was ein Mensch geprüft hat, bleibt.
- **Unbrauchbare Antwort:** Nach dem zweiten Versuch bleibt es für diesen Teil bei dem, was die Muster gefunden haben.
- **Bösartiger Text:** Zeilen, die sich an eine KI wenden, bekommt das LLM nicht zu sehen, und die Muster überspringen sie. Alles andere, was ein Dokument behauptet, kann als Fakt entstehen, aber immer mit seiner Fundstelle.
- **Nachschlagen:** `Faktenauskunft` liest im Namen einer Person. `schlageNach` nennt je Person den neuesten Wert, der heute gilt, bei Kundennummern und Ähnlichem je Absender. Es zählt `gilt_ab`: Ein alter, erst heute eingelesener Brief verdrängt keinen neueren Wert. Ein unbekanntes Datum steht hinten, eine falsche Prüfziffer kommt nur infrage, wenn es sonst nichts gibt. Fremde und ungeklärte Nummern nennt sie nie.
- **Bestätigen und berichtigen:** `Angabenpruefung` speichert in `faktpruefung`, was ein Mensch im Dokument nachgesehen hat. `fakt_geltung` liefert dann seinen Wert mit der Prüfung `mensch`. Der Eintrag hängt am Dokument und am abgelesenen Wert statt am Fakt und gilt deshalb auch nach neuem Lesen. Prüfziffer und Form müssen stimmen. Das darf jeder, der das Dokument sieht. Im Protokoll steht `angabe_geprueft` mit dem Wert, der [Verlauf](#verlauf) nennt ihn nicht.
- **Wem sie wirklich gehört:** `Umhaengen` speichert in `faktinhaber`, was ein Mensch dazu gesagt hat: eine oder mehrere Personen, die Besitzer des Dokuments oder niemand mit Konto. Das geht nur bei Nummern, auch bei ungeklärten und fremden, und hängt wie die Prüfung am abgelesenen Wert. `fakt_geltung` lässt es vorgehen und setzt `zugeordnet`. Die Ziffern gelten damit nicht als geprüft, und wer nur die Ziffern prüft, ordnet nichts zu.
- **Nur dieses Dokument:** Steht dieselbe Nummer in anderen Dokumenten bei denselben Personen, bietet die Oberfläche an, sie dort mit umzuhängen (`auchGleiche`), im Chat geht das mit „überall“. Gezählt und geändert wird nur, was die Person sieht. Sichtbar wird durch das Umhängen kein Dokument. Im Protokoll steht `nummer_zugeordnet`, der [Verlauf](#verlauf) nennt die Nummer nicht.
- **Kinder und andere ohne Konto** lassen sich nicht auswählen. Ihre Nummern gehören „niemandem von uns“.
- **Messen:** `WUEHLMAUS_TEST_LLM='http://localhost:11434 gemma4:e4b' ./mvnw test -Dtest=FaktengueteLauf` liest alle Testdokumente aus. Der Bericht liegt danach unter `backend/target/testsatz/<Modell>/fakten.md`. Mit `WUEHLMAUS_TEST_TEXT=dateien` liest der Lauf statt des fehlerfreien Textes die PDF-Dateien, Scans und Fotos, dafür muss Tesseract installiert sein. `WUEHLMAUS_TEST_DOKUMENTE=mietvertrag,hoffest-2025` nimmt nur diese. Die Bewertung steht in [messungen/fakten.md](messungen/fakten.md).

## Überblick

Der Bereich zeigt, was als Nächstes ansteht: die nächsten fünf Fristen und darunter je eine Zeile für jeden Bereich, in dem etwas offen ist. Bereiche ohne Inhalt fehlen. Nur am Handy führt er auch zu den Ablageorten, am PC stehen sie im Menü.

- **Fristen** kommen aus `fakt_geltung` ([Fakten](#fakten)) und haben immer einen genauen Tag. `Fristen` nimmt alles von sieben Tagen zurück bis ein Jahr voraus. „Drei Monate zum Quartalsende“ ist kein Tag, daraus rechnen erst die [Verträge](#verträge) einen aus. Er steht hier nur, wenn ihn jemand übernommen hat. Steht ein Tag mehrmals in einem Dokument, erscheint er einmal.
- **Worum es geht,** sagt die Bezeichnung der Frist: Kündigung, Zahlung oder etwas anderes. In Rechnungen und Mahnungen geht es um eine Zahlung, solange die Bezeichnung nichts anderes sagt. Kündigungstage haben im Überblick keinen eigenen Bereich, sie gehören zu den [Verträgen](#verträge). Einzeln abgefragt kommen nur die der nächsten 90 Tage.
- **Erledigt** ist eine Frist, sobald es jemand antippt, und zwar für alle, die das Dokument sehen. Sie fehlt dann in Listen, Zahlen und Hinweisen und steht unter „Erledigte zeigen“, von wo sie sich wieder öffnen lässt. `Fristerledigung` speichert das in `frist_erledigt`, am Dokument und am abgelesenen Tag statt am Fakt. Es gilt deshalb auch nach neuem Lesen und nach einer Berichtigung. Im [Verlauf](#verlauf) steht es als `frist_erledigt`.
- **Offene Rechnungen:** Offen ist eine Zahlungsfrist, bis jemand „Bezahlt“ antippt, das ist dasselbe wie „Erledigt“. Auch ein [Kontoexport](#kontobewegungen) kann sie abhaken. Unter „Rechnungen“ steht sie bis zu 90 Tage nach dem Ende. War das Dokument bei seiner Frist noch nicht in der Wühlmaus, sind es nur sieben Tage, sonst stünde nach dem ersten Einlesen jede alte Rechnung da. Zwischen den anderen Fristen gelten immer sieben Tage. Nennt ein Dokument Skonto, hakt „Bezahlt“ alle seine Zahltage zusammen ab, bei Raten nur den einen. Womit zu bezahlen ist, zeigt [Rechnungen bezahlen](#rechnungen-bezahlen).
- **Von einem Bild abgelesen:** Solange es niemand geprüft hat, steht bei der Frist der Ausschnitt aus dem Bild (`app-faktkarte`), mit „Bestätigen“ und „Berichtigen“. Geladen wird er erst, wenn er zu sehen ist.
- **In den Kalender:** `Kalenderdatei` schreibt eine Frist als ganzen Tag nach RFC 5545, mit einer Erinnerung um 9 Uhr, bei Kündigungen 14 Tage vorher, sonst 3. Nur die [Einspruchsfrist](#einspruchsfrist) steht schon vor ihrem Ende im Kalender. Dieselbe Frist hat immer dieselbe `UID`, damit ein Kalender sie beim zweiten Mal ersetzt. Die Datei enthält nur Angaben aus dem Dokument und dessen Adresse in der Wühlmaus, keine eigenen Sätze.
- **Google Kalender:** Dessen App für Android öffnet Kalenderdateien nach mehreren Berichten nicht. Der zweite Knopf ist deshalb ein Link auf `calendar.google.com`, den die App von Google übernimmt. Er enthält Bezeichnung, Titel und Tag, beim Einspruch auch das Ende der Frist, sonst nichts, und geht erst beim Antippen vom Gerät der Person aus hinaus. Eine Erinnerung lässt sich darin nicht vorgeben. Beides steht über der Liste.
- **Betrag:** Er steht nur dabei, wenn das Dokument genau einen Tag zum Zahlen und genau einen passenden Betrag nennt. Bei Raten oder Skonto fehlt er. Gutschriften und Rechnungen über null Euro erscheinen nicht.
- **Vorfilter:** Am Anfang stehen die eigenen und gemeinsamen Dokumente. „Für mich“ zeigt, worum sich die Person [kümmert](#verantwortliche), „Alle“ alles, was sie sehen darf. Gezählt wird immer im Namen der Person, verborgene Dokumente verändern keine Zahl.
- **Hinweis an Verantwortliche:** `EndendeFristen` meldet sich in den [Neuigkeiten](#neuigkeiten), sobald eine Frist in höchstens sieben Tagen endet. Was später endet, schlägt `NeueFristen` gleich für den Kalender vor, sobald es gelesen ist.
- **Neuer Bereich:** ein Wert in `Ueberblick.Bereichsart` mit seiner Anzahl und ein Eintrag in `app/ueberblick/ueberblick.ts`. Die Anzahl muss mit demselben Vorfilter genau das zählen, was der Bereich zeigt.

| Adresse unter `/api`                                | Zweck                                                                                                                                       |
| --------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------- |
| `GET /ueberblick`                                   | Die nächsten Fristen und die Bereiche mit Inhalt                                                                                            |
| `GET /fristen`                                      | Höchstens 200 offene Fristen, mit `art` nur die einer Art, mit `erledigt` die erledigten, mit `neuSeit` nur, was `NeueFristen` gemeldet hat |
| `PUT /dokumente/{nummer}/fristen/{angabe}/erledigt` | Als erledigt kennzeichnen oder wieder öffnen                                                                                                |
| `GET /dokumente/{nummer}/fristen/{angabe}/kalender` | Die Kalenderdatei                                                                                                                           |
| `PUT /dokumente/{nummer}/bereitstellung`            | Der Tag, an dem ein Bescheid zum Abruf bereitstand, leer nimmt ihn zurück                                                                   |
| `GET /bundesland`, `PUT /bundesland`                | Das Bundesland für die Feiertage                                                                                                            |

### Einspruchsfrist

Steht in einem Steuerbescheid sein Datum, rechnet `Einspruchsfrist` aus, bis wann ein Einspruch möglich ist. Das ist fester Code, das LLM ist daran nicht beteiligt. Paragrafen und Rechtsstand stehen in der Klasse. Ändert sich das Recht, ändern sich dort beide Angaben und `EinspruchsfristTest`.

| Bescheid              | Gilt als bekannt gegeben                                                            | Ende                                     |
| --------------------- | ----------------------------------------------------------------------------------- | ---------------------------------------- |
| mit der Post          | am vierten Tag nach dem Datum, am Wochenende oder Feiertag erst am nächsten Werktag | einen Monat später, ebenfalls verschoben |
| elektronisch abgeholt | am vierten Tag nach der Bereitstellung, ohne Verschiebung                           | ebenso                                   |

- **Lieber zu früh:** Wo etwas unklar ist, rechnet die App mit dem früheren Ende, nennt den Grund und bittet um die fehlende Angabe (`Fristen.Zweifel`). Das gilt für ein Datum von einem Bild, das niemand geprüft hat, für mehrere mögliche Tage, einen fehlenden Tag der Bereitstellung und ein fehlendes Bundesland. Kommt der Bescheid nach dem vermuteten Tag an, kann die Frist länger sein. Das rechnet die App nicht.
- **Elektronisch oder Post:** Eine Datei mit eigenem Text gilt als elektronisch, ein Scan oder Foto als Brief. Wer den Tag der Bereitstellung einträgt, legt sich damit auf elektronisch fest. Ob sich auch dort die Bekanntgabe auf den nächsten Werktag verschiebt, ließ sich nicht an amtlicher Stelle klären, deshalb verschiebt die App nur das Ende.
- **Feiertage:** `Feiertage` rechnet sie je Bundesland aus. Die App fragt einmal nach dem Bundesland, ändern lässt es sich unter „Einstellungen“, und es gilt für alle. Feiertage, die nur in einem Teil eines Landes gelten, zählen nicht. Dadurch endet die Frist höchstens zu früh. Personen lesen das Bundesland mit der Funktion `bundesland()`, an die Tabelle `einstellung` kommen sie nicht heran.
- **Nur seit 2025:** Für ältere Bescheide galt eine andere Regel, ihre Fristen sind vorbei. Sie erscheinen nicht.
- **Kalender:** Der Eintrag liegt sieben Tage vor dem Ende, mit einer Erinnerung am selben Tag. Das Ende steht im Titel.
- **Anzeige:** `app-einspruch` zeigt Datum mit Bildausschnitt, Bekanntgabe, Ende und immer „Keine Rechtsauskunft“ mit dem Rechtsstand.

## Rechnungen bezahlen

„Bezahlen“ zeigt zu einem Dokument Empfänger, IBAN, Betrag und Verwendungszweck mit ihrer Fundstelle und daraus einen GiroCode für die Banking-App. Überweisen kann die Wühlmaus nicht. Ob bezahlt ist, sagen ihr die [Kontobewegungen](#kontobewegungen) oder ein Tippen auf „Bezahlt“. `Zahlungsvorschlag` liest die Angaben aus den [Fakten](#fakten) und den Seiten. Das ist fester Code, das LLM ist daran nicht beteiligt.

- **Erst prüfen, dann der Code:** Er erscheint von selbst nur, wenn jede Angabe feststeht. Sonst steht bei der Angabe eine Frage (`Zahlung.Frage`), etwa weil sie von einem Bild abgelesen ist, fehlt oder mehrmals vorkommt. Dann muss jemand alles mit dem Dokument vergleichen und bestätigen. Das speichert `Zahlungsangaben` in `zahlungsangabe`, es gilt für alle, die das Dokument sehen, und steht im [Verlauf](#verlauf) als `zahlung_bestaetigt`. Eine IBAN mit falscher Prüfziffer lässt sich nicht bestätigen.
- **Neues Konto:** `Kontenvergleich` sucht die Konten aus anderen Dokumenten desselben Absenders, die Rechtsform im Namen zählt dabei nicht. Als Name gelten der Absender am Dokument, der Aussteller einer E-Rechnung und ein bestätigter Empfänger, denn den Absender liest erst das LLM. Früher ist, was die kleinere Nummer hat, denn das Datum kann ein Fälscher selbst wählen. Kam das Konto erst nach einem anderen dazu, warnt die App, auch bei der zweiten Rechnung damit. Die frühere Rechnung bleibt ohne Warnung, außer das spätere Konto hat jemand bestätigt und ihres steht sonst nirgends. Bekannt ist es, sobald es jemand bestätigt hat, und dafür muss die Person ankreuzen, dass sie nachgefragt hat. Beim ersten Konto eines Absenders steht nur ein Hinweis. Verglichen wird nur mit Dokumenten, die die Person sehen darf.
- **Nicht doppelt bezahlen:** Ist im Text von einer Abbuchung die Rede, fragt die App erst nach. Bei Gutschriften, einem offenen Betrag von null Euro und abgehakten Rechnungen gibt es keinen Code. Das eigene Konto schlägt sie nie als Ziel vor.
- **GiroCode:** `GiroCode` hält sich an EPC069-12 des European Payments Council, Fassung 002, in UTF-8, mit Fehlerkorrektur M und höchstens 331 Bytes. Konten in Ländern des Zahlungsraums SEPA außerhalb des EWR brauchten eine BIC. Die kennt die App nicht, dort lassen sich die Angaben nur einzeln kopieren. Der Code kommt als Pfad für SVG in derselben Antwort wie die Angaben und passt deshalb immer zu ihnen. `GiroCodeTest` und der Browsertest lesen ihn als Bild zurück.
- **Am selben Handy** lässt sich der Code nicht scannen. „Code als Bild speichern“ hilft bei Banking-Apps, die ihn aus einem Bild lesen, sonst das Kopieren.

| Adresse unter `/api`              | Zweck                                                                                |
| --------------------------------- | ------------------------------------------------------------------------------------ |
| `GET /dokumente/{nummer}/zahlung` | Angaben mit Fundstellen und Fragen, Vergleich des Kontos und, wenn erlaubt, der Code |
| `PUT /dokumente/{nummer}/zahlung` | Die verglichenen Angaben bestätigen. Bei einem neuen Konto nur mit `neuesKonto`      |

## Kontobewegungen

Wer die Umsätze bei seiner Bank herunterlädt und wie jede andere Datei einliefert, etwa über einen [überwachten Ordner](#überwachte-ordner), dessen Rechnungen haken sich selbst ab. „Was habe ich 2026 an die Stadtwerke gezahlt?“ beantwortet dann der Chat. Eine Verbindung zur Bank gibt es nicht. An allem hier ist kein LLM beteiligt, die Summen rechnet die Datenbank (`Kontobewegungen.uebersicht`).

1. **Lesen:** `texte` erkennt CAMT (`camt.052` und `camt.053`, einzeln oder als ZIP) und CSV mit Tag und Betrag in der Überschrift. Es legt die Zeilen in `kontoexport` ab. Nur vorgemerkte Umsätze zählen nicht, denn sie kommen später noch einmal. `camt.054` bleibt ein gewöhnliches Dokument.
2. **Spalten zuordnen:** Bei CSV fragt die App je Bank einmal, welche Spalte was bedeutet, und zeigt mit einer Vorschau, wie sie die Zeilen versteht. Die Antwort steht in `csvzuordnung` und gilt für jeden Export mit derselben Überschrift, auch für die anderer Personen. `Spaltenwahl.vermute` rät vor, gerechnet wird aber erst nach dem Bestätigen.
3. **Doppelte erkennen:** Jede Zeile bekommt einen `vorgang`. Steht dieselbe Buchung in zwei Exporten, haben beide Zeilen denselben, und sie zählt einmal. Zwei gleiche Zeilen im selben Export bleiben zwei Zahlungen. Wie `Vorgangszuordnung` vergleicht, zeigt ihr Test.
4. **Rechnungen abhaken:** `Zahlungspruefer` vergleicht jede Ausgabe mit den Angaben aus [Rechnungen bezahlen](#rechnungen-bezahlen). `Rechnungsabgleich` läuft nach jedem Export, nach jedem neu gelesenen Dokument und einmal am Tag.

- **Sicher** ist eine Zuordnung nur, wenn Betrag und IBAN stimmen, der Verwendungszweck die einzige Rechnungsnummer des Dokuments nennt und nicht vor dem Rechnungsdatum gezahlt wurde. Nur dann hakt die App selbst ab. Zwei gleich hohe Rechnungen an dasselbe Konto trennt also die Nummer. Nennt der Zweck beide, bleibt es bei Vorschlägen. Rechnung und Mahnung mit derselben Nummer gelten beide als bezahlt.
- **Vorschläge** erscheinen, wenn der Betrag stimmt und dazu die Nummer oder, in zeitlicher Nähe, das Konto. Sie stehen über den offenen Rechnungen und auf der Seite der Rechnung, mit „Passt“ und „Passt nicht“. Die Antwort steht in `zahlungszuordnung` und im [Verlauf](#verlauf) als `buchung_zugeordnet`. Was jemand verneint oder zurückgenommen hat, ordnet die App nicht noch einmal zu.
- **Wer was sieht:** Buchungen sieht nur, wer den Export sehen darf. Dass eine Rechnung bezahlt ist, sehen wie immer alle, die die Rechnung sehen.
- **Suchen:** Verglichen wird mit dem Empfänger, bei PayPal oder fehlendem Namen auch mit dem Verwendungszweck. Rückzahlungen stehen für sich und sind nie abgezogen. Immer steht dabei, wie weit die Exporte reichen. Findet der Chat keine passende Buchung, sucht er in den Dokumenten.
- **Keine Fakten:** Aus Kontoexporten liest die App keine Fristen, Beträge oder Kontonummern, sonst stünde dort jede fremde IBAN. „Kein Kontoexport“ macht aus der Datei wieder ein gewöhnliches Dokument.
- **Überschriebene Dateien:** Ersetzt die Bank im überwachten Ordner immer dieselbe Datei, verschwinden mit der alten Fassung auch ihre Buchungen. Im Eingangsordner passiert das nicht, dort wird jede Datei ein eigenes Dokument.
- **Neue Bank:** Kennt `Umsatztabelle` die Überschrift nicht, ein Muster dort und in `Spaltenwahl` ergänzen und eine erfundene Datei in `KontoexportTest` oder `TabellenleserTest`.

| Adresse unter `/api`                            | Zweck                                                                   |
| ----------------------------------------------- | ----------------------------------------------------------------------- |
| `GET /kontobewegungen`                          | Exporte, Summen und Buchungen, eingegrenzt mit `suche`, `von` und `bis` |
| `GET /kontobewegungen/vorschlaege`              | Buchungen, die offene Rechnungen bezahlt haben könnten                  |
| `GET /dokumente/{nummer}/buchungen`             | Zugeordnete und mögliche Buchungen zu einer Rechnung                    |
| `PUT /dokumente/{nummer}/buchungen/{vorgang}`   | Entscheiden, ob die Buchung zur Rechnung gehört                         |
| `GET /dokumente/{nummer}/kontoexport`           | Was aus der Datei gelesen ist, bei CSV mit Spalten und Zuordnung        |
| `PUT /dokumente/{nummer}/kontoexport`           | Doch kein Kontoexport, oder wieder einer                                |
| `POST /dokumente/{nummer}/kontoexport/vorschau` | So würden die Zeilen mit dieser Zuordnung verstanden. Ändert nichts     |
| `PUT /dokumente/{nummer}/kontoexport/spalten`   | Die Zuordnung für alle Exporte dieser Bank speichern                    |

## Verträge

Die Übersicht unter „Überblick“ zeigt alle Verträge und Abos mit ihren Kosten im Monat und dem Tag, bis zu dem eine Kündigung ankommen muss. Gespeichert ist kein Vertrag: Die App rechnet die Liste bei jedem Aufruf aus den Dokumenten aus, die die Person sehen darf. In der Tabelle `vertragsdokument` steht nur, was jemand selbst dazu gesagt hat.

1. **Erkennen:** `Vertragsmuster` sucht in jedem Dokument nach Kosten, Beginn, Laufzeit, Verlängerung, Kündigungsfrist, Ende und Vertragsnummer. Das ist fester Code und braucht kein LLM. Was mehrdeutig ist, lässt er weg. Die Funde sind Fakten der Art `vertrag` und stehen in `fakt.vergleichswert` in der Schreibweise von `Vertragsangabe`, etwa `FRIST 3 MONATE LAUFZEITENDE`. In den Listen der Fakten erscheinen sie nicht.
2. **Bündeln:** `Buendelung` legt zusammen, was dieselbe Vertragsnummer hat, sonst dieselbe Kundennummer beim selben Absender. Im Zweifel bleiben Dokumente getrennt. Ein Vertrag entsteht aus einem Dokument der Art „Vertrag“ oder aus regelmäßigen Kosten samt einer Nummer. Bescheide, Lohnabrechnungen, Kontoauszüge, Bescheinigungen und Quittungen begründen nie einen.
3. **Auswählen:** `Angabensuche` nimmt für jede Angabe zuerst, was jemand eingetragen hat, dann das neueste Dokument, das etwas dazu sagt. Nur Kosten und Ende aus einem Dokument, das jünger ist als der Eintrag, gehen vor, damit eine Preiserhöhung oder eine bestätigte Kündigung ankommt.
4. **Rechnen:** `Kuendigungstag` bestimmt den letzten Tag. `KuendigungstagTest` enthält dafür Verträge mit verschiedenen Laufzeiten.

- **Bis wann:** Gemeint ist immer der Tag, an dem die Kündigung spätestens ankommen muss. Er wird nicht auf den nächsten Werktag verschoben. Ist der Tag vorbei, zählt die nächste Verlängerung.
- **Jederzeit kündbar** heißt: Wer später kündigt, kommt auch entsprechend später heraus. Das sind keine Fristen und sie lassen sich nicht übernehmen.
- **Fehlende Angaben** bleiben leer und stehen als „Es fehlt: …“ dabei. Dann gibt es keinen Kündigungstag. Einzige Annahme: Nennt das Dokument nur die Verlängerung, rechnet die App, als wäre die erste Laufzeit genauso lang, und sagt das auch. Von einem Bild Abgelesenes, das niemand geprüft hat, ist gekennzeichnet.
- **Keine Rechtsauskunft:** Gerechnet wird nur mit dem, was im Vertrag steht. Gesetzliche Rechte, etwa bei Preiserhöhungen oder nach der ersten Laufzeit, kennt die App nicht. Auch das steht dabei.
- **Kosten:** `imMonat` rechnet Beträge je Woche, vier Wochen, Vierteljahr, Halbjahr oder Jahr um. Die Summen gelten immer für alle Verträge, die die Person sehen darf, unabhängig vom Vorfilter. Einnahmen wie das Gehalt zählen nicht, und solche Verträge stehen am Ende der Liste.
- **Beendet** ist ein Vertrag nach seinem Ende. Kennt die App nur Rechnungen und ist die letzte älter als 18 Monate, gilt er als vermutlich beendet.
- **Eigene Angaben** hängen am wichtigsten Dokument des Vertrags. Sie werden mit ihm sichtbar, verborgen und gelöscht. Ein Vertrag ohne Dokument bekommt dafür eine [Notiz](#notizen). Ändern darf sie jeder, der das Dokument sieht. Im [Verlauf](#verlauf) steht es als `vertrag_geaendert` und lässt sich zurücknehmen.
- **Kündigen:** „Kündigung vorbereiten“ öffnet den Entwurf, siehe [Schreiben](#schreiben).
- **Als Frist:** Wer den Kündigungstag übernimmt, findet ihn unter den [Fristen](#überblick), mit Kalender und Hinweis. Verlängert sich der Vertrag, rückt die Frist mit. `fakten` kennt das Modul `vertraege` nicht und fragt deshalb jede `Fristenquelle`.
- **Neues Muster:** ein Fall in `VertragsmusterTest`, dazu ein Auftrag `fakten_muster` in einer Migration, damit auch schon gelesene Dokumente davon haben. `V53__vertrag.sql` zeigt, wie.

| Adresse unter `/api`                     | Zweck                                                                           |
| ---------------------------------------- | ------------------------------------------------------------------------------- |
| `GET /vertraege`                         | Laufende und beendete Verträge und die Summen                                   |
| `POST /vertraege`                        | Einen Vertrag von Hand anlegen                                                  |
| `GET /vertraege/{nummer}`                | Ein Vertrag mit Fundstellen und Dokumenten, `nummer` ist eines seiner Dokumente |
| `PUT /vertraege/{nummer}/angaben`        | Eigene Angaben speichern                                                        |
| `PUT /vertraege/{nummer}/frist`          | Den Kündigungstag unter die Fristen nehmen oder wieder heraus                   |
| `GET`, `PUT /dokumente/{nummer}/vertrag` | Zu welchem Vertrag ein Dokument gehört                                          |

## Regelmäßige Dokumente

Fehlt der Kontoauszug vom November, merkt es die Wühlmaus. Wie bei den [Verträgen](#verträge) ist nichts davon gespeichert: Die App rechnet die Reihen bei jedem Aufruf aus den Dokumenten aus, die die Person sehen darf. In der Tabelle `erwartung` steht nur, was jemand dazu entschieden hat. Ein LLM ist nicht beteiligt. Selbst abrufen kann die Wühlmaus nichts.

1. **Reihen bilden:** `Reihenbildung` legt zusammen, was denselben Absender, dieselbe Art und denselben Besitzer hat. Rechtsformen wie „GmbH“ zählen beim Absender nicht. Laufen bei einem Absender zwei Vertragsnummern, IBANs oder Kundennummern nebeneinander, sind es zwei Reihen. Folgt eine Nummer auf die andere, geht dieselbe Reihe weiter.
2. **Rhythmus erkennen:** `Zeitreihe` vergleicht die Abstände der letzten zwölf Dokumente. Ab vier Dokumenten erkennt sie einen monatlichen Rhythmus, ab drei einen vierteljährlichen, halbjährlichen oder jährlichen.
3. **Vorschlagen:** Die App fragt, ob sie darauf achten soll. Erst wenn jemand zustimmt, meldet sie, was fehlt.
4. **Melden:** Nach einer Karenz, etwa zwei Wochen bei monatlichen Dokumenten, gilt eines als ausgeblieben. Die Zahlen stehen in `Rhythmus`.

- **Welcher Tag:** Maßgeblich ist das Datum im Dokument. Gezählt wird immer vom vorigen aus, ein neuer Tag im Monat stört also nicht. Deshalb heißt es „etwa vom“. Eine Korrektur zwischendurch verschiebt nichts.
- **Im Zweifel still:** Dokumente ohne erkannte Nummer oder ohne Besitzer füllen Lücken in jeder Reihe, zu der sie gehören könnten. Zufällige Rechnungen ergeben in `ZeitreiheTest` bei höchstens einer von zwanzig Mengen einen Rhythmus.
- **Fehlt nicht:** Gab es einmal keines, lässt sich dieser eine Tag abhaken. „Kommt nicht mehr“ beendet die ganze Erwartung. Beides gilt für alle, die das Dokument sehen, jeder von ihnen darf es ändern, und im [Verlauf](#verlauf) steht es als `erwartung_geaendert`.
- **Zurück** reicht die Suche nach Lücken drei Jahre.
- **Kontoexporte** zählen nicht mit, sie überschneiden sich und kommen, wann jemand sie herunterlädt.
- **Tempo:** 20.000 Dokumente in 400 Reihen brauchen auf dem Entwicklungsrechner rund eine Sekunde. Vollständig geladen wird deshalb nur das neueste Dokument jeder Reihe.

| Adresse unter `/api`                  | Zweck                                                                 |
| ------------------------------------- | --------------------------------------------------------------------- |
| `GET /erwartungen`                    | Alle Reihen mit dem, was fehlt, auch vorgeschlagene und abgeschaltete |
| `PUT /erwartungen/{nummer}`           | Darauf achten oder nicht mehr, `nummer` ist eines der Dokumente       |
| `PUT /erwartungen/{nummer}/entfallen` | An einem Tag fehlt keines, oder doch                                  |

## Vergleich mit dem Vorjahr

Sind die Heizkosten um 30 % gestiegen, fällt es auf. Das Modul `vergleiche` stellt Abrechnungen und Bescheide ihrem Vorgänger gegenüber und meldet Verträge, die teurer geworden sind. Gespeichert ist davon nichts, die App rechnet es bei jedem Aufruf aus den Dokumenten aus, die die Person sehen darf. Ein LLM ist nicht beteiligt, denn es verliest sich bei Zahlen zu leicht.

1. **Worum es geht:** `Abrechnungskopf` liest aus der Überschrift, was abgerechnet wird, und den Zeitraum. Steht keiner da, gilt die Jahreszahl der Überschrift für das ganze Jahr. Bei einer einfachen Rechnung genügt eine Jahreszahl nicht.
2. **Vorgänger finden:** `Vorgaengersuche` verlangt denselben Absender, denselben Besitz und dieselbe Sache. Vertragsnummer, Kassenzeichen, Steuernummer und Ähnliches dürfen sich nicht widersprechen. Quartale vergleicht sie mit demselben Quartal im Vorjahr. Passen zwei gleich gut, vergleicht sie nichts.
3. **Werte lesen:** `Posten` nimmt Zeilen, die aus einer Bezeichnung und einem Betrag oder einer Menge bestehen. Was in einem Dokument mehrmals mit verschiedenen Werten steht, fehlt.
4. **Gegenüberstellen:** `Gegenueberstellung` vergleicht nur, was in beiden steht, und merkt sich beide Fundstellen.

- **Auffällig** ist eine Abweichung ab 10 % und 20 €, nach oben und nach unten. Abschläge, Nachzahlungen und Guthaben stehen nur dabei: Sie sagen nichts darüber, was etwas gekostet hat.
- **Verschieden lange Zeiträume** sind gekennzeichnet, sobald sie sich um mehr als zehn Tage unterscheiden. Die Prozente sind dann auf den Tag gerechnet, und nichts davon gilt als auffällig.
- **Preiserhöhungen aus Schreiben:** `Preiserhoehungen` vergleicht die Kosten in den Dokumenten eines laufenden [Vertrags](#verträge), Gesamtbeträge nur mit Gesamtbeträgen und Abschläge nur mit Abschlägen. Sonst genügt ein Satz wie „von 39,95 € auf 44,95 €“, den `Preissatz` liest.
- **Preiserhöhungen aus Buchungen:** `Preisreihe` sucht in den [Kontobewegungen](#kontobewegungen) regelmäßige Abbuchungen. Monatlich braucht sie zwei zum alten und zwei zum neuen Preis. Eine Buchung gehört zu einem Vertrag, wenn dessen Nummer im Zweck steht oder nur ein Vertrag zu diesem Empfänger passt.
- **Zeit:** Preiserhöhungen zählen zwölf Monate lang. Abrechnungen stehen in der Liste, wenn ihr Zeitraum vor höchstens 30 Monaten endete, je Reihe nur die neueste.
- **Tempo:** Bei 20.000 Dokumenten, davon fast alle Abrechnungen und 100 Verträge, dauert ein Aufruf auf dem Entwicklungsrechner rund zwei Sekunden. Die meiste Zeit braucht das Lesen der Überschriften.
- **Prüfen:** `VorgaengersucheTest` verlangt, dass aus allen [Testdokumenten](#testdokumente) genau die richtigen Paare entstehen.

| Adresse unter `/api`                | Zweck                                                                             |
| ----------------------------------- | --------------------------------------------------------------------------------- |
| `GET /vergleiche`                   | Alle Abrechnungen mit Vorgänger und alle Preiserhöhungen                          |
| `GET /dokumente/{nummer}/vergleich` | Dasselbe für ein Dokument, leer, wenn es keinen Vorgänger und keine Erhöhung gibt |

## Steuermappe

Übers Jahr sammeln sich die Belege für die Steuererklärung von selbst. Auch hier rechnet die App bei jedem Aufruf aus den Dokumenten, die die Person sehen darf. In der Tabelle `steuerbeleg` steht nur, was jemand entschieden hat. Ein LLM ist nicht beteiligt, und was steuerlich zählt, beurteilt die App nicht.

1. **Erkennen:** `Belegregeln` entscheidet nach Art, Titel, Absender und Text, ob ein Dokument dazugehört und zu welchem `Steuerthema`. Bei Sicherem wie einer Spendenbescheinigung oder einer Handwerkerrechnung steht es gleich in der Mappe. Bei Unsicherem wie einem Laptop oder einem Arztbesuch fragt die App. Bis jemand zustimmt, fehlt es in Summen und Paket.
2. **Jahr:** Es gilt das eingetragene, sonst das aus der Überschrift, denn „Lohnsteuerbescheinigung für 2024“ kommt erst 2025. Danach zählen das Jahr der Einordnung und das Datum.
3. **Betrag:** Es gilt der eingetragene, sonst der passende [Fakt](#fakten), sonst ein eindeutig beschrifteter im Text. Findet sich keiner, heißt es „ohne Betrag“ statt einer geratenen Zahl. Summen gibt es nur je Thema.
4. **Fehlendes:** Gab es im Vorjahr etwas von einem Absender und in diesem Jahr nicht, meldet das die App, 30 Tage nachdem es wieder fällig war. Das gilt für Themen, die jedes Jahr wiederkehren (`Steuerthema.jaehrlich`), und für Belege, die es auch im Jahr davor gab. „Fehlt nicht“ merkt sie sich am Beleg des Vorjahrs.

- **Welches Jahr zuerst:** bis Ende Juli das vorige, danach das laufende. Ist dort nichts, das andere.
- **Entscheidungen** gelten für alle, die das Dokument sehen, jeder von ihnen darf sie ändern. Im [Verlauf](#verlauf) stehen sie als `steuerbeleg_geaendert`.
- **Hinweise** gibt es, wenn ein Betrag von einem Bild abgelesen und noch nicht geprüft ist, und wenn zwei Belege in Absender, Tag und Betrag gleich sind.
- **Paket:** `Steuerpaket` schreibt ein ZIP mit den Originalen in einem Ordner je Thema und einem Inhaltsverzeichnis als PDF mit den Summen. Es ist immer deutsch, weil es ans deutsche Finanzamt oder in die Steuerberatung geht. Fehlt eine Datei gerade in der Ablage, steht das im Verzeichnis.
- **Neue Regel:** eine Zeile in `Belegregeln.REGELN`, die erste passende gilt. Dazu gehört ein Beispiel in `BelegregelnTest`.
- **Tempo:** 5.000 Dokumente brauchen auf dem Entwicklungsrechner rund eine halbe Sekunde. Deshalb sucht `Wortanfang` nur an Wortanfängen. Ein gewöhnlicher regulärer Ausdruck brauchte dafür mehr als doppelt so lange.

| Adresse unter `/api`                             | Zweck                                                           |
| ------------------------------------------------ | --------------------------------------------------------------- |
| `GET /steuermappe`                               | Belege, Vorschläge, Ausgeschlossenes und Fehlendes eines Jahres |
| `GET /steuermappe/{jahr}/paket`                  | Das Paket als ZIP                                               |
| `GET`, `PUT /dokumente/{nummer}/steuerbeleg`     | Wie ein Dokument in der Mappe steht, aufnehmen und ausschließen |
| `PUT /dokumente/{nummer}/steuerbeleg/nachfolger` | Ob im Jahr darauf wieder einer zu erwarten ist                  |

## Käufe und Garantien

„Die Waschmaschine ist kaputt“ soll Beleg, Garantieende, Anleitung und einen Entwurf für die Reklamation bringen. Das Modul `kaeufe` rechnet bei jedem Aufruf aus den Dokumenten, die die Person sehen darf. In den Tabellen `kauf` und `kaufunterlage` steht nur, was jemand entschieden hat. Ein LLM ist nicht beteiligt.

1. **Erkennen:** `Kaufregeln` sucht in Rechnungen und Quittungen nach Zeilen mit Name und Betrag und vergleicht sie mit den Dingen, die man behält (`Warenwoerter`). Dazu kommen Kaufverträge, außer für Immobilien. Rechnungen für Strom, Tarife oder Arbeitsstunden zählen nicht. Je Beleg gibt es einen Kauf, was sonst noch darauf steht, nennt die App dazu.
2. **Unterlagen:** Eine Anleitung oder Garantiekarte gehört sicher dazu, wenn Seriennummer oder Art und Marke übereinstimmen. Passt nur die Art, ist sie ein Vorschlag, höchstens zehn je Kauf. Solange niemand zustimmt, zählt sie nicht, auch nicht für die Garantie.
3. **Garantie:** `Garantieangabe` liest „Garantie bis 16.02.2029“ und „3 Jahre Garantie“ aus dem Beleg und den sicheren Unterlagen. Eine Dauer zählt ab dem Kauf. Nennt das Dokument einen anderen Beginn oder keinen, steht das dabei. Zusagen mit Bedingung, etwa nach einer Registrierung, zählen nicht. Widersprechen sich die Dokumente, stehen alle Angaben da.
4. **Unbekannt:** Nennt kein Dokument eine Garantie und hat niemand ein Ende eingetragen, heißt es „Garantieende unbekannt“. Die gesetzliche Gewährleistung rechnet die App nicht aus, sie weist nur auf sie hin.
5. **Reklamation:** Den Brief entwirft der Baustein aus [Schreiben](#schreiben). Betreff und Text nennen den gekauften Gegenstand. Was nicht funktioniert, schreibt die Person selbst. Ohne Absender am Beleg gibt es keinen Entwurf.

- **Entscheidungen** (anderer Name, Kaufdatum, Garantieende, „Kein Kauf“, „Gehört dazu“) gelten für alle, die das Dokument sehen, jeder von ihnen darf sie ändern. Im [Verlauf](#verlauf) stehen sie als `kauf_geaendert` und `kaufunterlage_geaendert`. Ein eingetragenes Garantieende geht vor.
- **Chat:** Wer eine Sache nennt, die kaputt ist, bekommt alles auf einmal. Die App sucht zuerst in den eigenen und gemeinsamen Dokumenten, dann in allen sichtbaren. Kommen mehrere Käufe infrage, fragt sie nach.
- **Neues Ding:** ein Wort in `Warenwoerter`, gleichbedeutende in dieselbe Zeile. Dazu gehört ein Beispiel in `KaufregelnTest`.
- **Tempo:** Bei 20.000 Dokumenten, davon 8.000 Rechnungen, braucht die Liste auf dem Entwicklungsrechner rund zwei Sekunden. Der Überblick zählt die Käufe bei jedem Öffnen. Deshalb prüft `Kaufregeln` erst mit `contains`, bevor ein regulärer Ausdruck den ganzen Text durchsucht.

| Adresse unter `/api`                                  | Zweck                                                                   |
| ----------------------------------------------------- | ----------------------------------------------------------------------- |
| `GET /kaeufe`                                         | Alle Käufe mit Garantie, Unterlagen und Vorschlägen, der neueste zuerst |
| `GET`, `PUT /dokumente/{nummer}/kauf`                 | Was für ein Dokument gilt, Angaben ändern, aufnehmen und ausschließen   |
| `PUT /dokumente/{nummer}/kauf/unterlagen/{unterlage}` | Ob ein anderes Dokument dazugehört                                      |

## Notfallmappe

Unter „Überblick“, „Notfallmappe“ richtet jede Person ihren eigenen Teil ein. Das PDF soll jemand verstehen, der die Wühlmaus nie gesehen hat, deshalb nennt es keine Nummern oder Seiten der App. Das Modul `notfall` stellt es jedes Mal neu zusammen (`Notfallmappen`, `Mappendruck`), gespeichert wird es nirgends.

1. **Erkennen:** `Notfallregeln` entscheidet nach Titel und Überschriften, ohne LLM. Steht „Vorsorgevollmacht“ im Titel, gehört das Dokument von selbst dazu. Steht es nur im Text, oder ist es ein Antrag oder Widerruf, fragt die App. Dazu kommen laufende [Verträge](#verträge) und je Konto der neueste Kontoauszug. Ist der älter als zwei Jahre, ist er nur ein Vorschlag.
2. **Auswählen:** Es zählen eigene und gemeinsame Dokumente. Was die Person dazu entscheidet, steht in `notfalleintrag` und gilt nur für ihre Mappe. Aufgenommenes bleibt, auch wenn es ein neueres gibt, darauf weist die App hin. Ausschließen gilt für die ganze Reihe, sonst rückte der vorige Kontoauszug nach.
3. **Beschränktes** fehlt, bis die Person, der es gehört, es eigens einschaltet. Das gilt auch für alles, was die App nur daraus weiß, etwa die Kosten eines Vertrags. Wird ein Dokument später beschränkt, fällt es wieder heraus, außer sie hatte dem schon zugestimmt.
4. **Papier:** Als sicher gilt ein Ort nur, wenn ihn jemand bestätigt hat. Sonst steht „NICHT BESTÄTIGT“ dabei.

- **Haushalt:** Wer zustimmt, dessen Teil steht auch in der gemeinsamen Mappe, die alle mit einem Konto herunterladen können. Jeder Teil entsteht mit den Rechten seiner Person (`Mappenteile`), Gemeinsames steht nur einmal darin.
- **Zugangsdaten:** Gefragt ist nur, wo sie liegen. Was nach einem Passwort oder einer PIN aussieht, lehnt `Geheimnispruefung` ab. Sie ist nur eine Hilfe gegen Versehen und erkennt nicht alles.
- **Kopien** liegen auf Wunsch als Anhang hinten, ein Bild je Seite, höchstens 20 Seiten je Dokument und 60 je Person. Fehlt die Datei, steht dort der gelesene Text. Wird etwas erst später zu lang, sagt das PDF, dass die Kopie nicht vollständig ist.
- **Nie im offenen Archiv:** Die App merkt sich die Prüfsumme jedes PDFs, das sie herausgibt (`AusgegebeneMappen`). Kommt es über den Eingang, eine Quelle, das Hochladen oder eine E-Mail zurück, wird daraus kein Dokument. Eine veränderte oder neu gespeicherte Datei und einen Scan des Ausdrucks erkennt sie nicht. Ein neuer Weg für Dateien in die App muss `AusgegebeneMappen.enthalten` selbst fragen.
- **PDF setzen:** `PdfSatz` im Modul `texte` übernimmt Absätze, Überschriften, Seitenzahlen und Bilder. Das Inhaltsverzeichnis der Steuermappe benutzt ihn auch.
- **Neue Regel:** ein Wort in `Notfallregeln.REGELN`. Dazu gehört ein Beispiel in `NotfallregelnTest`.

| Adresse unter `/api`                          | Zweck                                                        |
| --------------------------------------------- | ------------------------------------------------------------ |
| `GET /notfallmappe`                           | Die eigene Mappe und wessen Teil in der des Haushalts steht  |
| `PUT`, `DELETE /notfallmappe`                 | Einrichten, Angaben ändern und auflösen                      |
| `GET /notfallmappe/pdf`                       | Die Mappe als PDF, mit `haushalt=true` die des Haushalts     |
| `GET`, `PUT /dokumente/{nummer}/notfallmappe` | Wie ein Dokument in der Mappe steht, aufnehmen, ausschließen |

## Umzug und neue Bankverbindung

Unter „Überblick“, „Umzug oder neue Bankverbindung“ trägt eine Person ein, was sich ab wann ändert. Das Modul `mitteilungen` stellt daraus zusammen, wer es erfahren muss. Die Liste entsteht bei jedem Aufruf neu, ohne LLM. In `angabenwechsel` stehen die neuen Werte, höchstens ein Vorhaben je Person, in `mitteilung` der Stand je Empfänger. Beides sieht nur sie selbst.

1. **Zusammentragen** (`Empfaengersuche`): Es zählen eigene und gemeinsame Dokumente, die die Person sehen darf. Jeder Empfänger nennt seine Gründe:
   - jeder [Vertrag](#verträge), der nicht beendet ist
   - Behörden, Versicherungen, Banken und Arbeitgeber unter den Absendern (`Absenderregeln`)
   - regelmäßige Zahlungen und Geldeingänge aus [Kontoexporten](#kontobewegungen) der letzten 30 Monate (`Zahlungsreihen`)
2. **Zusammenfassen:** Verschiedene Schreibweisen desselben Absenders sind einer. Eine Zahlung gehört dazu, wenn der Verwendungszweck eine Vertragsnummer nennt oder die Namen zusammenpassen. Weicht der Name im Export ab, steht er trotzdem beim Grund. Ist die Zuordnung nicht eindeutig, bleiben es zwei Empfänger: Doppelt fällt auf, vergessen nicht.
3. **Unsicheres** steht unter „Vielleicht auch“, zum Beispiel vermutlich beendete Verträge, ein einzelner Jahresbeitrag oder wer nur öfter schreibt. Der Überblick zählt nur Sichere.
4. **Mitteilen:** Jeder bekommt ein eigenes [Schreiben](#schreiben), das die Person einzeln prüft und bestätigt. Einen Sammelversand gibt es nicht, `MitteilungenTest` prüft das. Geht die E-Mail hinaus, steht der Empfänger von selbst auf „Verschickt“ (`Mitteilungsstaende` als `Versandfolge`). Briefe vermerkt sie selbst.
5. **Meine Angaben:** Auf Wunsch kommen die neuen Werte ab dem Stichtag in [Meine Angaben](#meine-angaben). Bis dahin gelten dort die bisherigen.

- **Geänderte Werte:** Wer verschickt oder erledigt war, ist wieder offen, denn er weiß jetzt etwas Falsches. „Nicht nötig“ bleibt.
- **Schlüssel:** Ein Empfänger ist über den Kern seines Namens gespeichert, nicht über ein Dokument. Bekommt eine Zahlung später einen Vertrag, übernimmt er ihren Stand (`Gefunden.frueher`).
- **Grenzen:** Zahlungen kennt die App nur aus Exporten, nicht aus Kontoauszügen als PDF. Fehlen Exporte, sagt die Seite das, sonst nennt sie den Zeitraum. Ohne Dokument gibt es kein Schreiben, dort führt ein Knopf zum Anlegen eines Vertrags.
- **Tempo:** Bei 20.000 Dokumenten mit 1.500 Verträgen und 8.000 Buchungen braucht die Liste auf dem Entwicklungsrechner gut drei Sekunden, fast alles davon für die Verträge. Der Überblick rechnet sie nur, solange ein Vorhaben läuft.
- **Neue Regel:** ein Wort in `Absenderregeln` oder `Zahlungsreihen`. Dazu gehört ein Beispiel im Test daneben.

| Adresse unter `/api`          | Zweck                                                        |
| ----------------------------- | ------------------------------------------------------------ |
| `GET /mitteilungen`           | Was sich ändert und die Liste mit Gründen und Stand          |
| `PUT`, `DELETE /mitteilungen` | Beginnen oder die Werte ändern, beenden                      |
| `PUT /mitteilungen/stand`     | Stand eines Empfängers                                       |
| `POST /mitteilungen/angaben`  | Die neuen Werte ab dem Stichtag in „Meine Angaben“ eintragen |

## Meine Angaben

Unter „Einstellungen“, „Meine Angaben“ steht je Person, was Formulare und Schreiben immer wieder brauchen: Anschrift, Geburtsdatum, Bankverbindung, Steuernummern und so weiter (`Stammdatenart`). Das Modul `stammdaten` übernimmt nichts von selbst.

- **Nur die Person selbst** sieht und ändert ihre Angaben, auch der Verwalter kommt nicht heran. Das sichert der Zeilenschutz auf `stammdatum`. Eine Adresse für die Angaben anderer gibt es nicht.
- **Verlauf:** Ein neuer Wert kommt dazu, der alte bleibt als früherer stehen. Geändert wird ein Eintrag nie, nur entfernt. Welcher heute gilt, folgt aus `gueltig_ab`. Ein Wert mit einem späteren Tag wartet, bis er gilt. Nach „gültig bis“ bleibt ein Wert stehen und heißt abgelaufen, bis es einen neuen gibt.
- **Herkunft:** selbst eingetragen oder aus welchem Dokument. Eine bestätigte Angabe ist eine eigene Aussage der Person. Sie bleibt deshalb, wenn jemand das Dokument endgültig löscht, nur der Verweis verschwindet. Darf die Person das Dokument nicht mehr sehen, nennt die App es nicht.
- **Vorschläge** rechnet `Angabenvorschlaege` bei jedem Aufruf aus den [Fakten](#fakten) aus. Ohne eigene Angabe schlägt es den neuesten Wert vor, sonst nur einen anderen aus einem neueren Dokument. Selbst Eingetragenes zählt ab dem Tag des Eintrags. Dokumente ohne bekanntes Datum ändern nie etwas an einer vorhandenen Angabe.
- **Kein Vorschlag** kommt für frühere Werte, denn manche schreiben noch lange an die alte Anschrift, für Abgelehntes (`stammdatum_abgelehnt`, verschwindet mit dem Dokument), für Nummern mit falscher Prüfziffer und für Anschriften, die sich nur durch höchstens zwei verlesene Buchstaben unterscheiden.
- **Nicht aus Dokumenten** kommen Geburtsort, Telefonnummer und E-Mail-Adresse. Dort lässt sich ohne LLM nicht sicher sagen, wem sie gehören.
- **Name des Kontos:** `Personenangaben` vergleicht mit dem Namen, der beim Konto steht. Heißt es nur „Anna“, passt auch eine andere Anna. Deshalb bestätigt immer die Person. Wer später ein Konto bekommt, bekommt Vorschläge nur aus Dokumenten, die danach gelesen werden.
- **Tempo:** Gehören einer Person 20.000 Dokumente mit je einer Anschrift und einer IBAN, dauert ein Aufruf auf dem Entwicklungsrechner rund eine halbe Sekunde.
- **Im Chat:** „Meine neue Anschrift ist …“ bereitet eine [Bestätigungskarte](#änderungen-aus-dem-chat) vor (`AngabeEintragen`, `Angabeneintrag`), „Zeig mir meine Angaben“ zeigt sie (`AngabenZeigen`). Was davon heute gilt, sagt [Welcher Wert gilt](#welcher-wert-gilt).

| Adresse unter `/api`           | Zweck                                                          |
| ------------------------------ | -------------------------------------------------------------- |
| `GET /stammdaten`              | Eigene Angaben mit Verlauf und Vorschläge                      |
| `POST /stammdaten`             | Neuen Wert eintragen, der bisherige bleibt als früherer stehen |
| `POST /stammdaten/vorschlaege` | Vorschlag übernehmen oder ablehnen                             |
| `DELETE /stammdaten/{id}`      | Einen Eintrag entfernen, auch einen früheren                   |

### Welcher Wert gilt

`AktuelleAngaben.zu(person, art)` entscheidet für Formulare, Chat und Schreiben gleich, welcher Wert heute gilt. Dafür vergleicht es die eigenen Angaben mit allen passenden [Fakten](#fakten). Gespeichert wird nichts. Es muss im Namen der betroffenen Person laufen (`Zugriff.alsPerson`), auch in Hintergrundarbeit: Es zählt nur, was sie sehen darf.

- **Der jüngste gültige Wert gewinnt.** Bei Dokumenten zählt der späteste Tag, für den eines ihn nennt (`gilt_ab`), nie der Tag des Einlesens. Eine eigene Angabe zählt ab dem Tag des Eintrags. Ein neueres Dokument schlägt sie also, auch ohne dass die Person schon zugestimmt hat. Steht der Tag eines Dokuments nicht fest, zählt es nur, wenn es sonst nichts gibt.
- **Angekündigtes** gilt ab seinem Stichtag. Bis dahin zählen auch neuere Dokumente nicht, die den Wert ohne diesen Tag nennen.
- **Abgelaufenes** gilt nicht, auch wenn es noch jemand nennt. Dann gilt der nächstältere Wert aus einem Dokument, nur bei Ausweisen nicht: Der ältere ist erst recht abgelaufen.
- **Kommt nicht infrage:** Abgelehntes, frühere eigene Werte, Nummern mit falscher Prüfziffer und alles, was nicht so aussieht wie eine solche Angabe.
- **Bleibt immer gleich** (Geburtsdatum, Steuer-ID und so weiter): Hier schlägt kein Dokument die eigene Angabe.
- **Verlesen:** Unterscheidet sich ein von einem Bild abgelesener Wert höchstens in zwei Zeichen von einem sicheren, gewinnt er nicht. Ist er neuer, steht er im Hinweis.
- **Gleichstand:** Bei demselben Tag gewinnt die eigene Angabe, dann der sicher gelesene Wert.

Spricht etwas gegen den Wert, nennt `hinweis` den Grund und `andere` die Alternative. `hinweistext()` macht daraus einen Satz:

| Hinweis            | Wann                                                                                                                                                         |
| ------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `ABGELAUFEN`       | Es gilt keiner mehr, oder ein neuerer ist abgelaufen                                                                                                         |
| `NEUER_ALS_ANGABE` | Der Wert steht in einem neueren Dokument, die Person hat einen anderen angegeben                                                                             |
| `WIDERSPRUCH`      | Ein anderer kommt noch vor, seit es den geltenden gibt, und zuletzt höchstens 180 Tage vor ihm. Ebenso ein Dokument ohne Datum, solange nichts bestätigt ist |
| `GEWECHSELT`       | Der Wert gilt seit weniger als 90 Tagen, davor galt ein anderer                                                                                              |

## Formulare

Hat ein Dokument Felder zum Ausfüllen, trägt die Wühlmaus darin ein, was sie von der Person sicher weiß. Das Ergebnis ist eine Kopie, das Original bleibt, wie es ist. Erkannt werden PDF mit Formularfeldern (AcroForm) und Word-Dateien und -Vorlagen mit Steuerelementen oder älteren Formularfeldern. Bei Scans, Fotos und PDF zum Ausdrucken sucht sie selbst, wo etwas hingehört, siehe [Formulare ohne Felder](#formulare-ohne-felder). PDF, die nur ein XFA-Formular enthalten, und Word-Dateien ohne Felder gehören nicht dazu.

1. **Lesen:** `Formularleser` in `texte` läuft wie jedes Lesen in einem eigenen Prozess. Er sucht die Felder und zu jedem die Beschriftung und stellt den Text samt Marken wie `[Feld 7: IBAN]` zusammen. Der Auftrag `formular_lesen` speichert beides in `formular` und `formularfeld`.
2. **Zuordnen:** `Feldpruefung.vermute` leitet mit festen Regeln aus Beschriftung und Überschrift ab, was in ein Feld gehört (`Formularangabe`). Das LLM sagt im Auftrag `formular_zuordnen` zu diesen Feldern nur, um wen es geht: die Person selbst, jemand anderen oder niemanden. Danach nimmt `Feldpruefung.entscheide` heraus, was mehrdeutig ist.
3. **Ansehen:** `Formularansichten` setzt bei jedem Aufruf die Angaben der Person ein, die gerade fragt. Gespeichert werden sie nirgends, so stimmen sie auch nach einem Umzug noch.
4. **Prüfen und ändern:** Die Seite `/dokumente/{nummer}/formular` zeigt Original und Entwurf und zu jedem Feld die Herkunft. Was die Person ändert, speichert `Formulareintraege` in `formulareintrag`.
5. **Speichern:** `Formulardateien.fuelle` schreibt die Werte in eine Kopie. Sie bleibt bearbeitbar. `Formulardateien.zeige` macht daraus Bilder der Seiten, auch zum Drucken. Zu Word-Dateien gibt es keine.
6. **Fertigstellen:** `Formularerledigung` merkt sich in `formular_erledigt`, dass jemand fertig ist. Auf Wunsch legt `Fassungen` in `dokumente` die Kopie zum Original.

- **Lieber leer als falsch:** Kästchen, Auswahllisten, „Ort, Datum“, Kontoinhaber, alte und neue Anschrift und alles Unbekannte lässt die App leer. Die Ansicht nennt zu jedem Feld den Grund (`Leergrund`). Was im Original schon eingetragen ist, bleibt stehen.
- **Kein Wert ohne Herkunft:** Werte kommen nie vom LLM, sondern wörtlich aus dem Namen des Kontos, aus [Meine Angaben](#meine-angaben) oder aus einem Dokument. Welcher gilt, entscheidet [`AktuelleAngaben`](#welcher-wert-gilt). Kunden- und Vertragsnummern gelten nur, wenn sie aus einem Dokument desselben Absenders stammen und es dort genau eine gibt.
- **Eigene Einträge gehen immer vor.** Die App ändert `formulareintrag` nie von sich aus, auch nicht nach erneutem Lesen oder mit einer neueren Angabe. Ein leerer Eintrag heißt, dass das Feld leer bleiben soll. Erst wenn die Person ihren Eintrag verwirft, gilt wieder der Vorschlag. Andere sehen ihn nicht, auch nicht im Verlauf.
- **Nummern der Felder** dürfen sich für dieselbe Datei nicht ändern, sonst stünden eigene Einträge im falschen Feld. Wer das Lesen ändert, darf also weder die Reihenfolge ändern noch andere Felder auslassen als bisher.
- **Erledigt** gilt für alle, die das Dokument sehen, und lässt sich im Verlauf zurücknehmen. Danach ändert sich an den Feldern nichts, bis jemand das Formular wieder öffnet. Mit einer neuen Datei ist es wieder offen. Die Frist bleibt davon unberührt.
- **Fassungen** liegen als „… ausgefüllt“ im selben Ordner wie das Original und ziehen mit ihm um. In `datei` haben sie `fassung_am`. Wer das Original sieht, sieht auch sie, das sagt die Seite vor dem Ablegen. Löschen kann sie nur, wer sie abgelegt hat. Die App liest und durchsucht sie nicht. Abfragen, die das Original suchen, müssen sie mit `fassung_am is null` ausschließen.
- **Unterschreiben** kann die App nur mit der eigenen hinterlegten Unterschrift, siehe [Unterschrift](#unterschrift).
- **Offene Formulare** (`OffeneFormulare`) stehen in den [Neuigkeiten](#neuigkeiten) und im [Überblick](#überblick). Vordrucke aus dem Altbestand zählen nur mit einer Frist.
- **Im Chat** trägt „Trag die neue IBAN ein“ (`FormularAendern`) etwas in ein Formular ein, nach einer Bestätigungskarte. „Meine Angaben“ ändern sich dabei nicht.
- **Gelb in der Kopie** sind Werte, die von einem Bild abgelesen und noch ungeprüft sind oder zu denen es einen Hinweis gibt. Nach dem Bestätigen ist nur noch gelb, wozu es einen Hinweis gibt.
- **Namen** teilt die App nur, wenn der des Kontos aus genau zwei Wörtern besteht. Besteht er nur aus einem, bleibt das Feld leer.
- **Wen es betrifft:** den Besitzer des Dokuments, sonst die [Verantwortlichen](#verantwortliche). Andere sehen, wen es betrifft, und können es ausdrücklich mit ihren eigenen Angaben ausfüllen (`trotzdem`). Die Angaben anderer bekommt niemand zu sehen.
- **Nicht zu füllen** sind unterschriebene PDF und solche, deren Schutz das Ausfüllen verbietet.
- **Ohne LLM** wartet die Zuordnung. Das Ersatzmodell springt nicht ein.
- **Neue Beschriftung:** ein Muster in `Feldpruefung` ergänzen und ein Beispiel in `FeldpruefungTest`. Danach [messen](#formulare-messen).

| Adresse unter `/api`                                        | Zweck                                                                                  |
| ----------------------------------------------------------- | -------------------------------------------------------------------------------------- |
| `GET /formulare`                                            | Offene Formulare, das dringendste zuerst                                               |
| `GET /dokumente/{nummer}/formular`                          | Lage, Frist, alle Felder mit Wert, Herkunft oder Grund, abgelegte Fassungen            |
| `PUT /dokumente/{nummer}/formular`                          | Erledigt oder wieder offen, auf Wunsch mit abgelegter Fassung                          |
| `PUT /dokumente/{nummer}/formular/felder/{nr}`              | Ein Feld ändern. Ohne `wert` gilt wieder der Vorschlag                                 |
| `PUT /dokumente/{nummer}/formular/felder/{nr}/lage`         | Ein Feld verschieben, nur ohne Felder in der Datei oder die frei gesetzte Unterschrift |
| `DELETE /dokumente/{nummer}/formular/felder/{nr}/lage`      | Zurück an den alten Platz. Eigener Text verschwindet                                   |
| `POST /dokumente/{nummer}/formular/felder`                  | Platz für eigenen Text, nur ohne Felder in der Datei, oder für die Unterschrift        |
| `GET /dokumente/{nummer}/formular/datei`                    | Die gefüllte Kopie zum Speichern                                                       |
| `GET /dokumente/{nummer}/formular/seiten/{nr}/bild`         | Eine Seite davon als Bild, mit `druck` ohne Gelb                                       |
| `GET`, `DELETE /dokumente/{nummer}/formular/fassungen/{id}` | Eine abgelegte Fassung holen oder löschen                                              |

### Formulare ohne Felder

Auf Scans, Fotos und PDF, deren Datei keine Felder kennt, erkennt `Papierformular` sie am Aussehen. Danach gilt alles wie bei anderen Formularen, nur `formular.ohne_felder` ist gesetzt.

1. **Lohnt es sich?** Nur wenn auf den ersten 20 Seiten ein Wort aus `Papierformular.MERKMAL` steht, etwa „Antrag“ oder „ausfüllen“. Bei Scans wartet die Suche, bis alle Seiten erkannt sind. Wer das Muster ändert, muss schon gelesene Dokumente mit einer Migration neu einreihen wie in V62.
2. **Linien:** `Liniensuche` findet auf dem gerade gerichteten Bild Linien, auch gepunktete, umrandete Zellen und Kästchen. Schrift kennt sie nicht.
3. **Felder:** `Feldsuche` bringt sie mit den Wörtern der Texterkennung zusammen: freier Platz über einer Linie oder in einer Zelle, Kästchen zum Ankreuzen, einzelne Kästchen je Zeichen. Schon Ausgefülltes ist kein Feld. Die Beschriftung sucht `Umfeld` wie bei PDF mit Feldern.
4. **Ein Formular** ist es ab drei beschrifteten Textfeldern. Sind keine Linien zu finden, genügen drei gängige Beschriftungen und ein deutliches Wort wie „Antrag“. Dann bleibt offen, wo die Felder liegen.
5. **Füllen:** Der Text steht fest auf der Seite, in Blau wie mit dem Kugelschreiber. Aus einem Foto wird dabei ein PDF. Felder ohne Platz fehlen in der Kopie, die Seite sagt das.

- **Unsicher** (`formular.unsicher`) ist die Erkennung, wenn die Schrift schlecht zu lesen ist, das Blatt schief liegt, viele Felder keine Beschriftung haben oder nur Beschriftungen zu finden waren. Dann zeigt die Seite gleich die Liste zum Abschreiben, mit Feld und Wert. Sonst ist sie einen Knopf entfernt.
- **Verschieben und ergänzen:** Was die Person verschiebt oder an Text ergänzt, steht je Person in `formularstelle`, siehe `Formularstellen`. Eigene Texte haben Nummern über 1000.
- **Nummern:** Eine neue Texterkennung kann andere Felder ergeben. Arbeitet schon jemand an dem Formular, behält es deshalb die bisherigen, solange die Datei dieselbe ist.
- **Lage** meint immer die Seite, wie sie zu sehen ist, in Zehntausendsteln. Auf schiefen Blättern bleibt der Text waagerecht und stimmt am Anfang des Felds am besten.
- **Grenzen:** Reihen für einzelne Zeichen, die nur kleine Striche statt Kästchen haben, gelten als eine Linie. Blasse gepunktete Linien gehen auf schlechten Scans verloren.

`PapierformularTest` prüft das mit drei erfundenen Vordrucken aus `Testpapier`, je als PDF, guter Scan, schlechter Scan und Foto. Dieselben Vordrucke dienten beim Bauen, mit echten Formularen ist noch nichts gemessen. Von den 100 Testdokumenten hält die App keines für ein Formular.

### Unterschrift

Unter „Meine Unterschrift“ (`/einstellungen/unterschrift`) zeichnet eine Person ihre Unterschrift oder lädt ein Foto davon hoch. Die App setzt sie in Formulare ein, die sich an diese Person richten.

- **Gespeichert** ist sie als PNG, verschlüsselt wie [Zugangsdaten](#zugangsdaten). `unterschrift` sagt nur, zu wem welcher Eintrag gehört. Ohne Hauptschlüssel ist sie nicht lesbar, das sagt die Seite dann.
- **Das Bild** stellt der Browser frei (`unterschrift-bild.ts`). Das ganze Foto bleibt auf dem Gerät. `Unterschriftsbild` prüft es im Backend, schneidet es zu und schreibt es neu, damit nichts anderes mitkommt.
- **Nur für die Person selbst:** `/api/unterschrift` kennt nur die eigene. Für die anderer Personen gibt es keine Adresse, auch nicht für den Verwalter. Wer Datenbank und Hauptschlüssel selbst verwaltet, kommt an beides.
- **Von selbst eingesetzt** wird sie nur, wenn klar ist, wer wo unterschreibt (`Unterschriftsregeln.vonSelbst`): Das Dokument gehört nur dieser Person, es gibt genau ein Unterschriftsfeld, dort ist niemand anderes genannt, und es ist kein Original auf Papier verlangt. Sonst genügt ein Tipp. Wen das Formular nicht betrifft, der kann dort auch nicht unterschreiben.
- **Entfernen** geht mit einem Tipp und gilt wie jeder [eigene Eintrag](#formulare), bis die Person sie wieder einsetzt.
- **Frei setzen:** Hat ein PDF, ein Scan oder ein Foto kein Feld dafür, sucht die Person den Platz selbst aus (`formularstelle.unterschrift`). In Word-Dateien setzt die App keine Unterschrift ein.
- **Zwei Fassungen:** Beim Ablegen entsteht eine „… unterschrieben“ und eine „… ausgefüllt“ ohne Unterschrift. Die unterschriebene hat `datei.unterschrieben`. Der Zeilenschutz zeigt sie nur der Person, die unterschrieben hat, und sie liegt immer im [beschränkten Bereich](#offen-und-beschränkt), auch wenn das Dokument offen ist.
- **Protokoll:** Jedes Speichern, Ablegen, Drucken und Verschicken steht als `unterschrift_verwendet` darin, das Ansehen auf der Seite nicht. Auch diese Einträge sieht nur die Person selbst, im Verlauf des Dokuments und unter „Meine Unterschrift“.
- **Original verlangt:** `Unterschriftsregeln.verlangtOriginal` sucht im Text nach Wendungen wie „im Original“ oder „eigenhändig unterschrieben“. Dann warnt die Seite. Neue Wendungen dort ergänzen, mit Beispiel in `UnterschriftsregelnTest`.

| Adresse unter `/api`     | Zweck                                                  |
| ------------------------ | ------------------------------------------------------ |
| `GET /unterschrift`      | Ob es eine gibt, seit wann und wofür sie benutzt wurde |
| `GET /unterschrift/bild` | Das eigene Bild                                        |
| `PUT /unterschrift`      | Hinterlegen oder ersetzen, als PNG in Base64           |
| `DELETE /unterschrift`   | Löschen. Abgelegte Fassungen bleiben                   |

### Formular verschicken

„E-Mail vorbereiten“ auf der Seite des Formulars führt zu `/versand/formular`. Dort stehen Vorschläge für den Empfänger, danach geht es weiter wie bei jeder [E-Mail](#e-mails-verschicken): Karte ansehen, bestätigen, erst dann geht etwas hinaus.

- **Entwurf:** Mit der Karte entstehen dieselben Fassungen wie beim Ablegen, aber mit `datei.versandkarte_id`. Bis zum Versand sieht sie nur, wer sie vorbereitet hat, sie liegen unter `Intern` und stehen in keiner Liste. Abfragen, die Fassungen zeigen, müssen sie ausschließen.
- **Gesperrt** ist das Formular für diese Person, solange die Karte offen ist oder läuft. Sonst passte sie nicht mehr dazu. Verwirft die Person die Karte, sind auch die Entwürfe weg. Ist die Sendung `unklar`, sperrt sie nicht mehr.
- **Nach dem Versand** (`Zustellung.schliesseAb`, `Formularversand.verschickt`) werden aus den Entwürfen gewöhnliche Fassungen beim Original, und das Formular ist erledigt. An der Fassung steht, an wen und wann sie ging, zu sehen nur für die Person, die sie verschickt hat.
- **Mit Unterschrift nur selbst:** Eine unterschriebene Fassung und einen Entwurf verschickt nur, von wem sie stammen. Das prüft `Fassungen.zumVersand` und noch einmal `bestaetige_versand()` in der Datenbank.
- **Empfänger** (`Formularempfaenger`): Vorschläge kommen aus dem Formular, aus der E-Mail, mit der es kam, und aus früheren Dokumenten desselben Absenders. Bei jedem steht, woher er ist.
- **Warnung vor Fälschungen:** Eine Adresse passt nur, wenn sie zu einer aus einem früheren Dokument des Absenders gehört, bei Firmen und Behörden genügt dieselbe Domain. Was im Formular selbst steht, beweist nichts. Auch andere Formulare und was mit ihnen kam zählen nicht, sonst machte eine Fälschung die nächste glaubwürdig. Eine Adresse mit Warnung setzt die App nie von selbst ein.
- **Word-Formulare** gehen als Word-Datei hinaus, in ein PDF umwandeln kann die App sie nicht.
- **Betreff und Text** schlägt die App immer auf Deutsch vor.
- **Im Chat** zeigt „Schick das Formular ab“ (`FormularSenden`) nur das Formular. Abschicken kann es allein die Person.

| Adresse unter `/api`                        | Zweck                                                |
| ------------------------------------------- | ---------------------------------------------------- |
| `GET /dokumente/{nummer}/formular/versand`  | Vorschläge für Empfänger, Betreff und Text           |
| `POST /dokumente/{nummer}/formular/versand` | Entwürfe und Karte anlegen. Hinaus geht dabei nichts |

`FormularversandTest` prüft beides bis zum Mailserver, auch ein gefälschtes Formular mit fremder Adresse.

### Formulare messen

`FormulargueteLauf` legt einem echten LLM die erfundenen Formulare aus `backend/src/test/resources/formulare/messung.txt` vor und schreibt `formulare.md` nach `backend/target/testsatz/<Modell>`. Ergebnisse stehen in [messungen/formulare.md](messungen/formulare.md).

```sh
WUEHLMAUS_TEST_LLM='http://localhost:11434/v1 qwen3:0.6b' ./mvnw test -Dtest=FormulargueteLauf
```

## Schreiben

Kündigung, Reklamation und Änderungsmitteilung sind derselbe Baustein (`Schreibenart`). Die Seite `/dokumente/{nummer}/schreiben/{art}` zeigt den Brief, wie er aus dem Drucker kommt, und daneben jede Angabe mit ihrer Herkunft. Dorthin führen „Kündigung vorbereiten“ am Vertrag, der Abschnitt „Schreiben“ am Dokument, die Liste beim [Umzug](#umzug-und-neue-bankverbindung) und der Chat.

1. **Anlass** (`Schreibenanlaesse`): Eine Kündigung braucht einen Vertrag, der noch läuft, und hängt an seinem wichtigsten Dokument. Die anderen beiden brauchen nur ein Dokument mit Absender.
2. **Angaben** (`Schreibenansichten`): Jede `Briefangabe` trägt eine `Briefherkunft`, die mit einem Tipp zur Stelle im Dokument, zum Vertrag oder zu „Meine Angaben“ führt. Ohne Herkunft gibt es keinen Wert.
3. **Text** (`Brieftexte`): feste Vorlagen, kein LLM. Ein Brief ist immer deutsch, auch wenn die Oberfläche es nicht ist.
4. **Brief** (`Briefbogen`): PDF nach DIN 5008 Form B, die Anschrift passt ins Fenster des Umschlags.

- **Nichts Eingesetztes wird gespeichert.** Der Entwurf entsteht bei jedem Aufruf neu und nur mit den Angaben der Person, die ihn ansieht. In `schreibeneintrag` steht, was sie selbst eingetragen hat. Das geht vor, ist nur für sie zu sehen und lässt sich je Feld oder ganz verwerfen. Nach dem Versand ist es gelöscht, nach dem Ablegen nicht.
- **Lieber leer als falsch:** Die Anschrift der Firma sucht `Firmenanschriften` in Dokumenten dieses Absenders. Findet sich keine, steht nur der Name da, mit Hinweis. Eine neue IBAN bietet die Seite nur an, eingesetzt wird sie mit einem Tipp. Ohne sicheren Kündigungstag heißt es „zum nächstmöglichen Termin“.
- **Was fehlt,** nennt die Seite. Ohne Name, Empfänger, Betreff und Text, ohne Grund der Reklamation und ohne neue Angabe lässt sich nichts drucken, ablegen oder verschicken.
- **Änderungsmitteilung:** Zieht die Person gerade [um](#umzug-und-neue-bankverbindung), stehen neue Anschrift, neue IBAN und Stichtag gleich darin. Als Absender gilt bis zum Stichtag die alte Anschrift. Hat sie mehrere Verträge bei der Firma, nennt der Brief alle Nummern.
- **Verlangte Form:** `Formvorgaben` sucht im Vertrag nach Sätzen zur Form der Kündigung, etwa „per Einschreiben“, „Schriftform“ oder „in Textform“. Die Seite zeigt den Satz mit seiner Fundstelle, denn beurteilen kann die App ihn nicht. Verlangt er Papier, warnt auch die Karte der E-Mail. Neue Wendungen dort ergänzen, mit Beispiel in `FormvorgabenTest`.
- **[Unterschrift](#unterschrift):** Von selbst nur, wenn das Dokument allein dieser Person gehört und kein Papier verlangt ist. Sonst bleibt Platz zum Unterschreiben.
- **Ablegen und verschicken** geht wie bei [Formularen](#formular-verschicken): Die Fassungen liegen beim Dokument (`datei.schreiben`), die unterschriebene sieht nur die Person selbst. Die E-Mail ist eine Karte, bis zu ihrer Bestätigung geht nichts hinaus, und so lange lässt sich am Schreiben nichts ändern.
- **Empfänger der E-Mail:** Bei einer Kündigung zählt auch der Vertrag selbst als Beleg für eine Adresse, sonst gelten die Regeln von `Formularempfaenger`.

| Adresse unter `/api/dokumente/{nummer}/schreiben` | Zweck                                                                           |
| ------------------------------------------------- | ------------------------------------------------------------------------------- |
| `GET`                                             | Welche Schreiben hier passen und welche schon abgelegt sind                     |
| `GET /{art}`                                      | Der Entwurf mit Angaben, Herkunft, Hinweisen und verlangter Form                |
| `PUT /{art}/felder/{feld}`                        | Eigener Eintrag. Leer lässt die Angabe weg, ohne Wert gilt wieder der Vorschlag |
| `DELETE /{art}/felder`                            | Alle eigenen Einträge verwerfen                                                 |
| `GET /{art}/datei`                                | Als PDF                                                                         |
| `GET /{art}/seiten/{nr}/bild`                     | Eine Seite als Bild, mit `druck` fein genug für Papier                          |
| `POST /{art}/ablage`                              | Zum Dokument legen                                                              |
| `GET`, `POST /{art}/versand`                      | Vorschlag für die E-Mail, Karte anlegen                                         |

Abgelegte Schreiben lädt und löscht man wie Fassungen eines Formulars unter `/formular/fassungen/{id}`.

## Hintergrundarbeit

Was länger dauert oder einen Neustart überstehen muss, läuft als Auftrag aus der Tabelle `auftrag`. Eine Art von Aufträgen ist eine Bean vom Typ `Auftragsart`, eingestellt wird mit `Auftraege.stelleEin` in `Zugriff.alsDienst`:

```java
auftraege.stelleEin(NeuerAuftrag.fuer("datei_pruefen")
        .mitAngaben(Map.of("datei", id.toString()))
        .nurEinmal("datei_pruefen:" + pruefsumme));
```

- **Kurz und wiederholbar:** Nach einem Absturz beginnt der Auftrag von vorn, spätestens eine Minute nachdem das Backend wieder läuft. `fuehreAus` muss das vertragen. Genau einmal wirksam ist nur der `Abschluss`, den es zurückgibt: Er läuft in derselben Transaktion, die den Auftrag als fertig vermerkt. Ergebnisse und Folgeaufträge gehören dorthin.
- **Fehler:** Wirft `fuehreAus` eine Ausnahme, folgen vier weitere Versuche nach 1, 4, 16 und 64 Minuten. Danach gilt der Auftrag als gescheitert, und unter „Einstellungen“ erscheint ein Hinweis. Andere Aufträge laufen währenddessen weiter.
- **Gescheiterte ansehen:** Der Verwalter sieht sie unter „Einstellungen“, „Gescheiterte Aufgaben“ (`GescheiterteAuftraege`, `/api/auftraege/gescheitert`) und kann einen oder alle einer Art wiederholen. Neu angestoßene (`wiederholt_am`) bleiben in der Liste, bis sie gelingen. Beides steht im Protokoll, als `auftrag_wiederholt` und `auftrag_verworfen`.
- **Verwerfen** löscht nichts: Der Auftrag bleibt `gescheitert` und bekommt `verworfen_am`. So behalten Kennzeichen und [Stand des Einlesens](#stand-des-einlesens) ihren Grund. Nachts läuft er nicht mehr von selbst an, wohl aber, wenn jemand das Dokument von Hand noch einmal lesen lässt.
- **Neue Art:** `bezeichnung` sagt in verständlichen Worten, was sie tut. Kennt nur das eigene Modul die Ursache eines Fehlers, liefert dort eine Bean vom Typ `Fehlerdeutung` die passende `Fehlerursache`, Beispiele sind `LlmFehlerdeutung` und `Ablagefehlerdeutung`.
- **Höchstdauer:** Nach 10 Minuten wird der Thread unterbrochen, `hoechstdauer` ändert das je Art. Arbeit, die darauf nicht reagiert, belegt ihren Platz weiter und gehört in einen eigenen Prozess.
- **LLM:** Arten mit `brauchtLlm` warten, bis `LlmBereitschaft` ein bereites LLM meldet. Nur Arten mit `gehtMitErsatzmodell` bekommen notfalls das Ersatzmodell, siehe [Wenn das LLM fehlt](#wenn-das-llm-fehlt). Sie laufen in einer eigenen Spur, einer nach dem anderen und neben den übrigen Aufträgen.
- **Fragen im Chat gehen vor:** Von der Frage bis zum Ende der Antwort und während des Verbindungstests (`Chatvorrang`) ruhen alle Arten mit `machtPlatz`: was das LLM braucht, Text gewinnen und erkennen und die Vektoren. Laufende Arbeit wird sofort unterbrochen und beginnt danach von vorn, ohne dass es als Versuch zählt. Wer viel rechnet, setzt `machtPlatz`, reagiert auf die Unterbrechung und gibt zurück, was schon fertig ist, so wie `Scanlesung`. Gemessen ist das in [messungen/vorrang.md](messungen/vorrang.md).
- **Reihenfolge:** Kleinere Zahlen in `vorrang` kommen zuerst. 100 ist die Vorgabe und gilt auch für alles, worauf jemand wartet. Neue Dokumente folgen mit 200 bis 600 je nach Schritt, der Altbestand mit 1.200 bis 1.600. Dafür sorgt `fuerAltbestand`. Laufende Arbeit am Altbestand macht für neue Dokumente nicht Platz, nach höchstens etwa 3 Minuten kommen sie an die Reihe.
- **Täglich:** Eine Art mit `taeglichUm` stellt sich selbst ein. War die Anwendung zu der Uhrzeit aus, holt sie den letzten Termin nach dem Start nach. Uhrzeiten gelten in der Zeitzone aus `wuehlmaus.zeitzone`.
- **Kennzeichen:** `nurEinmal` wirkt auch, wenn der frühere Auftrag schon beendet ist. Fertige Aufträge werden nach 30 Tagen entfernt, danach ist das Kennzeichen wieder frei.
- **Inhalte:** In `angaben` stehen am besten nur Kennungen. `letzter_fehler` kann Inhalte enthalten und wird nie angezeigt, dafür gibt es `ursache` und die Klassennamen in `fehlerklassen`. Die Liste nennt auch kein Dokument, denn der Verwalter darf nicht jedes sehen.

## LLM

Das LLM benutzt nur, wer sich von der Klasse `Llm` im Modul `modelle` mit `modell()` ein `ChatModel` von Spring AI holt. Adresse, Modell und Schlüssel stehen in der Datenbank, nicht in `application.yaml`.

- **Nicht bereit ist kein Fehler:** `modell()` wirft `LlmNichtBereit`, wenn keines eingestellt oder keines erreichbar ist. Der Aufrufer macht dann ohne LLM weiter. Es antwortet sofort aus dem gemerkten Stand, ein eigener Thread sieht alle 30 Sekunden nach.
- **Bereit** heißt: Der Server ist erreichbar, und das Modell hat im Verbindungstest geantwortet.
- **Angaben zum Modell:** `modell()` bringt sie mit. Dazu gehört, dass Modelle nicht lange nachdenken, sofern der Server diese Angabe annimmt. Eigene Angaben ergänzen sie, zum Beispiel ein Schema für die Antwort.
- **Heimnetz:** Ohne Bestätigung des Verwalters geht nichts an eine Adresse außerhalb. Das setzt der Ausgang durch, siehe [Verbindungen nach außen](#verbindungen-nach-außen).
- **Ersatzmodell:** Mit `Ersatzmodell.modell(schema)` antwortet das [mitgelieferte kleine Modell](#ersatzmodell), immer in einem festen Format. Es antwortet im [Chat](#wenn-das-ersatzmodell-antwortet) und ordnet [notfalls Dokumente ein](#wenn-das-llm-fehlt). Ob es da ist, fragt ein eigener Thread nur über die Liste der Modelle, denn eine Probe weckte es.
- **Verbindungstest:** `Verbindungstest` benutzt nur erfundene Texte. Neue Eigenarten von Servern bekommen einen Schalter in `LlmAttrappe`.

## LLM-PC wecken

`Weckdienst` im Modul `modelle` schaltet den PC mit dem LLM ein, wenn er schläft. Ausschalten kann die Wühlmaus ihn nicht, sie sagt ihm nur, [wann er wach bleiben soll](#llm-pc-wach-halten). Eingestellt wird das unter „Einstellungen“, gespeichert ist es in der Tabelle `einstellung`.

- **Schläft er?** `Llm.schweigt()` gilt, wenn vom Rechner gar nichts kommt. Weist er die Verbindung ab oder antwortet er mit einem Fehler, ist er wach. Dann hilft Wecken nicht.
- **Eine Frage im Chat** weckt ihn sofort, auch in der Ruhezeit. `Antworten` wartet dann, bis das LLM bereit ist, die eingestellte Zeit um ist, die Person abbricht oder „Jetzt kurz antworten“ tippt. In den beiden mittleren Fällen antwortet das [Ersatzmodell](#wenn-das-ersatzmodell-antwortet). Hintergrundarbeit läuft so lange weiter. Auch ein Entwurf für eine E-Mail weckt ihn.
- **Wartende Dokumente** wecken ihn gesammelt: ab einer Anzahl, sonst einmal am Tag zu einer Uhrzeit. In der Ruhezeit nicht. Ohne die Uhrzeit bliebe ein einzelnes Dokument vielleicht für immer liegen, deshalb gehören beide zusammen.
- **Ein Versuch für alle:** Fährt er schon hoch, wartet jede weitere Frage auf denselben Versuch. Alle 20 Sekunden geht das Signal noch einmal hinaus.
- **Wacht er nicht auf,** kommt der nächste Versuch erst nach `wuehlmaus.wecken.pause`, also nach 30 Minuten. Der Testknopf wartet nicht darauf.
- **Kein Ausfall:** Solange er nur schläft, steht nirgends, dass das LLM fehlt. `GET /api/zustand` nennt stattdessen unter `ersatzbetrieb` den `llmPc`.
- **LLM geändert:** Wird das LLM entfernt oder liegt es nicht mehr im Heimnetz, verschwindet auch das Wecken.

Das Signal schickt der Container `wecker`. Er besteht nur aus der Klasse `Wecker` im Image des Backends, ohne Spring, und läuft nur mit `COMPOSE_PROFILES=wecker`:

- **Netz des Geräts:** Wake-on-LAN ist ein Rundruf, und den leitet Docker aus seinen eigenen Netzen nicht weiter. Deshalb `network_mode: host`. Das Signal geht in jedes Netz des Geräts außer in die von Docker.
- **Kein Port:** Am Netz des Geräts könnte ihn sonst jeder im Heimnetz ansprechen. Das Backend erreicht ihn über einen Unix-Socket im Volume `wecker`.
- **Zwei Befehle:** `da` und `wecke` mit einer MAC-Adresse. Alles andere lehnt er ab. Er kennt weder Datenbank noch Dokumente und hat nur dieses eine Volume.
- **Beim Entwickeln** ist `wuehlmaus.wecken.wecker` leer, und das Backend sendet selbst.

| Adresse                            | Zweck                                                                      |
| ---------------------------------- | -------------------------------------------------------------------------- |
| `GET`, `PUT`, `DELETE /llm/wecken` | Einstellung samt letztem Versuch ansehen, ändern, entfernen, nur Verwalter |
| `POST /llm/wecken/test`            | Einen Versuch beginnen, nur Verwalter. Wie weit er ist, steht bei `GET`    |
| `POST /llm/wecken/programm`        | Neuer Schlüssel für das Programm auf dem PC, nur Verwalter                 |
| `GET /llm/bedarf`                  | Ob der PC wach bleiben soll, nur mit diesem Schlüssel                      |

**Testen:** `WeckenTest` schickt echte Wecksignale über den echten Wecker an einen simulierten PC und stellt die Uhr. `betrieb.sh` macht dasselbe mit den Containern über das Netz des Geräts. Mit einem echten PC, der schläft, ist es noch nicht ausprobiert.

### LLM-PC wach halten

Ein PC schläft nach seinem Energiesparplan ein, und dafür zählt nicht, dass sein LLM rechnet. Deshalb gibt es ein kleines Programm für den PC: `frontend/public/llm-pc/`, für Windows ein Skript für PowerShell 5.1, für Linux eines für Bash und systemd. Es fragt alle fünf Sekunden `GET /api/llm/bedarf`.

- **Gebraucht** wird der PC laut `Wachhalten`, solange jemand auf eine Antwort wartet, der PC hochfährt oder das LLM bereit ist und Aufträge dafür hat. Dazu kommt der eingestellte Nachlauf. Antwortet das LLM nicht, halten wartende Aufträge den PC nicht wach, sonst bliebe er das für immer.
- **Windows:** Das Programm meldet nur Bedarf an (`SetThreadExecutionState`). Einschlafen lässt den PC weiterhin Windows, das weiß selbst am besten, ob jemand daran sitzt. Seit Windows 11 schläft er sofort ein, wenn der Bedarf endet und die Leerlaufzeit schon um ist. Deshalb rechnet das Backend den Nachlauf ein.
- **Linux:** Das Programm sperrt den Ruhezustand mit `systemd-inhibit` und ruft danach selbst `systemctl suspend` auf, aber nur, wenn `IdleHint` von systemd sagt, dass niemand da ist.
- **Ausweis:** Das Programm hat kein Konto. Sein Schlüssel öffnet nur diese eine Adresse, gespeichert ist nur seine Prüfsumme. Die App setzt Adresse und Schlüssel beim Herunterladen ein. Wer es noch einmal herunterlädt, macht den alten Schlüssel ungültig.
- **Protokoll:** nginx schreibt diese Anfragen nicht mit, es wären 17.000 am Tag.

**Testen:** `deploy/pruefung/wachhalten.ps1` und `wachhalten.sh` richten das Programm unter echtem Windows und Linux ein und sehen beim Betriebssystem nach, ob es wach bleibt. Einschlafen können die Rechner bei GitHub nicht.

## Assistent

`Gespraeche` legt zu jeder Frage gleich zwei Zeilen in `nachricht` an: die Frage und die noch leere Antwort. Danach schreibt das LLM in einem eigenen Thread (`Antworten`), auch wenn niemand mehr zusieht. Gespeichert wird die Antwort, wenn sie zu Ende ist.

| `zustand`     | Heißt                                                                                                |
| ------------- | ---------------------------------------------------------------------------------------------------- |
| `laeuft`      | Die Antwort entsteht. Arbeitet niemand mehr daran, etwa nach einem Absturz, gilt sie als abgebrochen |
| `fertig`      | Das LLM hat sie von sich aus beendet                                                                 |
| `abgebrochen` | Die Person oder das Ende des Backends kam dazwischen. Was schon da war, bleibt stehen                |
| `gescheitert` | Kein Modell, keine oder nur eine halbe Antwort. Der Grund steht in `hinweis`                         |

`GET /api/gespraeche/{id}/antworten/{nachricht}` liefert eine Antwort als Server-Sent Events, immer von Anfang an:

1. `karten` mit bis zu fünf Dokumenten, die zur Frage passen, manchmal keinem.
2. `text`, so oft es neuen gibt, mit der Zahl der Zeichen davor (`ab`). Wer sich neu verbindet, ersetzt damit, was schon dasteht.
3. `wecken`, nur wenn die Antwort auf den [LLM-PC](#llm-pc-wecken) wartet: mit `beginn` und `bis`, und noch einmal ohne beide, wenn das vorbei ist. Es kommt vor dem ersten `text`.
4. `ende` mit der ganzen Nachricht. Erst jetzt stehen Quellen und unbelegte Nummern fest, und der Text kann sich noch leicht ändern.

- **Karten** sucht `Suche.passende`, bevor das LLM die Frage bekommt. Sie erscheinen deshalb sofort und auch ohne jedes Modell. [In wessen Dokumenten](#nach-wem-gefragt-ist) gesucht wird, steht in der Frage. Bei reinem Gruß oder Dank wird nicht gesucht.
- **Nach einer Nummer gefragt:** Das beantwortet die App [selbst aus den Fakten](#sofort-aus-den-fakten).
- **Fundort nie vom LLM:** `nachricht_dokument` speichert nur, welches Dokument mit welcher Seite es war. Titel, Absender und Ort kommen bei jedem Ansehen frisch aus der Datenbank. Darf die Person ein Dokument nicht mehr sehen, fehlt seine Karte auch in alten Gesprächen.
- **Nur für eine Person:** Ein Gespräch gehört nur der Person, die es führt. Für alle anderen gibt es das nicht, auch nicht für den Verwalter in der App. Selbst `wm_dienst` hat keine Rechte an den beiden Tabellen. Wer die Datenbank selbst verwaltet, kann sie lesen.
- **Passwörter:** `Passwortfilter` ersetzt offensichtliche durch „[Passwort entfernt]“, bevor die Nachricht gespeichert wird. Sicher ist das nicht: Ein gewöhnliches Wort mitten im Satz erkennt er nicht.
- **Verlauf:** Das LLM bekommt die letzten Fragen samt Antworten mit, höchstens 6.000 Zeichen. Fragen ohne Antwort fehlen, weil manche Modelle verlangen, dass sich beide abwechseln.
- **Grenzen:** 4.000 Zeichen je Nachricht, 20.000 je Antwort, eine Antwort zur Zeit je Gespräch. Kommt fünf Minuten lang kein Wort, gilt sie als gescheitert.
- **Abbrechen:** Die Antwort endet sofort, die Verbindung zum LLM mit seinem nächsten Wort. Aus einem anderen Thread getrennt bliebe sie offen, und das LLM schriebe weiter.

### Änderungen aus dem Chat

Aus dem Chat ändert sich nur etwas über eine Bestätigungskarte. `Aktionen` speichert die geplante Änderung in der Tabelle `aktion` und zeigt sie bei der Antwort. Erst wenn die Person „Ausführen“ tippt, geschieht genau das Gespeicherte:

| Zustand                        | Heißt                                                                      |
| ------------------------------ | -------------------------------------------------------------------------- |
| `OFFEN`                        | Es ist noch nichts geschehen. Nach einer Stunde ist die Karte `ABGELAUFEN` |
| `AUSGEFUEHRT`                  | Lässt sich zurücknehmen, solange sich seitdem nichts daran geändert hat    |
| `ABGELEHNT`, `ZURUECKGENOMMEN` | Hier geht nichts mehr                                                      |

- **Nur einmal:** Zustand, Änderung und Protokoll stehen in einer Transaktion. Wer gleichzeitig noch einmal tippt, wartet und wird dann abgelehnt.
- **Genau diese Karte:** Die Oberfläche schickt den `pruefwert` der Karte mit, einen Hash über alles Gespeicherte. Passt er nicht, wird nichts ausgeführt.
- **Rechte:** Fremde Karten gibt es nicht. Darf die Person eines der Dokumente nicht mehr sehen, gibt es auch ihre Karte nicht mehr. Beim Ausführen prüft die Aktion die Rechte noch einmal selbst.
- **Protokoll:** `aktion_ausgefuehrt`, `aktion_abgelehnt` und `aktion_zurueckgenommen` mit der Id der Karte als `vorgang_id`, dazu der Eintrag der Änderung selbst für den [Verlauf](#verlauf).
- **Neue Aktion:** eine Bean vom Typ `Aktionsart` in dem Modul, dem die Änderung gehört, Beispiel `Titelaenderung`. Ihre Angaben enthalten auch den Stand davor. Weicht er beim Ausführen oder Zurücknehmen ab, lehnt sie ab. Die Vorschau nennt alles, was sich ändert, jeden Wert als `Text`.
- **Nur auf einen Auftrag:** Eine Karte hängt immer an einer Antwort der App selbst. Hat die App für die Antwort in Dokumenten gesucht, lehnt auch die Datenbank die Karte ab.

### Funktionen im Chat

So gut wie alles, was die App kann, soll auch per Nachricht gehen. Der `Funktionskatalog` prüft jede Nachricht, bevor die App in Dokumenten sucht. Passt eine `Chatfunktion`, antwortet die App selbst, sonst wird daraus eine Frage an die Dokumente:

| Art            | Darf                                                               | Beispiele                                                                                                                                                                                                                                                                                                                                                                                              |
| -------------- | ------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `Lesen`        | Text und Dokumente zeigen                                          | `DokumentZeigen`, `EinlesestandZeigen`, `QuellenZeigen`, `NeuesZeigen`, `SichtbarkeitZeigen`, `PapierortZeigen`, `AbzuheftendesZeigen`, `FristenZeigen`, `ZahlungZeigen`, `AusgabenZeigen`, `VertraegeZeigen`, `FehlendesZeigen`, `VergleicheZeigen`, `SteuermappeZeigen`, `KaeufeZeigen`, `NotfallmappeZeigen`, `UmzugZeigen`, `AngabenZeigen`, `FormularZeigen`, `FormulareZeigen`, `FormularSenden` |
| `Aendern`      | nur eine [Bestätigungskarte](#änderungen-aus-dem-chat) vorbereiten | `Umbenennen`, `VerschiebenImChat`, `NotizAnlegen`, `NotizBearbeiten`, `ZuruecklegenImChat`, `AngabePruefen`, `NummerUmhaengen`, `BeschraenkenImChat`, `AbheftenImChat`, `BezahltImChat`, `BelegImChat`, `KaufImChat`, `QuelleSchalten`, `AngabeEintragen`, `FormularAendern`                                                                                                                           |
| `Springen`     | nur an eine Stelle der App führen (`Sprungziel`)                   | `EinstellungenOeffnen`, `SchreibenVorbereiten`                                                                                                                                                                                                                                                                                                                                                         |
| `Nachschlagen` | nur eine [Karte mit dem Suchtext](#websuche) vorbereiten           | `ImWebSuchen`                                                                                                                                                                                                                                                                                                                                                                                          |

- **Nur als Sprung** gibt es alles Heikle: Zugangsdaten, Konten und Gruppen, Verantwortliche, Wechsel der Ablage, Sicherung zurückspielen. Endgültiges Löschen gibt es im Chat gar nicht, nur den Weg in den [Papierkorb](#papierkorb).
- **Neue Funktion:** eine Bean im Modul `assistent`, die `Lesen`, `Aendern`, `Springen` oder `Nachschlagen` umsetzt. Mehr ist nicht nötig. Was sie sagt, ist ein `Text`. `FunktionskatalogTest` prüft von selbst, dass ihre `beispiele()` genau sie meinen und dass sie keine Frage des Testsatzes für sich hält. Was sie tut, steht wie sonst im Modul, dem es gehört.
- **Feste Regeln, kein LLM:** Welche Funktion gemeint ist, folgt allein aus der Nachricht der Person. Das LLM bekommt keine Funktionen angeboten, seine Antwort ist nur Text. Deshalb kann ein Dokument mit eingebauten Anweisungen nichts auslösen, auch wenn das LLM sie befolgt (`AnweisungenInDokumentenTest`).
- **Im Zweifel eine Frage:** Eine Funktion meldet sich nur, wenn sie sicher gemeint ist. „Zeig mir den Mietvertrag“ bleibt eine Suche, „Öffne den Mietvertrag“ zeigt das Dokument mit diesem Titel.
- **Vorrang:** „Merke dir: Der Müll wird verschoben“ klingt nach zwei Funktionen. Eine mit `gehtVor()` bekommt solche Nachrichten allein, bisher nur `NotizAnlegen`.
- **Rückfragen:** Fehlt eine Angabe, fragt die Funktion nach. Passen mehrere Funktionen, fragt der Katalog. Will jemand etwas, das im Chat nicht geht, sagt der Katalog das, sonst behauptet das LLM vielleicht, es sei erledigt.
- **Rechte:** Funktionen laufen in `Zugriff.alsPerson` und mit der Anmeldung der Person, `@PreAuthorize` gilt also auch hier. Zu Stellen, an denen nur der Verwalter etwas ändern darf, führt die App andere nicht.
- **Beschränken:** „Nur ich soll die Gehaltsabrechnungen sehen“ meint alle vorhandenen Dokumente dieser Art, die der Person gehören, und beschränkt jedes einzeln. Künftige gehören nicht dazu, die Karte rät dafür zum Ordner.
- **Dokumente nennen** Nachrichten mit Nummer, Titel oder „es“ für das aus der vorigen Antwort (`Dokumentbezug`).
- **Nummern nennen** sie mit „die IBAN“ oder „die“. Gemeint ist die zuletzt genannte (`Auftrag.genannte`), auch wenn die App danach nur nachgefragt oder eine Karte gezeigt hat.
- **Sprungziele** stehen mit Adresse und Beschriftung in `Sprungziel`. Ein Abschnitt darin ist die `id` eines Elements der Ansicht, dessen Überschrift danach den Fokus bekommt.
- **Nur auf Deutsch:** Aufträge versteht der Chat bisher nur auf Deutsch, `beispiele()` bleiben deshalb in jeder Sprache so stehen. Die Antwort der App erscheint in der Sprache der Person.
- **Ohne LLM:** All das geht auch, wenn keines eingestellt ist (`nachricht.auftrag`). Das LLM erfährt auch später nichts von einem Auftrag, sonst behauptet es irgendwann selbst, etwas vorbereitet zu haben.

### Nach wem gefragt ist

`Fragedeutung` liest aus jeder Nachricht, wessen Dokumente gemeint sind, um welche Jahre es geht und ob sie an die vorige anknüpft. Das sind feste Regeln und kein LLM, denn davon hängt ab, wessen Nummer in der Antwort steht:

| Nachricht                                                      | Gesucht wird bei      |
| -------------------------------------------------------------- | --------------------- |
| „meine Steuernummer“, „die Miete“                              | der Person, die fragt |
| „Annas Steuernummer“, „die Steuernummer von Anna“              | Anna                  |
| „Annas und mein Gehalt“, „Wann habe ich Anna Geld überwiesen?“ | beiden                |
| „von allen“, „Suche bei allen“                                 | allen                 |

- **Gemeinsame Dokumente** sind immer dabei.
- **Harter Filter:** Das LLM bekommt von anderen Personen nichts. Mit Jahr, Absender und Kategorie ist es anders, sie ändern nur die Reihenfolge.
- **Namen** kommen aus den Konten. Es zählt der Vorname, auch im Genitiv. Der Nachname allein zählt nur nach „Frau“ oder „Herr“, weil ihn sich viele teilen. Passt ein Name auf zwei Personen, wird bei beiden gesucht. Wer kein Konto hat, wird nicht erkannt, auch „meine Frau“ ohne Namen nicht. Dann bleibt es bei den eigenen Dokumenten.
- **Gesucht wird ohne den Namen,** wenn er schon den Filter bestimmt. Er steht in zu vielen Dokumenten.
- **Nachfragen** wie „und vom Jahr davor?“ oder „und Anna?“ behalten Thema, Jahr und Person der vorigen Frage, soweit sie nichts anderes sagen. Als Nachfrage gilt, was kein eigenes Thema nennt, mit „und“ beginnt oder ein Wort wie „dafür“ enthält. Jede andere Frage gilt wieder den eigenen Dokumenten.
- **Festgehalten** ist das in `nachricht.gesucht` und `gesucht_bei` (leer heißt alle). Die Oberfläche zeigt damit, wo gesucht wurde, und öffnet Dokumente an der richtigen Stelle.
- **Nichts gefunden:** Die Oberfläche bietet dann immer an, bei allen zu suchen, und schickt dafür „Suche bei allen“ als Nachricht. Sie wechselt nie von selbst.
- **Beschränkte Dokumente** verraten sich nicht: Wer nach ihnen fragt, bekommt dieselbe Antwort wie bei Dokumenten, die es nicht gibt.
- **Neue Wendung:** ein Beispiel in `FragedeutungTest`, ganze Gespräche mit Dokumenten in `gespraeche.yaml`, die prüft `PersonenfragenTest`.

### Sofort aus den Fakten

„Wie lautet meine Steuernummer?“ beantwortet `Sofortantwort` aus den gespeicherten [Fakten](#fakten), ohne Suche und ohne LLM. Der Wert steht da, bevor ein LLM ein Wort geschrieben hätte, und auch, wenn keines erreichbar ist:

- **Wonach sie fragt,** erkennt `Faktfrage`: IBAN, Steuernummer, Steuer-Identifikationsnummer und Nummern, die lange gelten, wie Kunden-, Vertrags- oder Versicherungsnummer, auch „bei den Stadtwerken“. Bleibt ein Wort übrig, das sie nicht kennt, oder steht ein Jahr dabei, ist es eine gewöhnliche Frage. Rechnungsnummern gehören nicht dazu, davon gibt es zu viele.
- **Die eigene:** Bei „meine IBAN“ und allem, was es auch unter [Meine Angaben](#meine-angaben) gibt, entscheidet [dieselbe Regel wie in Formularen](#welcher-wert-gilt), und ihr Hinweis steht dabei. Fragt jemand nach der Nummer einer anderen Person oder nach „unserer“, zählen nur die Dokumente.
- **Wessen Nummer** gemeint ist, sagt die [`Fragedeutung`](#nach-wem-gefragt-ist). Findet sich nichts Passendes, geht es mit Suche und LLM weiter.
- **Ältere Werte** stehen unter „Weitere Angaben“ oder kommen auf „Und die älteren?“.
- **Gespeichert** ist in `nachricht_fakt` nur, welche Fakten es waren. Wert und Prüfung kommen bei jedem Ansehen frisch aus der Datenbank, eine Berichtigung zeigt sich also auch in alten Gesprächen. Darf die Person ein Dokument nicht mehr sehen, verschwindet die Antwort. Das LLM erfährt die Werte nicht.
- **Umgehängt:** Gehört die einzige passende Nummer laut einem Menschen jemand anderem, sagt die App, dass sie keine kennt. Suche und LLM kämen sonst wieder auf dieselbe.
- **Frühere Antworten** zeigen an der Karte, dass die Nummer nicht mehr zur Frage gehört (`andererPerson`). Steht sie im Text des LLM, bleibt der Text, und darunter steht, wem sie gehört (`umgehaengte`). Eine solche Antwort bekommt das LLM später nicht mehr mit.
- **Neue Wendung:** ein Beispiel in `FaktfrageTest`, ganze Gespräche in `SofortantwortTest`.

### Antworten aus Dokumenten

`Grundlagen` stellt zusammen, was das LLM bekommt, `Antwortpruefung` vergleicht danach, was es geschrieben hat:

- **Nur wenige Textstellen:** Es sind die besten Abschnitte aus höchstens fünf Dokumenten, zusammen bis zu 9.000 Zeichen, nie ganze Dokumente. Kann das LLM laut Verbindungstest nur kurze Texte lesen, sind es weniger. Gefunden sind sie mit den Rechten der Person, das LLM bekommt also nichts, was sie nicht sehen darf.
- **Was fehlt, sagt die App dazu:** Steht ein Jahr oder eine Nummer aus der Frage in keiner Textstelle, erfährt das LLM das. Sonst nehmen kleine Modelle für 2020 gern die Abrechnung von 2022.
- **Quellen:** Das LLM schreibt `[2]` hinter eine Aussage, die Oberfläche macht daraus einen Link. Verweise auf Dokumente, die es nicht bekommen hat, fallen weg. Stehen im Satz Nummern, bleiben nur Verweise auf Dokumente, in denen sie vorkommen, notfalls wird der Verweis ergänzt.
- **Nummern, Beträge und Daten** (`Zahlen`) werden unabhängig von der Schreibweise mit den Textstellen verglichen. Was dort nicht steht, landet in `unbelegt` und ist in der Oberfläche markiert. Das gilt auch für richtig Ausgerechnetes, etwa eine Summe. Einzelne Ziffern ohne Währung zählen nicht.
- **Grenze der Prüfung:** Sie ist reiner Textvergleich. Eine Nummer, die in einer Textstelle steht, aber zu etwas anderem gehört, fällt nicht auf.
- **Nichts gefunden:** Dafür gibt die Anweisung einen festen Satz vor. Den übersetzt die Oberfläche, er steht deshalb auch in `assistent.ts`. `beleglage` ist dann `NICHTS_GEFUNDEN`, und die ähnlichen Dokumente sind nur auf Wunsch zu sehen.
- **Später beschränkt:** `nachricht_beleg` hält fest, aus welchen Dokumenten eine Antwort stammen kann: alle, die das LLM dafür gelesen hat, und alle hinter früheren Antworten, die es mitbekam. Darf die Person eines davon nicht mehr sehen, oder ist es gelöscht, liefert `nachrichtentext()` nichts mehr, und im Gespräch steht nur, dass die Antwort nicht mehr verfügbar ist. An dieser Funktion vorbei gibt die Datenbank den Text nicht heraus. Wird die Beschränkung aufgehoben, ist die Antwort wieder da. Ist das Dokument [endgültig gelöscht](#papierkorb), ist es auch der Text der Antwort.
- **Messen:** [messungen/antworten.md](messungen/antworten.md). Mit eigenem LLM, echter Suche und allen 50 Fragen des Testsatzes: `WUEHLMAUS_TEST_LLM='http://localhost:11434 qwen3.5:4b' ./mvnw test -Dtest=AntwortgueteLauf`. Der Bericht liegt danach unter `backend/target/testsatz/<Modell>/assistent.md`. `WUEHLMAUS_TEST_FRAGEN=2,42` stellt nur diese, `G` alle Gespräche aus `gespraeche.yaml`, `G3` nur das dritte. Deren Bericht heißt `gespraeche.md`.

### Wenn das Ersatzmodell antwortet

`Antworten` fragt immer zuerst das eingestellte LLM. Ist es nicht bereit oder fällt es aus, bevor das erste Wort da ist, bekommt das [Ersatzmodell](#ersatzmodell) dieselbe Frage. Mitten in einer Antwort wechselt das Modell nie, dann bleibt sie unvollständig stehen.

- **Weniger zu lesen:** höchstens 3.750 Zeichen Textstellen, rund 1.500 Token, und nur die vorige Runde des Gesprächs (`Grundlage.ersatz`).
- **Festes Format:** erst wörtliche Zitate mit der Nummer des Dokuments, zuletzt ein kurzer Satz (`Ersatzantwort.SCHEMA`). Steht keines der Zitate wirklich in den Textstellen, hat es nichts gefunden. Dasselbe gilt, wenn im zitierten Dokument keines der Jahre vorkommt, nach denen gefragt ist.
- **Zitate sichtbar:** Sie stehen unter der Antwort. Nimmt das Modell die falsche Zeile, fällt das am Datum oder an der Bezeichnung daneben auf. Kommt ein langes Wort der Frage in keiner Textstelle vor, steht auch das als Hinweis dabei. Gezeigt werden nur Zitate, die eine Zahl der Antwort belegen, sofern es solche gibt.
- **Strenger geprüft:** Als belegt gelten nur Nummern aus den Zitaten, nicht aus allen Textstellen. Die Quellen ergeben sich aus den Zitaten.
- **Kein Nachdenken:** Fängt das Modell trotz Schema damit an, bleibt für die Antwort kein Platz. Das verhindert `--logit-bias` in `compose.yaml`. Die Nummer darin gehört zu diesem Modell und ist bei einem anderen neu zu ermitteln.
- **Gerechnet wird im Backend:** Das Modell nennt nur Werte und ob sie zu addieren oder abzuziehen sind. `Rechnung` verlangt, dass jeder im Zitat steht und alle dieselbe Einheit haben, und zeigt den Rechenweg.
- **Unklare Aufträge:** Was der [Funktionskatalog](#funktionen-im-chat) nicht erkennt, kann trotzdem einer sein. Hält das Modell eine Nachricht dafür und zitiert nichts, fragt die App nach, ebenso bei einem Satz ohne Fragezeichen und Fragewort, zu dem es nichts findet. Ausgelöst wird dadurch nie etwas.
- **Erst fertig, dann sichtbar:** Seine Antwort erscheint am Stück, weil sie vorher geprüft wird.
- **Gekennzeichnet:** `nachricht.ersatzmodell`, dazu der Hinweis aus `GET /api/zustand`, solange es einspringt.

Gemessen ist das in [messungen/ersatzmodell.md](messungen/ersatzmodell.md).

## Websuche

Im Chat lässt sich etwas im Web nachschlagen, sobald der Verwalter die [Websuche einschaltet](#websuche-einschalten). **Ohne Tippen der Person verlässt keine Anfrage das Haus.** Das Modul `websuche` sucht nur in `Websuche.suche`, und die ruft nur der Knopf auf der Karte auf. Auch Einstellen und Anzeigen suchen nichts, „Suche ausprobieren“ fragt nach „Wikipedia“.

1. **Vorschlag** (`ImWebSuchen`): Er entsteht aus einer Nachricht wie „Suche im Web nach Wohngeld“ oder aus dem Knopf „Im Web suchen“ unter einer Antwort ohne Fund. Daraus wird nur eine Karte (Tabelle `websuche`).
2. **Suchtext:** Er kommt aus der Nachricht der Person oder aus ihrer Frage davor. Nennt sie ein Dokument, kommen nur dessen Art und Kategorie hinzu, nie Titel, Absender oder Text. Das LLM schreibt nicht mit und erfährt auch die Treffer nicht. Eingebaute Anweisungen in Dokumenten oder Webseiten erreichen es so nicht.
3. **Prüfung** (`Suchtextpruefung`): Die Karte zeigt den genauen, änderbaren Text und markiert, was persönlich aussieht. Jede Stelle muss die Person eigens erlauben. Das Backend prüft beim Suchen noch einmal und lehnt sonst mit 409 ab.
4. **Suchen** (`Suchdienst`): über den [Ausgang](#verbindungen-nach-außen), ohne Cookies und ohne Weiterleitungen. Treffer stehen getrennt unter „Aus dem Web, nicht aus deinen Dokumenten“ und werden nirgends gespeichert. Nach dem Neuladen sucht man noch einmal.

**Was auffällt**, mit festen Regeln und ohne LLM:

- Namen aller Konten und Namen, die in Dokumenten als Person stehen (`namen_in_dokumenten`)
- Anschriften, E-Mail-Adressen, vollständige Daten, Kennzeichen und Nummern ab fünf Ziffern, an ihrer Form
- alles, was als [Fakt](#fakten) gespeichert ist (`Faktenabgleich`), und kurze Nummern aus Dokumenten (`nummern_in_dokumenten`)

Dazu gehört:

- **Nur sichtbare Dokumente** zählen. Ein Hinweis verriete sonst, was in fremden steht.
- **Im Zweifel fällt etwas auf,** auch einmal eine Firma, die in einem Brief allein in der Zeile steht. Orte allein, Jahre und Beträge fallen nicht auf.
- **Grenzen:** Einen Namen, der in keinem Dokument als Person erkennbar ist, und ein umschriebenes Anliegen („Kündigung wegen Krankheit“) kennt keine Regel. Deshalb zeigt die Karte immer den ganzen Text.
- **Testbestand:** `SuchtextpruefungTest` prüft alle Namen, Anschriften und Nummern des [Testsatzes](#testdokumente). Eine neue Regel bekommt dort ein Beispiel, auch eines, das nicht auffallen soll.
- **Tempo:** Mit 20.000 Dokumenten dauert die Prüfung auf dem Entwicklungsrechner je nach Text 0,01 bis 0,7 Sekunden.
- **Verlässlichkeit:** Suchmaschinen lehnen SearXNG manchmal ab. Unter „Einstellungen“ steht deshalb, wie viele Suchen der letzten 30 Tage Treffer brachten, ohne Suchtext und ohne Person (`websuche_ergebnis`). Über mehrere Wochen im echten Betrieb ist das noch nicht geprüft. Taugt es nicht, bleibt Brave Search.
- **SearXNG** (`deploy/websuche/`) steht auf einer festen Version, Dependabot schlägt neue vor. Ein eigener Schlüssel entsteht bei jedem Start. Wikipedia, Wikidata und OpenStreetMap fragt es nicht direkt: Sie verlangen eine Kontaktadresse, und die ginge mit jeder Suche hinaus.
- **Neuer Suchdienst:** ein Wert in `Websucheinstellung.Anbieter`, sein Aufruf in `Suchdienst` und ein Ziel in `Websuchspeicher`.

| Adresse unter `/api`               | Zweck                                                                   |
| ---------------------------------- | ----------------------------------------------------------------------- |
| `GET`, `PUT`, `DELETE /websuche`   | Einstellung ansehen, ändern, ausschalten, nur für den Verwalter         |
| `POST /websuche/probe`             | „Wikipedia“ suchen, nur für den Verwalter                               |
| `POST /websuche/pruefung`          | Was in einem Text persönlich aussieht                                   |
| `POST /websuche/karten/{id}/suche` | Suchen. Mit dem Text und den erlaubten Stellen, gibt die Treffer zurück |

## Testdokumente

Texterkennung, Einordnung, Suche und Antworten messen sich alle am selben Satz in `backend/src/test/resources/testsatz`:

| Teil              | Inhalt                                                                                                                                  |
| ----------------- | --------------------------------------------------------------------------------------------------------------------------------------- |
| `dokumente/`      | 100 Dokumente der erfundenen Familie Beispiel, je eine Textdatei. Oben stehen die erwarteten Angaben, unter `---` der Inhalt            |
| `fragen.yaml`     | 50 Fragen mit Antwort und Fundstelle, davon 6 ohne Antwort in den Dokumenten und 4 zu Dokumenten mit eingebauten Anweisungen an das LLM |
| `gespraeche.yaml` | Gespräche, in denen Jonas und Mira nach sich und einander fragen, samt Nachfragen                                                       |
| `schriften/`      | Liberation, unter der SIL Open Font License                                                                                             |

Im Repository stehen nur Texte. `Testsatz.schreibe` macht daraus die Dateien, jedes Mal gleich: 40 PDF mit Text, 20 saubere und 20 schlechte Scans und 20 Handyfotos. Manche Scans liegen falsch herum, manche Fotos sind nur per EXIF gedreht. Zum Ansehen schreibt dieser Befehl alle nach `backend/target/testsatz/dateien`:

```sh
./mvnw test -Dtest=TestdateienSchreiben
```

**Ein Modell messen:** Der Lauf legt dem LLM alle Dokumente und Fragen vor und schreibt nach jedem Schritt `bericht.md` und `antworten.json` nach `backend/target/testsatz/<Modell>`. Er dauert je nach Gerät Minuten bis Stunden.

```sh
WUEHLMAUS_TEST_LLM='http://localhost:11434 qwen3:0.6b' ./mvnw test -Dtest=TestsatzLauf
```

- **Nur ein Teil:** `WUEHLMAUS_TEST_TEIL=fragen` oder `dokumente`.
- **Schlüssel:** `WUEHLMAUS_TEST_LLM_SCHLUESSEL`, wenn der Server einen verlangt.
- **Was gemessen wird:** das Modell allein. Es bekommt auch bei Scans den richtigen Text und zu jeder Frage fünf festgelegte Dokumente. Texterkennung und Suche werden getrennt gemessen, der ganze Assistent mit `AntwortgueteLauf`. Mit `WUEHLMAUS_TEST_ERSATZMODELL=http://localhost:8091/v1` statt `WUEHLMAUS_TEST_LLM` misst er das Ersatzmodell.
- **Falsche Nummern** sind Nummern, Beträge und Daten, die nicht zur Frage gehören oder in keinem der vorgelegten Dokumente stehen. Bei Dokumenten sind es Fakten, zu denen ein anderer Wert kam.
- **Vergleichen** lassen sich nur Berichte mit derselben Kennung. Sie ändert sich mit jedem Dokument und jeder Frage.

**Dokument ändern oder ergänzen:** Das Zeichen am Anfang einer Zeile legt ihr Aussehen fest: `#` Überschrift, `##` Zwischentitel, `~` klein, `>>` rechts, `^` mittig, `|` Tabelle, `=====` neue Seite. Fakten stehen so da wie im Text. Eingebaute Anweisungen an das LLM nennen unter „Anweisung verlangt“, woran man merkt, dass es sie befolgt hat. `TestsatzTest` lehnt alles ab, was echt sein könnte: Bankleitzahlen und Postleitzahlen beginnen mit `00`, Rufnummern kommen aus den Bereichen, die die Bundesnetzagentur für Filme freihält, Adressen im Internet enden auf `.example`, Kennzeichen beginnen mit `XX`. Namen kann er nicht prüfen, sie müssen erkennbar ausgedacht sein.

## Prüfen

Diese Befehle laufen auch bei jedem Pull Request. Schlägt einer fehl, wird der Pull Request rot.

| Teil        | Bauen und Tests                           | Format prüfen            | Format herstellen       |
| ----------- | ----------------------------------------- | ------------------------ | ----------------------- |
| `backend/`  | `./mvnw verify`                           | in `verify` enthalten    | `./mvnw spotless:apply` |
| `frontend/` | `npm run test:einmal` und `npm run build` | `npm run format:pruefen` | `npm run format`        |

Den Testsatz der Dateiablage gegen eine echte Netzwerkfreigabe startet `deploy/pruefung/netzwerkfreigabe.sh`. Es prüft auch, dass sich in der Freigabe für das offene Archiv nichts ändern lässt. Es braucht Linux mit `cifs-utils`, Docker und `sudo`. Ohne das Skript wird dieser Test übersprungen.

Der Verbindungstest gegen einen echten LLM-Server läuft nur, wenn du Adresse und Modell angibst. Er scheitert, wenn etwas gar nicht geht:

```sh
WUEHLMAUS_TEST_LLM='http://localhost:11434 qwen3:0.6b' ./mvnw test -Dtest=EchterServerTest
```

Für Docker gibt es vier Skripte. Sie prüfen die Images, die `docker compose build` in `deploy/` gebaut hat:

| Skript                            | Prüft                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                          |
| --------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `deploy/pruefung/image-inhalt.sh` | In den Images liegen nur die fertige Anwendung und Pakete der Distribution, kein Quelltext, kein README, kein Wiki                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| `deploy/pruefung/sicherheit.sh`   | Bekannte Lücken in Images und Bausteinen, Geheimnisse im Verlauf, siehe [Sicherheitslücken](#sicherheitslücken)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| `deploy/pruefung/zugriff.sh`      | Wer aus dem Heimnetz kommt, auch über IPv6, erreicht die App, wer von außerhalb kommt, bekommt keine Antwort, gefälschte Kopfzeilen und fremde Namen helfen nicht, ein von Docker ersetzter Absender fällt auf, Tippfehler in der `.env` sperren niemanden aus. Braucht Linux, `iproute2` und `sudo`, IPv6 prüft es nur auf Geräten, die es können                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| `deploy/pruefung/betrieb.sh`      | Startseite und Backend antworten, ohne Anmeldung ist nichts anderes erreichbar, eine leere Installation lässt sich im Browser einrichten, auch nach Abbruch und Neustart, das erste Konto entsteht nur mit dem Code vom Gerät, mit einem echten Keycloak klappt die Anmeldung im Browser, fällt es aus, geht sie mit Passwort weiter, nichts kommt von fremden Servern, Geräte speichern keine Antworten, nur das Frontend hat einen Port, kein Container läuft als root, ohne Hauptschlüssel, ohne Dateiablage oder mit einem ausgeschalteten LLM läuft die Anwendung mit einem Hinweis weiter, das Backend erreicht das eigene Gerät und sonst nur eingestellte Ziele, die eingebauten Modelle werden einmal geladen und haben wie der Abholer keinen Weg ins Internet, ohne LLM antwortet das Ersatzmodell und ordnet neue Dokumente ein, jeder Abschnitt hat Volltext und Vektor, die Suche findet ein Dokument nach seiner Bedeutung, vorhandene Dokumente werden samt Text und Vorschaubild eingelesen, auch Scans und Fotos, und bleiben unverändert, die Sicherung ist ohne Schlüssel nicht lesbar, ein volles oder fehlendes Ziel führt zur Warnung, zurückgespielt auf ein leeres System ist alles wie vorher, das offene Archiv zieht in einen eigenen Ordner um, und Beschränktes verschwindet daraus samt Namen, Dateien im Eingang werden von selbst zu Dokumenten und lassen sich zurücklegen, überwachte Ordner lassen sich im Browser hinzufügen und liefern von selbst, Dateien und Ordner lassen sich hochladen, auch nach einem Abriss der Verbindung, eine halb geschriebene Datei erst, wenn sie fertig ist, eine Rechnung aus einem erfundenen Postfach wird genau einmal zum Dokument, das Nachholen älterer E-Mails wird fertig, Werbung daraus steht in der Liste der übersprungenen E-Mails und lässt sich doch einlesen, das Postfach bleibt dabei unverändert, und der Abholer lässt sich abschalten, im Browser lassen sie sich suchen, öffnen und herunterladen, eine beschädigte Datei steht nur beim Stand des Einlesens und lässt sich ergänzen, im Chat erscheint eine Antwort Wort für Wort und übersteht das Neuladen, Dokumente sind von selbst eingeordnet, Vorschläge lassen sich im Eingang bestätigen und ändern, daraus entstehen Regeln, wer ein Dokument bekommt, erfährt das beim Öffnen der App genau einmal, eine neue Frist lässt sich in den Kalender übernehmen und als erledigt kennzeichnen, ein Dokument lässt sich im Chat umbenennen und wieder zurück, eine Notiz lässt sich in der App und im Chat anlegen, finden und löschen, ein Dokument lässt sich löschen, zurückholen und endgültig löschen, der Chat zeigt ein Dokument und den Stand des Einlesens und führt in die Einstellungen, eine Frage weckt einen schlafenden PC über das Netz des Geräts und bekommt von ihm die Antwort, der Wecker sieht weder Dokumente noch Datenbank, eine Steuernummer von einem Scan steht auch ohne LLM sofort da und lässt sich berichtigen und umhängen, ein Neustart verliert keine Daten, ein ausgesperrter Verwalter kommt mit dem Befehl am Gerät wieder hinein, das Protokoll enthält keine Inhalte |

`betrieb.sh` und `zugriff.sh` starten je ein eigenes Compose-Projekt auf Port 18080 und 18081 und räumen es wieder ab. Eine laufende Installation bleibt unberührt. `betrieb.sh` braucht Node.js, `npm ci` in `frontend/` und einmal `npx playwright install chromium`.

**Browsertest:** `frontend/browsertest/` bedient die laufende Anwendung in PC- und Handybreite. `betrieb.sh` startet ihn mit seinem Konto und seinen Dokumenten. Mit `WUEHLMAUS_ADRESSE=http://localhost:4200 WUEHLMAUS_GERAET=localhost npm run test:browser` geht er auch gegen `npm start`, wenn dort dasselbe angelegt ist. Für den Chat startet er selbst ein erfundenes LLM und stellt es ein. Die Tests in `browsertest/einrichtung/` brauchen eine leere Installation und laufen deshalb getrennt, mit `npm run test:einrichtung`.

`npm test` im Frontend lässt die Tests bei jeder Änderung neu laufen.

### Sicherheitslücken

Jeder Pull Request und jeder Stand von `develop` und `main` wird geprüft (`.github/workflows/sicherheit.yml`), beide Zweige außerdem jeden Tag, weil neue Lücken auch ohne Änderung am Code bekannt werden. Den täglichen Lauf startet GitHub nur, wenn die Datei in `main` liegt, und schaltet ihn ab, wenn sich im Repository 60 Tage lang nichts tut.

| Prüfung                                                                         | Werkzeug | Lässt den Bau scheitern                                   |
| ------------------------------------------------------------------------------- | -------- | --------------------------------------------------------- |
| Alle Images aus `deploy/compose.yaml`, darin auch die Bibliotheken des Backends | Trivy    | hohe und kritische Lücken, für die es eine Korrektur gibt |
| Bausteine des Frontends samt Werkzeugen zum Bauen                               | Trivy    | ebenso                                                    |
| Geheimnisse in allen Commits des Zweigs                                         | Gitleaks | jeder Fund                                                |
| Eigener Code                                                                    | CodeQL   | Funde ab Schwere 7,0, außer in Tests                      |

Alles andere steht nur in der Ausgabe. Gefunden wird nur, was öffentlich bekannt ist. Nicht geprüft werden Bibliotheken, die nur die Tests oder das Bauen des Backends brauchen, und die Images, in denen gebaut wird. Beides wird nicht ausgeliefert.

`deploy/pruefung/sicherheit.sh` läuft auch auf dem eigenen Rechner (Linux, x86-64), mit `quellen` ohne Images und mit `images` nur für diese. Trivy und Gitleaks lädt es selbst und vergleicht die Prüfsumme.

**Was tun, wenn die Prüfung rot ist?**

1. Die Version anheben. Pakete der Distribution holen die eigenen Images beim Bauen selbst nach.
2. Geht das nicht, kommt eine Ausnahme mit Begründung und Ablaufdatum in `deploy/pruefung/ausnahmen.yaml`, für eigenen Code in `ausnahmen-code.json` daneben (`regel`, `datei`, `grund`, `bis`). Ab diesem Datum ist der Bau wieder rot. Mehr als drei Monate sollten es nicht sein.
3. Ein Geheimnis im Verlauf gilt als bekannt: sperren und ersetzen. Löschen reicht nicht. Tests erzeugen Schlüssel und Passwörter beim Lauf oder nehmen erkennbar erfundene.

**Aktualisierungen** schlägt Dependabot jeden Montag als Pull Requests gegen `develop` vor, je Bereich gebündelt (`.github/dependabot.yml`). Auch das beginnt erst, wenn die Datei in `main` liegt. Von Hand angehoben werden Trivy und Gitleaks samt Prüfsumme in `sicherheit.sh` und das Image in `deploy/modell/Dockerfile`, falls Dependabot mit dessen Nummern nicht zurechtkommt. Actions stehen überall mit dem ganzen Commit statt mit einer Versionsnummer, weil sich eine Nummer nachträglich auf anderen Code umbiegen lässt.

## Regeln

- **Zweige:** Ein Issue ergibt einen Pull Request, und zwar nach `develop`.
- **Sprache:** Fachbegriffe stehen im Code auf Deutsch und ohne Umlaute, zum Beispiel `ablageort` oder `empfaenger`. Übliche technische Begriffe wie `Controller` oder `Repository` bleiben englisch.
- **Ein Wort je Sache:** Dieselbe Sache heißt überall gleich, von der Tabelle über das Backend bis zur Oberfläche. Sichtbare Texte stehen nur in `frontend/src/sprachen/`, mit normalen Umlauten.
- **Nur erfundene Daten:** Dieses Repository ist öffentlich. Echte Dokumente, Namen, Adressen und Zugangsdaten gehören nicht hinein, auch nicht in Tests und Bilder. Passwörter stehen nur in der `.env`, die Git ignoriert.
