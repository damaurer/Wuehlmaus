---
stand: fertig
---

# Technischer Aufbau

Wühlmaus besteht aus mehreren Docker-Containern. Nur die Oberfläche ist im Heimnetz erreichbar, alles andere spricht intern miteinander.

```
Browser ──► Frontend ──► Backend ──► Datenbank
                           │  ├────► eingebaute Modelle
                           │  ├────► deine Dokumente
                           │  └────► Abholer
                           ▼
                        Ausgang ──► dein Sprachmodell, Postfächer
```

| Teil | Technik |
| --- | --- |
| Frontend | Angular, ausgeliefert von nginx, das auch Zugriffe von außerhalb ablehnt |
| Backend | Spring Boot mit Spring AI, Java 25 |
| Datenbank | PostgreSQL 18 mit pgvector für Volltext- und Bedeutungssuche |
| Texterkennung | Tesseract |
| Eingebaute Modelle | llama.cpp mit BGE-M3 für die Suche und Gemma 4 E2B als Ersatzmodell, nur auf dem Prozessor |
| Ausgang | kleiner Proxy, lässt nur eingestellte Ziele durch |
| Abholer | liest und zerlegt E-Mails, getrennt vom Backend und ohne eigenes Internet |

Alle Container und ihre Aufgaben stehen unter [Installation](/start/installation#welche-container-laufen).

## Weg einer Frage

1. Wühlmaus bestimmt mit festen Regeln, was du möchtest und wessen Dokumente gemeint sind.
2. Ist es ein Auftrag oder eine Frage nach einer gespeicherten Nummer, antwortet es selbst, ohne Sprachmodell.
3. Sonst sucht es im Volltext und nach Bedeutung, nur in Dokumenten, die du sehen darfst.
4. Die Dokumentkarten erscheinen sofort. Der Fundort kommt aus der Datenbank, nicht vom Sprachmodell.
5. Das Sprachmodell formuliert aus wenigen Textstellen die Antwort.
6. Zahlen und Daten in der Antwort werden mit den Textstellen verglichen.

## Mitentwickeln

Der Quelltext liegt auf [GitHub](https://github.com/damaurer/Wuehlmaus), Aufgaben stehen in den [Issues](https://github.com/damaurer/Wuehlmaus/issues). Für Tests werden nur erfundene Dokumente verwendet. Regeln und Befehle für den Code stehen in [docs/entwicklung.md](https://github.com/damaurer/Wuehlmaus/blob/main/docs/entwicklung.md).

Dieses Wiki liegt im Ordner [`wiki`](https://github.com/damaurer/Wuehlmaus/tree/main/wiki), getrennt von der Anwendung. Über „Diese Seite bearbeiten“ unten auf jeder Seite kannst du eine Änderung vorschlagen.
