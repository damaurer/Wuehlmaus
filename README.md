<p align="center">
  <img src="docs/bilder/maskottchen.webp" alt="Eine Wühlmaus mit Stirnlampe sitzt zwischen Ordnern und hält ein Blatt Papier hoch" width="360">
</p>

<h1 align="center">Wühlmaus</h1>

<p align="center">
  Findet deine Dokumente und die Antwort, die darin steht. Im eigenen Heimnetz.
</p>

> [!NOTE]
> **Wühlmaus ist in Planung.** Es gibt noch keine lauffähige Version. Alles, was hier steht, beschreibt das Ziel und kann sich noch ändern.

> [!WARNING]
> **Nur für das Heimnetz.** Wühlmaus wird ausschließlich für den Betrieb im eigenen Heimnetz entwickelt, nicht für das öffentliche Internet. Mach die App nicht von außen erreichbar, etwa über eine Portfreigabe im Router. Sie verwaltet sehr persönliche Dokumente.

## Was ist Wühlmaus?

Wühlmaus soll Briefe, Rechnungen, Verträge und Bescheide selbstständig einlesen, in Ordner einsortieren und archivieren. Wenn du etwas brauchst, fragst du im Chat:

> **Du:** Wie lautet meine Steuernummer?
>
> **Wühlmaus:** 12/345/67890. Sie steht im Steuerbescheid 2025. Das Original liegt im Arbeitszimmer, Schrank 1, Ordner „Steuern“.

*(Erfundenes Beispiel)*

Du bekommst die Information selbst, das passende Dokument zum Öffnen und den Ort, an dem es liegt: als Datei und, wenn es ein Papieroriginal gibt, auch im Regal.

## Geplante Funktionen

**Einlesen und Ordnen**
- Dokumente vom Handy, vom PC, aus E-Mail-Postfächern, Cloudspeichern und überwachten Ordnern übernehmen
- Dokumente automatisch anhand ihres Inhalts einordnen; sieben Tage lang lässt sich jede Einordnung ändern, danach gilt sie als angenommen
- Festhalten, wo das Papieroriginal liegt, mit QR-Etiketten für die Ordner

**Fragen und Finden**
- Fragen im Chat beantworten, mit Quelle und Fundort
- Fast alle Funktionen der App auch über den Chat erreichen
- Auf Wunsch im Web suchen

**Im Alltag helfen**
- An Fristen erinnern und einen Überblick über Verträge, Rechnungen, Käufe und Garantien geben
- Formulare mit den aktuellsten Daten vorausfüllen und E-Mails beantworten
- Eine Steuermappe und eine Notfallmappe zusammenstellen

**Mit mehreren Personen nutzen**
- Dokumente und Ordner bei Bedarf auf einzelne Personen oder Gruppen beschränken
- Zuständige für Ordner und Dokumenttypen festlegen

## Passende Aktenschränke

Für die Papieroriginale genügt jedes Regal, in dem beschriftete Ordner stehen. Wühlmaus soll sich den Ort bis zum einzelnen Ordner merken, das QR-Etikett kommt auf den Ordnerrücken. Wer neu kauft, achtet auf mindestens 33 cm lichte Fachhöhe, 30 cm Innentiefe und gut 3 kg Traglast je vollem Ordner.

- **Empfehlung:** abschließbarer Stahlschrank mit Flügeltüren und fünf Ordnerhöhen, zum Beispiel Bisley Universal
- **In Holzoptik:** zum Beispiel die Hammerbacher H-Serie, mit geringerer Traglast je Boden
- **Für kleines Budget:** IKEA KALLAX mit abschließbarer Tür, an der Wand befestigt für etwa drei volle Ordner je Fach
- **Für Unersetzliches:** zusätzlich ein kleiner Feuerschutzschrank der Klasse LFS 60 P (EN 15659) oder S 60 P (EN 1047-1), denn normale Schränke schützen nicht vor Feuer

Die Auswahl beruht auf Herstellerangaben und Händlerseiten, nicht auf eigenen Tests, und ist keine bezahlte Werbung. Maße und Begründung stehen im [Wiki](https://damaurer.github.io/Wuehlmaus/benutzung/aktenschraenke).

## Datenschutz

- Deine Dokumente verwaltest du im eigenen Heimnetz, einen Wühlmaus-Dienst im Internet gibt es nicht.
- Das Sprachmodell wählst du selbst. Läuft es ebenfalls im Heimnetz, bleiben die Dokumenttexte beim Fragen dort.
- Ist kein Sprachmodell eingerichtet oder erreichbar, soll ein kleines eingebautes Modell einspringen, das ohne Verbindung nach außen auskommt.
- Verbindungen nach außen, etwa zu E-Mail-Postfächern, Cloudspeichern oder zur Websuche, richtest du ausdrücklich selbst ein.
- Formulare verschickt Wühlmaus erst, wenn du es bestätigst.

## Geplante Technik

| Baustein | Technik |
| --- | --- |
| Oberfläche | Angular, als installierbare Web-App (PWA) |
| Backend | Spring Boot |
| Datenbank | PostgreSQL mit pgvector |
| Sprachmodell | frei wählbar, über eine OpenAI-kompatible Schnittstelle |
| Betrieb | Docker, zum Beispiel auf einer NAS |

## Installation

Eine Anleitung folgt mit der ersten lauffähigen Version.

Benutzung und Einstellungen beschreibt das [Wiki](https://damaurer.github.io/Wuehlmaus/), das mit der App wächst.

## Mitverfolgen

Aufgaben und Ideen stehen in den [Issues](https://github.com/damaurer/Wuehlmaus/issues). Bitte lade dort keine echten Dokumente oder persönlichen Daten hoch, denn die Issues sind öffentlich.

## Lizenz

Wühlmaus ist quelloffen für nichtkommerzielle Nutzung: Du darfst den Code ansehen, verwenden, verändern und weitergeben, solange du damit kein Geld verdienst. Es gilt die [PolyForm Noncommercial License 1.0.0](LICENSE.md); maßgeblich ist ihr englischer Text.

Weil die Lizenz kommerzielle Nutzung ausschließt, ist Wühlmaus kein Open Source im Sinne der Open Source Initiative. Mitgenutzte Bausteine anderer Projekte behalten ihre eigenen Lizenzen.

Required Notice: Copyright 2026 damaurer (https://github.com/damaurer/Wuehlmaus)

## Unterstützen

<!-- TODO: Adresse der Kaffee-Seite eintragen, dann diese Zeile durch den Link ersetzen:
[☕ Kauf mir einen Kaffee](ADRESSE)
-->
☕ Hier kommt bald ein Link, über den du mir einen Kaffee ausgeben kannst.
