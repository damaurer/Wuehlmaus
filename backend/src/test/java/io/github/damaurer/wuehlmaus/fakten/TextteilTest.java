package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.fakten.Textteil.Stelle;
import java.util.List;
import org.junit.jupiter.api.Test;

class TextteilTest {

    @Test
    void kurzeSeitenKommenZusammen() {
        Textteil teil = Textteil.ab(
                new Stelle(1, 0), List.of(new Seite(1, "eins"), new Seite(3, "drei"), new Seite(4, "vier")), 8);
        assertThat(teil.text()).isEqualTo("eins\n\ndrei");
        assertThat(teil.weiter()).isEqualTo(new Stelle(4, 0));
    }

    @Test
    void alleTeileZusammenErgebenDenGanzenText() {
        String zeile = "Ein Satz mit einem Ende.\n";
        List<Seite> seiten = List.of(
                new Seite(1, zeile.repeat(10)),
                new Seite(2, "x".repeat(700)),
                new Seite(3, zeile),
                new Seite(4, zeile));
        StringBuilder alles = new StringBuilder();
        Stelle stelle = new Stelle(1, 0);
        int teile = 0;
        while (stelle != null) {
            Textteil teil = Textteil.ab(stelle, seiten, 100);
            assertThat(teil.stuecke())
                    .isNotEmpty()
                    .allSatisfy(stueck -> assertThat(stueck.text()).hasSizeLessThanOrEqualTo(100));
            teil.stuecke().forEach(stueck -> alles.append(stueck.text()));
            stelle = teil.weiter();
            assertThat(teile++).isLessThan(100);
        }
        assertThat(alles.toString())
                .isEqualTo(String.join("", seiten.stream().map(Seite::text).toList()));
    }

    @Test
    void hinterDemEndeIstNichts() {
        assertThat(Textteil.ab(new Stelle(2, 0), List.of(new Seite(1, "eins")), 100)
                        .stuecke())
                .isEmpty();
    }
}
