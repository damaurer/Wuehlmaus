# Quellen

Unter „Quellen“ legst du fest, woher neue Dokumente kommen. Zu jeder Quelle siehst du den letzten Eingang und mögliche Fehler, und jede lässt sich einzeln abschalten.

## Überwachte Ordner

Wühlmaus liest jede neue Datei in einem überwachten Ordner ein. Das ist der einfachste Weg für Scanner, Downloads und alles, was Dateien ablegen kann. Du kannst beliebig viele Ordner angeben.

## E-Mail-Postfächer

Jede Person verbindet ihre eigenen Postfächer, so viele sie möchte. Wühlmaus liest neue Nachrichten und beim ersten Verbinden auch alle alten. Im Postfach wird nichts gelöscht oder verschoben.

Der Anbieter bestimmt die Anmeldung:

- **App-Passwort:** Du erzeugst es beim Anbieter und trägst es mit Adresse und Mailserver ein.
- **Anmeldung beim Anbieter (OAuth):** Du meldest dich auf dessen Seite an.

Die Anleitungen für einzelne Anbieter folgen, wenn die Anbindung gebaut ist.

::: warning Eingelesene E-Mails sehen nach jetzigem Stand alle
Ohne Beschränkung sind Dokumente aus deinem Postfach für alle Konten sichtbar. Schränke vorher ein, was privat bleiben soll. [Personen und Zugriff](/einstellungen/personen)
:::

Das Einlesen alter Nachrichten kann bei großen Postfächern Tage bis Wochen dauern. Es läuft im Hintergrund und lässt sich anhalten. Spam, Papierkorb und Werbung bleiben draußen.

## Cloud-Speicher

Wühlmaus liest nur den Ordner, den du auswählst.

| Speicher | Verbindung |
| --- | --- |
| Google Drive, OneDrive, Dropbox | Anmeldung beim Anbieter |
| WebDAV, etwa Nextcloud | Adresse und App-Passwort |
| iCloud Drive, empfohlen | Abgeglichenen Ordner auf einem Mac oder Windows-PC überwachen |
| iCloud Drive, experimentell | Direkte Anmeldung mit Apple-ID, alle 30 Tage neu |

Für iCloud Drive bietet Apple keine offizielle Schnittstelle. Der direkte Weg kann deshalb jederzeit ausfallen.
