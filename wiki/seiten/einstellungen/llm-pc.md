---
stand: fertig
---

# LLM-PC einschalten

Läuft dein Sprachmodell auf einem eigenen PC, muss der nicht dauernd an sein. Wühlmaus weckt ihn über das Netzwerk (Wake-on-LAN), sobald sie ihn braucht. Schlafen geht er von selbst, nach der Zeit, die du am PC einstellst.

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
4. Windows schläft nach dem Wecken manchmal schon nach zwei Minuten wieder ein. Diese Befehle in einem Terminal als Administrator verlängern das auf 30 Minuten:

   ```sh
   powercfg /setacvalueindex scheme_current sub_sleep UNATTENDSLEEP 1800
   powercfg /setactive scheme_current
   ```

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
| Auch für wartende Dokumente wecken | Ab so vielen, sonst einmal am Tag | 10 Dokumente, 18:00 Uhr |
| Ruhezeit | Dann wecken nur Fragen im Chat | 22:00 bis 07:00 Uhr |

Die MAC-Adresse steht in der Geräteliste deines Routers. In Windows zeigt sie `ipconfig /all` als „Physische Adresse“ der Verbindung über Kabel.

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
