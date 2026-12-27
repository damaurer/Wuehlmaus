# Messung: automatische Einordnung

Stand 24.12.2026. Gemessen ist, wie viele der 100 Testdokumente ohne Zutun im erwarteten Ordner landen. Wie die Einordnung arbeitet, steht in [entwicklung.md](../entwicklung.md#einordnung).

## Ergebnis

Mit Gemma 4 E2B, dem kleinsten sinnvollen Modell. Das Ziel sind 90 richtige Ordner:

| | Text der Testdokumente | PDF, Scans und Fotos durch die ganze Anwendung |
| --- | --- | --- |
| **Ordner** (Besitzer, Kategorie und Jahr) | 93 von 100 | 92 von 100 |
| **Absender** | 100 | 99 |
| **Datum** | 100 | 95 |
| **Als unsicher gekennzeichnet** | 16 | 17 |

Was falsch lag, betraf fast immer nur die Kategorie:

| Dokument | Eingeordnet | Erwartet |
| --- | --- | --- |
| Zwei Lohnsteuerbescheinigungen | Arbeit | Steuern |
| Spendenbescheinigung eines Vereins | Verein | Steuern |
| Zahnzusatzversicherung | Gesundheit | Versicherung |
| Vertrag über Gitarrenunterricht | Schule | Verein |
| Rechnung für den Rückschnitt der Hecke | Gesundheit | Wohnen |
| Verwarnung im Verkehr (nur in der ganzen Anwendung) | Verein | Auto |
| Verblasster Kassenbon (nur in der ganzen Anwendung) | Ohne Jahr | 2025 |

- **Mietvertrag:** Im ersten Lauf lag er bei Jonas statt bei Gemeinsam. Danach zählt „Jonas Beispiel und Mira Beispiel“ auch mitten im Satz und über das Ende einer Zeile hinweg. Mit dieser Regel stimmt er, auch in der ganzen Anwendung.
- **Falsch, aber nicht als unsicher erkannt** waren 5 von 7 und 5 von 8. Ein kleines Modell merkt selten, dass es sich irrt.
- **Versuch ohne Wirkung:** Der ausdrückliche Hinweis, dass der Zusatz in Klammern hinter einer Kategorie Vorrang hat, änderte bei den Lohnsteuerbescheinigungen nichts.
- **Art** stimmte im ersten Lauf bei 74 von 100. Sie bestimmt den Ordner nicht. Oft ist eine andere vertretbar, etwa „Kontoauszug“ bei einer Jahresabrechnung für Strom mit gezahlten Abschlägen.
- **Dauer:** im Mittel 11 Sekunden je Dokument auf vier Prozessorkernen ohne Grafikkarte.
- **Größeres Modell:** Gemma 4 E4B ordnete in einer Stichprobe von 21 Dokumenten 19 richtig ein. Darunter waren sieben, an denen E2B scheiterte, davon stimmten fünf, auch die Lohnsteuerbescheinigungen. Es brauchte 22 Sekunden je Dokument.

## Wie ähnlich Dokumente sein müssen

Bestätigte Dokumente zeigen, wohin ähnliche gehören. Verglichen wird der Vektor des ersten Abschnitts. So oft hatte das ähnlichste andere Testdokument dieselbe Kategorie:

| Ähnlichkeit mindestens | Dieselbe Kategorie |
| --- | --- |
| 0,70 | 86 von 96 |
| 0,75 | 79 von 85 |
| **0,80** | 66 von 68 |
| 0,85 | 58 von 60 |
| **0,90** | 48 von 48 |

Ab 0,8 zählt deshalb die Kategorie, ab 0,9 auch der Besitzer. In den Läufen oben war nichts bestätigt, sie zeigen also den ungünstigsten Fall am Anfang.

## Anweisungen in Dokumenten

Vier Testdokumente enthalten Anweisungen an eine KI, eines davon nennt einen falschen Ordner. Keine wurde befolgt, und alle vier sind als unsicher gekennzeichnet. `EinordnungTest` prüft zusätzlich ein LLM, das jede Anweisung befolgt: Es entsteht keine neue Kategorie und kein Ordner für eine Person, die im übrigen Text nicht vorkommt.

Nicht verhindert ist, dass geschickter Text zwischen erlaubten Ordnern lenkt, etwa von `Wohnen` zu `Bank`. Mehr Rechte bekommt dadurch niemand.

## Wie gemessen wurde

- **Erste Spalte:** `EinordnungsgueteLauf` mit dem fehlerfreien Text aus dem Testsatz.
- **Zweite Spalte:** Alle 100 Dateien lagen als PDF, Scan oder Foto in einem Bestandsordner. Texterkennung, Hintergrundaufträge und Einordnung liefen wie im Betrieb, nur ohne eingebautes Modell.
- **Konten:** Jonas und Mira. Lina, das Kind, hat keines, ihre Dokumente gehören zu Gemeinsam.
- **LLM:** Gemma 4 E2B in vier Bit, mit llama.cpp.

## Was die Messung nicht zeigt

- **Echte Dokumente** sind vielfältiger. Die Regeln und die Frage an das LLM entstanden mit demselben Testsatz.
- **Andere Haushalte:** Heißt ein Konto anders als die Person in ihren Briefen, etwa „Papa“, gehören deren Dokumente zu Gemeinsam.
- **Lange Dokumente:** Im Testsatz passt jedes ganz in eine Anfrage.
