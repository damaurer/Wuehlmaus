FROM eclipse-temurin:25.0.5.1_2-jdk-resolute AS bau
WORKDIR /bau
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw --batch-mode --no-transfer-progress -DskipTests package
RUN java -Djarmode=tools -jar target/wuehlmaus-backend-*.jar extract --layers --destination schichten \
    && mv schichten/application/*.jar schichten/application/wuehlmaus.jar

FROM eclipse-temurin:25.0.5.1_2-jre-resolute
# Erst Korrekturen, die seit dem Bau des Basis-Images erschienen sind. Dann Texterkennung mit deutschem
# Sprachpaket und Umwandler für HEIC und JPEG 2000. pebble ist ein Dienstverwalter aus dem Basis-Image,
# den hier nichts braucht. postgresql-client enthält pg_dump und pg_restore für die Sicherung, seine Version gehört zu der in
# deploy/datenbank. Die Verweise auf seine Hilfeseiten und die Einstellungen für Eingabezeilen braucht niemand.
RUN apt-get update \
    && apt-get upgrade -y \
    && apt-get install -y --no-install-recommends \
        tesseract-ocr tesseract-ocr-deu libheif-examples libheif-plugin-libde265 libopenjp2-tools \
        postgresql-client-18 \
    && update-alternatives --remove-all psql.1.gz \
    && rm -rf /var/lib/apt/lists/* /var/cache/ldconfig/* /var/log/* /usr/bin/pebble /etc/inputrc
WORKDIR /opt/wuehlmaus
# Bibliotheken zuerst: Sie ändern sich selten und bleiben so im Zwischenspeicher.
COPY --from=bau /bau/schichten/dependencies/ ./
COPY --from=bau /bau/schichten/application/ ./
# Ein neues Volume übernimmt den Besitzer dieser Ordner.
RUN install -d -o 10001 -g 10001 ablage archiv ziele modelle sicherung wecker
# Ohne den Umweg über das Perl-Skript in /usr/bin, das zwischen mehreren Versionen wählt
ENV WUEHLMAUS_SICHERUNG_PG_DUMP=/usr/lib/postgresql/18/bin/pg_dump \
    WUEHLMAUS_SICHERUNG_PG_RESTORE=/usr/lib/postgresql/18/bin/pg_restore
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "wuehlmaus.jar"]
