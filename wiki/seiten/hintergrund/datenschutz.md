---
stand: fertig
---

# Datenschutz und Sicherheit

Wühlmaus ist nur für das Heimnetz entwickelt, nicht für das öffentliche Internet. Geräte von außerhalb bekommen keine Antwort. [Zugriff im Heimnetz](/einstellungen/heimnetz)

Liegen Sprachmodell und Speicherort im Heimnetz, bleiben Dokumente, Fragen und Antworten dort. Verbindungen nach außen gibt es nur zu Zielen, die ihr selbst einrichtet. Einzige Ausnahme ist der erste Start, bei dem Wühlmaus zwei eingebaute Modelle von huggingface.co lädt.

## Was das Heimnetz verlassen kann

| Wenn du das einrichtest | Geht das nach außen |
| --- | --- |
| Sprachmodell im Internet | deine Fragen und Textstellen aus Dokumenten |
| Websuche | der Suchtext, den du auf der Karte siehst und selbst abschickst |
| E-Mail-Postfach | der Abruf |
| „Senden erlauben“ | E-Mails, die du einzeln bestätigst |
| Anmeldedienst außerhalb des Heimnetzes | wer sich wann anmeldet, keine Dokumente |
| Knopf „Google Kalender“ bei einer Frist | Bezeichnung, Titel und Tag, erst beim Antippen und von deinem Gerät aus |

Der Verwalter sieht unter „Einstellungen“, „Verbindungen nach außen“ alle erlaubten Ziele außerhalb des Heimnetzes. Wühlmaus sendet keine Nutzungsdaten und lädt keine Schriften oder Skripte von fremden Servern.

## Regeln, die immer gelten

- **Senden nur nach Bestätigung.** Jede E-Mail und jedes Formular bestätigst du einzeln.
- **Dokumente geben keine Befehle.** Steht in einem Brief eine Anweisung, behandelt Wühlmaus sie als Text.
- **Das Sprachmodell führt nichts selbst aus.** Es schreibt nur Text, das Backend prüft, du bestätigst.
- **Zugriff wird vor dem Sprachmodell geprüft.** Es bekommt nur Stellen aus Dokumenten, die die fragende Person sehen darf.
- **Zugangsdaten und Unterschriften sind verschlüsselt gespeichert.** Der Schlüssel dafür liegt getrennt von der Datenbank.

## Was du selbst tun solltest

- Gib Wühlmaus nicht im Router frei. Nutze unterwegs ein VPN in dein Heimnetz.
- Hebe den [Hauptschlüssel](/start/aktualisieren-sichern) getrennt von den Sicherungen auf.
- Schütze Sicherungen so gut wie die Dokumente selbst.
- Halte Wühlmaus und Docker [aktuell](/start/aktualisieren-sichern#aktualisieren).
- Lade in öffentliche [Issues](https://github.com/damaurer/Wuehlmaus/issues) keine echten Dokumente oder persönlichen Daten hoch, auch nicht auf Bildschirmfotos.

## Grenzen

- **Noch kein HTTPS:** Passwörter und Dokumente gehen unverschlüsselt durch dein Heimnetz. Wer dort mitlesen kann, sieht sie.
- **Dokumente liegen unverschlüsselt in der Ablage.** Wer das Gerät oder den Speicher verwaltet, kann sie an der App vorbei lesen. Verschlüsselt sind nur die Sicherungen.
