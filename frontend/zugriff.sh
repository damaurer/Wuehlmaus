#!/bin/sh
# Legt fest, wen nginx zur App lässt: Heimnetz, VPN und was in der .env steht. Läuft vor dem Start von nginx und
# danach nebenher weiter, weil sich die IPv6-Netze ändern und um abgelehnte Zugriffe zu zählen.
# shellcheck disable=SC2016 # $herkunft und andere gehören nginx, nicht der Shell.
set -eu
ordner=/opt/wuehlmaus/zugriff
stand=$ordner/stand # liest das Backend, siehe Zugriffssperre
zaehler=/tmp/abgelehnt.log
aufheben=604800 # Sekunden, wie in Zugriffssperre

melde() { echo "Zugriff: $*"; }

# nginx selbst entscheidet, ob es ein Netz versteht. Sonst hielte ein Tippfehler in der .env die App an.
netz_gueltig() {
  case $1 in
    '' | *[!0-9A-Fa-f:./]*) return 1 ;;
    *:*/? | *:*/1[0-5] | *.*/[0-7]) return 1 ;; # Das wäre ein großer Teil des Internets.
  esac
  cat >/tmp/probe.conf <<EOF
pid /tmp/probe.pid;
events {}
http {
  client_body_temp_path /tmp/client_temp;
  proxy_temp_path /tmp/proxy_temp;
  fastcgi_temp_path /tmp/fastcgi_temp;
  uwsgi_temp_path /tmp/uwsgi_temp;
  scgi_temp_path /tmp/scgi_temp;
  geo \$probe { default 0; $1 1; }
}
EOF
  nginx -t -q -c /tmp/probe.conf 2>/dev/null
}

name_gueltig() { printf '%s\n' "$1" | grep -qxE '(\*\.)?[a-z0-9]([a-z0-9.-]*[a-z0-9])?'; }

# Eine einzelne Adresse. Bei einem ganzen Netz dürfte jedes Gerät darin seine Herkunft selbst nennen.
proxy_gueltig() {
  case $1 in */* | 0.0.0.0 | ::) return 1 ;; esac
  netz_gueltig "$1"
}

# Setzt $netze, $namen, $proxys, $docker_erlaubt und $ungueltig aus der .env.
lies_einstellungen() {
  netze='' namen='' proxys='' docker_erlaubt=nein ungueltig=''
  set -f # Ein Stern ist hier kein Dateiname.
  for netz in $(echo "${WUEHLMAUS_NETZE:-}" | tr ',;' '  '); do
    if [ "$netz" = docker ]; then
      docker_erlaubt=ja
    elif netz_gueltig "$netz"; then
      netze="$netze $netz"
    else
      ungueltig="$ungueltig$netz
"
    fi
  done
  for name in $(echo "${WUEHLMAUS_NAMEN:-}" | tr ',;A-Z' '  a-z'); do
    if name_gueltig "$name"; then
      namen="$namen $name"
    else
      ungueltig="$ungueltig$name
"
    fi
  done
  for proxy in $(echo "${WUEHLMAUS_PROXY:-}" | tr ',;' '  '); do
    if proxy_gueltig "$proxy"; then
      proxys="$proxys $proxy"
    else
      ungueltig="$ungueltig$proxy
"
    fi
  done
  set +f
}

# Ersetzt Docker den Absender, steht dort eine Adresse aus einem Netz, in dem dieser Container selbst hängt. Außer
# ihm und den anderen Containern ist dort niemand. Docker Desktop nimmt auch Adressen aus 192.168.65.0/24.
netze_von_docker() {
  { ip -4 route; ip -6 route; } 2>/dev/null | awk '$1 ~ "/" && $1 !~ /^(fe80|ff)/ { print $1 }' | sort -u
  echo 192.168.65.0/24
}

regeln() {
  echo 'geo $herkunft {'
  echo '  default fremd;'
  if [ "$docker_erlaubt" = ja ]; then wert=eigen; else wert=verdeckt; fi
  for netz in $(netze_von_docker); do
    case " $netze " in *" $netz "*) ;; *) echo "  $netz $wert;" ;; esac
  done
  { # Dasselbe Netz nur einmal, sonst warnt nginx.
    grep -xE '[23][0-9a-f]{3}(:[0-9a-f]{4}){3}::/64' "$ordner/ipv6" 2>/dev/null || true
    for netz in 127.0.0.0/8 10.0.0.0/8 172.16.0.0/12 192.168.0.0/16 169.254.0.0/16 ::1/128 fc00::/7 fe80::/10 $netze; do
      echo "$netz"
    done
  } | sort -u | sed 's/.*/  & eigen;/'
  echo '}'

  # Eine fremde Webseite kann ihren Namen auf dieses Gerät zeigen lassen und dann im Browser mit der App sprechen.
  # Mit einer Adresse geht das nicht und auch nicht mit Namen, die im Internet niemand bekommt.
  echo 'map $host $name_bekannt {'
  echo '  hostnames;'
  echo '  default nein;'
  echo '  "~^[a-z0-9_-]+$" ja;'
  echo '  "~^(127|10|192\.168|169\.254|172\.(1[6-9]|2[0-9]|3[01])|100\.(6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7]))(\.[0-9]+)+$" ja;'
  echo '  "~^\[[0-9a-f:.]+\]$" ja;'
  # fritz.box gehört dem Hersteller der Fritzbox.
  for name in '*.local' '*.lan' '*.home' '*.internal' '*.home.arpa' '*.localdomain' '*.fritz.box' $namen; do echo "$name"; done |
    sort -u | sed 's/.*/  & ja;/'
  echo '}'

  # Der Proxy hängt die Adresse des Geräts hinten an X-Forwarded-For an. nginx nimmt nur diese letzte, was ein Gerät
  # davor selbst einträgt, gilt nicht.
  echo 'real_ip_header X-Forwarded-For;'
  echo 'geo $realip_remote_addr $vom_proxy {'
  echo '  default nein;'
  for proxy in $(echo "$proxys" | tr ' ' '\n' | sort -u); do echo "  $proxy ja;"; done
  echo '}'
  for proxy in $(echo "$proxys" | tr ' ' '\n' | sort -u); do echo "set_real_ip_from $proxy;"; done
}

