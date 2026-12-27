---
stand: fertig
---

# Was ist Wühlmaus?

Wühlmaus liest deine Briefe, Rechnungen, Verträge und Bescheide ein, sortiert sie in Ordner und beantwortet Fragen dazu im Chat. Es läuft in Docker im eigenen Heimnetz, zum Beispiel auf einer NAS, und du bedienst es im Browser.

Eine Frage und die Antwort könnten so aussehen (erfundenes Beispiel):

> **Du:** Wie lautet meine Steuernummer?
>
> **Wühlmaus:** 12/345/67890
>
> Einkommensteuerbescheid 2025, Finanzamt Musterstadt\
> Datei: Archiv / Alex / Steuern / 2025\
> Original: Arbeitszimmer, Schrank links, Fach 2, Ordner „Steuern 2025“

Du bekommst also dreierlei: die Information selbst, das Dokument zum Öffnen und den Platz, an dem das Papier liegt.

::: warning Nur für das Heimnetz
Wühlmaus wird für den Betrieb im eigenen Heimnetz entwickelt, nicht für das öffentliche Internet. Mach es nicht von außen erreichbar, weder über eine Portfreigabe noch auf einem öffentlichen Server.
:::

## Was Wühlmaus übernimmt

- **Einlesen:** Dokumente kommen vom PC, vom Handy, aus überwachten Ordnern und aus E-Mail-Postfächern. [Dokumente hinzufügen](/benutzung/hinzufuegen)
- **Einordnen:** Der Inhalt bestimmt den Ordner. Du kannst jede Einordnung sieben Tage lang prüfen, musst es aber nicht. [Eingang und Einordnung](/benutzung/eingang)
- **Antworten:** Fragen, Aufträge und viele Funktionen laufen über den Chat. [Assistent](/benutzung/assistent)
- **Mitdenken:** Wühlmaus erkennt Fristen, Verträge und Rechnungen, füllt Formulare vor und stellt Steuer- und Notfallmappe zusammen. [Überblick im Alltag](/benutzung/alltag)

## Was Wühlmaus nicht tut

- Es verschickt nichts ohne deine Bestätigung und überweist kein Geld.
- Es bringt kein großes Sprachmodell mit. Du verbindest ein vorhandenes; ohne dieses arbeitet ein kleines eingebautes Modell mit einfacheren Antworten.
- Es ruft keine Kundenportale von Banken oder Versicherungen ab. Von dort lädst du Dokumente selbst herunter.

## So liest du dieses Wiki

Steht oben auf einer Seite „Geplant“ oder „Teilweise verfügbar“, gibt es die Funktion noch nicht oder nicht ganz. Alle anderen Seiten beschreiben, was gebaut ist. Den Gesamtstand zeigt [Stand des Projekts](/hintergrund/stand).
