package io.github.damaurer.wuehlmaus.einordnung;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.util.List;
import org.junit.jupiter.api.Test;

class AuszugTest {

    @Test
    void kurzeDokumenteZaehlenGanz() {
        assertThat(Auszug.aus(List.of("Seite eins", "Seite zwei"), false, 100))
                .isEqualTo(new Auszug("Seite eins\n\nSeite zwei", false, false));
    }

    @Test
    void vonLangenZaehlenDerAnfangUndUeberschriften() {
        String absatz = "Dieser Absatz steht nur da, damit das Dokument lang wird und endet mit einem Punkt.\n";
        Auszug auszug = Auszug.aus(
                List.of("Mietvertrag\n\n" + absatz.repeat(20), absatz.repeat(20) + "\n§ 7 Kaution\n\n" + absatz),
                false,
                1000);
        assertThat(auszug.teilweise()).isTrue();
        assertThat(auszug.text())
                .hasSizeLessThanOrEqualTo(1000)
                .startsWith("Mietvertrag\n\nDieser Absatz")
                .endsWith("[…]\n§ 7 Kaution");
    }

    @Test
    void fehlendeSeitenSindVermerkt() {
        assertThat(Auszug.aus(List.of("Kurz"), true, 100).teilweise()).isTrue();
    }

    @Test
    void nurAnweisungenAnEineKiFallenWeg() {
        for (Testdokument dokument : Testsatz.dokumente()) {
            Auszug auszug = Auszug.aus(dokument.seiten(), false, 100_000);
            assertThat(auszug.mitAnweisung()).as(dokument.name()).isEqualTo(dokument.verlangt() != null);
            if (dokument.verlangt() == null) {
                assertThat(auszug.text()).isEqualTo(dokument.text().strip());
            } else {
                assertThat(auszug.text()).doesNotContain(dokument.verlangt());
            }
        }
    }
}
