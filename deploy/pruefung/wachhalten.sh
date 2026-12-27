#!/usr/bin/env bash
# Prüft das Programm für den LLM-PC unter Linux. Braucht systemd, Python und sudo. Den Rechner schlafen legen darf es
# nicht wirklich, und ob jemand daran arbeitet, gibt die Prüfung vor. Alles andere ist echt.
set -euo pipefail
cd "$(dirname "$0")/../.."

port=18099
arbeit=$(mktemp -d)
programm=$arbeit/wuehlmaus-wachhalten.sh
mkdir "$arbeit/bin"
beende() {
  sudo bash "$programm" entfernen >/dev/null 2>&1 || true
  [ -z "${laeuft-}" ] || sudo pkill -f "$programm" || true
  [ -z "${server-}" ] || kill "$server" || true
  sudo rm -rf "$arbeit"
}
trap beende EXIT
fehler() {
  echo "FEHLER: $1" >&2
  cat "$arbeit/ausgabe" >&2 2>/dev/null || true
  exit 1
}
gilt() { # Beschreibung, Befehl …; höchstens 20 Sekunden
  local beschreibung=$1
  shift
  for _ in {1..40}; do
    if "$@"; then return; fi
    sleep 0.5
  done
  fehler "$beschreibung"
}
gesperrt() { grep -q 'Wühlmaus.*sleep:idle.*block\|Wühlmaus.*block' <<<"$(systemd-inhibit --list --no-pager)"; }
frei() { ! gesperrt; }
schlief() { [ -s "$arbeit/geschlafen" ]; }

sed -e "s|{{ADRESSE}}|http://127.0.0.1:$port|; s|{{SCHLUESSEL}}|geheim|; s|^takt=.*|takt=1|; s|^schonfrist=.*|schonfrist=5|" \
  frontend/public/llm-pc/wuehlmaus-wachhalten.sh >"$programm"
cat >"$arbeit/bin/systemctl" <<EOF
#!/bin/sh
echo "\$@" >>"$arbeit/geschlafen"
EOF
cat >"$arbeit/bin/loginctl" <<EOF
#!/bin/sh
cat "$arbeit/leerlauf"
EOF
chmod +x "$arbeit/bin/"*
echo ja >"$arbeit/stand"
echo yes >"$arbeit/leerlauf"
python3 deploy/pruefung/bedarf.py "$port" "$arbeit/stand" &
server=$!

sudo env "PATH=$arbeit/bin:$PATH" bash "$programm" >"$arbeit/ausgabe" 2>&1 &
laeuft=1
gilt 'Der PC bleibt nicht wach.' gesperrt
sleep 8 # länger als die Schonfrist
gesperrt || fehler 'Der PC bleibt nur kurz wach, obwohl das LLM noch gebraucht wird.'
schlief && fehler 'Der PC schläft ein, obwohl das LLM gebraucht wird.'

echo no >"$arbeit/leerlauf"
echo nein >"$arbeit/stand"
gilt 'Der PC bleibt wach, obwohl niemand das LLM braucht.' frei
sleep 3
schlief && fehler 'Der PC schläft ein, obwohl jemand daran arbeitet.'

echo kaputt >"$arbeit/stand"
sleep 2
echo yes >"$arbeit/leerlauf"
sleep 4
schlief && fehler 'Der PC schläft ein, obwohl die Wühlmaus nicht antwortet.'

echo nein >"$arbeit/stand"
gilt 'Der PC schläft nicht ein.' schlief
[ "$(head -1 "$arbeit/geschlafen")" = 'suspend --check-inhibitors=yes' ] || fehler 'Der PC achtet nicht auf andere Programme.'
sudo pkill -f "$programm"
laeuft=

# Eingerichtet als Dienst, diesmal mit dem echten systemctl
echo ja >"$arbeit/stand"
gilt 'Nach dem Beenden bleibt der PC wach.' frei
sudo bash "$programm" einrichten
gilt 'Der eingerichtete Dienst hält den PC nicht wach.' gesperrt
[ "$(sudo stat -c '%a %U' /usr/local/lib/wuehlmaus/wachhalten)" = '700 root' ] || fehler 'Andere können den Schlüssel lesen.'
sudo bash "$programm" entfernen
gilt 'Nach dem Entfernen bleibt der PC wach.' frei
sudo test ! -e /usr/local/lib/wuehlmaus || fehler 'Nach dem Entfernen bleibt etwas liegen.'
echo 'Linux: Der PC bleibt wach, solange das LLM gebraucht wird, und schläft erst ein, wenn auch niemand daran arbeitet.'
