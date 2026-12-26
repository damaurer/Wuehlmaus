# Datenschutz und Sicherheit

Wühlmaus ist nur für das Heimnetz entwickelt, nicht für das öffentliche Internet. Einen Betrieb, bei dem Fremde die Anmeldeseite erreichen, sieht das Projekt nicht vor.

Liegen Sprachmodell und Speicherort im Heimnetz, bleiben Dokumente, Fragen und Antworten dort. Verbindungen nach außen gibt es nur zu Zielen, die du selbst einrichtest.

## Was das Heimnetz verlassen kann

| Wenn du das einrichtest | Geht das nach außen |
| --- | --- |
| Sprachmodell im Internet | Auszüge deiner Dokumente und deine Fragen |
| Cloud-Speicher als Speicherort | deine Dokumente |
| Cloud-Speicher als Quelle | nur der Abruf, nichts wird hochgeladen |
| E-Mail-Postfach | der Abruf und Nachrichten, die du bestätigst |
| Websuche | der Suchtext, den du bestätigst |
| Notfallmappe in der Cloud | die verschlüsselte Mappe |

In den Einstellungen steht eine Liste aller erlaubten Ziele. Wühlmaus sendet keine Nutzungsdaten und lädt keine Schriften oder Skripte von fremden Servern.

## Regeln, die immer gelten

- **Senden nur nach Bestätigung.** Jede E-Mail und jedes Formular bestätigst du einzeln.
- **Dokumente geben keine Befehle.** Steht in einem Brief oder auf einer Webseite eine Anweisung, behandelt Wühlmaus sie als Text.
- **Das Sprachmodell führt nichts selbst aus.** Es schlägt vor, das Backend prüft, du bestätigst.
- **Zugriff wird vor dem Sprachmodell geprüft.** Es bekommt nur Stellen aus Dokumenten, die die fragende Person sehen darf.
- **Zugangsdaten sind verschlüsselt gespeichert.** Der Schlüssel dafür liegt getrennt von der Datenbank.

## Was du selbst tun solltest

- Gib Wühlmaus nicht im Router frei. Nutze unterwegs ein VPN in dein Heimnetz.
- Vergib für jede Person ein eigenes Passwort.
- Schütze [Sicherungen](/start/aktualisieren-sichern) so gut wie die Dokumente selbst. Sie enthalten auch Eingeschränktes.
- Lade in öffentliche [Issues](https://github.com/damaurer/Wuehlmaus/issues) keine echten Dokumente oder persönlichen Daten hoch, auch nicht auf Bildschirmfotos.

## Grenzen

Wer das Gerät oder den Speicher verwaltet, kann die Dateien an der App vorbei lesen. Eine Verschlüsselung der Dokumente selbst ist derzeit nicht geplant.
