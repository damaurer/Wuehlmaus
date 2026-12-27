#!/usr/bin/env bash
# Sucht bekannte Sicherheitslücken und eingecheckte Geheimnisse.
#   quellen  Bausteine des Frontends samt Werkzeugen zum Bauen, Geheimnisse in allen Commits des Zweigs
#   images   alle Images aus deploy/compose.yaml, darin auch die Bibliotheken des Backends
# Hohe und kritische Lücken mit Korrektur lassen die Prüfung scheitern, andere stehen nur in der Ausgabe.
# Ausnahmen stehen in ausnahmen.yaml.
set -euo pipefail
cd "$(dirname "$0")/../.."
exec 2>&1 # Sonst stehen Fehler im Protokoll von GitHub nicht bei ihrem Image.

trivy_version=0.77.0
trivy_pruefsumme=c9504e6ff8184b91e8e7266c84ad8538f76347f1e5488e07cb083855883cd9a6
gitleaks_version=8.30.1
gitleaks_pruefsumme=551f6fc83ea457d62a0d98237cbad105af8d557003051f41f3e7ca7b3f2470eb

werkzeuge=${XDG_CACHE_HOME:-$HOME/.cache}/wuehlmaus-pruefung
ausnahmen=${AUSNAHMEN:-deploy/pruefung/ausnahmen.yaml}
export TRIVY_SKIP_VERSION_CHECK=true

arbeit=$(mktemp -d)
trap 'rm -rf "$arbeit"' EXIT

hole() { # Name, Prüfsumme des Archivs, Adresse; legt das Programm in $werkzeuge ab
  local ziel=$werkzeuge/$1-$2
  if [ ! -x "$ziel" ]; then
    mkdir -p "$werkzeuge"
    curl -sSfL --retry 3 -o "$arbeit/$1.tar.gz" "$3"
    echo "$2  $arbeit/$1.tar.gz" | sha256sum --check --quiet
    tar -xzf "$arbeit/$1.tar.gz" -C "$arbeit" "$1"
    mv "$arbeit/$1" "$ziel"
  fi
  echo "$ziel"
}

pruefe_ausnahmen() { # Trivy selbst verlangt weder Begründung noch Ablaufdatum
  if ! awk '
    function ende() { if (id != "" && !(grund && datum)) { print "FEHLER: Ausnahme " id " braucht statement und expired_at (JJJJ-MM-TT)."; fehler = 1 } }
    /^ *#/ { next }
    /^ *- *id:/ { ende(); id = $NF; grund = datum = 0 }
    /^ *statement: *[^ ]/ { grund = 1 }
    /^ *expired_at: *[0-9]{4}-[0-9]{2}-[0-9]{2} *$/ { datum = 1 }
    END { ende(); exit fehler }' "$ausnahmen" >&2; then
    exit 1
  fi
}

gescheitert=0

pruefe_luecken() { # Name, danach Art und Ziel für Trivy
  local name=$1
  shift
  echo "== $name"
  "$trivy" "$@" --quiet --scanners vuln --format json --output "$arbeit/funde.json"
  jq -r '[.Results[]?.Vulnerabilities[]?]
    | if length == 0 then "Keine bekannten Lücken" else
        (group_by(.Severity)[] | "\(.[0].Severity): \(length), davon mit Korrektur \(map(select(.FixedVersion)) | length)"),
        (map(select((.Severity | IN("HIGH", "CRITICAL")) and (.FixedVersion | not))) | group_by(.VulnerabilityID)[]
          | "  ohne Korrektur: \(.[0].VulnerabilityID) \(.[0].Severity) \(map(.PkgName) | unique | join(", "))")
      end' "$arbeit/funde.json"
  # Der zweite Lauf nutzt die Ergebnisse des ersten und zeigt nur, was den Bau scheitern lässt.
  local code=0
  "$trivy" "$@" --quiet --scanners vuln --severity HIGH,CRITICAL --ignore-unfixed \
    --ignorefile "$ausnahmen" --exit-code 3 --format json --output "$arbeit/funde.json" || code=$?
  case $code in
    0) ;;
    3)
      gescheitert=1
      echo "FEHLER: $name enthält hohe oder kritische Lücken, für die es eine Korrektur gibt:" >&2
      jq -r '.Results[]? | .Target as $ort | .Vulnerabilities[]?
        | "  \(.VulnerabilityID) \(.Severity) \(.PkgName) \(.InstalledVersion), behoben in \(.FixedVersion) (\($ort))"' \
        "$arbeit/funde.json" >&2
      ;;
    *) exit "$code" ;;
  esac
}

pruefe_quellen() {
  local gitleaks
  gitleaks=$(hole gitleaks "$gitleaks_pruefsumme" \
    "https://github.com/gitleaks/gitleaks/releases/download/v$gitleaks_version/gitleaks_${gitleaks_version}_linux_x64.tar.gz")
  pruefe_luecken 'Bausteine des Frontends' fs --include-dev-deps frontend/package-lock.json
  echo '== Geheimnisse'
  # Kommentare im Code sollen die Prüfung nicht abschalten können. --redact hält Funde aus dem Protokoll.
  if ! "$gitleaks" git --no-banner --redact --verbose --ignore-gitleaks-allow --log-opts=HEAD .; then
    gescheitert=1
    echo 'FEHLER: Im Verlauf steht ein Geheimnis. Es gilt als bekannt und muss ersetzt werden.' >&2
  fi
}

pruefe_images() {
  local images image
  images=$(DATENBANK_PASSWORT=egal COMPOSE_PROFILES=websuche,wecker docker compose -f deploy/compose.yaml config --images | sort -u)
  for image in $images; do
    pruefe_luecken "$image" image "$image"
  done
}

pruefe_ausnahmen
trivy=$(hole trivy "$trivy_pruefsumme" \
  "https://github.com/aquasecurity/trivy/releases/download/v$trivy_version/trivy_${trivy_version}_Linux-64bit.tar.gz")
case ${1:-alles} in
  quellen) pruefe_quellen ;;
  images) pruefe_images ;;
  alles)
    pruefe_quellen
    pruefe_images
    ;;
  *)
    echo "Aufruf: $0 [quellen|images]" >&2
    exit 2
    ;;
esac
exit "$gescheitert"
