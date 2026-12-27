#!/usr/bin/env bash
# Wertet die Funde von CodeQL im eigenen Code aus. Aufruf: codeql-funde.sh Ordner-mit-SARIF-Dateien
# Ab Schwere 7,0 (hoch) scheitert die Prüfung, andere Funde und solche in Tests stehen nur in der Ausgabe.
# Ausnahmen stehen in ausnahmen-code.json, jede mit Begründung und Ablaufdatum.
set -euo pipefail
ordner=$(realpath "$1")
cd "$(dirname "$0")/../.."
ausnahmen=${AUSNAHMEN:-deploy/pruefung/ausnahmen-code.json}

if ! jq -e 'all(.[]; (.regel and .datei and .grund) and (.bis // "" | test("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")))' "$ausnahmen" >/dev/null; then
  echo "FEHLER: Jede Ausnahme in $ausnahmen braucht regel, datei, grund und bis (JJJJ-MM-TT)." >&2
  exit 1
fi

mapfile -t dateien < <(find "$ordner" -name '*.sarif')
if [ "${#dateien[@]}" = 0 ]; then
  echo "FEHLER: In $ordner liegt kein Ergebnis von CodeQL." >&2
  exit 1
fi

funde=$(jq -s --slurpfile ausnahmen "$ausnahmen" --arg heute "$(date +%F)" '
  [ .[].runs[]
    | ([.tool.driver, .tool.extensions[]?] | map(.rules[]?) | map({(.id): (.properties["security-severity"] // "0" | tonumber)}) | add // {}) as $schwere
    | .results[]
    | { regel: .ruleId, schwere: ($schwere[.ruleId] // 0), text: (.message.text | split("\n")[0]),
        datei: .locations[0].physicalLocation.artifactLocation.uri, zeile: .locations[0].physicalLocation.region.startLine }
    | . as $fund
    | .ausgenommen = any($ausnahmen[0][]; .regel == $fund.regel and .datei == $fund.datei and $heute < .bis)
    | .test = (.datei | test("^(backend/src/test|frontend/browsertest)/|\\.spec\\.ts$"))
  ] | sort_by(-.schwere, .datei, .zeile)' "${dateien[@]}")

jq -r 'if length == 0 then "Keine Funde im eigenen Code" else .[]
  | "\(.schwere) \(.regel) \(.datei):\(.zeile) \(.text)\(if .ausgenommen then " (Ausnahme)" elif .test then " (Test, wird nicht ausgeliefert)" else "" end)" end' <<<"$funde"
if jq -e 'any(.[]; .schwere >= 7 and (.ausgenommen or .test | not))' <<<"$funde" >/dev/null; then
  echo 'FEHLER: Im eigenen Code stehen Funde ab Schwere 7,0.' >&2
  exit 1
fi
