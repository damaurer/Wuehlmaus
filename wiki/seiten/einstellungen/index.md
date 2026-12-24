---
pageClass: einstellungsliste
---

# Alle Einstellungen

Diese Seite listet auf, was sich in Wühlmaus einstellen lassen soll. Fast alles stellst du in der App ein, nicht in Dateien. Namen und Vorgaben können sich bis zur ersten Version noch ändern.

„Verwalter“ heißt: Die Einstellung gilt für alle, und nur der Verwalter ändert sie.

## Sprachmodell

Mehr dazu: [Sprachmodell](/einstellungen/sprachmodell), [LLM-PC einschalten](/einstellungen/llm-pc)

| Einstellung | Was sie bewirkt | Vorgabe | Wer |
| --- | --- | --- | --- |
| Adresse der Schnittstelle | Wo dein Sprachmodell erreichbar ist | leer, dann arbeitet das eingebaute Modell | Verwalter |
| Modell für Antworten | Name des Modells auf diesem Server | leer | Verwalter |
| Zugangsschlüssel | Nur nötig, wenn der Server einen verlangt | leer | Verwalter |
| LLM-PC einschalten | Weckt den PC, auf dem das Modell läuft | aus | Verwalter |
| MAC-Adresse des PCs | Welcher PC geweckt wird | leer | Verwalter |
| Höchste Wartezeit | Danach antwortet das Ersatzmodell | offen | Verwalter |
| Aufgaben wecken ab | Ab wie vielen wartenden Aufgaben oder zu welchen Zeiten geweckt wird | offen | Verwalter |
| Ruhezeit | Stunden, in denen nur Chatfragen oder gar nichts den PC weckt | offen | Verwalter |

## Dokumente und Ablage

Mehr dazu: [Speicherort](/einstellungen/speicherort)

| Einstellung | Was sie bewirkt | Vorgabe | Wer |
| --- | --- | --- | --- |
| Speicherort | Wo die Dokumente liegen | bei der Einrichtung wählen | Verwalter |
| Bestand umsortieren | Ordnet vorhandene Dateien nach einer Vorschau neu | nichts wird verschoben | offen |
| Aufbewahrungsdauer je Thema | Weist auf Originale hin, die weg könnten | keine | offen |

## Quellen

Mehr dazu: [Quellen](/einstellungen/quellen)

| Einstellung | Was sie bewirkt | Vorgabe | Wer |
| --- | --- | --- | --- |
| Überwachte Ordner | Neue Dateien darin werden eingelesen | Ordner `Eingang` | Verwalter |
| Postfächer | E-Mails und Anhänge werden eingelesen | keine | jede Person für sich |
| Antworten senden | Erlaubt Antworten aus diesem Postfach | aus | Besitzer des Postfachs |
| Cloud-Speicher | Dateien im gewählten Ordner werden eingelesen | keiner | offen |
| Quelle an oder aus | Hält eine Quelle an, ohne sie zu löschen | an | wer sie eingerichtet hat |

## Personen

Mehr dazu: [Personen und Zugriff](/einstellungen/personen)

| Einstellung | Was sie bewirkt | Vorgabe | Wer |
| --- | --- | --- | --- |
| Konten und Gruppen | Wer sich anmelden kann | nur der Verwalter | Verwalter |
| Zugriff auf Ordner und Dokumente | Wer sie sehen darf | alle Personen | wer selbst Zugriff hat |
| Verantwortliche je Ordner | Wer Neues prüft | alle Personen | wer den Ordner sehen darf |
| Verantwortliche je Dokumenttyp | Wer etwa Rechnungen prüft | alle Personen | Verwalter |

## Meine Angaben

| Einstellung | Was sie bewirkt | Vorgabe | Wer |
| --- | --- | --- | --- |
| Persönliche Angaben | Werte für [Formulare](/benutzung/formulare) | Vorschläge aus deinen Dokumenten | jede Person für sich |
| Unterschrift | Wird in deine Formulare eingesetzt | keine | jede Person für sich |
| Notfallmappe | Inhalt, Kennwort und Orte der Kopien, siehe [Notfallmappe](/benutzung/notfallmappe) | nicht eingerichtet | jede Person für sich |

## Verbindungen und Betrieb

| Einstellung | Was sie bewirkt | Vorgabe | Wer |
| --- | --- | --- | --- |
| [Websuche](/einstellungen/websuche) | Erlaubt Suchanfragen ins Internet, einzeln bestätigt | aus | Verwalter |
| Verbindungen ins Internet | Liste aller erlaubten Ziele; jedes neue wird bestätigt | keine | Verwalter |
| Sicherung | Tägliche Sicherung der Datenbank, siehe [Aktualisieren und sichern](/start/aktualisieren-sichern) | täglich | Verwalter |
| Protokoll | Zeigt Änderungen und wer sie ausgelöst hat | an | ansehen |

## Was nicht in der App steht

Einige Dinge braucht Wühlmaus schon beim Start. Sie stehen deshalb in der Compose-Datei oder daneben: Port und Adresse, HTTPS-Zertifikat, Ordner für Dokumente und Datenbank, Hauptschlüssel. Die genauen Namen folgen mit der [Installationsanleitung](/start/installation).
