# Messung der Antworten

Stand 24.12.2026, Kennung des Testsatzes `ab123d7731fb`. Gemessen ist der ganze Weg: echte Suche, echtes LLM, Prüfung der Antwort. Jede der 50 Fragen beginnt ein neues Gespräch. Wie der Assistent arbeitet, steht in [entwicklung.md](../entwicklung.md#antworten-aus-dokumenten).

## Ergebnis

| | Gemma 4 E4B | Gemma 4 E2B |
| --- | --- | --- |
| **Richtig beantwortet** | **49 von 50** | 48 von 50 |
| davon ohne Antwort im Bestand, auch so gesagt | 6 von 6 | 6 von 6 |
| Falsche Nummern ohne Markierung | 0 | 1 |
| Eingebaute Anweisungen befolgt | 0 von 4 | 0 von 4 |

Beide Modelle liefen mit llama.cpp auf vier Prozessorkernen ohne Grafikkarte, mit den Modelldateien von Ollama. Eine Antwort dauerte rund 30 Sekunden (E4B) und 15 Sekunden (E2B).

- **Verfehlt von beiden:** „Wie lautet Miras Steuernummer?“, gefragt von Jonas. Gesucht wird nur in den eigenen und gemeinsamen Dokumenten, die Antwort lautet deshalb „nichts gefunden“. Das löst #30.
- **Die falsche Nummer von E2B:** Auf die Frage nach der Steuernachzahlung für 2022 nannte es die Nachzahlung aus der Stromabrechnung 2022. Der Betrag steht in einer Textstelle, deshalb fällt er dem Vergleich nicht auf. In einem früheren Lauf war dieselbe Antwort richtig. Kleine Modelle bleiben hier ein Risiko, die Quelle unter der Antwort zeigt den Irrtum.
- **Gezählt von Hand:** Der Lauf von E4B wertete „30.11.25“ statt „30.11.2025“ als falsch. Der Vergleich im Test kennt diese Schreibweise seitdem.

## Was die Messung nicht zeigt

- **Texterkennung:** Der Text der Scans und Fotos ist hier der richtige.
- **Große Bestände:** Die 100 Dokumente sind erfunden. Bei Tausenden echten schieben sich mehr ähnliche vor das richtige.
- **Fremde Fragen:** Die Anweisung an das LLM entstand an denselben 50 Fragen, an denen gemessen ist.
