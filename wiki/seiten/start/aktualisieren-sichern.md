---
stand: fertig
---

# Aktualisieren und sichern

Wühlmaus sichert Datenbank und Dokumente jede Nacht verschlüsselt in einen zweiten Ordner, sobald du ihn eingerichtet hast. Den Hauptschlüssel hebst du selbst auf, denn ohne ihn lässt sich keine Sicherung lesen.

## Sicherung einrichten

Nimm ein anderes Gerät, zum Beispiel eine zweite NAS oder eine USB-Festplatte.

1. Hänge die Freigabe oder Festplatte am Gerät ein und lege darin einen Ordner an. Unter Linux muss die Kennung 10001 dort schreiben dürfen: `sudo chown 10001 /mnt/sicherung/wuehlmaus`
2. Trage den Ordner in die `.env` ein: `WUEHLMAUS_SICHERUNG=/mnt/sicherung/wuehlmaus`
3. Starte neu:

   ```sh
   docker compose up --detach --wait
   ```

4. Tippe unter „Einstellungen“, „Sicherung“ auf „Hierhin sichern“. Die erste Sicherung beginnt sofort.

Danach läuft sie jede Nacht um 3:30 Uhr. Mit „Jetzt sichern“ startest du eine von Hand.

- **Aufgehoben** wird die jeweils neueste Sicherung der letzten 7 Tage, 4 Wochen und 12 Monate. Was du löschst, bleibt also bis zu einem Jahr in älteren Sicherungen.
- **Warnung:** Scheitert eine Sicherung oder ist die letzte älter als drei Tage, erfährt es der Verwalter beim Öffnen der App.
- **Mehrere Festplatten im Wechsel** gehen. Bestätige jede einmal.

## Was du selbst sichern musst

- **Hauptschlüssel**, die Datei `deploy/schluessel/hauptschluessel`: Er liegt absichtlich nicht in der Sicherung. Hebe eine Kopie getrennt auf, im Passwortmanager oder ausgedruckt.
- **Ordner aus `WUEHLMAUS_BESTAND` und `WUEHLMAUS_QUELLEN`:** Wühlmaus liest dort nur. Die Dateien gehören deshalb nicht zur Sicherung.

::: warning Die Sicherung ist so vertraulich wie die Dokumente
Wer Sicherung und Hauptschlüssel hat, kann alles lesen, auch Dokumente, die in der App nur einzelne Personen sehen.
:::

## Sicherung zurückspielen

Spiele eine Sicherung einmal probeweise zurück, bevor du dich auf sie verlässt. Das geht nur auf einem Gerät, auf dem Wühlmaus noch kein Konto hat.

1. Lade Wühlmaus herunter und lege die `.env` an wie bei der [Installation](/start/installation), aber starte noch nicht. `WUEHLMAUS_SICHERUNG` nennt den Ordner mit den Sicherungen. Hattest du eigene Ordner für Ablage oder Archiv, trage leere neue ein.
2. Lege deine Kopie des Hauptschlüssels als `schluessel/hauptschluessel` ab und führe unter Linux `sudo chown 10001 schluessel/hauptschluessel` aus. Erzeuge keinen neuen.
3. Baue und spiele zurück:

   ```sh
   docker compose build
   docker compose run --rm backend sicherung-zurueckspielen
   ```

4. Wähle eine Sicherung aus der Liste. Am Ende steht ein Bericht.
5. Starte mit `docker compose up --detach --wait`. Es gelten die Konten und Passwörter von damals.

Bricht der Befehl ab, führe ihn einfach noch einmal aus. Er überschreibt nie eine vorhandene Datei. Lass danach nicht das alte und das neue Gerät in denselben Ordner sichern.

## Aktualisieren

Sichere vorher mit „Jetzt sichern“. Danach im Ordner `deploy`:

```sh
git pull
docker compose build --pull
docker compose up --detach --wait
```

Änderungen an der Datenbank führt Wühlmaus beim Start selbst aus. Die eingebauten Modelle lädt es nicht noch einmal. Eine Sicherung aus einer neueren Version lässt sich in einer älteren nicht zurückspielen.

Aktualisiere auch dann ab und zu, wenn es bei Wühlmaus nichts Neues gibt: `docker compose build --pull --no-cache` holt Korrekturen für die mitgelieferten Pakete.

## Passwort vergessen

Der Verwalter setzt das Passwort einer Person unter „Einstellungen“, „Personen“ zurück. Kommt kein Verwalter mehr hinein, hilft dieser Befehl auf dem Gerät, während Wühlmaus läuft:

```sh
docker compose exec backend java -jar wuehlmaus.jar zugang-wiederherstellen
```

Er zeigt alle Verwalterkonten und für das gewählte ein vorläufiges Passwort. Damit meldest du dich an und legst ein eigenes fest.

## Hauptschlüssel verloren

- **Wühlmaus läuft noch:** Lege einen neuen an wie bei der [Installation](/start/installation#_3-hauptschlussel-anlegen) und führe `docker compose restart backend` aus. Gib unter „Einstellungen“ und „Quellen“ die Zugangsdaten neu ein, hinterlege deine Unterschrift neu und tippe auf „Jetzt sichern“. Alte Sicherungen bleiben unlesbar.
- **Auch das Gerät ist kaputt:** Dann hilft keine Sicherung mehr. Gibt es den Ordner mit den Dokumenten noch, liest eine neue Installation ihn als `WUEHLMAUS_BESTAND` ein. Konten, Papierorte und alles Bestätigte sind verloren. Überlege vorher, wer Dokumente aus dem Ordner `Beschränkt` sehen darf, denn die alten Beschränkungen kennt sie nicht.
