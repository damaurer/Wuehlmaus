#!/usr/bin/env bash
# Prüft, wer das Frontend erreicht: Heimnetz, VPN und das Gerät selbst ja, alles andere nein. Dafür entsteht neben dem
# Gerät ein erfundener Rechner mit Adressen aus dem Heimnetz und aus dem Internet. Braucht Linux und root oder sudo.
# Ein Gerät ohne IPv6 prüft nur IPv4. Eine echte Installation auf demselben Gerät bleibt unberührt.
set -euo pipefail
cd "$(dirname "$0")/.."

export DATENBANK_PASSWORT=nur-fuer-die-pruefung
export WUEHLMAUS_PORT=${PRUEF_PORT:-18081}
export WUEHLMAUS_NETZE='' WUEHLMAUS_NAMEN='' WUEHLMAUS_PROXY=''
unset WUEHLMAUS_IPV6
rechner=wuehlmaus-pruefung
ipv6=ja
if [ ! -e /proc/net/if_inet6 ]; then
  ipv6=nein
  export WUEHLMAUS_IPV6=false
  echo 'ACHTUNG: Dieses Gerät kann kein IPv6, geprüft wird nur IPv4.'
fi

compose() { docker compose --project-name wuehlmaus-zugriff "$@"; }
als_root() { if [ "$(id -u)" = 0 ]; then "$@"; else sudo "$@"; fi; }
fehler() {
  echo "FEHLER: $1" >&2
  compose logs --tail 50 >&2
  compose exec -T frontend sh -c 'cat /tmp/zugriff.conf /opt/wuehlmaus/zugriff/*' >&2 || true
  exit 1
}
raeume_auf() {
  compose down --volumes >/dev/null 2>&1 || true
  als_root ip netns delete $rechner 2>/dev/null || true # nimmt die Leitung mit
}
trap raeume_auf EXIT
raeume_auf
# Nur das Frontend und sein Helfer, die übrigen Container prüft betrieb.sh.
starte() { compose up --no-build --no-deps --wait frontend heimnetz-ipv6 >/dev/null 2>&1 || fehler 'Das Frontend startet nicht.'; }

als_root ip netns add $rechner
als_root ip link add wm-geraet type veth peer name wm-rechner netns $rechner
im_rechner() { als_root ip netns exec $rechner "$@"; }
im_rechner ip link set lo up
im_rechner ip link set wm-rechner up
als_root ip link set wm-geraet up
for netz in 192.168.77 198.51.100; do
  als_root ip address add $netz.1/24 dev wm-geraet
  im_rechner ip address add $netz.2/24 dev wm-rechner
done
if [ $ipv6 = ja ]; then
  # Das Heimnetz ist 2001:db8:1:1::/64. Der Rechner hat dazu eine Adresse von woanders.
  als_root ip address add 2001:db8:1:1::1/64 dev wm-geraet nodad
  als_root ip route add 2001:db8:2:2::/64 dev wm-geraet
  im_rechner ip address add 2001:db8:1:1::2/64 dev wm-rechner nodad
  im_rechner ip address add 2001:db8:2:2::2/128 dev wm-rechner nodad
fi

# Absender, Adresse des Geräts, weitere Angaben für curl; gibt den Status aus, 000 heißt keine Antwort
frage() {
  local absender=$1 geraet=$2
  shift 2
  im_rechner curl -s -g -o /dev/null -w '%{http_code}' --max-time 5 --interface "$absender" "$@" "http://$geraet:$WUEHLMAUS_PORT${pfad:-/}" || true
}
erwarte() { # Status, Fehlertext, Angaben für frage
  local status
  status=$(frage "${@:3}")
  [ "$status" = "$1" ] || fehler "$2 (Status $status statt $1)"
}
stand() { compose exec -T frontend cat /opt/wuehlmaus/zugriff/stand; }
anzahl() { stand | awk -v art="$1" '$1 == art { print $2 }'; }
warte_auf() { # Fehlertext, Befehl
  for _ in {1..30}; do
    if "${@:2}"; then return; fi
    sleep 1
  done
  fehler "$1"
}

