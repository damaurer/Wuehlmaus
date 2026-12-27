package io.github.damaurer.wuehlmaus.formulare;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UnterschriftsregelnTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Bitte senden Sie den Antrag im Original zurück.",
                "Wir benötigen Ihre Originalunterschrift.",
                "Der Vertrag ist eigenhändig\nzu unterschreiben.",
                "Nur mit eigenhändiger Unterschrift gültig.",
                "Handschriftlich unterschrieben zurücksenden",
                "Die Kündigung bedarf der Schriftform.",
                "Rücksendung ausschließlich per Post",
                "Der Antrag kann nicht per E-Mail oder Fax gestellt werden.",
                "Bitte keine Rücksendung per Fax"
            })
    void erkenntWennPapierVerlangtIst(String text) {
        assertThat(Unterschriftsregeln.verlangtOriginal(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "Bitte senden Sie den Antrag bis zum 15.02.2027 zurück.",
                "Eine Originalunterschrift ist nicht erforderlich.",
                "Bitte reichen Sie nichts im Original ein.",
                "Sie müssen das Formular nicht im Original einreichen.",
                "Es genügt die Textform. Die Schriftform ist nicht nötig.",
                "Rücksendung per Post, E-Mail oder Fax",
                "Unterschrift der antragstellenden Person"
            })
    void sonstNicht(String text) {
        assertThat(Unterschriftsregeln.verlangtOriginal(text)).isFalse();
    }
}
