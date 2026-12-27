package io.github.damaurer.wuehlmaus.formulare;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lässt ein echtes LLM bei erfundenen Formularen sagen, um wen es geht, siehe docs/entwicklung.md. Läuft nur, wenn man ihn mit
 * {@code -Dtest} nennt.
 */
@EnabledIfSystemProperty(named = "test", matches = "FormulargueteLauf")
class FormulargueteLauf {

    private static final JsonMapper JSON = new JsonMapper();

    private static final int ZEICHEN = 4_000;

    @Test
    void schreibtDenBericht() throws Exception {
        String ziel = System.getenv("WUEHLMAUS_TEST_LLM");
        assertThat(ziel)
                .as("WUEHLMAUS_TEST_LLM nennt Adresse und Modell, getrennt durch ein Leerzeichen")
                .matches(".+ .+");
        String[] angaben = ziel.split(" ");
        String quelle = Files.readString(Path.of("src/test/resources/formulare/messung.txt"));
        int gefuellt = 0;
        int leer = 0;
        int gefragt = 0;
        int uebersehen = 0;
        int falsch = 0;
        StringBuilder zeilen = new StringBuilder();
        for (String abschnitt :
                List.of(quelle.split("(?m)^== ")).stream().skip(1).toList()) {
            String titel = abschnitt.lines().findFirst().orElseThrow();
            Messformular formular = Messformular.aus(abschnitt.substring(titel.length()));
            Instant beginn = Instant.now();
            Map<Integer, Formularangabe> vermutet = Feldpruefung.vermute(formular.felder(), formular.text());
            List<Formularfeld> gefragte = formular.felder().stream()
                    .filter(feld -> vermutet.containsKey(feld.nr()))
                    .toList();
            Map<Integer, Formularangabe> eigene = new HashMap<>();
            for (Integer ab = 1; ab != null; ) {
                Feldanfrage anfrage =
                        Feldanfrage.ab(ab, gefragte, formular.text(), ZEICHEN).orElseThrow();
                anfrage.lies(frage(angaben, anfrage)).orElseThrow().forEach(nr -> eigene.put(nr, vermutet.get(nr)));
                ab = anfrage.weiter();
            }
            long sekunden = Duration.between(beginn, Instant.now()).toSeconds();
            Map<Integer, Formularangabe> entschieden =
                    Feldpruefung.entscheide(formular.felder(), formular.text(), eigene);
            gefragt += gefragte.size();
            zeilen.append("\n## ").append(titel).append(", ").append(sekunden).append(" s\n\n");
            for (var feld : formular.felder()) {
                Formularangabe soll = formular.angaben().get(feld.nr());
                Formularangabe ist = entschieden.get(feld.nr());
                if (soll == null) {
                    leer++;
                } else {
                    gefuellt++;
                }
                uebersehen += soll != null && ist == null ? 1 : 0;
                falsch += ist != null && ist != soll ? 1 : 0;
                if (ist != soll) {
                    zeilen.append("- ")
                            .append("%s %d „%s“: vermutet %s, eingetragen %s, richtig %s%n"
                                    .formatted(
                                            ist == null ? "leer" : "falsch",
                                            feld.nr(),
                                            feld.beschriftung(),
                                            name(vermutet.get(feld.nr())),
                                            name(ist),
                                            name(soll)));
                }
            }
        }
        String bericht = """
                # %s

                - Auszufüllen: %d, davon leer geblieben: %d
                - Leer zu lassen: %d
                - Falsch gefüllt: %d
                - Nach so vielen Feldern war das LLM gefragt: %d
                %s""".formatted(angaben[1], gefuellt, uebersehen, leer, falsch, gefragt, zeilen);
        Path datei = Path.of("target", "testsatz", angaben[1].replaceAll("[^A-Za-z0-9.]+", "-"), "formulare.md");
        Files.createDirectories(datei.getParent());
        Files.writeString(datei, bericht);
        System.out.println("Der Bericht liegt unter " + datei.toAbsolutePath());
    }

    private static String name(@Nullable Formularangabe angabe) {
        return angabe == null ? "nichts" : angabe.name();
    }

    private static String frage(String[] ziel, Feldanfrage anfrage) throws Exception {
        String inhalt = JSON.writeValueAsString(Map.of(
                "model",
                ziel[1],
                "temperature",
                0,
                "reasoning_effort",
                "none",
                "messages",
                List.of(
                        Map.of("role", "system", "content", Feldanfrage.ANWEISUNG),
                        Map.of("role", "user", "content", anfrage.text())),
                "response_format",
                Map.of(
                        "type",
                        "json_schema",
                        "json_schema",
                        Map.of("name", "felder", "strict", true, "schema", JSON.readTree(anfrage.schema())))));
        try (HttpClient client = HttpClient.newHttpClient()) {
            String antwort = client.send(
                            HttpRequest.newBuilder(URI.create(ziel[0] + "/chat/completions"))
                                    .header("Content-Type", "application/json")
                                    .POST(BodyPublishers.ofString(inhalt))
                                    .build(),
                            BodyHandlers.ofString())
                    .body();
            return JSON.readTree(antwort)
                    .path("choices")
                    .path(0)
                    .path("message")
                    .path("content")
                    .asString();
        }
    }
}