starte
eigener_name=(-H 'Host: 192.168.77.1')
erwarte 200 'Aus dem Heimnetz geht es über IPv4 nicht.' 192.168.77.2 192.168.77.1
if [ $ipv6 = ja ]; then
  geht_ueber_ipv6() { [ "$(frage 2001:db8:1:1::2 '[2001:db8:1:1::1]')" = 200 ]; }
  warte_auf 'Aus dem Heimnetz geht es über eine öffentliche IPv6-Adresse nicht.' geht_ueber_ipv6
fi
echo 'Im Heimnetz antwortet die App.'

gezaehlt=0
for absender in 198.51.100.2 $([ $ipv6 = nein ] || echo 2001:db8:2:2::2); do
  geraet=198.51.100.1
  [[ $absender != *:* ]] || geraet='[2001:db8:1:1::1]'
  for pfad in / /index.html /api/zustand /api/anmeldung /ngsw.json /gibt-es-nicht; do
    erwarte 000 "Von $absender aus antwortet die App auf $pfad." "$absender" "$geraet" "${eigener_name[@]}"
    gezaehlt=$((gezaehlt + 1))
  done
  pfad=/
  for kopf in 'X-Forwarded-For: 192.168.77.2' 'X-Real-IP: 192.168.77.2' 'Forwarded: for=192.168.77.2' 'X-Forwarded-Host: nas'; do
    erwarte 000 "Von $absender aus hilft die Angabe $kopf." "$absender" "$geraet" "${eigener_name[@]}" -H "$kopf"
    gezaehlt=$((gezaehlt + 1))
  done
  erwarte 000 "Von $absender aus gibt es auf eine unlesbare Anfrage eine Antwort." "$absender" "$geraet" -H 'Host: a b'
  gezaehlt=$((gezaehlt + 1))
done
alle_gezaehlt() { [ "$(anzahl fremd)" = $gezaehlt ]; }
warte_auf "Gezählt sind nicht $gezaehlt Zugriffe von außerhalb." alle_gezaehlt
echo 'Von außerhalb gibt es auf keiner Adresse eine Antwort, gefälschte Kopfzeilen helfen nicht, jeder Versuch wird gezählt.'

for name in boese.example 198.51.100.1 192.168.77.1.boese.example fritz.box.boese.example; do
  erwarte 403 "Unter dem fremden Namen $name antwortet die App." 192.168.77.2 192.168.77.1 -H "Host: $name"
done
for name in nas nas.local "wuehlmaus.fritz.box:$WUEHLMAUS_PORT" LOCALHOST '[fd00::1]:80'; do
  erwarte 200 "Unter dem eigenen Namen $name antwortet die App nicht." 192.168.77.2 192.168.77.1 -H "Host: $name"
done
echo 'Unter fremden Namen antwortet die App nicht.'

vom_geraet() { curl -s -g -w '\n%{http_code}' --max-time 5 "http://$1:$WUEHLMAUS_PORT/"; }
[ "$(vom_geraet 192.168.77.1 | tail -n 1)" = 200 ] || fehler 'Das Gerät selbst kommt über seine Adresse nicht zur App.'
# Bei localhost setzt Docker seine eigene Adresse ein. So sähe es auch aus, wenn Docker jeden Absender ersetzt.
for ziel in 127.0.0.1 $([ $ipv6 = nein ] || echo '[::1]'); do
  antwort=$(vom_geraet "$ziel")
  [ "${antwort##*$'\n'}" = 403 ] || fehler "Einen von Docker ersetzten Absender lässt die App durch: $ziel"
  grep -q 'WUEHLMAUS_NETZE=docker' <<<"$antwort" || fehler 'Bei verdecktem Absender fehlt der Rückweg.'
done
verdeckt_gezaehlt() { [ "$(anzahl verdeckt)" -gt 0 ] && [ "$(anzahl name)" -gt 0 ]; }
warte_auf 'Verdeckte Absender und fremde Namen werden nicht gezählt.' verdeckt_gezaehlt
echo 'Ersetzt Docker den Absender, erklärt die App das und lässt ihn nicht durch.'