schreibe_regeln() { # Erfolg nur, wenn sich etwas geändert hat
  regeln >/tmp/zugriff.neu
  if cmp -s /tmp/zugriff.neu /tmp/zugriff.conf; then return 1; fi
  mv /tmp/zugriff.neu /tmp/zugriff.conf
}

bisher() { # Art, Spalte
  awk -v art="$1" -v spalte="$2" '$1 == art { wert = $spalte } END { print wert + 0 }' "$stand" 2>/dev/null || echo 0
}

# Je Zeile: Art der Ablehnung, Anzahl, Zeitpunkt der letzten. Dazu die Einstellungen, die der Verwalter kennen soll.
schreibe_stand() { # Datei mit neuen Ablehnungen
  jetzt=$(date +%s)
  {
    for art in fremd verdeckt name; do
      anzahl=$(bisher $art 2)
      zuletzt=$(bisher $art 3)
      if [ $((jetzt - zuletzt)) -gt $aufheben ]; then anzahl=0; fi
      neue=$(grep -cx $art "$1" 2>/dev/null || true)
      if [ "${neue:-0}" -gt 0 ]; then
        anzahl=$((anzahl + neue))
        zuletzt=$jetzt
      fi
      echo "$art $anzahl $zuletzt"
    done
    echo "docker $docker_erlaubt"
    printf '%s' "$ungueltig" | sed 's/^/ungueltig /'
  } >"$stand.neu"
  mv "$stand.neu" "$stand"
}

begleite() {
  while sleep 5; do
    if schreibe_regeln; then
      melde 'Das Heimnetz hat sich geändert, die Regeln gelten neu.'
      nginx -s reload 2>/dev/null
    fi
    if [ -s $zaehler ]; then
      mv $zaehler $zaehler.alt
      nginx -s reopen 2>/dev/null
      sleep 1 # So lange schreiben die Prozesse von nginx vielleicht noch in die alte Datei.
      schreibe_stand $zaehler.alt
      rm $zaehler.alt
    fi
  done
}

{
  echo 'listen 8080;'
  if [ -e /proc/net/if_inet6 ]; then echo 'listen [::]:8080;'; fi
} >/tmp/lausche.conf

lies_einstellungen
schreibe_regeln || true
schreibe_stand /dev/null
printf '%s' "$ungueltig" | while read -r angabe; do
  melde "Diese Angabe in der .env ist ungültig und gilt nicht: $angabe"
done
if [ "$docker_erlaubt" = ja ]; then
  melde 'Auch Zugriffe mit verdecktem Absender sind erlaubt. Ob sie aus dem Heimnetz kommen, ist nicht zu erkennen.'
fi
set +e # Ein einzelner Fehler, etwa ein volles Volume, soll das Zählen nicht beenden.
begleite </dev/null &
