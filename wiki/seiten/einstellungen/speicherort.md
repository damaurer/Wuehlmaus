---
stand: teilweise
---

# Speicherort

Die Dateiablage ist der Ordner, in dem Wühlmaus deine Dokumente aufhebt. Du legst sie in der `.env` auf dem Gerät fest. Die Dokumente bleiben normale Dateien, die du auch ohne Wühlmaus öffnen kannst.

Möglich sind ein Ordner auf dem Gerät, eine eingehängte Freigabe deiner NAS oder, ohne Angabe, ein Docker-Volume. FTP-Server und Cloud-Speicher sind geplant.

## Eigenen Ordner einstellen

1. Lege den Ordner an, zum Beispiel `/mnt/nas/wuehlmaus`. Unter Linux muss die Kennung 10001 dort schreiben dürfen: `sudo chown 10001 /mnt/nas/wuehlmaus`
2. Trage ihn in die `.env` ein: `WUEHLMAUS_ABLAGE=/mnt/nas/wuehlmaus`
3. Führe `docker compose up --detach --wait` aus.

- **Windows-Freigabe (SMB):** Die Rechte legst du beim Einhängen mit `uid=10001,gid=10001` fest.
- **Reihenfolge:** Hänge eine Freigabe ein, bevor die Container starten. Kam sie später dazu, hilft `docker compose restart backend`.

Wühlmaus legt diese Unterordner an:

| Ordner | Inhalt |
| --- | --- |
| `Eingang` | Hier hinein mit neuen Dateien, etwa vom Scanner |
| `Archiv` | Fertig eingeordnet, für alle sichtbar |
| `Beschränkt` | Fertig eingeordnet, nur für einzelne Personen |
| `Intern` | Wird noch gelesen, oder es ließ sich kein Text finden |
| `Duplikate` | Dateien, deren Inhalt es schon gab |

Verschiebe oder ändere Dateien nur in der App, nicht direkt in diesen Ordnern. Lösche auch die versteckte Datei `.wuehlmaus-ablage` nicht: An ihr erkennt Wühlmaus, dass die richtige Freigabe eingehängt ist.

## Archiv im Heimnetz freigeben

Sollen alle im Haushalt auch ohne die App in den Dokumenten blättern können, bekommt das Archiv einen eigenen Ordner. Nur diesen gibst du frei.

1. Lege neben der Ablage einen zweiten Ordner an, zum Beispiel `/mnt/nas/archiv`. Keiner der beiden darf im anderen liegen.
2. Gib ihn der Kennung 10001: `sudo chown 10001 /mnt/nas/archiv`
3. Trage `WUEHLMAUS_ARCHIV=/mnt/nas/archiv` in die `.env` ein und führe `docker compose up --detach --wait` aus. Vorhandene Dokumente ziehen von selbst um.
4. Gib das Archiv in der Verwaltung der NAS für alle Personen frei, **nur zum Lesen**. Schalte für diese Freigabe Gastzugang, Papierkorb und einsehbare Vorgängerversionen aus. Sonst bleiben dort Kopien, wenn ein Dokument später beschränkt wird.
5. Prüfe mit dem Konto einer anderen Person: Öffnen muss gehen, Anlegen nicht.

Die Dateiablage selbst gibst du nicht frei, höchstens ihren Unterordner `Eingang`. In ihr liegen auch beschränkte Dokumente. Wer die NAS verwaltet, kann sie technisch trotzdem lesen.

## Speicherort wechseln

- **Noch keine Dokumente:** Ändere die `.env` und führe `docker compose up --detach --wait` aus.
- **Schon Dokumente:** Halte erst alles mit `docker compose down` an. Kopiere dann den ganzen Inhalt samt der versteckten Datei `.wuehlmaus-ablage` in den neuen Ordner. Ändere erst danach die `.env` und starte wieder.

## Vorhandene Dokumente einlesen

`WUEHLMAUS_BESTAND` nennt einen Ordner mit Dokumenten, die es schon gibt, zum Beispiel `/mnt/nas/dokumente`. Wühlmaus liest ihn samt Unterordnern und ändert dort nichts. Unter Linux muss die Kennung 10001 ihn lesen dürfen.

- Bis ein Dokument eingeordnet ist, sieht es nur der Verwalter mit dem ältesten Konto.
- Doppelte Dateien ergeben ein einziges Dokument.
- Neue und geänderte Dateien bemerkt Wühlmaus nach einigen Minuten.
- Diese Dateien gehören nicht zur [Sicherung](/start/aktualisieren-sichern).

## Bestand umsortieren

Auf Wunsch ziehen die vorhandenen Dateien in dieselbe Ordnung wie neue. Das kann nur ein Verwalter, unter „Dokumente“, „Stand des Einlesens“, „Vorhandene Dokumente umsortieren“:

1. **Vorschau erstellen.** Sie zeigt für jede Datei den alten und den neuen Ort. Einzelne Dateien und Ordner kannst du ausnehmen.
2. **Schreibrecht geben.** Trage `WUEHLMAUS_BESTAND_RECHTE=rw` in die `.env` ein und führe die Befehle aus, die auf der Seite stehen.
3. **Freigeben.** Erst jetzt ziehen Dateien um. Das lässt sich anhalten und fortsetzen.

Mit „Alles zurücknehmen“ liegt danach jede Datei wieder am alten Ort, solange dort nicht inzwischen etwas anderes liegt. Die Ablage braucht Platz für alles, was umzieht.
