# Messung: Formulare vorausfüllen

Stand 26.12.2026. Gemessen ist, ob in jedem Feld das Richtige steht oder es zu Recht leer bleibt. Wie das Zuordnen arbeitet, steht in [entwicklung.md](../entwicklung.md#formulare).

## Ergebnis

Mit Gemma 4 E2B, dem kleinsten sinnvollen Modell, und acht erfundenen Formularen:

| | Felder |
| --- | --- |
| **Auszufüllen und richtig zugeordnet** | 47 von 47 |
| **Zu Recht leer gelassen** | 57 von 57 |
| **Falsch zugeordnet** | 0 |
| Nach so vielen Feldern war das LLM gefragt | 49 |

- **Dauer:** 3 bis 6 Sekunden je Formular auf vier Prozessorkernen ohne Grafikkarte. Das erste dauerte 35 Sekunden, weil nebenher anderes lief.

## Was half

- **Das LLM wählt nicht aus, was in ein Feld gehört.** Sollte es zu jedem Feld eine von 21 Angaben nennen, blieben 45 von 48 leer oder waren verrutscht. Seit feste Regeln das aus der Beschriftung ableiten und das LLM nur noch sagt, um wen es geht, liegt es richtig.
- **Die Beschriftung im Namen des Feldes:** `Feld 7: IBAN` statt `7` im Schema der Antwort verhindert, dass kleine Modelle die Felder verwechseln.

## Was die Messung nicht zeigt

- **Echte Formulare** sind vielfältiger. Die Regeln entstanden mit denselben acht Formularen, nach einem ersten Lauf mit 42 von 48 Feldern kamen Muster dazu, und ein Feld gilt seitdem als zu Recht leer. Unbekannte Beschriftungen lassen ein Feld leer.
- **Beschriftungen finden:** Die Formulare liegen als Text mit fertigen Marken vor. Ob die App in einer Datei die richtige Beschriftung zu einem Feld findet, prüft `FormularleserTest` an erfundenen Dateien.
