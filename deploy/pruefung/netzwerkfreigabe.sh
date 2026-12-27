#!/usr/bin/env bash
# Stellt eine SMB-Freigabe wie auf einer NAS bereit, hängt sie ein und lässt den Testsatz der
# Dateiablage dagegen laufen. Eine zweite steht für das offene Archiv: Dort schreibt nur die Wühlmaus.
set -euo pipefail
cd "$(dirname "$0")/../../backend"

port=${PRUEF_PORT:-1445}
arbeit=$(mktemp -d)
archiv=$(mktemp -d)
container=
aufraeumen() {
  sudo umount "$arbeit" "$archiv" 2>/dev/null || true
  [ -z "$container" ] || docker rm --force "$container" >/dev/null
  rmdir "$arbeit" "$archiv"
}
trap aufraeumen EXIT

docker build --quiet --tag wuehlmaus-pruefung-freigabe - <<'EOF' >/dev/null
FROM alpine:3.23
RUN apk add --no-cache samba-server samba-common-tools samba-client \
 && adduser -D pruefung \
 && adduser -D familie \
 && printf 'pruefung\npruefung\n' | smbpasswd -a -s pruefung \
 && printf 'familie\nfamilie\n' | smbpasswd -a -s familie \
 && install -d -o pruefung /freigabe /archiv \
 && printf '%s\n' '[global]' 'server min protocol = SMB3' \
   '[freigabe]' 'path = /freigabe' 'read only = no' 'valid users = pruefung' \
   '[archiv]' 'path = /archiv' 'read only = yes' 'write list = pruefung' >/etc/samba/smb.conf
CMD ["smbd", "--foreground", "--no-process-group", "--debug-stdout"]
EOF
container=$(docker run --detach --publish "127.0.0.1:$port:445" wuehlmaus-pruefung-freigabe)

haenge_ein() { # Freigabe, Ordner
  sudo mount -t cifs "//127.0.0.1/$1" "$2" \
    -o "port=$port,username=pruefung,password=pruefung,vers=3.1.1,uid=$(id -u),gid=$(id -g)"
}
for versuch in {1..20}; do
  if haenge_ein freigabe "$arbeit"; then
    break
  fi
  if [ "$versuch" = 20 ]; then
    docker logs --tail 50 "$container" >&2
    echo 'FEHLER: Die Freigabe lässt sich nicht einhängen.' >&2
    exit 1
  fi
  sleep 1
done
[ "$(stat --file-system --format %T "$arbeit")" = smb2 ] || {
  echo 'FEHLER: Eingehängt ist keine SMB-Freigabe.' >&2
  exit 1
}

haenge_ein archiv "$archiv"

# So stellt es docs/entwicklung.md für die Freigabe des offenen Archivs vor: Die Familie liest, sie schreibt nicht.
als_familie() { docker exec "$container" smbclient "//127.0.0.1/$1" --user=familie%familie --command="$2"; }
echo offen >"$archiv/Brief.txt"
als_familie archiv 'get Brief.txt /tmp/Brief.txt' || {
  echo 'FEHLER: Aus dem offenen Archiv lässt sich nichts kopieren.' >&2
  exit 1
}
for befehl in 'put /etc/hostname neu.txt' 'del Brief.txt' 'mkdir neu' 'rename Brief.txt anders.txt'; do
  als_familie archiv "$befehl" || true
done
[ "$(ls -A "$archiv")" = Brief.txt ] || {
  echo 'FEHLER: Das offene Archiv lässt sich ohne die App ändern.' >&2
  exit 1
}
if als_familie freigabe ls; then
  echo 'FEHLER: Die Dateiablage ist für die Familie offen.' >&2
  exit 1
fi
rm "$archiv/Brief.txt"
echo 'Im offenen Archiv lässt sich lesen und kopieren, aber nichts ändern.'

WUEHLMAUS_TEST_FREIGABE=$arbeit WUEHLMAUS_TEST_ARCHIV=$archiv \
  ./mvnw --batch-mode --no-transfer-progress test -Dtest='NetzwerkfreigabeTest,GetrenntesArchivTest'
