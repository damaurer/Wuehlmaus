package io.github.damaurer.wuehlmaus.kaeufe;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class GarantieangabeTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Auf das Gerät geben wir drei Jahre Garantie ab Rechnungsdatum. | GARANTIE 36 KAUF
            Die Garantie des Herstellers beträgt zwei Jahre.               | GARANTIE 24 UNGENANNT
            Das Fahrzeug wird mit einem Jahr Gewährleistung verkauft.      | GEWAEHRLEISTUNG 12 UNGENANNT
            Garantie: 24 Monate                                            | GARANTIE 24 UNGENANNT
            Garantie 2 Jahre ab Kaufdatum                                  | GARANTIE 24 KAUF
            2-jährige Herstellergarantie ab Lieferung                      | GARANTIE 24 ANDERER
            Garantiezeit: 5 (fünf) Jahre                                   | GARANTIE 60 UNGENANNT
            Garantie bis 16.02.2027                                        | GARANTIE 2027-02-16
            Die Garantie endet am 16. Februar 2027.                        | GARANTIE 2027-02-16
            Garantie vom 16.02.2024 bis 16.02.2027                         | GARANTIE 2027-02-16
            2 Jahre Gewährleistung, 5 Jahre Garantie                       | GEWAEHRLEISTUNG 24 UNGENANNT, GARANTIE 60 UNGENANNT
            """)
    void liest(String satz, String erwartet) {
        assertThat(gelesen(satz)).isEqualTo(erwartet);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Bis zu 5 Jahre Garantie sind möglich.",
                "Gegen Aufpreis erhalten Sie 5 Jahre Garantie.",
                "Bei Registrierung innerhalb von 4 Wochen verlängert sich die Garantie auf 10 Jahre.",
                "Auf Akkus geben wir keine Garantie von 2 Jahren.",
                "Die gesetzliche Gewährleistung bleibt davon unberührt.",
                "Preisgarantie für 12 Monate",
                "Der Garantiezins gilt 12 Jahre.",
                "Die Gewährleistung ist ausgeschlossen, das Fahrzeug ist 12 Jahre alt.",
                "Rechnung vom 16.02.2024 mit Garantie",
                "Garantie bis 31.02.2027"
            })
    void waehltLieberKeine(String satz) {
        assertThat(gelesen(satz)).isEmpty();
    }

    @Test
    void merktSichDieStelleAuchUeberZeilenHinweg() {
        String seite =
                "Musterhausen, 16. Februar 2024\n\nVielen Dank. Die Garantie des Herstellers\nbeträgt zwei Jahre."
                        + " Zahlbar sofort.";
        Garantieangabe angabe = Garantieangabe.lies(seite).getFirst();
        assertThat(angabe.wortlaut()).isEqualTo("Die Garantie des Herstellers beträgt zwei Jahre.");
        assertThat(seite.substring(angabe.anfang(), angabe.ende()))
                .startsWith("Die Garantie")
                .endsWith("Jahre.");
    }

    private static String gelesen(String seite) {
        return Garantieangabe.lies(seite).stream()
                .map(eine -> eine.art() + " " + (eine.bis() != null ? eine.bis() : eine.monate() + " " + eine.beginn()))
                .collect(Collectors.joining(", "));
    }
}
