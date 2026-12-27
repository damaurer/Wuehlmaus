#!/usr/bin/env bash
# Hält diesen PC wach, solange die Wühlmaus sein LLM braucht, und legt ihn danach schlafen, wenn niemand daran arbeitet.
#
#   einrichten   startet es künftig mit dem PC. Braucht sudo
#   entfernen    macht das rückgängig
#   ohne Angabe  läuft es, bis du es abbrichst. Braucht auch sudo
set -uo pipefail

adresse='{{ADRESSE}}'
schluessel='{{SCHLUESSEL}}'

# In Sekunden. So oft fragt es nach, und so lange bleibt der PC nach dem Aufwachen und ohne Antwort noch wach.
takt=5
schonfrist=300

ziel=/usr/local/lib/wuehlmaus/wachhalten
dienst=/etc/systemd/system/wuehlmaus-wachhalten.service

richte_ein() {
  local programm
  for programm in curl systemctl systemd-inhibit loginctl; do
    command -v "$programm" >/dev/null || { echo "Es fehlt: $programm"; return 1; }
  done
  # Nur root darf den Schlüssel lesen und das Programm ändern.
  install -D -m 700 -o root -g root "$0" "$ziel" || return 1
  cat >"$dienst" <<DIENST || return 1
[Unit]
Description=Hält den PC wach, solange die Wühlmaus sein LLM braucht
Wants=network-online.target
After=network-online.target

[Service]
ExecStart=$ziel
Restart=always
RestartSec=10

[Install]
WantedBy=multi-user.target
DIENST
  systemctl daemon-reload && systemctl enable --quiet wuehlmaus-wachhalten && systemctl restart wuehlmaus-wachhalten ||
    return 1
  echo 'Eingerichtet. Das Programm läuft jetzt und künftig nach jedem Start.'
}

entferne() {
  systemctl disable --now --quiet wuehlmaus-wachhalten 2>/dev/null
  rm -f "$ziel" "$dienst"
  rmdir "$(dirname "$ziel")" 2>/dev/null
  systemctl daemon-reload
  echo 'Entfernt.'
}

case "${1-}" in
  einrichten | entfernen)
    [ "$(id -u)" = 0 ] || { echo "Starte es mit sudo: sudo bash $0 $1"; exit 1; }
    if [ "$1" = einrichten ]; then richte_ein; else entferne; fi
    exit
    ;;
  '') [ "$(id -u)" = 0 ] || { echo "Starte es mit sudo: sudo bash $0"; exit 1; } ;;
  *) echo "Unbekannt: $1. Möglich sind einrichten und entfernen."; exit 1 ;;
esac

# Antwortet mit ja oder nein, sonst mit nichts. Der Schlüssel steht nicht in der Prozessliste.
bedarf() {
  local antwort
  antwort=$(curl --silent --fail --noproxy '*' --max-time 4 --header @- "$adresse/api/llm/bedarf" \
    <<<"X-Wuehlmaus-Schluessel: $schluessel") || return
  case "$antwort" in
    *'"gebraucht":true'*) echo ja ;;
    *'"gebraucht":false'*) echo nein ;;
  esac
}

sperre=
halte_wach() {
  if [ -z "$sperre" ]; then
    systemd-inhibit --what=sleep:idle --mode=block --who=Wühlmaus --why='Das LLM wird gebraucht' sleep infinity &
    sperre=$!
    echo 'Der PC bleibt wach.'
  fi
}
gib_frei() {
  if [ -n "$sperre" ]; then
    pkill -P "$sperre" 2>/dev/null
    kill "$sperre" 2>/dev/null
    wait "$sperre" 2>/dev/null
    sperre=
    echo 'Der PC darf wieder schlafen.'
  fi
}
trap 'gib_frei; exit 0' TERM INT

# Angemeldete Personen, auch über SSH, und Programme wie ein Videospieler zählen für systemd als Arbeit.
niemand_arbeitet() { [ "$(loginctl show --property=IdleHint --value 2>/dev/null)" = yes ]; }

davor=$(date +%s)
bis=$((davor + schonfrist))
gefragt=
while true; do
  stand=$(bedarf)
  jetzt=$(date +%s)
  # Nach einer langen Pause ist der PC gerade aufgewacht. Bis das Netzwerk wieder geht, dauert es etwas.
  if [ $((jetzt - davor)) -gt 60 ] || [ "$jetzt" -lt "$davor" ]; then
    bis=$((jetzt + schonfrist))
    gefragt=
  fi
  davor=$jetzt
  # Ein klares Nein gilt sofort, die Wühlmaus hat den Nachlauf schon eingerechnet. Nur nach dem Aufwachen nicht.
  if [ "$stand" = ja ]; then
    gefragt=1
    bis=$((jetzt + schonfrist))
  elif [ "$stand" = nein ] && [ -n "$gefragt" ]; then
    gefragt=
    bis=$jetzt
  fi
  if [ "$jetzt" -lt "$bis" ]; then
    halte_wach
  else
    gib_frei
    # Ohne Antwort bleibt er wach: Vielleicht rechnet er gerade für jemanden.
    if [ "$stand" = nein ] && niemand_arbeitet; then
      echo 'Niemand braucht den PC, er schläft jetzt ein.'
      systemctl suspend --check-inhibitors=yes
      bis=$(($(date +%s) + schonfrist))
    fi
  fi
  sleep "$takt" &
  wait $!
done
