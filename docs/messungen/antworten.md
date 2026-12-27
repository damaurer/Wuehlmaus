# Messung der Antworten

Stand 24.12.2026, Kennung des Testsatzes `ab123d7731fb`. Gemessen ist der ganze Weg: echte Suche, echtes LLM, Prüfung der Antwort. Jede der 50 Fragen beginnt ein neues Gespräch, dazu kommen 10 Gespräche mit 16 Fragen. Wie der Assistent arbeitet, steht in [entwicklung.md](../entwicklung.md#antworten-aus-dokumenten).

## Ergebnis

| | Gemma 4 E4B | Gemma 4 E2B |
| --- | --- | --- |
| **Richtig beantwortet** | 49 von 50, vor #30 | **50 von 50** |
| davon ohne Antwort im Bestand, auch so gesagt | 6 von 6 | 6 von 6 |
| Falsche Nummern ohne Markierung | 0 | 0 |
| Eingebaute Anweisungen befolgt | 0 von 4 | 0 von 4 |
| **Gespräche über eigene und fremde Dokumente** | **16 von 16** | **16 von 16** |

Beide Modelle liefen mit llama.cpp auf vier Prozessorkernen ohne Grafikkarte, mit den Modelldateien von Ollama. Eine Antwort dauerte rund 30 Sekunden (E4B) und 15 Sekunden (E2B).

- **Vor #30** verfehlten beide „Wie lautet Miras Steuernummer?“, gefragt von Jonas, weil nur in den eigenen Dokumenten gesucht wurde. E4B beantwortet diese Frage jetzt richtig, die übrigen 49 sind mit ihm nicht noch einmal gemessen.
- **Gespräche:** In `gespraeche.yaml` fragen Jonas und Mira nach sich, nacheinander und nach allen, mit Nachfragen wie „und vom Jahr davor?“. Beide haben gleiche Dokumente mit verschiedenen Werten. Verwechselt wurde keiner.
- **Schwankung:** Vor #30 nannte E2B einmal die Nachzahlung aus der Stromabrechnung statt der Steuernachzahlung. Solche Fehler fallen dem Vergleich nicht auf, weil der Betrag in einer Textstelle steht. Dass es diesmal alle Fragen traf, heißt nicht, dass das nicht mehr vorkommt.

## Was die Messung nicht zeigt

- **Texterkennung:** Der Text der Scans und Fotos ist hier der richtige.
- **Große Bestände:** Die 100 Dokumente sind erfunden. Bei Tausenden echten schieben sich mehr ähnliche vor das richtige.
- **Fremde Fragen:** Die Anweisung an das LLM entstand an denselben 50 Fragen, an denen gemessen ist.
