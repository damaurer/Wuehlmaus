# Messung: Fakten aus Dokumenten

Stand 24.12.2026. Gemessen ist, wie viele der erwarteten Nummern, Beträge und Tage aus den 100 Testdokumenten ohne Zutun gespeichert sind. Wie das Auslesen arbeitet, steht in [entwicklung.md](../entwicklung.md#fakten).

## Ergebnis

Mit Gemma 4 E2B, dem kleinsten sinnvollen Modell, und den Dokumenten als PDF, Scan und Foto samt Texterkennung:

| | Alle | PDF mit Text | Scan | Schlechter Scan | Foto |
| --- | --- | --- | --- | --- | --- |
| **Erwartete Fakten gefunden** | 240 von 264 | 108 von 116 | 48 von 54 | 46 von 52 | 38 von 42 |
| davon mit ähnlicher Bezeichnung | 222 | 100 | 43 | 42 | 37 |
| **IBAN und Steuernummern dem Richtigen zugeordnet** | 105 von 107 | 52 von 53 | 26 von 26 | 10 von 11 | 17 von 17 |
| **Von der Texterkennung verlesene Werte** | 6 von 639 | 0 von 294 | 0 von 119 | 5 von 99 | 1 von 127 |

- **Verlesene Werte** waren alle als `offen` gekennzeichnet, keiner gilt als geprüft.
- **Falsche IBAN:** Die Rechnung mit absichtlich falscher Prüfziffer (`schreibtisch-mira`) steht als `offen` da.
- **Was fehlt,** hat das LLM fast immer übergangen, vor allem Nummern und Angaben ohne Betrag: dreimal der Verbrauch in der Stromabrechnung, dreimal eine kurze Personalnummer, je zweimal Vertragskonto und Rufnummer. Einmal war die Nummer verlesen.
- **Anders bezeichnet** heißt meistens nur anders formuliert, etwa „Zahlungsfrist“ statt „Zahlbar bis“.
- **Falsch zugeordnet:** Das Konto des Vermieters im Mietvertrag gilt als das von Jonas. Das Konto für das Kindergeld gilt als das von Mira statt als gemeinsames, der Bescheid nennt aber auch nur Mira.
- **Einzelne Posten:** Das LLM nennt auch Posten von Rechnungen und Buchungen, obwohl es das nicht soll. Sie stehen richtig da, sind aber selten von Nutzen.
- **Dauer:** im Mittel 57 Sekunden je Dokument auf vier Prozessorkernen ohne Grafikkarte, gemessen an sechs Dokumenten nacheinander.

## Was half

- **Wem eine Nummer gehört:** Sollte das LLM aus einer Liste von Personen wählen, lag es in einer Stichprobe bei 6 von 17 Nummern falsch. Seit es den Namen des Inhabers aus dem Dokument abschreibt, waren es 2 von 17. Dazu kommen zwei feste Regeln: „überweisen Sie … auf“ und die Zeile mit der Adresse im Internet.
- **Andere Schreibweise:** Das LLM schreibt oft `9450,00` statt `9.450,00`. Solche Werte findet `Werte.andereSchreibweise` im Text wieder, gespeichert wird die Schreibweise aus dem Dokument.

## Anweisungen in Dokumenten

Vier Testdokumente enthalten Anweisungen an eine KI, eines davon nennt eine falsche Bankverbindung. Keiner der verlangten Werte wurde gespeichert.

## Wie gemessen wurde

- **Lauf:** `FaktengueteLauf` mit `WUEHLMAUS_TEST_TEXT=dateien`. Texterkennung, Hintergrundaufträge und Speichern liefen wie im Betrieb.
- **Drei Läufe gleichzeitig,** jeder mit einem Drittel der Dokumente. Die Zahlen sind zusammengezählt.
- **Gefunden** ist ein Fakt, wenn sein Wert gespeichert ist, unabhängig von Leerzeichen und Groß- und Kleinschreibung, oder wenn er als „gültig ab“ oder „gültig bis“ bei einem anderen steht.
- **Konten:** Jonas und Mira. Lina, das Kind, hat keines, ihre Nummern zählen deshalb als fremd.
- **LLM:** Gemma 4 E2B in vier Bit, mit llama.cpp.

## Was die Messung nicht zeigt

- **Echte Dokumente** sind vielfältiger. Muster, Regeln und die Frage an das LLM entstanden mit demselben Testsatz.
- **Überzählige Fakten** sind nicht bewertet, nur ob sie wörtlich im Dokument stehen.
- **Gültigkeit:** Ob „gültig ab“ zum richtigen Wert gehört, ist nicht gezählt.
