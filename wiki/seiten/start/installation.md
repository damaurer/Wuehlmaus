# Installation

Wühlmaus startet mit einer Docker-Compose-Datei. Weil es noch keine lauffähige Version gibt, zeigt diese Seite nur den vorgesehenen Ablauf. Die genauen Befehle kommen dazu, sobald sie ausprobiert sind.

::: warning Nicht ins öffentliche Netz stellen
Wühlmaus ist nur für das Heimnetz entwickelt. Installiere es auf einem Gerät zu Hause und richte im Router keine Portfreigabe dafür ein.
:::

## Vorgesehener Ablauf

1. **Voraussetzungen prüfen.** Docker und Docker Compose laufen auf dem Gerät. [Voraussetzungen](/start/voraussetzungen)
2. **Compose-Datei holen.** Sie beschreibt alle Container von Wühlmaus.
3. **Speicherorte festlegen.** Du bestimmst, in welchem Ordner Dokumente und Datenbank liegen.
4. **Hauptschlüssel ablegen.** Eine eigene Datei enthält den Schlüssel, mit dem Wühlmaus gespeicherte Zugangsdaten verschlüsselt.
5. **Starten.**

   ```sh
   # vorläufig, noch nicht ausführbar
   docker compose up -d
   ```

6. **Im Browser öffnen.** Du rufst die Adresse des Geräts im Heimnetz auf und legst das erste Konto an.

Danach geht es mit den [ersten Schritten](/start/erste-schritte) weiter.

::: warning Hauptschlüssel getrennt sichern
Der Hauptschlüssel gehört nicht in dieselbe Sicherung wie die Datenbank. Geht er verloren, lassen sich gespeicherte Zugangsdaten nicht mehr lesen.
:::

## Welche Container laufen

| Container | Aufgabe | Immer dabei? |
| --- | --- | --- |
| Frontend | Oberfläche im Browser, einziger offener Port im Heimnetz | ja |
| Backend | Einlesen, Suche, Chat, Zugriff auf die Dateien | ja |
| Datenbank | Suchindex, Eckdaten, Einstellungen | ja |
| Eingebautes Modell | Bedeutungssuche und Ersatz für das Sprachmodell | ja |
| Abholer | E-Mails abholen und bestätigte Nachrichten senden | abschaltbar |
| Wecker | LLM-PC einschalten | nur auf Wunsch |
| Websuche | Bestätigte Suchanfragen weiterreichen | nur auf Wunsch |

Dieses Wiki gehört nicht zur Anwendung und ist in keinem Container enthalten.

## Noch offen

- Welche Images es gibt und wo sie liegen.
- Port, Adresse und die Namen der Einträge in der Compose-Datei.
- Wie das HTTPS-Zertifikat eingerichtet wird: mit eigener Domain oder mit einem Zertifikat, das auf jedem Handy hinterlegt wird.
