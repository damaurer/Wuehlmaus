package io.github.damaurer.wuehlmaus.formulare;

import static io.github.damaurer.wuehlmaus.formulare.Formularangabe.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FeldpruefungTest {

    @Test
    void fremdeAbschnitteBleibenLeerBisEsWiederUmDiePersonGeht() {
        assertThat(pruefe("""
                1. Angaben zur antragstellenden Person
                {Name:} {Vorname:}
                {geboren am}
                2. Angaben zum Kind
                {Name, Vorname:} {Geburtsdatum:}
                2.1 Anschrift
                {Straße:}
                3. Bankverbindung
                {IBAN:}
                4. Arbeitgeber
                {Name:}
                5. Sonstiges
                {Telefon:}
                """)).containsExactly(NACHNAME, VORNAME, GEBURTSDATUM, null, null, null, IBAN, null, TELEFON);
    }

    @Test
    void werGemeintIstStehtManchmalNurBeimFeld() {
        assertThat(pruefe("""
                {Name des Kindes:} {geboren am:}
                {Telefon:}
                {Anschrift der Antragstellerin:}
                {IBAN:}
                """)).containsExactly(null, null, null, ANSCHRIFT, IBAN);
        assertThat(pruefe("""
                7 Name des Kindes
                {}
                8 Geburtsdatum
                {}
                """)).containsExactly(null, null);
    }

    @Test
    void zweiPersonenNebeneinanderVerwechseltSieNicht() {
        assertThat(pruefe("""
                Antragsteller/in | Ehegatte
                {Name} {Name}
                """)).containsExactly(null, null);
        assertThat(pruefe("""
                {Name} {Name}
                {Geburtsdatum}
                {Geburtsdatum}
                {Wohnort}
                """)).containsExactly(null, null, null, null, ORT);
    }

    /** „Amt für Kinder“ ist kein Abschnitt über ein Kind. */
    @Test
    void titelUndSaetzeSindKeineAbschnitte() {
        assertThat(pruefe("""
                Amt für Kinder und Familie
                Antrag auf Zuschuss für Kinder
                Kinder sind mitversichert.
                {Name}
                """)).containsExactly(NAME);
        assertThat(pruefe("""
                Anmeldung Ihres Kindes
                {Name}
                """)).containsExactly((Formularangabe) null);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Name, Vorname                | NAME
            Vor- und Zuname              | NAME
            Familienname                 | NACHNAME
            Name der Bank                |
            Geburtsname                  |
            Kontoinhaber                 |
            Ich,                         | NAME
            Straße, Hausnummer           | STRASSE
            Straße, Nr., PLZ, Ort        | ANSCHRIFT
            PLZ / Wohnort                | PLZ_ORT
            Anschrift                    | ANSCHRIFT
            Neue Anschrift               |
            E-Mail-Adresse               | EMAIL
            Ort, Datum                   |
            Geburtsort                   | GEBURTSORT
            Geburtsdatum                 | GEBURTSDATUM
            Geburtsdatum und -ort        |
            geb. am                      | GEBURTSDATUM
            Datum                        |
            Telefon (freiwillig)         | TELEFON
            Fax                          |
            BIC                          |
            Steuer-Identifikationsnummer | STEUER_ID
            IdNr.                        | STEUER_ID
            Versicherungsnummer          |
            Rentenversicherungsnummer    | SOZIALVERSICHERUNGSNUMMER
            Ausgestellt am (Ausweis)     |
            Kundennummer                 | KUNDENNUMMER
            Staatsangehörigkeit          |
            Name, Geburtsdatum           |
            Tag und Uhrzeit              |
            Betrag                       |
            """)
    void dieBeschriftungEntscheidetMit(String beschriftung, @Nullable Formularangabe richtig) {
        assertThat(pruefe("{" + beschriftung + "}")).containsExactly(richtig);
    }

    @Test
    void wasDanebenStehtEntscheidetAuch() {
        assertThat(pruefe("""
                {Anschrift} {PLZ} {Ort}
                {Straße} {Nr.}
                """)).containsExactly(STRASSE, PLZ, ORT, STRASSE, HAUSNUMMER);
        assertThat(pruefe("{Nr.}")).containsExactly((Formularangabe) null);
    }

    /** @return je Feld, was übrig bleibt */
    private static List<@Nullable Formularangabe> pruefe(String text) {
        Messformular formular = Messformular.aus(text);
        Map<Integer, Formularangabe> gut = Feldpruefung.entscheide(
                formular.felder(), formular.text(), Feldpruefung.vermute(formular.felder(), formular.text()));
        return formular.felder().stream().map(feld -> gut.get(feld.nr())).toList();
    }
}
