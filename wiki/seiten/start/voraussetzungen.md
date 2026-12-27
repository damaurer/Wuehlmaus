---
stand: fertig
---

# Voraussetzungen

Du brauchst ein Gerät mit Docker, das im Heimnetz dauerhaft läuft. Ein Sprachmodell im Heimnetz ist empfohlen, aber nicht zwingend.

| Was | Nötig? | Wofür |
| --- | --- | --- |
| Gerät mit Docker und Docker Compose, etwa NAS, Mini-PC oder PC | ja | Darauf laufen alle Teile von Wühlmaus |
| Terminal auf diesem Gerät, mit Git und OpenSSL | ja | Herunterladen, Bauen und Starten |
| Internet beim ersten Start | ja | Bausteine der Images und rund 4 GB für zwei eingebaute Modelle |
| Aktueller Browser auf PC oder Handy | ja | Bedienung |
| Sprachmodell mit OpenAI-kompatibler Schnittstelle | empfohlen | Bessere Antworten und Einordnung, Beträge und Fristen aus Briefen |
| Zweites Gerät oder USB-Festplatte für die Sicherung | empfohlen | RAID allein ersetzt keine Sicherung |

## Docker

Empfohlen ist Docker 28 oder neuer. Docker 27 kann das interne Netz von Wühlmaus voraussichtlich nicht anlegen, und die Container starten dann nicht. Deine Version zeigt `docker version`.

Fertige Images zum Herunterladen gibt es noch nicht. Docker baut sie beim ersten Start aus dem Quelltext auf deinem Gerät.

## Arbeitsspeicher und Prozessor

Eine geprüfte Mindestangabe gibt es noch nicht. Gemessen ist bisher:

- Das Modell für die Suche belegt rund 1,2 GB.
- Das Ersatzmodell belegt rund 4,7 GB, während es antwortet. Nach zehn Minuten Pause sind es unter 0,2 GB.
- Datenbank, Backend und Texterkennung kommen hinzu.

Eine Grafikkarte braucht Wühlmaus selbst nicht. Sie macht ein eigenes Sprachmodell deutlich schneller und kann in einem anderen Rechner stecken.

## Sprachmodell

Wühlmaus spricht eine OpenAI-kompatible Schnittstelle, wie sie zum Beispiel Ollama und llama.cpp bieten. Installieren und aktualisieren musst du das Modell selbst. Was du einträgst, steht unter [Sprachmodell](/einstellungen/sprachmodell).

## Einschränkungen

- **Windows und macOS:** Docker verdeckt dort, woher ein Zugriff kommt. Du brauchst deshalb eine Zeile mehr in der `.env`, siehe [Zugriff im Heimnetz](/einstellungen/heimnetz#docker-verdeckt-den-absender). Unter Windows laufen die Befehle dieser Anleitung in Git Bash.
- **HTTPS:** Wühlmaus läuft bisher nur über HTTP. Passwörter und Dokumente gehen damit unverschlüsselt durch dein Heimnetz. Die Installation als Handy-App und das Scannen von Etiketten mit laufender Kamera setzen HTTPS voraus und gehen deshalb noch nicht.
