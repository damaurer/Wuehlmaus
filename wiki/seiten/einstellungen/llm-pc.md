---
stand: geplant
---

# LLM-PC einschalten

Läuft dein Sprachmodell auf einem eigenen PC, soll Wühlmaus ihn künftig bei Bedarf über das Netzwerk wecken (Wake-on-LAN). Der PC muss dann nicht dauernd laufen.

Bis dahin gilt: Schläft der PC, antwortet das [Ersatzmodell](/einstellungen/sprachmodell#eingebautes-ersatzmodell). Sobald er läuft, nutzt Wühlmaus ihn von selbst wieder.

## Den PC vorbereiten

1. Schalte Wake-on-LAN im BIOS und in den Einstellungen der Netzwerkkarte ein.
2. Verbinde den PC per Netzwerkkabel. Über WLAN klappt das Wecken meist nicht.
3. Richte das Sprachmodell so ein, dass es ohne Anmeldung am PC startet.
4. Stelle im Energiesparplan ein, wann der PC wieder schlafen geht. Wühlmaus selbst weckt nur.

## In Wühlmaus einstellen

| Einstellung | Bedeutung |
| --- | --- |
| MAC-Adresse der Netzwerkkarte | Kennung des PCs, sechs Zeichenpaare wie `00:11:22:33:44:55` |
| Bei Chatfragen | Weckt sofort, wenn der PC schläft |
| Für wartende Aufgaben | Weckt gesammelt ab einer Menge oder zu festen Zeiten |
| Ruhezeit | Zum Beispiel nachts nur für Chatfragen wecken |
| Höchstens warten | Danach antwortet das Ersatzmodell |

Mit „Jetzt testen“ siehst du, ob das Signal ankommt, der PC antwortet und das Modell bereit ist.

## Wenn der PC nicht aufwacht

- Stimmt die MAC-Adresse, und gehört sie zum Netzwerkkabel statt zum WLAN?
- Hängt der PC im selben Heimnetz wie Wühlmaus?
- Ist Wake-on-LAN auch in den Netzwerkeinstellungen des Betriebssystems erlaubt?
- Läuft Wühlmaus in Docker unter Windows oder macOS? Dort erreicht das Signal das Heimnetz voraussichtlich nicht.
