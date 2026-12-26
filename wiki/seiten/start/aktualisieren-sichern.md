# Aktualisieren und sichern

Sichere drei Dinge: die Dokumente, die Datenbank und den Hauptschlüssel. Erst alle drei zusammen stellen eine Installation vollständig wieder her.

## Was in die Sicherung gehört

| Was | Warum | Wer kümmert sich |
| --- | --- | --- |
| Dokumente am Speicherort | Das sind die Originaldateien | du, etwa mit der Sicherung deiner NAS |
| Datenbank | Papierorte, Bestätigungen, Zugriffsrechte, eigene Angaben und Chatverläufe stehen nur hier | Wühlmaus, täglich und verschlüsselt |
| Hauptschlüssel | Ohne ihn sind gespeicherte Zugangsdaten nicht lesbar | du, getrennt von den anderen beiden |

::: warning Die Sicherung ist so vertraulich wie die Dokumente
Sie enthält auch Dokumente, die in der App nur einzelne Personen sehen dürfen.
:::

Spiele eine Sicherung einmal probeweise zurück, bevor du dich auf sie verlässt. Das Zurückspielen startet der Verwalter in den Einstellungen, nicht im Chat.

## Aktualisieren

Eine neue Version kommt als neues Image. Vorgesehen ist der übliche Weg mit Docker Compose:

```sh
# vorläufig, noch nicht ausführbar
docker compose pull
docker compose up -d
```

Änderungen an der Datenbank führt das Backend beim Start selbst aus. Sichere die Datenbank trotzdem vor jeder Aktualisierung.

## Wenn ein Modell wechselt

Ein anderes Sprachmodell für Antworten ist nur eine Einstellung. Wechselt dagegen das Modell für die Bedeutungssuche, baut Wühlmaus den Suchindex im Hintergrund neu auf. Die Dateien bleiben dabei unverändert.
