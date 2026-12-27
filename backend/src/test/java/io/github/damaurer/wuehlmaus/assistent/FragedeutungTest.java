package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.assistent.Fragedeutung.Person;
import io.github.damaurer.wuehlmaus.assistent.Fragedeutung.Suchauftrag;
import io.github.damaurer.wuehlmaus.assistent.Fragedeutung.Vorher;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FragedeutungTest {

    private static final UUID ERIKA = new UUID(0, 1);
    private static final UUID ANNA = new UUID(0, 2);
    private static final UUID JONAS = new UUID(0, 3);
    private static final UUID ERNST = new UUID(0, 4);
    private static final UUID ANNA_LENA = new UUID(0, 5);

    private static final Fragedeutung DEUTUNG = new Fragedeutung(
            ERIKA,
            List.of(
                    new Person(ERIKA, "Erika Muster"),
                    new Person(ANNA, "Anna Muster"),
                    new Person(JONAS, "Jonas"),
                    new Person(ERNST, "Ernst Weber"),
                    new Person(ANNA_LENA, "Anna-Lena Weber")),
            2026);

    private static Suchauftrag deute(String frage) {
        return deute(frage, null);
    }

    private static Suchauftrag deute(String frage, @Nullable Vorher vorher) {
        return DEUTUNG.deute(frage, vorher, 500);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Wie lautet meine Steuernummer?",
                "Wie hoch war die Miete?",
                "Ist das ernst gemeint?",
                "Rechnung der Bäckerei Muster",
                "Was ist die Summe von allen Stromrechnungen?",
                "Steht das in allen meinen Verträgen?",
                "Erikas Steuernummer",
                "Wie lautet Bertas Steuernummer?",
                "Was kostet die Annahme eines Pakets?"
            })
    void ohneAusdruecklicheNennungBleibtEsBeiDenEigenen(String frage) {
        assertThat(deute(frage).bei()).containsExactly(ERIKA);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Wie lautet Annas Steuernummer?",
                "wie lautet annas steuernummer",
                "Wie lautet Anna's Steuernummer?",
                "Wie lautet die Steuernummer von Anna?",
                "Ich brauche Annas Steuernummer",
                "Kannst du mir Annas Steuernummer sagen?",
                "Wie viel verdient Anna?",
                "Steuernummer meiner Schwester Anna",
                "Steuernummer von Anna Muster",
                "Alle Dokumente von Anna",
                "ANNA Steuernummer"
            })
    void werGenanntIstBeiDemWirdGesucht(String frage) {
        assertThat(deute(frage).bei()).containsExactly(ANNA);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Jonas Steuernummer", "Jonas' Steuernummer", "jonas steuernummer", "Ich suche Jonas Pass"})
    void einNameAufSBrauchtKeinenApostroph(String frage) {
        assertThat(deute(frage).bei()).containsExactly(JONAS);
    }

    @Test
    void aehnlicheNamenWerdenNichtVerwechselt() {
        assertThat(deute("Anna-Lenas Zeugnis").bei()).containsExactly(ANNA_LENA);
        assertThat(deute("Was schuldet Herr Weber?").bei()).containsExactlyInAnyOrder(ERNST, ANNA_LENA);
        assertThat(deute("Ernst Webers Zeugnis").bei()).containsExactly(ERNST);
        // Zwei Schreibweisen für dasselbe ü
        Fragedeutung umlaut = new Fragedeutung(ERIKA, List.of(new Person(ANNA, "Jürgen")), 2026);
        assertThat(umlaut.deute("Ju\u0308rgens Zeugnis", null, 500).bei()).containsExactly(ANNA);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Vergleiche Annas und mein Gehalt",
                "Wann habe ich Anna das Geld überwiesen?",
                "Mein Mietvertrag mit Anna"
            })
    void beideSindGemeint(String frage) {
        assertThat(deute(frage).bei()).containsExactlyInAnyOrder(ERIKA, ANNA);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Suche bei allen",
                "Zeig die Steuerbescheide von allen",
                "Wie hoch sind die Gehälter von allen Personen?",
                "Steuernummern der ganzen Familie",
                "durchsuche alle Dokumente nach dem Impfpass"
            })
    void vonAllenHeisstVonAllen(String frage) {
        assertThat(deute(frage).bei()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "Stromverbrauch 2022, 2022",
        "Stromverbrauch letztes Jahr, 2025",
        "Stromverbrauch im vorletzten Jahr, 2024",
        "Stromverbrauch dieses Jahr, 2026",
        "Rechnung 2022/4711, ",
        "Vorgang 20221, "
    })
    void dasJahrStehtInDerFrage(String frage, @Nullable Integer jahr) {
        Suchauftrag auftrag = deute(frage);
        assertThat(auftrag.jahre()).isEqualTo(jahr == null ? Set.of() : Set.of(jahr));
        if (jahr != null) {
            assertThat(auftrag.text()).contains(jahr.toString());
        }
    }

    private static final Vorher ANNAS_BESCHEID =
            new Vorher("Wie hoch war Annas Erstattung für 2022?", Set.of(ANNA), "264,00 EUR");

    @Test
    void eineNachfrageBleibtBeiPersonUndThema() {
        assertThat(deute("und vom Jahr davor?", ANNAS_BESCHEID))
                .isEqualTo(
                        new Suchauftrag("Wie hoch war Annas Erstattung für 2021?", Set.of(ANNA), Set.of(2021), true));
        assertThat(deute("Und im Jahr danach?", ANNAS_BESCHEID).jahre()).containsExactly(2023);
        assertThat(deute("Und 2019?", ANNAS_BESCHEID).text()).isEqualTo("Wie hoch war Annas Erstattung für 2019?");
        assertThat(deute("Wann war das?", ANNAS_BESCHEID).bei()).containsExactly(ANNA);

        Suchauftrag mehr = deute("Und wie hoch war die Nachzahlung?", ANNAS_BESCHEID);
        assertThat(mehr.bei()).containsExactly(ANNA);
        assertThat(mehr.text()).contains("Erstattung für 2022").contains("Nachzahlung");
        assertThat(deute("Welche Frist gilt dafür?", ANNAS_BESCHEID).bei()).containsExactly(ANNA);
    }

    @Test
    void eineNachfrageKannDiePersonWechseln() {
        assertThat(deute("und jonas?", ANNAS_BESCHEID))
                .isEqualTo(
                        new Suchauftrag("Wie hoch war Erstattung für 2022? Jonas", Set.of(JONAS), Set.of(2022), true));
        assertThat(deute("Und meine?", ANNAS_BESCHEID))
                .isEqualTo(new Suchauftrag("Wie hoch war Erstattung für 2022?", Set.of(ERIKA), Set.of(2022), true));
        Suchauftrag alle = deute("Suche bei allen", ANNAS_BESCHEID);
        assertThat(alle.bei()).isEmpty();
        assertThat(alle.text()).isEqualTo(ANNAS_BESCHEID.text());
    }

    @Test
    void gesuchtWirdOhneDenNamen() {
        assertThat(DEUTUNG.ohneNamen(deute("Wie hoch ist Annas Miete für die Garage?")))
                .isEqualTo("Wie hoch ist Miete für die Garage?");
        assertThat(DEUTUNG.ohneNamen(deute("Wie hoch ist die Miete von Anna Muster?")))
                .isEqualTo("Wie hoch ist die Miete?");
        assertThat(DEUTUNG.ohneNamen(deute("Wie hoch ist meine Miete?"))).isEqualTo("Wie hoch ist meine Miete?");
        assertThat(DEUTUNG.ohneNamen(deute("Anna?"))).isEqualTo("Anna?");
        // Bei allen gesucht, ist der Name der einzige Hinweis auf die Person.
        assertThat(DEUTUNG.ohneNamen(deute("Suche bei allen", ANNAS_BESCHEID))).contains("Annas");
    }

    @Test
    void eineNeueFrageGiltWiederFuerDieEigenen() {
        assertThat(deute("Wie hoch ist die Miete?", ANNAS_BESCHEID))
                .isEqualTo(new Suchauftrag("Wie hoch ist die Miete?", Set.of(ERIKA), Set.of(), false));
        assertThat(deute("Und wie lautet meine IBAN?", ANNAS_BESCHEID).text()).isEqualTo("Und wie lautet meine IBAN?");
    }

    @Test
    void dasJahrKannAuchInDerAntwortStehen() {
        Vorher vorher = new Vorher("Wie hoch war meine Erstattung?", Set.of(ERIKA), "Für 2024 waren es 405 EUR.");
        assertThat(deute("Und im Jahr davor?", vorher).text()).isEqualTo("Wie hoch war meine Erstattung? 2023");
        Vorher unklar = new Vorher("Wie hoch war meine Erstattung?", Set.of(ERIKA), "2024 und 2023 je 405 EUR.");
        assertThat(deute("Und im Jahr davor?", unklar).jahre()).isEmpty();
    }

    @Test
    void auchLangeGespraecheBleibenKurzGenug() {
        Vorher vorher = new Vorher("Wort ".repeat(99).strip(), Set.of(ERIKA), "");
        String frage = "Und wie hoch war die Nachzahlung?";
        assertThat(deute(frage, vorher).text()).endsWith(frage).hasSizeLessThanOrEqualTo(500);
        assertThat(deute("x".repeat(4000)).text()).hasSize(500);
    }
}
