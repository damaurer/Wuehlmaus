# Technischer Aufbau

Wühlmaus besteht aus mehreren Docker-Containern. Nur die Oberfläche ist im Heimnetz erreichbar, alles andere spricht intern miteinander.

```
Browser ──► Frontend ──► Backend ──► Datenbank
                           │  ├────► eingebautes Modell
                           │  ├────► dein Sprachmodell
                           │  └────► Speicherort der Dokumente
                           │
Postfächer ◄── Abholer ◄───┘
```

| Teil | Technik |
| --- | --- |
| Frontend | Angular als installierbare Web-App, ausgeliefert von nginx |
| Backend | Spring Boot mit Spring AI |
| Datenbank | PostgreSQL mit pgvector für Volltext- und Bedeutungssuche |
| Texterkennung | Apache Tika und Tesseract |
| Eingebautes Modell | llama.cpp, nur auf dem Prozessor |
| Abholer | kleiner Spring-Boot-Dienst für Postfächer |
| Wecker, auf Wunsch | kleiner Dienst für Wake-on-LAN |
| Websuche, auf Wunsch | SearXNG |

## Weg einer Frage

1. Wühlmaus bestimmt aus deiner Nachricht, was du möchtest und wessen Dokumente gemeint sind.
2. Es sucht gleichzeitig in Eckdaten, im Volltext und nach Bedeutung, nur in Dokumenten, die du sehen darfst.
3. Die Dokumentkarten erscheinen sofort. Der Fundort kommt aus der Datenbank, nicht vom Sprachmodell.
4. Das Sprachmodell formuliert aus den Fundstellen die Antwort.
5. Zahlen und Daten in der Antwort werden mit den Fundstellen verglichen.

## Mitentwickeln

Der Quelltext liegt auf [GitHub](https://github.com/damaurer/Wuehlmaus), Aufgaben stehen in den [Issues](https://github.com/damaurer/Wuehlmaus/issues). Für Tests werden nur erfundene Dokumente verwendet.

Dieses Wiki liegt im Ordner [`wiki`](https://github.com/damaurer/Wuehlmaus/tree/main/wiki), getrennt von der Anwendung. Über „Diese Seite bearbeiten“ unten auf jeder Seite kannst du eine Änderung vorschlagen.
