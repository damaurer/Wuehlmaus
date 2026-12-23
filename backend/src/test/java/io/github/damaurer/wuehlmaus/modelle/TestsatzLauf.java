package io.github.damaurer.wuehlmaus.modelle;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.testsatz.Bericht;
import io.github.damaurer.wuehlmaus.testsatz.Testlauf;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Proxy;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.openai.OpenAiChatOptions;

/**
 * Führt den Testsatz gegen einen echten Server aus, siehe docs/entwicklung.md. Läuft nur, wenn man ihn
 * mit {@code -Dtest} nennt.
 */
@EnabledIfSystemProperty(named = "test", matches = "TestsatzLauf")
class TestsatzLauf {

    private static final int ANTWORT_TOKEN = 2000;

    @Test
    void schreibtDenBericht() {
        String llm = System.getenv("WUEHLMAUS_TEST_LLM");
        assertThat(llm)
                .as("WUEHLMAUS_TEST_LLM nennt Adresse und Modell, getrennt durch ein Leerzeichen")
                .matches(".+ .+");
        String teil = Objects.requireNonNullElse(System.getenv("WUEHLMAUS_TEST_TEIL"), "alles");
        assertThat(teil).as("WUEHLMAUS_TEST_TEIL").isIn("alles", "dokumente", "fragen");
        String schluessel = Objects.requireNonNullElse(System.getenv("WUEHLMAUS_TEST_LLM_SCHLUESSEL"), "");
        String[] angaben = llm.split(" ");
        Verbindung verbindung =
                new Verbindung(LlmEinstellungen.bereinige(angaben[0]), angaben[1], schluessel, Proxy.NO_PROXY);

        Einstellung.Test test = new Verbindungstest(
                        verbindung, schritt -> System.out.println(schritt.text()), Duration.ofMinutes(1))
                .fuehreAus();
        assertThat(test.bestanden()).as("Das Modell antwortet").isTrue();

        Path ordner = Path.of("target", "testsatz", angaben[1].replaceAll("[^A-Za-z0-9.]+", "-"));
        new Testlauf(
                        verbindung.chatModell(test.zusatzangaben()),
                        () -> angaben(verbindung, test.zusatzangaben()),
                        System.out::println)
                .fuehreAus(
                        angaben[1],
                        !teil.equals("fragen"),
                        !teil.equals("dokumente"),
                        bericht -> schreibe(bericht, ordner));
        System.out.println("Der Bericht liegt unter " + ordner.toAbsolutePath());
    }

    private static void schreibe(Bericht bericht, Path ordner) {
        try {
            bericht.schreibe(ordner);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static OpenAiChatOptions.Builder angaben(Verbindung verbindung, boolean zusatzangaben) {
        OpenAiChatOptions.Builder angaben = verbindung.angaben(zusatzangaben);
        return zusatzangaben ? angaben.maxTokens(ANTWORT_TOKEN) : angaben.maxCompletionTokens(ANTWORT_TOKEN);
    }
}
