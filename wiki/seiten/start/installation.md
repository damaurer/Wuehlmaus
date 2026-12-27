---
stand: fertig
---

# Installation

Du lädst den Quelltext herunter, legst zwei Geheimnisse an und startest alles mit einem Befehl. Die Images baut Docker dabei selbst, das kann beim ersten Mal eine Weile dauern.

::: warning Nicht ins öffentliche Netz stellen
Wühlmaus ist nur für das Heimnetz entwickelt. Installiere es auf einem Gerät zu Hause und richte im Router keine Portfreigabe dafür ein.
:::

Prüfe vorher die [Voraussetzungen](/start/voraussetzungen). Alle Befehle laufen in einem Terminal auf dem Gerät, unter Windows in Git Bash.

## 1. Herunterladen

```sh
git clone https://github.com/damaurer/Wuehlmaus.git
cd Wuehlmaus/deploy
```

Auch alle späteren Befehle führst du im Ordner `deploy` aus.

## 2. Passwort für die Datenbank

```sh
cp .env.example .env
```

Öffne die Datei `.env` und trage hinter `DATENBANK_PASSWORT=` ein langes, selbst gewähltes Passwort ein. Es gilt ab dem ersten Start. Änderst du es später nur in der `.env`, kommt Wühlmaus nicht mehr an die Datenbank.

## 3. Hauptschlüssel anlegen

Mit dem Hauptschlüssel verschlüsselt Wühlmaus gespeicherte Zugangsdaten und die Sicherungen.

```sh
(set -C; umask 077; echo "1:$(openssl rand -base64 32)" > schluessel/hauptschluessel)
```

Nur unter Linux, denn dort läuft das Backend mit der Kennung 10001:

```sh
sudo chown 10001 schluessel/hauptschluessel
```

::: warning Gleich eine Kopie aufheben
Lege den Inhalt der Datei in deinen Passwortmanager oder drucke ihn aus, getrennt von den Sicherungen. Ohne ihn lässt sich keine Sicherung lesen.
:::

## 4. Ordner festlegen, wenn du möchtest

Ohne weitere Angabe liegen deine Dokumente in einem Docker-Volume. Sollen sie in einem eigenen Ordner liegen, etwa auf der NAS, stell das am besten jetzt ein: [Speicherort](/einstellungen/speicherort). Später geht es auch, dann musst du vorhandene Dokumente aber von Hand umziehen.

Unter Windows und macOS brauchst du außerdem eine Zeile für den [Zugriff im Heimnetz](/einstellungen/heimnetz#docker-verdeckt-den-absender).

## 5. Starten

```sh
docker compose up --build --wait
```

Der Befehl endet, sobald alles bereit ist. Im Hintergrund lädt Wühlmaus danach noch rund 4 GB für zwei eingebaute Modelle. Du kannst es währenddessen schon benutzen.

## 6. Erstes Konto anlegen

1. Öffne im Browser eines Geräts im Heimnetz die Adresse des Geräts mit Port 8080, zum Beispiel `http://192.168.1.20:8080`.
2. Wühlmaus fragt nach einem Einrichtungscode. Ihn zeigt dieser Befehl:

   ```sh
   docker compose exec backend java -jar wuehlmaus.jar einrichtungscode
   ```

3. Gib den Code ein und lege das Konto an. Es gehört dem Verwalter.

Der Code gilt 30 Minuten und nur einmal. So kann niemand sonst im WLAN das erste Konto anlegen. Ist er abgelaufen, führe den Befehl noch einmal aus.

Danach führt dich der Einrichtungsassistent weiter: [Erste Schritte](/start/erste-schritte).

## Wenn etwas nicht klappt

- **Die Seite lädt nicht oder lehnt dich ab:** Hilfe steht unter [Zugriff im Heimnetz](/einstellungen/heimnetz).
- **Docker meldet beim Start etwas mit „IPv6“:** Trage `WUEHLMAUS_IPV6=false` in die `.env` ein und starte neu.
- **Der Port 8080 ist schon belegt:** Wähle mit `WUEHLMAUS_PORT` in der `.env` einen anderen.
- **Ein Container wird nicht bereit:** `docker compose ps` nennt ihn, `docker compose logs backend` zeigt zum Beispiel das Protokoll des Backends.
- **Wühlmaus meldet, dass ein Modell noch fehlt:** `docker compose logs modell-laden` zeigt, ob das Laden klappt.

## Anhalten und entfernen

- `docker compose down` hält alles an. Daten und Dokumente bleiben.
- `docker compose up --detach --wait` startet wieder, auch nach einer Änderung in der `.env`.

::: danger Nicht mit --volumes
`docker compose down --volumes` löscht die Datenbank und alle Dokumente, die in einem Docker-Volume liegen.
:::

## Welche Container laufen

| Container | Aufgabe |
| --- | --- |
| `frontend` | Oberfläche im Browser, einziger offener Port im Heimnetz |
| `backend` | Einlesen, Suche, Chat, Zugriff auf die Dateien |
| `datenbank` | Suchindex, Eckdaten, Konten und Einstellungen |
| `ausgang` | Weg nach außen für die Anwendung, lässt nur eingestellte Ziele durch |
| `abholer` | Holt und verschickt E-Mails, abschaltbar |
| `modell` | Eingebautes Modell für die Suche nach Bedeutung |
| `ersatzmodell` | Antwortet, wenn dein Sprachmodell fehlt |
| `modell-laden` | Lädt beide Modelle beim ersten Start, danach schläft er |
| `heimnetz-ipv6` | Kennt die IPv6-Netze des Geräts für die Zugriffssperre |
| `websuche` | Eigene Suche im Web, läuft nur, wenn du die [Websuche](/einstellungen/websuche) einschaltest |
| `wecker` | Weckt den [LLM-PC](/einstellungen/llm-pc), läuft nur, wenn du ihn einschaltest |

Dieses Wiki gehört nicht zur Anwendung und ist in keinem Container enthalten.
