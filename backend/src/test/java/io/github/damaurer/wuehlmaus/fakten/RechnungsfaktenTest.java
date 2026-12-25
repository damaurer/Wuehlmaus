package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.damaurer.wuehlmaus.einordnung.Haushalt;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import io.github.damaurer.wuehlmaus.fakten.Fakt.Zugehoerigkeit;
import io.github.damaurer.wuehlmaus.fakten.Pruefung.Ergebnis;
import io.github.damaurer.wuehlmaus.texte.ERechnung;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Angabe;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class RechnungsfaktenTest {

    private static final Person MIRA = new Person(UUID.randomUUID(), "Mira Beispiel");
    private static final Person JONAS = new Person(UUID.randomUUID(), "Jonas Beispiel");
    private static final String IBAN = "DE02 1203 0000 0000 2020 51";

    @Test
    void dieNummernDesAusstellersSindFremd() {
        assertThat(wem("Stadtwerke GmbH", "Mira Beispiel", Feld.IBAN)).isEqualTo(new Zugehoerigkeit(true, null));
    }

    @Test
    void dasBelasteteKontoGehoertDemEmpfaenger() {
        assertThat(wem("Stadtwerke GmbH", "Mira Beispiel", Feld.IBAN_ABBUCHUNG))
                .isEqualTo(new Zugehoerigkeit(false, MIRA.id()));
        assertThat(wem("Stadtwerke GmbH", "Mira und Jonas Beispiel", Feld.IBAN_ABBUCHUNG))
                .as("Es könnte jedem von beiden gehören")
                .isNull();
        assertThat(wem("Stadtwerke GmbH", "Unbekannt", Feld.IBAN_ABBUCHUNG)).isNull();
    }

    /** Firmen tragen oft die Namen von Leuten, die nichts mit ihnen zu tun haben. */
    @Test
    void ausstellerIstNurWerMitGanzemNamenDasteht() {
        assertThat(wem("Mira Beispiel Design", "Kunde AG", Feld.IBAN)).isEqualTo(new Zugehoerigkeit(false, MIRA.id()));
        assertThat(wem("Blumen Mira", "Jonas Beispiel", Feld.IBAN)).isNull();
    }

    @Test
    void beiEinerGutschriftIstNichtsFaellig() {
        assertThat(aus(false, "A", "B").fakten()).extracting(Fakt::art).contains(Faktart.FRIST);
        assertThat(aus(true, "A", "B").fakten())
                .extracting(Fakt::art, Fakt::bezeichnung)
                .contains(tuple(Faktart.BETRAG, "Gutschriftsbetrag"), tuple(Faktart.DATUM, "Zahlbar bis"))
                .doesNotContain(tuple(Faktart.FRIST, "Zahlbar bis"));
    }

    private static @Nullable Zugehoerigkeit wem(String aussteller, String empfaenger, Feld feld) {
        Ergebnis ergebnis = aus(false, aussteller, empfaenger);
        int stelle = feld == Feld.IBAN ? 0 : 1;
        return ergebnis.zugehoerigkeit()
                .get(ergebnis.fakten().stream()
                        .filter(fakt -> fakt.art() == Faktart.IBAN)
                        .toList()
                        .get(stelle));
    }

    private static Ergebnis aus(boolean gutschrift, String aussteller, String empfaenger) {
        ERechnung rechnung = new ERechnung(
                1,
                "XRechnung",
                gutschrift,
                List.of(
                        new Angabe(Feld.AUSSTELLER, aussteller, aussteller, 0, 1),
                        new Angabe(Feld.EMPFAENGER, empfaenger, empfaenger, 1, 2),
                        new Angabe(Feld.ZAHLBETRAG, "95,00 EUR", "95.00", 2, 11),
                        new Angabe(Feld.FAELLIG, "08.09.2026", "2026-09-08", 12, 22),
                        new Angabe(Feld.IBAN, IBAN, IBAN, 23, 50),
                        new Angabe(
                                Feld.IBAN_ABBUCHUNG, "DE89 3704 0044 0532 0130 00", "DE89370400440532013000", 51, 78)));
        return Rechnungsfakten.aus(rechnung, new Haushalt(List.of(MIRA, JONAS)));
    }
}
