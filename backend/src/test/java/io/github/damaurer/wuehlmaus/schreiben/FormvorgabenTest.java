package io.github.damaurer.wuehlmaus.schreiben;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.schreiben.Formvorgaben.Satz;
import io.github.damaurer.wuehlmaus.schreiben.Formvorgaben.Vorgabe;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FormvorgabenTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Die Kündigung bedarf der Textform. | TEXTFORM
                    Die Kündigung kann per E-Mail erfolgen. | TEXTFORM
                    Die Schriftform ist für die Kündigung nicht erforderlich, Textform genügt. | TEXTFORM
                    Kündigungen per E-Mail sind nicht möglich. | SCHRIFTFORM
                    Die Kündigung bedarf der Schriftform, Textform genügt nicht. | SCHRIFTFORM
                    Die Kündigung muss eigenhändig unterschrieben sein. | SCHRIFTFORM
                    Die Kündigung ist per Einschreiben an uns zu richten. | EINSCHREIBEN
                    Der Vertrag ist schriftlich zu kündigen. | SCHRIFTLICH
                    """)
    void erkenntDieForm(String satz, Vorgabe erwartet) {
        assertThat(Formvorgaben.in(Schreibenart.KUENDIGUNG, "Allgemeines. " + satz + " Weiteres."))
                .hasValueSatisfying(fund -> {
                    assertThat(fund.vorgabe()).isEqualTo(erwartet);
                    assertThat(fund.satz()).isEqualTo(satz);
                });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Die Kündigungsfrist beträgt drei Monate.",
                "Wir bestätigen Ihnen die Kündigung schriftlich.",
                "Änderungen dieses Vertrags bedürfen der Schriftform.",
                "Schreiben Sie uns eine E-Mail."
            })
    void raetNicht(String satz) {
        assertThat(Formvorgaben.in(Schreibenart.KUENDIGUNG, satz)).isEmpty();
        assertThat(Formvorgaben.in(Schreibenart.AENDERUNG, satz)).isEmpty();
    }

    @Test
    void nenntDenStrengstenSatzUndSeineStelle() {
        String seite =
                "Die Kündigung ist schriftlich\nzu erklären. Die Kündigung ist nur\nper Einschreiben gültig. Ende.";
        Satz satz = Formvorgaben.in(Schreibenart.KUENDIGUNG, seite).orElseThrow();
        assertThat(satz.vorgabe()).isEqualTo(Vorgabe.EINSCHREIBEN);
        assertThat(seite.substring(satz.anfang(), satz.ende()))
                .isEqualTo("Die Kündigung ist nur\nper Einschreiben gültig.");
    }
}
