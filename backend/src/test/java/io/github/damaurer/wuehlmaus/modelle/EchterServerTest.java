package io.github.damaurer.wuehlmaus.modelle;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.modelle.Einstellung.Ergebnis;
import java.net.Proxy;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Der Verbindungstest gegen einen echten Server, siehe docs/entwicklung.md. */
@EnabledIfEnvironmentVariable(named = "WUEHLMAUS_TEST_LLM", matches = ".+ .+")
class EchterServerTest {

    @Test
    void bestehtDenVerbindungstest() {
        String[] angaben = System.getenv("WUEHLMAUS_TEST_LLM").split(" ");
        Verbindung verbindung = new Verbindung(LlmEinstellungen.bereinige(angaben[0]), angaben[1], "", Proxy.NO_PROXY);

        Einstellung.Test test = new Verbindungstest(
                        verbindung,
                        schritt -> System.out.printf("%s: %s, %s%n", schritt.art(), schritt.ergebnis(), schritt.text()),
                        Duration.ofMinutes(1))
                .fuehreAus();

        assertThat(test.schritte()).hasSize(4).noneMatch(schritt -> schritt.ergebnis() == Ergebnis.FEHLT);
    }
}
