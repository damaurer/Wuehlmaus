# Messung der Texterkennung

Stand 23.12.2026, Tesseract 5.3.4 mit dem deutschen Sprachpaket 4.1.0, Kennung des Testsatzes `ab123d7731fb`. Gemessen an allen 66 Seiten der Testdokumente, die als Scan oder Foto vorliegen.

## Ergebnis

**Tesseract reicht für Handyfotos.** Eine Alternative wird vorerst nicht geprüft. Entscheidend ist die Vorbereitung der Bilder: Ohne sie sind auf denselben Fotos nur 23 statt 42 Fakten zu finden.

| | Sauberer Scan | Schlechter Scan | Handyfoto |
| --- | --- | --- | --- |
| Seiten | 25 | 21 | 20 |
| Richtige Wörter | 99,2 % | 91,8 % | 99,3 % |
| Schlechteste Seite | 96,2 % | 75,0 % | 90,5 % |
| Gefundene Fakten | 54 von 54 | 50 von 52 | 42 von 42 |
| Falsch gelesene Nummern, Beträge und Daten | 3 | 19 | 3 |
| Mittlere Güte | 93 | 84 | 92 |
| Als unsicher gekennzeichnet | 0 von 25 | 19 von 21 | 0 von 20 |
| Richtige Wörter ohne Vorbereitung | 99,2 % | 66,0 % | 81,6 % |
| Gefundene Fakten ohne Vorbereitung | 54 von 54 | 35 von 52 | 23 von 42 |

- **Richtig** ist ein Wort nur, wenn jedes Zeichen samt Satzzeichen stimmt.
- **Fakten** sind die Angaben, die zu jedem Testdokument festgelegt sind, zum Beispiel Betrag, Datum und Kundennummer.
- **Falsche Nummern** stehen im erkannten Text, aber nicht auf der Seite. Sie sind gefährlicher als fehlende Wörter, weil daraus eine falsche Antwort werden kann.
- **Schlechte Scans** sind das eigentliche Problem: 150 dpi, blass und fleckig. Verwechselt werden vor allem ähnliche Ziffern in kleiner Schrift, etwa 0 und 6. Solche Seiten sind als unsicher gekennzeichnet.
- **Dauer:** 3 bis 5 Sekunden je Seite, wenn vier gleichzeitig laufen.

## Was die Messung nicht zeigt

Die Fotos sind am Rechner erzeugt: schräg, ungleich beleuchtet und mit Schatten, aber scharf und von einem glatten Blatt. Geknicktes oder gewölbtes Papier, verwackelte Bilder und Fotos mit mehreren Belegen kommen nicht vor. Auch farbige Flächen fehlen im Testsatz. Weiße Schrift auf Balken, etwa der Firmenname im Briefkopf, prüft deshalb `SeitenerkennungTest`. Auf echten Fotos ist mit schlechteren Werten zu rechnen. Ob es auch im Alltag reicht, zeigt erst der Probebetrieb mit echten Fotos (#53). Liest Tesseract dort zu schlecht, lässt es sich hinter der Schnittstelle `Texterkennung` austauschen.

## Ab wann eine Seite unsicher ist

Die Grenze ist eine Güte von 88. Sie trennt am Testsatz gut: Alle sauberen Scans und alle Fotos liegen darüber, 19 der 21 schlechten Scans darunter. Übersehen wird eine schwache Seite: `kassenbon-supermarkt-2` hat trotz Güte 93 nur 90,5 % richtige Wörter.

## Auch ausprobiert

Verglichen mit einer frühen Fassung der Vorbereitung, die Werte zeigen nur die Größenordnung.

| Versuch | Wirkung |
| --- | --- |
| Genaueres Sprachpaket (`tessdata_best`) | Schlechte Scans rund einen Prozentpunkt besser. Fehlt in den Paketen der Distribution, deshalb nicht verwendet |
| Bild leicht weichzeichnen | Schlechte Scans weniger als einen Prozentpunkt besser |
| Andere Angaben zum Seitenaufbau (`--psm 3` und `6`) | Bei 3 werden Tabellenzeilen öfter zerrissen, bei 6 entsteht mehr falscher Text |

## Wiederholen

`./mvnw test -Dtest=TestsatzErkennungTest` in `backend/` misst alles in etwa einer Minute und schreibt die Tabelle samt jeder einzelnen Seite nach `backend/target/testsatz/texterkennung.md`. Derselbe Test schlägt bei jedem Pull Request fehl, wenn die Texterkennung deutlich schlechter wird.
