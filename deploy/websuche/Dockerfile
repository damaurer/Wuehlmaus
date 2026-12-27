FROM searxng/searxng:2026.12.26-34c191342
COPY settings.yml /usr/local/searxng/wuehlmaus.yml
ENV SEARXNG_SETTINGS_PATH=/usr/local/searxng/wuehlmaus.yml
# Voreingestellt ist nur IPv6, und das gibt es nicht auf jedem Gerät.
ENV GRANIAN_HOST=0.0.0.0
USER searxng
# Den Schlüssel verlangt SearXNG für Links auf seiner eigenen Oberfläche, die hier niemand nutzt. Er muss keinen
# Neustart überdauern.
ENTRYPOINT ["sh", "-c", "export SEARXNG_SECRET=$(head -c 32 /dev/urandom | base64) && exec .venv/bin/granian searx.webapp:app"]
