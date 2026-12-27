#!/usr/bin/env bash
# Prüft, dass die Images von Backend und Frontend außer ihrem Basis-Image nur die fertige Anwendung enthalten, dazu
# Programme aus Paketen der Distribution.
# Kommt eine neue Art von Datei absichtlich hinzu, wird sie unten in die Muster aufgenommen.
set -euo pipefail
cd "$(dirname "$0")/../.."

arbeit=$(mktemp -d)
trap 'rm -rf "$arbeit"' EXIT

dateien_im_image() { # Image; alles außer Verzeichnissen
  local container
  container=$(docker create "$1")
  docker export "$container" | tar -t | grep -v '/$' | LC_ALL=C sort
  docker rm "$container" >/dev/null
}

dateien_aus_paketen() { # Image; was laut dpkg oder apk zu einem Paket gehört
  local container
  container=$(docker create "$1")
  docker export "$container" | tar -x -C "$arbeit" --wildcards 'var/lib/dpkg/info/*.list' lib/apk/db/installed 2>/dev/null || true
  docker rm "$container" >/dev/null
  {
    if [ -d "$arbeit/var" ]; then
      # Manche Pakete nennen noch /lib statt /usr/lib.
      find "$arbeit/var/lib/dpkg/info" -name '*.list' -exec cat {} + | sed -E 's#^/((s?bin|lib|lib64)/)?#\1#; s#^(s?bin|lib|lib64)/#usr/&#'
      rm -r "$arbeit/var"
    fi
    if [ -d "$arbeit/lib" ]; then
      # F: nennt den Ordner, jedes folgende R: eine Datei darin.
      awk '/^F:/ { ordner = substr($0, 3) } /^R:/ { print (ordner == "" ? "" : ordner "/") substr($0, 3) }' "$arbeit/lib/apk/db/installed"
      rm -r "$arbeit/lib"
    fi
  } | LC_ALL=C sort -u
}

pruefe_liste() { # Name, Datei mit der Liste, erlaubtes Muster, Datei, die vorhanden sein muss
  if ! grep -qxF "$4" "$2"; then
    echo "FEHLER: $1 enthält $4 nicht." >&2
    exit 1
  fi
  if grep -vE "$3" "$2" >"$arbeit/unerlaubt"; then
    echo "FEHLER: $1 enthält Dateien, die nicht zur Anwendung gehören:" >&2
    cat "$arbeit/unerlaubt" >&2
    exit 1
  fi
  echo "$1: $(wc -l <"$2") Dateien, alle gehören zur Anwendung"
}

pruefe_image() { # Image, Dockerfile, erlaubtes Muster, Datei, die vorhanden sein muss
  local basis
  basis=$(awk '$1 == "FROM" { image = $2 } END { print image }' "$2")
  docker image inspect "$basis" >/dev/null 2>&1 || docker pull --quiet "$basis" >/dev/null
  dateien_im_image "$basis" >"$arbeit/basis"
  dateien_im_image "$1" >"$arbeit/image"
  LC_ALL=C comm -13 "$arbeit/basis" "$arbeit/image" | grep -v '^var/lib/dpkg/info/' >"$arbeit/ohne-verwaltung"
  dateien_aus_paketen "$1" >"$arbeit/pakete"
  LC_ALL=C comm -13 "$arbeit/pakete" "$arbeit/ohne-verwaltung" >"$arbeit/zusatz"
  pruefe_liste "$1" "$arbeit/zusatz" "$3" "$4"
}

pruefe_image wuehlmaus-backend backend/Dockerfile \
  '^opt/wuehlmaus/(wuehlmaus|lib/[^/]+)\.jar$' \
  opt/wuehlmaus/wuehlmaus.jar

container=$(docker create wuehlmaus-backend)
docker cp --quiet "$container:/opt/wuehlmaus/wuehlmaus.jar" "$arbeit/wuehlmaus.jar"
docker rm "$container" >/dev/null
unzip -Z1 "$arbeit/wuehlmaus.jar" | grep -v '/$' >"$arbeit/jar"
# BOOT.SF legt Spring Boot an, wenn eine Bibliothek signiert ist, hier Bouncy Castle.
pruefe_liste wuehlmaus.jar "$arbeit/jar" \
  '^(META-INF/(MANIFEST\.MF|BOOT\.SF)|application\.yaml|logback-spring\.xml|db/migration/V[0-9]+__[a-z0-9_]+\.sql|io/github/damaurer/wuehlmaus/.+\.class)$' \
  io/github/damaurer/wuehlmaus/WuehlmausAnwendung.class

oberflaeche='(main|styles|chunk)-[A-Za-z0-9_-]{8}\.(js|css)|media/ibm-plex-sans-[a-z-]+-[A-Z0-9]{8}\.woff2'
oberflaeche+='|manifest\.webmanifest|logo\.svg|symbole/app-[a-z0-9-]+\.png|llm-pc/wuehlmaus-wachhalten\.(ps1|sh)'
oberflaeche+='|ngsw\.json|(ngsw|safety)-worker\.js|worker-basic\.min\.js|3rdpartylicenses\.txt'

# index.html liegt schon im Basis-Image und wird überschrieben, deshalb zählt hier das Hauptskript.
pruefe_image wuehlmaus-frontend frontend/Dockerfile \
  "^(usr/share/nginx/html/($oberflaeche)|docker-entrypoint\.d/50-zugriff\.sh|opt/wuehlmaus/heimnetz-ipv6\.sh)$" \
  usr/share/nginx/html/3rdpartylicenses.txt
