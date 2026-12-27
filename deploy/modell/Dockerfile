FROM ghcr.io/ggml-org/llama.cpp:server-b13642
# Holt Korrekturen, die seit dem Bau des Basis-Images erschienen sind. pebble ist ein Dienstverwalter aus
# dem Basis-Image, den hier nichts braucht.
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y \
    && rm -rf /var/lib/apt/lists/* /var/cache/ldconfig/* /var/log/apt/* /var/log/dpkg.log /usr/bin/pebble
USER 10001:10001
