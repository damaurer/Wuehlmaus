---
stand: fertig
---

# Sprachmodell

Wühlmaus nutzt ein Sprachmodell (LLM), das du selbst betreibst, am besten im Heimnetz. Fehlt es oder ist es nicht erreichbar, springt ein kleines eingebautes Modell ein.

## Eigenes Modell verbinden

Tippe unter „Einstellungen“, „LLM“ auf „LLM einstellen“, trage diese Angaben ein und wähle „Speichern und testen“:

| Feld | Was hineingehört |
| --- | --- |
| Adresse | Meist genügen IP-Adresse und Port, zum Beispiel `192.168.1.20:11434`. Fehlt der Pfad, ergänzt Wühlmaus `/v1` |
| Modellname | So, wie ihn der Server nennt |
| Schlüssel | Nur, wenn der Server einen verlangt |

Läuft das Modell auf demselben Gerät wie Wühlmaus, heißt die Adresse `host.docker.internal` statt `localhost`.

## Den Server vorbereiten

Der Server muss Anfragen von anderen Geräten annehmen und Texte mit mindestens 8.000 Token lesen.

**Ollama**, als Umgebungsvariablen:

```sh
OLLAMA_HOST=0.0.0.0
OLLAMA_CONTEXT_LENGTH=8192
```

**llama.cpp**, als Angaben beim Start:

```sh
--host 0.0.0.0 --ctx-size 8192 --jinja
```

Ollama schneidet zu lange Texte ab, ohne es zu melden. Stelle die Kontextlänge deshalb auf jeden Fall ein.

Läuft der Server auf einem eigenen PC, muss der nicht dauernd an sein. Wühlmaus kann ihn [bei Bedarf einschalten](/einstellungen/llm-pc).

## Der Verbindungstest

Er prüft vier Dinge und sagt bei jedem, ob es geht: ob das Modell antwortet, ein festes Format einhält, Funktionen aufruft und wie lange Texte es wirklich ganz liest. Ohne Grafikkarte kann das einige Minuten dauern. Mit „Verbindung testen“ wiederholst du ihn.

Hält ein Modell das feste Format nicht ein, kann Wühlmaus damit keine Dokumente verlässlich einordnen. Nimm dann ein anderes.

::: warning Modell im Internet
Liegt die Adresse außerhalb des Heimnetzes, gehen deine Fragen und Textstellen aus Dokumenten an diesen Anbieter. Wühlmaus verlangt dafür eine ausdrückliche Bestätigung und zeigt das Ziel unter „Verbindungen nach außen“.
:::

## Eingebautes Ersatzmodell

Es heißt Gemma 4 E2B, läuft ohne Grafikkarte und ohne Internet. Wühlmaus wechselt von selbst und wieder zurück. Solange es einspringt, steht im Chat „Ersatzmodell aktiv“.

| Funktion | Ohne dein Sprachmodell |
| --- | --- |
| Suche und Dokumentkarten | wie immer |
| Fragen nach IBAN, Steuernummer und Steuer-ID | wie immer |
| Aufträge im Chat | wie immer, sie brauchen kein Modell |
| Antworten aus Dokumenten | kurz, mit wörtlichen Zitaten, öfter falsch |
| Neue Dokumente einordnen | Ersatzmodell, immer als unsicher gekennzeichnet |
| Beträge und Fristen aus Briefen auslesen | wartet auf dein Sprachmodell |
| Formulare vorausfüllen, E-Mail-Entwürfe | wartet auf dein Sprachmodell |

Fällt ein eingestelltes Modell aus, wartet das Einordnen erst 24 Stunden, bevor das Ersatzmodell übernimmt. Hast du nie eines eingestellt, beginnt es sofort.

Ist dein Modell zurück, sieht es sich diese Dokumente noch einmal an. Hält es einen anderen Ordner für richtig, schlägt es ihn nur vor.

## Modell für die Bedeutungssuche

Damit Wühlmaus auch Umschreibungen findet, läuft ein weiteres kleines Modell mit, BGE-M3. Es ist fest eingebaut und hängt nicht von deinem Sprachmodell ab. Einzustellen gibt es nichts.
