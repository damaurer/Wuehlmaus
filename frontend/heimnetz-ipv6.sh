#!/bin/sh
# Schreibt die öffentlichen IPv6-Netze, in denen das Gerät gerade steht, in eine Datei für zugriff.sh.
# Läuft in einem eigenen Container ohne Netz, denn das Frontend soll die Netzdaten des Geräts nicht sehen.
set -u
quelle=/opt/wuehlmaus/geraet/if_inet6
ziel=/opt/wuehlmaus/zugriff/ipv6

netze() {
  [ -r "$quelle" ] || return 0
  # Spalten: Adresse, Nummer, Länge, Reichweite (00 heißt weltweit), Merkmale, Name. Veraltete Adressen (Merkmal
  # 0x20) zählen nicht: Ihr Netz kann inzwischen jemand anderem gehören. Ein Heimnetz ist immer ein /64.
  awk '$4 == "00" && $1 ~ /^[23]/ && $5 !~ /[2367abef].$/ {
    print substr($1, 1, 4) ":" substr($1, 5, 4) ":" substr($1, 9, 4) ":" substr($1, 13, 4) "::/64"
  }' "$quelle" | sort -u
}

while true; do
  neu=$(netze)
  if [ ! -f "$ziel" ] || [ "$neu" != "$(cat "$ziel")" ]; then
    # Erst daneben, damit niemand eine halbe Datei liest.
    printf '%s\n' "$neu" >"$ziel.neu" && mv "$ziel.neu" "$ziel"
  fi
  sleep 10
done
