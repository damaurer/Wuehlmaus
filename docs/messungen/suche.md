# Messung der Suche

Stand 23.12.2026, eingebautes Modell BGE-M3 (Q8_0), Kennung des Testsatzes `ab123d7731fb`. Wie die Suche arbeitet, steht in [entwicklung.md](../entwicklung.md#suche).

## Ergebnis

**Bei 42 von 44 Fragen ist das richtige Dokument unter den ersten fünf Treffern,** bei 37 steht es an erster Stelle. Die übrigen 6 der 50 Fragen beantwortet absichtlich kein Dokument, für sie gibt es keinen richtigen Treffer.

| | Fragen, unter den ersten fünf | Fragen, an erster Stelle | Nummern, an erster Stelle |
| --- | --- | --- | --- |
| Nur Wortlaut | 35 von 44 | 25 von 44 | 40 von 40 |
| Nur Bedeutung | 43 von 44 | 37 von 44 | 6 von 40 |
| **Beides zusammen** | **42 von 44** | **37 von 44** | **40 von 40** |
| Beides, mit Text aus der Texterkennung | 42 von 44 | 37 von 44 | 39 von 40 |

- **Wer sucht:** Jede Frage stellt eine Person der Testfamilie. Gesucht wird in ihren eigenen und den gemeinsamen Dokumenten, außer sie nennt eine andere Person beim Namen. In allen Dokumenten sind es ebenfalls 42 von 44, davon 33 an erster Stelle.
- **Nummern** sind 40 Kundennummern, Aktenzeichen und Ähnliches, allein eingegeben und so geschrieben wie im Dokument.
- **Verfehlt** werden die Steuer-Identifikationsnummer von Mira und die Kundennummer bei den Stadtwerken.
- **Nur Wortlaut und nur Bedeutung** stammen wie die Zeile zur Texterkennung aus einem Vorversuch mit denselben Texten und derselben Berechnung. Den Rest prüft `SuchgueteTest`.

## Warum so gewichtet

Der Wortlaut hilft bei ganzen Fragen kaum: Wörter wie „hoch“ und „lautet“ stehen überall. Bei Nummern entscheidet er fast allein. Mit einem Gewicht von 0,1 bis 0,4 ändert sich an den Fragen höchstens ein Treffer, ab 0,15 stehen alle Nummern an erster Stelle. Gewählt ist 0,3.

| Auch ausprobiert | Wirkung |
| --- | --- |
| Ranglisten nur nach Plätzen zusammenführen (RRF) | 40 bis 42 von 44 unter den ersten fünf, aber nur 32 bis 35 an erster Stelle |
| Seltene Wörter stärker zählen | Kein Unterschied. Es bräuchte Zahlen aus allen Dokumenten, auch aus gesperrten |
| Bewertung von PostgreSQL (`ts_rank`, `ts_rank_cd`) | Gleich gut oder schlechter und viel langsamer |

## Ab wann ein Dokument passt

Der Assistent liest höchstens fünf Dokumente, und nur solche, deren bester Abschnitt eine Ähnlichkeit von mindestens 0,5 hat oder alle Wörter der Frage enthält. Zum Vergleich die höchste Ähnlichkeit je Eingabe, in allen Dokumenten gesucht:

| Eingabe | Höchste Ähnlichkeit |
| --- | --- |
| 44 Fragen mit Antwort im Bestand | 0,51 bis 0,70, eine bei 0,45 |
| 6 Fragen ohne Antwort im Bestand | 0,47 bis 0,58 |
| 15 Grüße, Dank und Plaudereien | 0,32 bis 0,50 |

- **Unter diesen fünf** ist, wie schon unter den ersten drei, bei 41 von 44 Fragen das richtige Dokument. Das prüft `SuchgueteTest`.
- **Ob die Antwort im Bestand steht,** lässt sich so nicht erkennen: Zu den Fragen ohne Antwort gibt es meistens trotzdem Treffer. Das erkennt erst das LLM, siehe [antworten.md](antworten.md).
- **Namen** sucht der Assistent nicht mit, wenn sie schon festlegen, wessen Dokumente es sind. „Mira“ steht in fast jedem Dokument von ihr. Mit dem Namen fehlte bei „Wie lautet Miras Steuernummer?“ der Steuerbescheid unter den ersten fünf, ohne ihn ist er dabei.
- **Dauer** von der Frage bis zu den Karten, mit dem echten Modell und 45 Dateien auf vier Prozessorkernen: 0,1 bis 0,4 Sekunden.

## Geschwindigkeit

Gemessen mit 20.000 Dokumenten und 60.000 Abschnitten auf vier Prozessorkernen:

| Schritt | Dauer |
| --- | --- |
| Vektor der Frage berechnen | rund 260 ms |
| Wortlaut, sechs Wörter, zwei davon in fast jedem Dokument | rund 200 ms |
| Bedeutung, ohne Filter | rund 20 ms |
| Bedeutung, mit Filter | 90 bis 140 ms |

Zusammen bleibt das unter einer Sekunde. Auf einer NAS ist nicht gemessen, dort rechnet vor allem das Modell langsamer.

`VieleDokumenteTest` vergleicht bei 20.000 Dokumenten außerdem die Vektorsuche mit einem Blick in jeden einzelnen Vektor: Es kommen immer so viele Treffer, wie es geben muss, und im Schnitt über zehn Fragen sind mehr als 95 % der 100 ähnlichsten dabei. Mit engem Filter sind es alle. Ohne die schrittweise Suche scheitert dieser Test.

## Was die Messung nicht zeigt

Die 100 Testdokumente sind erfunden, und das Gewicht ist an denselben Fragen gewählt, an denen gemessen ist. Bei Tausenden echten Dokumenten gibt es mehr ähnliche, die sich vor das richtige schieben. Eine Nummer findet der Wortlaut nur in der Schreibweise des Dokuments, also nicht ohne Leerzeichen, wenn dort welche stehen.
