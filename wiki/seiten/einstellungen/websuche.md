---
stand: fertig
---

# Websuche

Der Assistent kann auf Wunsch im Web nachschlagen, etwa die Öffnungszeiten einer Behörde. Hinaus geht nur ein Suchtext, den du vorher siehst und selbst abschickst. Die Websuche ist aus, bis der Verwalter sie einrichtet.

## Zwei Wege

- **Eigene Suche mit SearXNG, empfohlen:** ein zusätzlicher Container in deinem Heimnetz, ohne Konto und kostenlos. Die Suchmaschinen sehen den Suchtext und die Internetadresse deines Anschlusses. Manchmal lehnen sie solche Anfragen ab.
- **Brave Search:** ein Suchdienst im Internet mit Konto und Schlüssel, verlässlicher und je nach Menge kostenpflichtig. Brave sieht den Suchtext zusammen mit deinem Schlüssel.

## Eigene Suche einrichten

1. Trage in der `.env` im Ordner `deploy` diese Zeile ein:

   ```sh
   COMPOSE_PROFILES=websuche
   ```

   Steht dort schon `wecker` für den [LLM-PC](/einstellungen/llm-pc), schreibe `COMPOSE_PROFILES=websuche,wecker`.

2. Starte neu:

   ```sh
   docker compose up --build --detach --wait
   ```

3. Öffne „Einstellungen“, „Websuche“ und tippe auf „Websuche einrichten“. Die Adresse `http://websuche:8080` steht schon da. Tippe auf „Speichern“.
4. „Suche ausprobieren“ sucht nach „Wikipedia“ und zeigt, ob Treffer kommen.

Läuft in deinem Heimnetz schon ein SearXNG, brauchst du die ersten beiden Schritte nicht. Trage dessen Adresse ein. In seiner `settings.yml` muss unter `search`, `formats` auch `json` stehen.

## Brave Search einrichten

Lege bei [Brave](https://api-dashboard.search.brave.com) ein Konto und einen Schlüssel an. Wähle dann unter „Einstellungen“, „Websuche“ „Brave Search“, trage den Schlüssel ein und bestätige, dass Suchtexte dorthin gehen.

## So läuft eine Suche ab

1. Schreib dem Assistenten „Suche im Web nach …“. Findet er in deinen Dokumenten nichts, bietet er „Im Web suchen“ auch selbst an.
2. Eine Karte zeigt den genauen Suchtext. Du kannst ihn ändern.
3. Was persönlich aussieht, ist markiert: Namen, Anschriften, Nummern, vollständige Daten und alles, was als Nummer in deinen Unterlagen steht. Lösche es oder erlaube jede Stelle einzeln.
4. Erst wenn du auf „Im Web suchen“ tippst, geht der Text hinaus.

Den Suchtext bildet Wühlmaus aus deiner Nachricht. Nennst du ein Dokument, etwa „Suche im Web zu Dokument 12“, kommen nur seine Art und Kategorie hinein, zum Beispiel „Bescheid Wohnen“.

Die Treffer stehen unter „Aus dem Web, nicht aus deinen Dokumenten“ und öffnen sich in einem neuen Fenster. Wühlmaus hebt sie nicht auf, nach dem Neuladen suchst du noch einmal.

::: warning Lies den Suchtext, bevor du suchst
Wühlmaus erkennt nicht alles, zum Beispiel einen Namen, der in keinem deiner Dokumente vorkommt, oder dass ein Thema an sich heikel ist.
:::

## Wenn keine Treffer kommen

Unter „Einstellungen“, „Websuche“ steht, wie viele Suchen der letzten 30 Tage Treffer brachten. Wonach gesucht wurde, steht dort nicht. Scheitern viele, wechsle zu Brave Search. Über mehrere Wochen ist die eigene Suche noch nicht erprobt.

„Websuche ausschalten“ beendet sie für alle und löscht einen hinterlegten Schlüssel.
