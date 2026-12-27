<p align="center">
  <img src="docs/bilder/maskottchen.webp" alt="Eine Wühlmaus mit Stirnlampe sitzt zwischen Ordnern und hält ein Blatt Papier hoch" width="360">
</p>

<h1 align="center">Wühlmaus</h1>

<p align="center">
  Findet deine Dokumente und die Antwort, die darin steht. Im eigenen Heimnetz.
</p>

> [!NOTE]
> **Wühlmaus ist noch jung.** Es läuft, ist aber mit echten Dokumenten im Alltag noch nicht erprobt. Was fertig ist und was noch fehlt, zeigt der [Stand des Projekts](https://damaurer.github.io/Wuehlmaus/hintergrund/stand).

> [!WARNING]
> **Nur für das Heimnetz.** Wühlmaus wird ausschließlich für den Betrieb im eigenen Heimnetz entwickelt, nicht für das öffentliche Internet. Mach die App nicht von außen erreichbar, etwa über eine Portfreigabe im Router. Sie verwaltet sehr persönliche Dokumente.

## Was ist Wühlmaus?

Wühlmaus liest Briefe, Rechnungen, Verträge und Bescheide selbstständig ein, sortiert sie in Ordner und archiviert sie. Wenn du etwas brauchst, fragst du im Chat:

> **Du:** Wie lautet meine Steuernummer?
>
> **Wühlmaus:** 12/345/67890. Sie steht im Steuerbescheid 2025. Das Original liegt im Arbeitszimmer, Schrank 1, Ordner „Steuern“.

*(Erfundenes Beispiel)*

Du bekommst die Information selbst, das passende Dokument zum Öffnen und den Ort, an dem es liegt: als Datei und, wenn es ein Papieroriginal gibt, auch im Regal.

## Funktionen

**Einlesen und Ordnen**
- Dokumente vom PC, vom Handy, aus E-Mail-Postfächern und überwachten Ordnern übernehmen
- Dokumente automatisch anhand ihres Inhalts einordnen; sieben Tage lang lässt sich jede Einordnung ändern, danach gilt sie als angenommen
- Festhalten, wo das Papieroriginal liegt, mit QR-Etiketten für die Ordner

**Fragen und Finden**
- Fragen im Chat beantworten, mit Quelle und Fundort
- Viele Funktionen der App auch über den Chat erreichen

**Im Alltag helfen**
- Auf Wunsch im Web nachschlagen, erst wenn du den Suchtext gesehen und abgeschickt hast
- An Fristen erinnern und einen Überblick über Verträge und Rechnungen geben
- Formulare mit den aktuellsten Daten vorausfüllen, Kündigungen vorbereiten und E-Mails beantworten
- Eine Steuermappe und eine Notfallmappe zusammenstellen
- Zu Käufen Beleg, Garantieende und Anleitung zusammenlegen und eine Reklamation vorbereiten
- Beim Umzug oder bei einer neuen Bankverbindung zeigen, wer es erfahren muss, und die Schreiben vorbereiten

**Mit mehreren Personen nutzen**
- Dokumente und Ordner bei Bedarf auf einzelne Personen oder Gruppen beschränken
- Zuständige für Ordner und Dokumenttypen festlegen

**Geplant** sind unter anderem HTTPS, Kamera und Teilen-Menü am Handy und Cloudspeicher.

## Passende Aktenschränke

Für die Papieroriginale genügt jedes Regal, in dem beschriftete Ordner stehen. Wühlmaus merkt sich den Ort bis zum einzelnen Ordner, das QR-Etikett kommt auf den Ordnerrücken. Wer neu kauft, achtet auf mindestens 33 cm lichte Fachhöhe, 30 cm Innentiefe und gut 3 kg Traglast je vollem Ordner.

- **Empfehlung:** abschließbarer Stahlschrank mit Flügeltüren und fünf Ordnerhöhen, zum Beispiel Bisley Universal
- **In Holzoptik:** zum Beispiel die Hammerbacher H-Serie, mit geringerer Traglast je Boden
- **Für kleines Budget:** IKEA KALLAX mit abschließbarer Tür, an der Wand befestigt für etwa drei volle Ordner je Fach
- **Für Unersetzliches:** zusätzlich ein kleiner Feuerschutzschrank der Klasse LFS 60 P (EN 15659) oder S 60 P (EN 1047-1), denn normale Schränke schützen nicht vor Feuer

Die Auswahl beruht auf Herstellerangaben und Händlerseiten, nicht auf eigenen Tests, und ist keine bezahlte Werbung. Maße und Begründung stehen im [Wiki](https://damaurer.github.io/Wuehlmaus/benutzung/aktenschraenke).

## Datenschutz

- Deine Dokumente verwaltest du im eigenen Heimnetz, einen Wühlmaus-Dienst im Internet gibt es nicht.
- Das Sprachmodell wählst du selbst. Läuft es ebenfalls im Heimnetz, bleiben die Dokumenttexte beim Fragen dort.
- Ist kein Sprachmodell eingerichtet oder erreichbar, springt ein kleines eingebautes Modell ein, das ohne Verbindung nach außen auskommt.
- Verbindungen nach außen, etwa zu E-Mail-Postfächern, richtest du ausdrücklich selbst ein.
- Formulare verschickt Wühlmaus erst, wenn du es bestätigst.

## Technik

| Baustein | Technik |
| --- | --- |
| Oberfläche | Angular |
| Backend | Spring Boot |
| Datenbank | PostgreSQL mit pgvector |
| Sprachmodell | frei wählbar, über eine OpenAI-kompatible Schnittstelle |
| Betrieb | Docker, zum Beispiel auf einer NAS |

## Installation

Wühlmaus startet mit Docker Compose. Die Anleitung Schritt für Schritt steht im Wiki unter [Installation](https://damaurer.github.io/Wuehlmaus/start/installation).

Benutzung und Einstellungen beschreibt ebenfalls das [Wiki](https://damaurer.github.io/Wuehlmaus/).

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
