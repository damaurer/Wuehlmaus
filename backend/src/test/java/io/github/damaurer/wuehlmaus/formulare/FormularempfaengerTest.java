package io.github.damaurer.wuehlmaus.formulare;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FormularempfaengerTest {

    @ParameterizedTest
    @CsvSource({
        "service@stadtwerke.example, service@stadtwerke.example, true",
        "Service@Stadtwerke.example, service@stadtwerke.example, true",
        "antrag@stadtwerke.example, service@stadtwerke.example, true",
        "antrag@post.stadtwerke.example, service@stadtwerke.example, true",
        "antrag@stadtwerke.example, service@news.stadtwerke.example, true",
        "service@stadtwerke-service.example, service@stadtwerke.example, false",
        "service@stadtwerke.example.com, service@stadtwerke.example, false",
        "service@meinestadtwerke.example, service@stadtwerke.example, false",
        "verein@gmx.de, verein@gmx.de, true",
        "vereln@gmx.de, verein@gmx.de, false",
        "verein@mail.gmx.de, verein@gmx.de, false"
    })
    void vergleichtMitBekannten(String adresse, String bekannte, boolean passt) {
        assertThat(Formularempfaenger.passt(adresse, bekannte)).isEqualTo(passt);
    }

    @Test
    void findetAdressenImText() {
        assertThat(Formularempfaenger.adressen(
                        "E-Mail: antrag@stadt.example. Oder (Post.Stelle@amt-3.stadt.example), nicht @stadt oder a@b"))
                .containsExactly("antrag@stadt.example", "Post.Stelle@amt-3.stadt.example");
        Assertions.assertTimeout(
                Duration.ofSeconds(2),
                () -> Formularempfaenger.adressen("a".repeat(500_000) + "@" + "a.".repeat(250_000) + "-"));
    }
}
