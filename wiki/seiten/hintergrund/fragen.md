---
stand: ohne
---

# Häufige Fragen

## Kann ich Wühlmaus schon benutzen?

Ja, wenn du ein Gerät mit Docker hast und mit einem Terminal zurechtkommst. Mit echten Dokumenten ist es im Alltag aber noch nicht erprobt. [Stand des Projekts](/hintergrund/stand), [Installation](/start/installation)

## Brauche ich eine Grafikkarte?

Nein. Ohne Grafikkarte schreibt das Sprachmodell aber langsamer. Gefundene Dokumente und gespeicherte Eckdaten erscheinen trotzdem sofort.

## Brauche ich ein eigenes Sprachmodell?

Nein, ein kleines Modell ist eingebaut. Für ausführliche Antworten, eine bessere Einordnung und vorausgefüllte Formulare brauchst du ein eigenes. [Sprachmodell](/einstellungen/sprachmodell)

## Funktioniert Wühlmaus ohne Internet?

Ja, solange dein Sprachmodell im Heimnetz läuft. Internet brauchst du nur beim ersten Start, beim Aktualisieren und für Postfächer.

## Kann ich von unterwegs zugreifen?

Nur über ein VPN in dein Heimnetz. Wühlmaus ist nicht für das öffentliche Internet entwickelt: Richte keine Portfreigabe ein und betreibe es nicht auf einem öffentlichen Server.

## Was passiert mit meinen Dateien, wenn ich aufhöre?

Sie liegen als normale Dateien in normalen Ordnern und bleiben dort. Papierorte, Eckdaten und Chatverläufe stehen dagegen nur in der Datenbank. Liegen deine Dokumente in einem Docker-Volume, kopiere sie vorher heraus.

## Warum bekomme ich keine Push-Nachrichten?

Dafür wäre ein Dienst im Internet nötig. Wühlmaus zeigt Neues deshalb beim Öffnen der App.

## Kann sich Wühlmaus irren?

Ja. Texterkennung und Sprachmodell machen Fehler. Deshalb steht bei jeder Antwort das Dokument. Prüfe Nummern, Beträge und Fristen dort, bevor du dich darauf verlässt.

## Darf ich Wühlmaus verwenden und verändern?

Ja, für nichtkommerzielle Zwecke. Geld verdienen darfst du damit nicht. Es gilt die [PolyForm Noncommercial License 1.0.0](https://polyformproject.org/licenses/noncommercial/1.0.0), maßgeblich ist die [Lizenzdatei](https://github.com/damaurer/Wuehlmaus/blob/main/LICENSE.md) im Repository.

## Gibt es Wühlmaus in anderen Sprachen?

Noch nicht. Die Oberfläche ist dafür vorbereitet, bisher gibt es sie nur auf Deutsch.

## Funktioniert Wühlmaus mit Outlook oder iCloud?

Postfächer von Outlook und Hotmail lassen sich noch nicht verbinden, weil Microsoft keine Passwörter mehr annimmt. iCloud-Postfächer gehen mit einem App-Passwort. [Quellen](/einstellungen/quellen#postfacher)
