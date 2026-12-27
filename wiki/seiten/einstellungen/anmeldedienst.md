---
stand: fertig
---

# Anmeldedienst

Hast du schon einen Anmeldedienst wie [Keycloak](https://www.keycloak.org), könnt ihr euch auch damit bei Wühlmaus anmelden. Unter der Anmeldung mit Passwort steht dann ein zweiter Knopf, zum Beispiel „Anmelden mit Keycloak“.

Das ist freiwillig. Ohne die Zeilen unten ist es ganz aus, und Wühlmaus bringt selbst keinen Anmeldedienst mit.

::: tip Das Passwort bleibt
Dein Passwort für Wühlmaus gilt immer weiter. Fällt der Anmeldedienst aus, kommst du damit hinein.
:::

## Was du brauchst

- Einen Dienst, der OpenID Connect spricht. Getestet ist Keycloak 26.
- Eine Adresse, unter der ihn die Geräte im Haushalt und das Gerät mit Wühlmaus erreichen. `localhost` geht dafür nicht.
- Eine feste Adresse für Wühlmaus, die alle benutzen, zum Beispiel `http://wuehlmaus.example:8080`.

Steht der Dienst außerhalb deines Heimnetzes, braucht er HTTPS. Bei HTTPS braucht er ein Zertifikat einer anerkannten Stelle, ein selbst ausgestelltes nimmt Wühlmaus nicht an.

## Keycloak vorbereiten

Das machst du in der Verwaltung von Keycloak, in dem Realm, in dem eure Konten liegen. Im Beispiel heißt er `haushalt`.

1. Öffne „Clients“ und tippe auf „Create client“. Der Typ bleibt „OpenID Connect“, als „Client ID“ trägst du `wuehlmaus` ein.
2. Schalte im nächsten Schritt „Client authentication“ ein. Bei „Authentication flow“ genügt „Standard flow“.
3. Trage bei „Valid redirect URIs“ genau diese Adresse ein, mit deiner eigenen Adresse vorn, und speichere:

```text
http://wuehlmaus.example:8080/api/anmeldung/anbieter/antwort
```

4. Kopiere unter „Credentials“ das „Client secret“.

Bei anderen Diensten heißen die Felder anders, gebraucht werden dieselben Angaben.

## Wühlmaus einstellen

Diese Zeilen gehören in die `.env` im Ordner `deploy`:

```sh
WUEHLMAUS_ANBIETER_ADRESSE=https://keycloak.example/realms/haushalt
WUEHLMAUS_ANBIETER_KENNUNG=wuehlmaus
WUEHLMAUS_ANBIETER_GEHEIMNIS=hier-das-client-secret
WUEHLMAUS_ANBIETER_NAME=Keycloak
WUEHLMAUS_EIGENE_ADRESSE=http://wuehlmaus.example:8080
```

- **`WUEHLMAUS_ANBIETER_ADRESSE`** ist die Adresse des Dienstes, bei Keycloak samt Realm.
- **`WUEHLMAUS_ANBIETER_KENNUNG`** ist die „Client ID“.
- **`WUEHLMAUS_ANBIETER_GEHEIMNIS`** ist das „Client secret“. Behandle es wie ein Passwort.
- **`WUEHLMAUS_ANBIETER_NAME`** steht auf dem Knopf. Ohne diese Zeile steht dort der Name des Rechners.
- **`WUEHLMAUS_EIGENE_ADRESSE`** ist die Adresse, unter der ihr Wühlmaus im Browser aufruft, mit Port und ohne Pfad.

Ein eigener Name wie `wuehlmaus.example` muss auch in `WUEHLMAUS_NAMEN` stehen, siehe [Zugriff im Heimnetz](/einstellungen/heimnetz). Starte dann neu:

```sh
docker compose up --detach --wait
```

## Konto verknüpfen

Jede Person verknüpft ihr Konto einmal selbst. Ein Konto beim Anmeldedienst allein reicht nicht, um hineinzukommen.

1. Melde dich mit deinem Passwort an und öffne „Einstellungen“.
2. Tippe unter „Anmelden mit Keycloak“ auf „Mit Keycloak verknüpfen“ und gib dein Passwort für Wühlmaus ein.
3. Tippe auf „Weiter zu Keycloak“ und melde dich dort an.

Danach genügt auf der Anmeldeseite der Knopf „Anmelden mit Keycloak“. Mit „Verknüpfung lösen“ nimmst du es zurück.

## Gut zu wissen

- **Neue Personen** legt weiter der Verwalter in Wühlmaus an. Rollen und Gruppen kommen nicht aus dem Anmeldedienst.
- **Sperren** gilt in Wühlmaus sofort. Wer dort gesperrt ist, kommt auch über den Anmeldedienst nicht hinein. Sperrst du jemanden nur im Anmeldedienst, bleibt eine offene Sitzung in Wühlmaus bestehen, und das Passwort gilt weiter.
- **Passwort zurücksetzen** löst die Verknüpfung. Die Person verknüpft ihr Konto danach neu.
- **Abmelden** meldet dich bei Wühlmaus ab, nicht beim Anmeldedienst. Beim nächsten Mal fragt er trotzdem wieder nach deinem Passwort.

## Wenn es nicht geht

Verwalter sehen unter „Einstellungen“ beim Zustand, was nicht stimmt, zum Beispiel eine fehlende Zeile.

- **Der Knopf fehlt:** Es fehlt eine der Zeilen, oder Wühlmaus wurde danach nicht neu gestartet.
- **„Der Anmeldedienst nennt sich selbst …“:** Die Adresse in der `.env` muss genau so lauten, wie Keycloak sich nennt. Dort legt das „Frontend URL“ oder die Startoption `hostname` fest.
- **Keycloak meldet „Invalid parameter: redirect_uri“:** Die Adresse bei „Valid redirect URIs“ passt nicht zu `WUEHLMAUS_EIGENE_ADRESSE`.
- **„Dem Zertifikat des Anmeldedienstes lässt sich nicht trauen“:** Er braucht ein Zertifikat einer anerkannten Stelle.
