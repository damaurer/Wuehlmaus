#!/usr/bin/env bash
# Stellt eine SMB-Freigabe wie auf einer NAS bereit, hängt sie ein und lässt den Testsatz der
# Dateiablage dagegen laufen.
set -euo pipefail
cd "$(dirname "$0")/../../backend"

port=${PRUEF_PORT:-1445}
arbeit=$(mktemp -d)
container=
aufraeumen() {
  sudo umount "$arbeit" 2>/dev/null || true
  [ -z "$container" ] || docker rm --force "$container" >/dev/null
  rmdir "$arbeit"
}
trap aufraeumen EXIT

docker build --quiet --tag wuehlmaus-pruefung-freigabe - <<'EOF' >/dev/null
FROM alpine:3.23
RUN apk add --no-cache samba-server samba-common-tools \
 && adduser -D pruefung \
 && printf 'pruefung\npruefung\n' | smbpasswd -a -s pruefung \
 && install -d -o pruefung /freigabe \
 && printf '[global]\nserver min protocol = SMB3\n[freigabe]\npath = /freigabe\nread only = no\n' >/etc/samba/smb.conf
CMD ["smbd", "--foreground", "--no-process-group", "--debug-stdout"]
EOF
container=$(docker run --detach --publish "127.0.0.1:$port:445" wuehlmaus-pruefung-freigabe)

for versuch in {1..20}; do
  if sudo mount -t cifs //127.0.0.1/freigabe "$arbeit" \
    -o "port=$port,username=pruefung,password=pruefung,vers=3.1.1,uid=$(id -u),gid=$(id -g)"; then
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

WUEHLMAUS_TEST_FREIGABE=$arbeit ./mvnw --batch-mode --no-transfer-progress test -Dtest=NetzwerkfreigabeTest
