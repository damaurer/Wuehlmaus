---
stand: fertig
---

# LLM-PC einschalten

Läuft dein Sprachmodell auf einem eigenen PC, muss der nicht dauernd an sein. Wühlmaus weckt ihn über das Netzwerk (Wake-on-LAN), sobald sie ihn braucht. Schlafen geht er von selbst wieder, und ein [kleines Programm](#wieder-schlafen-lassen) sorgt dafür, dass das nicht mitten in einer Antwort passiert.

::: info Noch nicht mit jedem PC erprobt
Das Wecken ist gebaut und mit einem simulierten PC getestet. Ob dein PC mitmacht, hängt von BIOS und Netzwerkkarte ab. Das zeigt dir „Jetzt testen“.
:::

## Wann er geweckt wird

- **Bei einer Frage im Chat** sofort. Gefundene Dokumente siehst du gleich, die Antwort kommt, sobald der PC bereit ist. Mit „Jetzt kurz antworten“ antwortet stattdessen das [Ersatzmodell](/einstellungen/sprachmodell#eingebautes-ersatzmodell).
- **Bei einem Entwurf für eine E-Mail** ebenso.
- **Für wartende Dokumente** gesammelt: ab einer Anzahl, sonst einmal am Tag zu einer festen Uhrzeit. Das kannst du abschalten.
- **In der Ruhezeit** wecken ihn nur Fragen im Chat und Entwürfe.

## Was du brauchst

- Wühlmaus läuft unter Linux, zum Beispiel auf einer NAS. Unter Docker für Windows und Mac erreicht das Signal das Heimnetz voraussichtlich nicht.
- Der PC hängt mit einem Netzwerkkabel im selben Heimnetz. Über WLAN klappt das Wecken meist nicht.
- Das Sprachmodell ist unter [Sprachmodell](/einstellungen/sprachmodell) schon eingestellt und der Test dort gelungen.

## Den PC vorbereiten

**Im BIOS:**

- Schalte „Wake on LAN“ ein. Je nach Hersteller heißt es auch „Power On By PCI-E“ oder „Resume by LAN“.
- Schalte Stromsparfunktionen wie „ErP“ aus. Sie nehmen der Netzwerkkarte den Strom.

**In Windows:**

1. Öffne im Geräte-Manager unter „Netzwerkadapter“ die Netzwerkkarte.
2. Erlaube unter „Energieverwaltung“, dass sie den Computer aufweckt, und zwar nur mit einem Magic Packet.
3. Schalte in den Energieoptionen den Schnellstart aus, sonst wacht ein heruntergefahrener PC oft nicht auf.
4. Stelle dort auch ein, nach wie vielen Minuten der PC in den Energiesparmodus geht, zum Beispiel 15.

**In Linux:** `ethtool -s eth0 wol g` schaltet das Wecken ein, statt `eth0` mit dem Namen deiner Netzwerkkarte. Bei vielen Karten gilt das nur bis zum nächsten Start. Dauerhaft geht es in den Netzwerkeinstellungen deiner Distribution.

**Das Sprachmodell ohne Anmeldung starten:**

- Wecke den PC am besten aus dem Energiesparmodus. Dann läuft das Sprachmodell einfach weiter, und niemand muss sich anmelden.
- Unter Linux richtet Ollama sich selbst als Dienst ein und startet auch nach dem Herunterfahren ohne Anmeldung.
- Unter Windows startet Ollama erst nach der Anmeldung. Soll es ohne gehen, richte `ollama serve` als Dienst ein, zum Beispiel mit NSSM. Mehr dazu in der [Anleitung von Ollama](https://docs.ollama.com/windows).

## In Wühlmaus einstellen

1. Trage in der `.env` im Ordner `deploy` diese Zeile ein. Nutzt du auch die [Websuche](/einstellungen/websuche), dann `COMPOSE_PROFILES=websuche,wecker`.

   ```sh
   COMPOSE_PROFILES=wecker
   ```

2. Starte neu:

   ```sh
   docker compose up --build --detach --wait
   ```

3. Öffne „Einstellungen“, „LLM-PC einschalten“ und tippe auf „Wecken einrichten“.
4. Schicke den PC in den Energiesparmodus und tippe auf „Jetzt testen“. Du siehst, ob das Signal hinausging, der PC antwortet und das Sprachmodell bereit ist.

| Feld | Bedeutung | Vorgabe |
| --- | --- | --- |
| MAC-Adresse der Netzwerkkarte | Kennung des PCs, zum Beispiel `3C:7C:3F:12:A4:9E` | – |
| Höchstens warten | Danach antwortet das Ersatzmodell | 3 Minuten |
| Danach wach halten | So lange bleibt er nach der letzten Arbeit noch an, damit eine Nachfrage gleich beantwortet wird. Gilt nur mit dem [Programm auf dem PC](#wieder-schlafen-lassen) | 15 Minuten |
| Auch für wartende Dokumente wecken | Ab so vielen, sonst einmal am Tag | 10 Dokumente, 18:00 Uhr |
| Ruhezeit | Dann wecken nur Fragen im Chat | 22:00 bis 07:00 Uhr |

Die MAC-Adresse steht in der Geräteliste deines Routers. In Windows zeigt sie `ipconfig /all` als „Physische Adresse“ der Verbindung über Kabel.

## Wieder schlafen lassen

Dein PC schläft nach seinem Energiesparplan ein. Der achtet auf Maus und Tastatur, aber nicht darauf, ob das Sprachmodell gerade rechnet. Ohne weiteres Zutun kann der PC also mitten in einer Antwort einschlafen. Windows tut das nach dem Wecken manchmal schon nach zwei Minuten.

Dagegen hilft ein kleines Programm auf dem PC. Es fragt Wühlmaus alle fünf Sekunden, ob das Sprachmodell gebraucht wird, und hält den PC so lange wach. Dazu zählen laufende Antworten und wartende Dokumente.

### Programm einrichten

1. Öffne Wühlmaus unter ihrer Adresse im Heimnetz, nicht unter `localhost`. Diese Adresse kommt in das Programm.
2. Lade unter „Einstellungen“, „LLM-PC einschalten“ das Programm für Windows oder Linux herunter und bring es auf den PC. Am einfachsten öffnest du Wühlmaus gleich dort.
3. Führe im Ordner mit der Datei diesen Befehl aus.

   Windows, in einem Terminal als Administrator:

   ```sh
   powershell -ExecutionPolicy Bypass -File .\wuehlmaus-wachhalten.ps1 -Einrichten
   ```

   Linux mit systemd:

   ```sh
   sudo bash wuehlmaus-wachhalten.sh einrichten
   ```

4. Nach ein paar Sekunden steht in Wühlmaus nach dem Neuladen, wann sich das Programm zuletzt gemeldet hat.

Es startet künftig mit dem PC, auch wenn sich niemand anmeldet. Mit `-Entfernen` unter Windows und `entfernen` unter Linux wirst du es wieder los.

### Was es tut

- **Windows:** Es verhindert nur das Einschlafen. Schlafen legt den PC weiterhin Windows, nach deinem Energiesparplan. Sitzt jemand am PC, bleibt er also wach wie sonst auch.
- **Linux:** Es legt den PC selbst schlafen, sobald das Sprachmodell nicht mehr gebraucht wird und systemd meldet, dass niemand daran arbeitet. Angemeldete Personen zählen als Arbeit, auch über SSH. Richte es deshalb nicht auf einem Gerät ein, das noch andere Dienste anbietet. Manche Oberflächen melden nie, dass niemand da ist. Dann bleibt der PC wach.
- **Nach dem Aufwachen** bleibt der PC mindestens fünf Minuten an.
- **Antwortet Wühlmaus nicht,** endet das Wachhalten nach fünf Minuten. Unter Linux legt das Programm den PC dann auch nicht schlafen.
- **Von Hand** kannst du den PC unter Windows jederzeit in den Energiesparmodus schicken. Unter Linux lehnt er das ab, solange das Sprachmodell gebraucht wird.

::: info Fünf Sekunden Lücke
Beginnt eine Frage genau in dem Moment, in dem der PC ohnehin einschläft, kommt das Programm vielleicht zu spät. Dann weckt Wühlmaus ihn wieder.
:::

### Was das Programm erfährt

Nur, ob der PC wach bleiben soll. Es weist sich mit einem eigenen Schlüssel aus, mit dem sonst nichts geht. Lädst du es noch einmal herunter, gilt der alte Schlüssel nicht mehr.

### Ohne das Programm

Stelle im Energiesparplan eine lange Zeit ein, zum Beispiel eine Stunde. Für das Einschlafen nach dem Wecken hat Windows eine eigene, versteckte Einstellung. Diese Befehle in einem Terminal als Administrator setzen sie auf 60 Minuten:

```sh
powercfg /setacvalueindex scheme_current sub_sleep UNATTENDSLEEP 3600
powercfg /setactive scheme_current
```

Hat der PC sehr viele Dokumente zu lesen, reicht auch das vielleicht nicht. Dann schläft er zwischendurch ein, und Wühlmaus weckt ihn beim nächsten Anlass.

## Wenn der PC nicht aufwacht

Dann antwortet das Ersatzmodell, und Wühlmaus versucht es frühestens nach einer halben Stunde wieder. Neue Dokumente warten. Klappt es einen Tag lang nicht, ordnet das Ersatzmodell sie ein.

- Gehört die MAC-Adresse zum Netzwerkkabel statt zum WLAN?
- Hängt der PC im selben Heimnetz wie Wühlmaus, nicht im Gastnetz?
- Ist Wake-on-LAN im BIOS und in den Einstellungen der Netzwerkkarte an?
- Leuchtet die Lampe an der Netzwerkbuchse, wenn der PC schläft? Wenn nicht, bekommt die Karte keinen Strom.
- **„Der PC ist wach, aber das LLM antwortet nicht“:** Das Sprachmodell startet nicht ohne Anmeldung, oder es braucht länger als die eingestellte Wartezeit.
- **„Der Container ‚Wecker‘ läuft nicht“:** In der `.env` fehlt `wecker` bei `COMPOSE_PROFILES`.

## Was der Wecker darf

Das Signal schickt ein eigener kleiner Container. Er kann nur PCs wecken, sieht weder Dokumente noch Datenbank und ist im Heimnetz nicht erreichbar.
