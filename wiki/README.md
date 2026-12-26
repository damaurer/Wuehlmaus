# Wiki

Quelltext des Wikis auf <https://damaurer.github.io/Wuehlmaus/>. Es wird mit
[VitePress](https://vitepress.dev) gebaut und gehört nicht zur Anwendung: Nichts aus diesem Ordner
wird von der App gebraucht, und nichts davon soll in ein Docker-Image.

## Ansehen und bauen

```sh
cd wiki
npm ci
npm run dev     # Vorschau mit sofortiger Aktualisierung
npm run build   # prüft auch interne Links
```

## Pflegen

- Die Seiten liegen als Markdown in `seiten/`, das Menü steht in `.vitepress/config.mts`.
- Ändert ein Pull Request eine Funktion, einen Startbefehl oder eine Einstellung, ändert er auch die
  passende Seite.
- Oben auf jeder Seite steht, ob sie schon Gebautes beschreibt. Das steuert `stand` im Seitenkopf:

  | Wert | Bedeutung |
  | --- | --- |
  | `geplant` | noch nicht gebaut; gilt auch, wenn die Angabe fehlt |
  | `teilweise` | zum Teil gebaut; den Rest auf der Seite als geplant kennzeichnen |
  | `fertig` | gebaut, Texte und Befehle mit App und `docs/entwicklung.md` abgeglichen |
  | `ohne` | kein Hinweis, etwa bei Seiten über das Projekt selbst |

- Nur erfundene Beispiele verwenden, keine echten Namen, Nummern oder Dokumente.

## Veröffentlichen

Änderungen gehen wie der Code zuerst nach `develop`. Kommt `develop` nach `main`, veröffentlicht
GitHub Actions das Wiki von selbst (`.github/workflows/wiki.yml`). So passt es immer zum Stand in
`main`.

`overrides` in `package.json` hebt Vite auf 6.4, weil die von VitePress 1 mitgebrachte Version
bekannte Lücken im Vorschauserver hat. Mit VitePress 2 kann der Eintrag weg.
