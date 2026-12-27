package io.github.damaurer.wuehlmaus;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.media.Schema;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** Hält die Beschreibung aktuell, aus der das Frontend seine Typen erzeugt. */
@SpringBootTest(
        properties = {
            "springdoc.paths-to-match=/api/**",
            "springdoc.default-produces-media-type=application/json",
            "springdoc.writer-with-default-pretty-printer=true",
            "springdoc.writer-with-order-by-keys=true",
            // Damit auch die Adressen dabei sind, die es nur mit einem Anmeldedienst gibt. Dort antwortet niemand.
            "wuehlmaus.anbieter.adresse=http://localhost:1",
            "wuehlmaus.anbieter.kennung=wuehlmaus",
            "wuehlmaus.anbieter.geheimnis=erfunden",
            "wuehlmaus.anbieter.eigene-adresse=http://localhost:8080"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class ApiBeschreibungTest {

    /** Bei Records ist jede Angabe immer dabei, außer sie ist mit {@code @Nullable} gekennzeichnet. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Pflichtangaben {

        @Bean
        ModelConverter pflichtangaben() {
            return (art, kontext, weitere) -> {
                Schema<?> schema = weitere.next().resolve(art, kontext, weitere);
                Class<?> klasse = Json.mapper().constructType(art.getType()).getRawClass();
                if (schema != null && klasse.isRecord()) {
                    Schema<?> ziel = schema.get$ref() == null
                            ? schema
                            : kontext.getDefinedModels().get(schema.get$ref().replaceFirst(".*/", ""));
                    ziel.setRequired(Arrays.stream(klasse.getRecordComponents())
                            .filter(angabe -> !angabe.getAnnotatedType().isAnnotationPresent(Nullable.class))
                            .map(RecordComponent::getName)
                            .toList());
                }
                return schema;
            };
        }
    }

    private static final Path DATEI = Path.of("..", "frontend", "api", "openapi.json");

    @Autowired
    private MockMvc mockMvc;

    @Test
    void beschreibungImFrontendIstAktuell() throws Exception {
        String aktuell = mockMvc.perform(get("/v3/api-docs").with(angemeldet()))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8)
                + "\n";
        String bisher = Files.exists(DATEI) ? Files.readString(DATEI) : "";
        if (!aktuell.equals(bisher)) {
            Files.createDirectories(DATEI.getParent());
            Files.writeString(DATEI, aktuell);
        }

        assertThat(bisher)
                .as("Die API hat sich geändert. %s ist jetzt neu geschrieben und gehört mit in den Commit.", DATEI)
                .isEqualTo(aktuell);
    }
}
