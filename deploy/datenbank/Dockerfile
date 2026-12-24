FROM pgvector/pgvector:1.0.0-pg18-trixie
USER root
# Holt Korrekturen, die seit dem Bau des Basis-Images erschienen sind. gosu wechselt sonst beim Start von
# root zu postgres. Hier läuft der Container von Anfang an als postgres.
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y \
    && rm -rf /var/lib/apt/lists/* /var/cache/ldconfig/* /var/log/apt/* /var/log/dpkg.log /usr/local/bin/gosu
USER postgres
