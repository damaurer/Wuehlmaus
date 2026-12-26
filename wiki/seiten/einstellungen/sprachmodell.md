# Sprachmodell

Wühlmaus nutzt ein Sprachmodell, das du selbst betreibst, am besten im Heimnetz. Fehlt es oder ist es nicht erreichbar, springt ein kleines eingebautes Modell ein.

## Eigenes Modell verbinden

Trage unter „Einstellungen“, „Sprachmodell“ diese Angaben ein und tippe auf „Verbindung testen“:

| Feld | Beispiel |
| --- | --- |
| Adresse der OpenAI-kompatiblen Schnittstelle | `http://192.168.1.20:11434/v1` |
| Modell für Antworten | Name, unter dem dein Server das Modell führt |
| Zugangsschlüssel | nur wenn dein Server einen verlangt |

Das Beispiel zeigt die Schnittstelle von Ollama mit dessen üblichem Port. Läuft das Modell auf einem anderen Gerät, muss es Anfragen aus dem Heimnetz annehmen. `localhost` funktioniert dann nicht.

::: warning Modell im Internet
Liegt die Adresse außerhalb des Heimnetzes, gehen Auszüge deiner Dokumente an diesen Anbieter. Wühlmaus verlangt dafür eine ausdrückliche Bestätigung.
:::

## Eingebautes Ersatzmodell

Es läuft ohne Grafikkarte und ohne Internet. Wühlmaus wechselt von selbst und wieder zurück.

| Funktion | Mit dem Ersatzmodell |
| --- | --- |
| Suche, Dokumentkarten, gespeicherte Eckdaten | wie immer |
| Antworten im Chat | kurz und nah am Text, keine langen Vergleiche |
| Aufträge im Chat | einfache gehen, sonst fragt Wühlmaus nach |
| Neue Dokumente einordnen | nach bis zu 24 Stunden Wartezeit, als unsicher markiert |
| Formulare und E-Mail-Entwürfe | warten auf das eigentliche Modell |

Hast du gar kein eigenes Modell eingestellt, wartet nichts. Das eingebaute Modell übernimmt dann alles, so gut es kann, und kennzeichnet seine Ergebnisse.

## Modell für die Bedeutungssuche

Damit Wühlmaus auch Umschreibungen findet, läuft ein weiteres kleines Modell mit. Nach dem aktuellen Plan ist es fest eingebaut, damit die Suche nicht von deinem Sprachmodell abhängt.
