# Messung: Chatfragen während des Einlesens

Stand 24.12.2026. Gemessen ist, wie lange jemand im Chat auf die ganze Antwort wartet, während die Wühlmaus im Hintergrund einliest. Wie der Vorrang arbeitet, steht in [entwicklung.md](../entwicklung.md#hintergrundarbeit).

## Ergebnis

Sekunden von der Frage bis zum Ende der Antwort, Median aus drei Durchgängen:

| | In Ruhe | Während der Texterkennung | Während der Vektoren |
| --- | --- | --- | --- |
| **Ausführliche Antwort** (338 Zeichen) | 30,7 | 27,1 | 32,9 (+7 %) |
| **„Nichts gefunden“**, 1 Dokument | 3,5 | 3,5 | 5,2 (+1,7 s) |
| **„Nichts gefunden“**, 2 Dokumente | 4,2 | 4,4 (+5 %) | 5,6 (+1,4 s) |

Ohne Vorrang (Stand vor #33) dauerten dieselben Fragen auf demselben Gerät:

| | In Ruhe | Während der Texterkennung | Während der Vektoren |
| --- | --- | --- | --- |
| **„Nichts gefunden“**, 1 Dokument | 3,4 | 65,4 | 47,3 |
| **„Nichts gefunden“**, 2 Dokumente | 4,0 | 70,6 | 22,9 |

Diese Werte sind außer in Ruhe Einzelmessungen. Die ausführliche Antwort dauerte so lange, dass die Messung dort abgebrochen ist.

- **Ziel von höchstens 20 Prozent:** Bei der Texterkennung ist es immer erreicht, bei den Vektoren für ausführliche Antworten.
- **Sehr kurze Antworten während der Vektoren** verfehlen es: Der Abschnitt, an dem das eingebaute Modell gerade rechnet, wird noch fertig, bevor es die Frage verarbeitet. Das kostet bis zu zwei Sekunden, unabhängig davon, wie lang die Antwort ist.
- **Nichts geht verloren:** Während der Antworten kam keine Seite dazu und höchstens ein Vektor, danach ging es weiter. Kein Auftrag ist gescheitert, keiner hat einen Versuch verbraucht.
- **Schwankung:** Dieselbe ausführliche Antwort dauerte schon in Ruhe zwischen 29 und 35 Sekunden. Unterschiede von wenigen Prozent sagen deshalb nichts.

## Wie gemessen wurde

- **Gerät:** vier Prozessorkerne ohne Grafikkarte. Backend, Datenbank, LLM und eingebautes Modell teilen sie sich, das ist der ungünstigste Fall. Läuft das LLM auf einem anderen Gerät, stört das Einlesen weniger.
- **LLM:** Gemma 4 E2B mit llama.cpp und vier Threads, ohne Zwischenspeicher für gleiche Anfragen. Eingebautes Modell wie in `deploy/compose.yaml`.
- **Bestand:** 42 PDF-Dateien des Testsatzes. Als Last kamen 120 dicht beschriebene Seiten als Bild und vier lange Textdateien dazu, beide aus erfundenen Wörtern, damit die Suche immer dieselben Dokumente findet.
- **Ablauf:** drei Fragen reihum, jede in einem neuen Gespräch, mit 10 Sekunden Pause, in denen das Einlesen weiterlief.

## Was die Messung nicht zeigt

- **Aufträge für das LLM** gab es bei der Messung noch nicht, die Einordnung kam später. Dass eine Frage sie sofort unterbricht und sie nachgeholt werden, prüft `ChatvorrangTest` mit einem nachgestellten LLM.
- **Eine echte NAS** ist langsamer. Dort dauert auch der eine Abschnitt länger, auf den eine Frage warten muss.
- **Dateien erfassen** ruht nicht. Es kostet vor allem Lesezugriffe und ist nach wenigen Minuten vorbei.