export WUEHLMAUS_NETZE='192.168.0/16 0.0.0.0/0 ::/0 10.0.0.0/8;} 198.51.100.0/24 docker'
export WUEHLMAUS_NAMEN='* Wuehlmaus.Example b"oese'
starte
erwarte 200 'Ein Netz aus der .env gilt nicht.' 198.51.100.2 198.51.100.1 -H 'Host: wuehlmaus.example'
erwarte 200 'Ein Tippfehler in der .env sperrt das Heimnetz aus.' 192.168.77.2 192.168.77.1
erwarte 403 'Ein Stern in der .env lässt jeden Namen zu.' 192.168.77.2 192.168.77.1 -H 'Host: boese.example'
if [ $ipv6 = ja ]; then
  erwarte 000 'Ein zu großes Netz in der .env öffnet das Internet.' 2001:db8:2:2::2 '[2001:db8:1:1::1]' "${eigener_name[@]}"
fi
[ "$(vom_geraet 127.0.0.1 | tail -n 1)" = 200 ] || fehler 'Mit "docker" geht es über localhost nicht.'
[ "$(stand | grep '^ungueltig' | tr '\n' ' ')" = 'ungueltig 192.168.0/16 ungueltig 0.0.0.0/0 ungueltig ::/0 ungueltig } ungueltig * ungueltig b"oese ' ] ||
  fehler 'Ungültige Angaben werden nicht oder falsch gemeldet.'
[ "$(anzahl fremd)" -ge $gezaehlt ] || fehler 'Ein Neustart vergisst die abgelehnten Zugriffe.'
echo 'Weitere Netze und Namen gelten, Tippfehler werden gemeldet und sperren niemanden aus.'

# Der erfundene Rechner ist jetzt der Proxy. Das Protokoll zeigt, welche Adresse die App für den Absender hält.
export WUEHLMAUS_NETZE='' WUEHLMAUS_NAMEN=wuehlmaus.example WUEHLMAUS_PROXY='192.168.77.2 192.168.77.0/24'
starte
name=(-H 'Host: wuehlmaus.example')
erwarte 200 'Über den Proxy geht es aus dem Heimnetz nicht.' 192.168.77.2 192.168.77.1 "${name[@]}" -H 'X-Forwarded-For: 192.168.77.50'
compose logs --no-log-prefix frontend | grep -q '^192.168.77.50 ' || fehler 'Über den Proxy ist das einzelne Gerät nicht zu erkennen.'
erwarte 000 'Über den Proxy antwortet die App auch Geräten von außerhalb.' 192.168.77.2 192.168.77.1 "${name[@]}" -H 'X-Forwarded-For: 198.51.100.7'
erwarte 000 'Hinter dem Proxy hilft eine gefälschte Kopfzeile.' 192.168.77.2 192.168.77.1 "${name[@]}" -H 'X-Forwarded-For: 192.168.77.50, 198.51.100.7'
erwarte 000 'Am Proxy vorbei hilft eine gefälschte Kopfzeile.' 198.51.100.2 198.51.100.1 "${name[@]}" -H 'X-Forwarded-For: 192.168.77.50'
[ "$(stand | grep '^ungueltig')" = 'ungueltig 192.168.77.0/24' ] || fehler 'Als Proxy gilt ein ganzes Netz.'
echo 'Hinter dem eingetragenen Proxy gilt die Sperre für das einzelne Gerät, andere dürfen keinen Absender nennen.'

if [ $ipv6 = ja ]; then
  export WUEHLMAUS_NETZE='' WUEHLMAUS_NAMEN='' WUEHLMAUS_PROXY=''
  starte
  warte_auf 'Nach dem Neustart geht es über IPv6 nicht mehr.' geht_ueber_ipv6
  # Der Anbieter vergibt ein neues Netz, das alte gehört danach jemand anderem.
  als_root ip route delete 2001:db8:2:2::/64 dev wm-geraet
  als_root ip address add 2001:db8:2:2::1/64 dev wm-geraet nodad
  im_rechner ip route add 2001:db8:2:2::/64 dev wm-rechner
  als_root ip address change 2001:db8:1:1::1/64 dev wm-geraet preferred_lft 0
  neues_netz() { [ "$(frage 2001:db8:2:2::2 '[2001:db8:2:2::1]')" = 200 ] && [ "$(frage 2001:db8:1:1::2 '[2001:db8:2:2::1]')" = 000 ]; }
  warte_auf 'Ein neues IPv6-Netz des Anbieters gilt nicht von selbst.' neues_netz
  echo 'Bekommt das Heimnetz ein neues IPv6-Netz, gilt es von selbst, das alte nicht mehr.'
fi
