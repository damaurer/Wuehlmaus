package io.github.damaurer.wuehlmaus.kontobewegungen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.kontobewegungen.Vorgangszuordnung.Bekannt;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VorgangszuordnungTest {

    private static final String KONTO = "DE89370400440532013000";
    private static final String BANK = "buchungstag|betrag";
    private static final UUID ERSTER = new UUID(0, 1);
    private static final UUID ZWEITER = new UUID(0, 2);
    private static final UUID NEU = new UUID(0, 9);

    @Test
    void dieselbeBuchungBehaeltIhrenVorgang() {
        assertThat(ordne(List.of(umsatz("Bäcker", "Karte 1")), new Bekannt(ERSTER, BANK, umsatz("Bäcker", "Karte  1"))))
                .containsExactly(ERSTER);
    }

    /** Zweimal am selben Tag denselben Fahrschein gekauft. */
    @Test
    void zweiGleicheImSelbenExportSindZweiVorgaenge() {
        Umsatz fahrschein = umsatz("Verkehrsbetriebe", "Fahrschein");
        List<Umsatz> beide = List.of(fahrschein, fahrschein);

        assertThat(ordne(beide, new Bekannt(ERSTER, BANK, fahrschein))).containsExactly(ERSTER, NEU);
        assertThat(ordne(beide, new Bekannt(ERSTER, BANK, fahrschein), new Bekannt(ZWEITER, BANK, fahrschein)))
                .containsExactly(ERSTER, ZWEITER);
    }

    @Test
    void imSelbenFormatHeisstAndererTextAndereBuchung() {
        assertThat(ordne(List.of(umsatz("Kino", "Karte 2")), new Bekannt(ERSTER, BANK, umsatz("Bäcker", "Karte 1"))))
                .containsExactly(NEU);
    }

    /** CAMT und CSV derselben Bank kürzen und benennen verschieden. */
    @Test
    void ausEinemAnderenFormatDarfDerTextAbweichen() {
        Bekannt ausCamt = new Bekannt(ERSTER, "", umsatz("Baeckerei Sonnenschein GmbH", "Kartenzahlung 1"));

        assertThat(ordne(List.of(umsatz("Bäcker", "Karte 1")), ausCamt)).containsExactly(ERSTER);
    }

    @Test
    void werGenauPasstGehtVor() {
        Bekannt eines = new Bekannt(ERSTER, "", umsatz("Kino", "Karte 2"));
        Bekannt anderes = new Bekannt(ZWEITER, "", umsatz("Bäcker", "Karte 1"));

        assertThat(ordne(List.of(umsatz("BÄCKER", "Karte1"), umsatz("Lichtspiele", "Karte 2")), eines, anderes))
                .containsExactly(ZWEITER, ERSTER);
    }

    @Test
    void andererTagKontoOderEmpfaengerkontoIstEinAndererVorgang() {
        Umsatz umsatz = umsatz("Bäcker", "Karte 1");
        for (Umsatz anderer : List.of(
                neu(KONTO, "2026-11-04", "-9.99", ""),
                neu("DE02120300000000202051", "2026-11-03", "-9.99", ""),
                neu(KONTO, "2026-11-03", "9.99", ""))) {
            assertThat(ordne(List.of(umsatz), new Bekannt(ERSTER, "", anderer))).containsExactly(NEU);
        }
        assertThat(ordne(
                        List.of(neu(KONTO, "2026-11-03", "-9.99", "DE1")),
                        new Bekannt(ERSTER, "", neu(KONTO, "2026-11-03", "-9.99", "DE2"))))
                .containsExactly(NEU);
    }

    /** Fehlt das Konto, muss wenigstens der Text gleich sein. */
    @Test
    void ohneKontoZaehltDerText() {
        Bekannt mitKonto = new Bekannt(ERSTER, "", neu(KONTO, "2026-11-03", "-9.99", ""));

        assertThat(ordne(List.of(neu("", "2026-11-03", "-9.99", "")), mitKonto)).containsExactly(ERSTER);
        assertThat(ordne(
                        List.of(new Umsatz(
                                "", LocalDate.of(2026, 11, 3), new BigDecimal("-9.99"), "EUR", "Kino", "", "x", "")),
                        mitKonto))
                .containsExactly(NEU);
    }

    private static List<UUID> ordne(List<Umsatz> umsaetze, Bekannt... bekannte) {
        return Vorgangszuordnung.ordne(umsaetze, BANK, List.of(bekannte), () -> NEU);
    }

    private static Umsatz umsatz(String name, String zweck) {
        return new Umsatz(KONTO, LocalDate.of(2026, 11, 3), new BigDecimal("-9.99"), "EUR", name, "", zweck, "");
    }

    private static Umsatz neu(String konto, String tag, String betrag, String iban) {
        return new Umsatz(konto, LocalDate.parse(tag), new BigDecimal(betrag), "EUR", "Bäcker", iban, "Karte 1", "");
    }
}
