# Messung des Ersatzmodells

Stand 25.12.2026, Kennung des Testsatzes `ab123d7731fb`. Gemessen ist der ganze Weg ohne eingestelltes LLM: echte Suche, Gemma 4 E2B als [Ersatzmodell](../entwicklung.md#wenn-das-ersatzmodell-antwortet), Prüfung der Antwort. Die Fragen sind dieselben wie bei der [Messung der Antworten](antworten.md).

## Ergebnis

| | Ersatzmodell |
| --- | --- |
| **Richtig beantwortet** | 46 von 50 |
| davon ohne Antwort im Bestand, auch so gesagt | 5 von 6 |
| **Gespräche über eigene und fremde Dokumente** | 16 von 16 |
| Unklare Aufträge, bei denen die App nachfragt | 6 von 6 |
| **Falsche Zahlen ohne Markierung oder Hinweis** | **0** |

Mit demselben Modell als eingestelltem LLM waren es 50 von 50. Das Ersatzmodell bekommt weniger Text und muss jede Antwort mit einem wörtlichen Zitat belegen.

Die vier Fehler:

- **Gesamtmiete:** Es nannte die alte Miete. Das Zitat dazu gehörte nicht zur Antwort, die App markierte den Betrag als nicht belegt.
- **Zahnarztkosten:** Es zählte die drei richtigen Posten auf, aber nicht die Summe.
- **Gitarrenunterricht:** „Nichts gefunden“, obwohl der Betrag da war.
- **Rechtsschutzversicherung:** Die gibt es im Bestand nicht. Es nannte den Beitrag der Kfz-Versicherung, sagte das auch und zitierte die Zeile. Die App weist darauf hin, dass „Rechtsschutzversicherung“ nirgends vorkommt. Als falsche Zahl markiert ist der Beitrag nicht, denn er steht so im Dokument.

## Rechnen

Zwei zusätzliche Fragen verlangen eine Rechnung. In der ganzen Anwendung blieben beide ohne Antwort, weil schon die Suche zu solchen Sätzen nichts findet. Das beträfe jedes LLM. Mit vorgelegten Textstellen und drei Fragen nannte das Modell einmal die Werte zum Addieren, einmal rechnete es selbst (die App markiert das Ergebnis dann als nicht belegt), einmal zählte es die Werte nur auf.

## Dauer und Speicher

Auf vier Prozessorkernen ohne Grafikkarte dauert eine Antwort 10 bis 20 Sekunden, auf einer NAS eher länger. Wach belegt das Modell rund 4,7 GB Arbeitsspeicher, schlafend unter 0,2 GB. Zum Aufwachen brauchte es hier ein bis zwei Sekunden, mit einer langsamen Festplatte mehr.

## Was die Messung nicht zeigt

- **Modelldatei:** Gemessen ist mit der Datei von Ollama und der Gesprächsvorlage von Google, nicht mit der Datei, die der Container lädt. Beide enthalten dasselbe Modell in derselben Genauigkeit. Dass die geladene Datei startet und antwortet, prüft `betrieb.sh`.
- **Fremde Fragen:** Anweisung und Prüfungen entstanden zum Teil an denselben Fragen, an denen gemessen ist. Mit anderen fällt das Ergebnis eher schlechter aus.
- **Schwankung:** Zwischen zwei Durchläufen wechselten einzelne Fragen zwischen richtig und „nichts gefunden“.
- Im Übrigen gilt, was bei der [Messung der Antworten](antworten.md#was-die-messung-nicht-zeigt) steht.

## Wiederholen

```bash
llama-server -m <Modelldatei> --ctx-size 6144 --parallel 1 --logit-bias 100-100 --port 8091
WUEHLMAUS_TEST_ERSATZMODELL=http://localhost:8091/v1 ./mvnw test -Dtest=AntwortgueteLauf
```

Aufträge und Rechenfragen stehen nur in der Ausgabe, alles andere unter `backend/target/testsatz/ersatzmodell/`.
