FROM eclipse-temurin:25.0.5.1_2-jdk-resolute AS bau
WORKDIR /bau
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw --batch-mode --no-transfer-progress -DskipTests package
RUN java -Djarmode=tools -jar target/wuehlmaus-backend-*.jar extract --layers --destination schichten \
    && mv schichten/application/*.jar schichten/application/wuehlmaus.jar

FROM eclipse-temurin:25.0.5.1_2-jre-resolute
# Texterkennung mit deutschem Sprachpaket, dazu Umwandler für HEIC und JPEG 2000
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        tesseract-ocr tesseract-ocr-deu libheif-examples libheif-plugin-libde265 libopenjp2-tools \
    && rm -rf /var/lib/apt/lists/* /var/cache/ldconfig/* /var/log/*
WORKDIR /opt/wuehlmaus
# Bibliotheken zuerst: Sie ändern sich selten und bleiben so im Zwischenspeicher.
COPY --from=bau /bau/schichten/dependencies/ ./
COPY --from=bau /bau/schichten/application/ ./
# Ein neues Volume übernimmt den Besitzer dieser Ordner.
RUN install -d -o 10001 -g 10001 ablage ziele modelle
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "wuehlmaus.jar"]
