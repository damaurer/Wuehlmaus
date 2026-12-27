FROM node:24.24.0-alpine3.25 AS bau
WORKDIR /bau
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY . .
RUN npm run build

# Von ghcr.io, weil neue Versionen auf Docker Hub Wochen später oder gar nicht erscheinen
FROM ghcr.io/nginx/nginx-unprivileged:1.30.9-alpine3.24-slim
# Korrekturen, die seit dem Bau des Basis-Images erschienen sind
USER root
RUN apk upgrade --no-cache
# Ein neues Volume übernimmt den Besitzer dieses Ordners.
RUN install -d -o 101 -g 101 /opt/wuehlmaus/zugriff
COPY --chmod=755 zugriff.sh /docker-entrypoint.d/50-zugriff.sh
COPY --chmod=755 heimnetz-ipv6.sh /opt/wuehlmaus/heimnetz-ipv6.sh
USER 101
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=bau /bau/dist/frontend/browser/ /usr/share/nginx/html/
# Lizenzhinweise der fremden Bausteine gehören zur ausgelieferten Anwendung.
COPY --from=bau /bau/dist/frontend/3rdpartylicenses.txt /usr/share/nginx/html/
