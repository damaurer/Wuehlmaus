# Voraussetzungen

Du brauchst ein Gerät mit Docker, das im Heimnetz dauerhaft läuft. Ein Sprachmodell im Heimnetz ist empfohlen, aber nicht zwingend.

| Was | Nötig? | Wofür |
| --- | --- | --- |
| Gerät mit Docker und Docker Compose, etwa NAS, Mini-PC oder PC | ja | Darauf laufen alle Teile von Wühlmaus |
| Platz für deine Dokumente | ja | Ordner auf dem Gerät, Docker-Volume, NAS, FTP-Server oder Cloud-Speicher |
| Aktueller Browser auf Handy oder PC | ja | Bedienung |
| Sprachmodell mit OpenAI-kompatibler Schnittstelle | empfohlen | Ausführlichere Antworten und bessere Einordnung |
| Zweites Gerät oder Laufwerk für die Sicherung | empfohlen | RAID allein ersetzt keine Sicherung |

## Hardware

Mindestwerte stehen noch nicht fest, denn auf echten Geräten ist noch nichts gemessen. Ein Anhaltspunkt: Das vorgesehene eingebaute Modell belegte in einem Versuch rund 4,6 GB Arbeitsspeicher. Datenbank, Texterkennung und Backend kommen hinzu.

Eine Grafikkarte braucht Wühlmaus selbst nicht. Sie macht ein eigenes Sprachmodell deutlich schneller und kann in einem anderen Rechner stecken.

## Sprachmodell

Wühlmaus spricht eine OpenAI-kompatible Schnittstelle. Solche Schnittstellen bieten zum Beispiel Ollama, LM Studio, llama.cpp und vLLM. Installieren und aktualisieren musst du das Modell selbst. Was du in Wühlmaus einträgst, steht unter [Sprachmodell](/einstellungen/sprachmodell).

## Einschränkungen je nach System

- **Docker unter Windows und macOS:** Den [LLM-PC per Netzwerk einschalten](/einstellungen/llm-pc) klappt dort voraussichtlich nicht, weil die Container das Heimnetz nicht direkt erreichen.
- **Handy:** Kamera, Installation als App und das Teilen-Menü setzen eine HTTPS-Verbindung voraus. Das Teilen-Menü ist für Android vorgesehen.
