---
stand: teilweise
pageClass: einstellungsliste
---

# Alle Einstellungen

Das meiste stellst du in der App ein. Ordner, Port und Netzwerk stehen dagegen in der Datei `.env` auf dem Gerät, weil Wühlmaus sie schon beim Start braucht.

„Verwalter“ heißt: Die Einstellung gilt für alle, und nur ein Verwalter ändert sie.

## In der App: Einstellungen

| Einstellung | Was sie bewirkt | Vorgabe | Wer |
| --- | --- | --- | --- |
| Mein Konto | Eigenes Passwort ändern, abmelden, mit dem [Anmeldedienst](/einstellungen/anmeldedienst) verknüpfen | – | jede Person für sich |
| [Meine Angaben](/benutzung/formulare#meine-angaben) | Werte für Formulare und Schreiben | leer, mit Vorschlägen aus deinen Dokumenten | jede Person für sich |
| [Meine Unterschrift](/benutzung/formulare#unterschrift) | Wird in deine Formulare und Schreiben eingesetzt | keine | jede Person für sich |
| Bundesland | Welche Feiertage bei Einspruchsfristen zählen | nicht gewählt | gilt für alle |
| Einrichtung | Öffnet den [Einrichtungsassistenten](/start/erste-schritte) wieder | – | Verwalter |
| [Personen](/einstellungen/personen) | Konten anlegen, sperren, Rolle ändern, Passwort zurücksetzen | nur der erste Verwalter | Verwalter |
| [Gruppen](/einstellungen/personen#gruppen) | Fasst Personen zusammen, etwa „Eltern“ | keine | Verwalter |
| [LLM](/einstellungen/sprachmodell) | Adresse, Modellname und Schlüssel deines Sprachmodells | leer, dann arbeitet das Ersatzmodell | Verwalter |
| [LLM-PC einschalten](/einstellungen/llm-pc) | Weckt den PC mit deinem Sprachmodell, wenn er gebraucht wird, und hält ihn so lange wach | aus | Verwalter |
| [Websuche](/einstellungen/websuche) | Womit der Assistent auf Wunsch im Web nachschlägt | aus | Verwalter |
| [Sicherung](/start/aktualisieren-sichern) | Bestätigt den Ordner und startet eine Sicherung | nicht eingerichtet | Verwalter |
| Verbindungen nach außen | Zeigt, welche Ziele außerhalb des Heimnetzes erlaubt sind | keine | Verwalter |

Darunter stehen der Zustand von Wühlmaus mit allen Hinweisen und die Lizenzen der verwendeten Bausteine.

### Gescheiterte Aufgaben

Klappt etwas im Hintergrund auch nach fünf Versuchen nicht, steht beim Zustand ein Hinweis. Verwalter kommen von dort zur Liste „Gescheiterte Aufgaben“. Sie nennt die Aufgabe, den Zeitpunkt und die Ursache, aber kein Dokument, weil auch Verwalter nicht jedes sehen dürfen.

- **Wiederholen:** Behebe zuerst die Ursache, schalte zum Beispiel die NAS wieder ein. Die Aufgabe bleibt in der Liste, bis sie gelingt. Sind mehrere derselben Art gescheitert, kannst du alle auf einmal wiederholen.
- **Verwerfen:** Die Aufgabe verschwindet aus der Liste und läuft nicht mehr von selbst. Dokumente und Dateien bleiben unverändert.

## In der App: Quellen

Mehr dazu: [Quellen](/einstellungen/quellen)

| Einstellung | Was sie bewirkt | Vorgabe | Wer |
| --- | --- | --- | --- |
| Quelle hinzufügen | Überwacht einen Ordner und legt fest, wem gehört, was dort ankommt | nur der Ordner `Eingang` | Verwalter |
| Überwachen | Schaltet einen Ordner an oder ab | an | Verwalter |
| Hochladen erlauben | Dateien im Browser hochladen | an | Verwalter |
| Postfach verbinden | Liest E-Mails und Anhänge ein | keines | jede Person für sich |
| Wer sieht die Dokumente aus diesem Postfach? | Nur du oder alle Personen | keine, du musst wählen | Besitzer des Postfachs |
| Abrufen | Schaltet ein Postfach an oder ab | an | Besitzer des Postfachs |
| Senden erlauben | Erlaubt, mit diesem Postfach zu verschicken | aus | Besitzer des Postfachs |
| Absender merken | E-Mails einer Adresse immer einlesen oder immer überspringen | entscheidet Wühlmaus | Besitzer des Postfachs |

## In der App: an anderen Stellen

| Einstellung | Was sie bewirkt | Vorgabe | Wer |
| --- | --- | --- | --- |
| [Zugriff](/einstellungen/personen#zugriff-einschranken), am Dokument oder unter „Dokumente“ | Wer ein Dokument oder einen Ordner sieht | alle Personen | wer es selbst sieht |
| [Verantwortliche](/einstellungen/personen#verantwortliche), unter „Eingang“ | Wer Neues prüft | alle Personen | für Ordner jeder, der ihn sieht; für Arten der Verwalter |
| [Gelernte Regeln](/benutzung/eingang#gelernte-regeln), unter „Eingang“ | Wohin Dokumente eines Absenders kommen | entstehen aus deinen Korrekturen | alle |
| [Ablageorte](/benutzung/papieroriginale) und „Das gehört hierher“ | Wo Papier liegt und was wohin gehört | keine | alle |
| [Bestand umsortieren](/einstellungen/speicherort#bestand-umsortieren), unter „Dokumente“ | Ordnet vorhandene Dateien nach einer Vorschau neu | nichts wird verschoben | Verwalter |
| [Notfallmappe](/benutzung/notfallmappe), unter „Überblick“ | Was Angehörige erfahren sollen | nicht eingerichtet | jede Person für sich |

## Auf dem Gerät: die Datei .env

Sie liegt im Ordner `deploy`, die Vorlage heißt `.env.example`. Trage immer den Pfad auf dem Gerät ein. Nach jeder Änderung:

```sh
docker compose up --detach --wait
```

| Zeile | Was sie bewirkt | Vorgabe |
| --- | --- | --- |
| `DATENBANK_PASSWORT` | Passwort der Datenbank, gilt ab dem ersten Start. Mehr: [Installation](/start/installation) | Pflicht |
| `WUEHLMAUS_PORT` | Port im Heimnetz. Mehr: [Installation](/start/installation) | `8080` |
| `WUEHLMAUS_SCHLUESSEL` | Ordner mit der Datei `hauptschluessel`. Mehr: [Installation](/start/installation) | `./schluessel` |
| `WUEHLMAUS_ABLAGE` | Ordner für deine Dokumente, samt `Eingang`. Mehr: [Speicherort](/einstellungen/speicherort) | Docker-Volume |
| `WUEHLMAUS_ARCHIV` | Eigener Ordner für alles, was alle sehen dürfen. Mehr: [Archiv freigeben](/einstellungen/speicherort#archiv-im-heimnetz-freigeben) | liegt in der Ablage |
| `WUEHLMAUS_BESTAND` | Ordner mit vorhandenen Dokumenten, wird nur gelesen. Mehr: [Vorhandene Dokumente](/einstellungen/speicherort#vorhandene-dokumente-einlesen) | keiner |
| `WUEHLMAUS_BESTAND_RECHTE` | `rw` erlaubt das Umsortieren des Bestands. Mehr: [Bestand umsortieren](/einstellungen/speicherort#bestand-umsortieren) | nur lesen |
| `WUEHLMAUS_QUELLEN` | Ordner, in den andere Programme schreiben, wird nur gelesen. Mehr: [Quellen](/einstellungen/quellen) | keiner |
| `WUEHLMAUS_ABHOLER` | `0` schaltet Postfächer für den ganzen Haushalt ab. Mehr: [Quellen](/einstellungen/quellen#postfacher) | an |
| `COMPOSE_PROFILES` | `websuche` startet die eigene Suche, `wecker` weckt den LLM-PC. Beides zusammen: `websuche,wecker`. Mehr: [Websuche](/einstellungen/websuche), [LLM-PC](/einstellungen/llm-pc) | aus |
| `WUEHLMAUS_SICHERUNG` | Ordner für die nächtliche Sicherung. Mehr: [Sicherung](/start/aktualisieren-sichern) | keiner |
| `WUEHLMAUS_NETZE` | Weitere Netze, die hineindürfen. Mehr: [Zugriff im Heimnetz](/einstellungen/heimnetz) | nur das Heimnetz |
| `WUEHLMAUS_NAMEN` | Eigene Namen, unter denen du das Gerät aufrufst. Mehr: [Zugriff im Heimnetz](/einstellungen/heimnetz) | keine |
| `WUEHLMAUS_IPV6` | `false`, wenn das Gerät kein IPv6 hat. Mehr: [Zugriff im Heimnetz](/einstellungen/heimnetz) | an |

Nur für einen eigenen [Anmeldedienst](/einstellungen/anmeldedienst) wie Keycloak, sonst weglassen:

- `WUEHLMAUS_ANBIETER_ADRESSE`: Adresse des Dienstes, bei Keycloak samt Realm
- `WUEHLMAUS_ANBIETER_KENNUNG` und `WUEHLMAUS_ANBIETER_GEHEIMNIS`: womit sich Wühlmaus dort ausweist
- `WUEHLMAUS_ANBIETER_NAME`: steht auf dem Knopf „Anmelden mit …“, ohne Angabe der Name des Rechners
- `WUEHLMAUS_EIGENE_ADRESSE`: Adresse, unter der ihr Wühlmaus im Browser aufruft

## Geplant

Diese Einstellungen gibt es noch nicht:

- Cloud-Speicher und FTP-Server als Quelle oder Speicherort
- Anmeldung bei E-Mail-Anbietern über deren Seite (OAuth), etwa für Outlook
- HTTPS
- Aufbewahrungsdauer mit Hinweis, was aussortiert werden kann
- Weitere Sprachen, bisher gibt es Wühlmaus nur auf Deutsch
