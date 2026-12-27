package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.damaurer.wuehlmaus.fakten.Rechnungsvergleich.Sichtbar;
import io.github.damaurer.wuehlmaus.fakten.Rechnungsvergleich.Widerspruch;
import io.github.damaurer.wuehlmaus.texte.ERechnung;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import io.github.damaurer.wuehlmaus.texte.Testrechnungen;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Die Daten kommen aus einer öffentlichen Beispielrechnung, die sichtbaren Seiten aus dem Test. */
class RechnungsvergleichTest {

    private static final ERechnung RECHNUNG = Testrechnungen.lies(Testrechnungen.beispiel("xrechnung-ubl-discount.xml"))
            .rechnung();

    private static final String SICHTBAR = """
            Musterlieferant GmbH
            Rechnungsnummer: 2026-000144
            Rechnungsdatum: 09.08.2026
            Rechnungsbetrag 2.179,53 €
            Noch zu zahlen 1.680,00 €
            Zahlbar bis 08.09.2026 auf DE02 1203 0000 0000 2020 51
            """;

    @Test
    void passtAllesGibtEsKeinenWiderspruch() {
        assertThat(vergleiche(SICHTBAR)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Rechnung Nr. 2026 000144 vom 9. August 2026 über EUR 2179.53, offen 1.680,-. Zahlbar in 30 Tagen.",
                "Invoice number 2026-000144, invoice date 2026-08-09, total amount 2,179.53, due 1,680.00",
                "RE 2026-000144 Summe 2 179,53 Rest 1680"
            })
    void andereSchreibweisenSindKeinWiderspruch(String text) {
        assertThat(vergleiche(text)).isEmpty();
    }

    @Test
    void nenntWasAufDerSeiteStattdessenSteht() {
        String text = SICHTBAR.replace("2026-000144", "2026-000199")
                .replace("09.08.2026", "10.08.2026")
                .replace("2.179,53", "2.719,53")
                .replace("08.09.2026", "18.09.2026")
                .replace("DE02 1203 0000 0000 2020 51", "DE89 3704 0044 0532 0130 00");

        List<Widerspruch> ergebnis = vergleiche(text);
        assertThat(ergebnis)
                .extracting(
                        Widerspruch::feld,
                        Widerspruch::inDaten,
                        w -> w.aufSeite().wert())
                .containsExactly(
                        tuple(Feld.RECHNUNGSNUMMER, "2026-000144", "2026-000199"),
                        tuple(Feld.RECHNUNGSDATUM, "09.08.2026", "10.08.2026"),
                        tuple(Feld.RECHNUNGSBETRAG, "2.179,53 EUR", "2.719,53"),
                        tuple(Feld.FAELLIG, "08.09.2026", "18.09.2026"),
                        tuple(Feld.IBAN, "DE02 1203 0000 0000 2020 51", "DE89 3704 0044 0532 0130 00"));
        for (Widerspruch widerspruch : ergebnis) {
            Sichtbar stelle = widerspruch.aufSeite();
            assertThat(stelle.seite()).isEqualTo(1);
            assertThat(text.substring(stelle.anfang(), stelle.ende())).isEqualTo(stelle.wert());
        }
    }

    @Test
    void fehltDerBetragGanzLaesstSichNichtsDagegenstellen() {
        assertThat(vergleiche("Rechnungsnummer 2026-000144, siehe Anlage"))
                .extracting(Widerspruch::feld, Widerspruch::aufSeite)
                .containsExactly(tuple(Feld.RECHNUNGSBETRAG, null), tuple(Feld.ZAHLBETRAG, null));
    }

    /** Ein Teil einer größeren Zahl ist nicht der Betrag. */
    @Test
    void einAehnlicherBetragReichtNicht() {
        assertThat(vergleiche(SICHTBAR.replace("2.179,53", "12.179,53")))
                .extracting(Widerspruch::feld)
                .containsExactly(Feld.RECHNUNGSBETRAG);
        assertThat(vergleiche(SICHTBAR.replace("2.179,53", "2.179,539")))
                .extracting(Widerspruch::feld)
                .containsExactly(Feld.RECHNUNGSBETRAG);
    }

    @Test
    void leereSeitenSagenNichts() {
        assertThat(vergleiche(" \n")).isEmpty();
    }

    @Test
    void auchLangeSeitenSindSchnellVerglichen() {
        long beginn = System.nanoTime();
        for (String teil : List.of(" ", "\n", "1 ", "1.", "Rechnungsnummer ", "zu zahlen", "fällig 1.", "DE02 ")) {
            vergleiche(teil.repeat(1_000_000 / teil.length()));
        }
        assertThat(Duration.ofNanos(System.nanoTime() - beginn)).isLessThan(Duration.ofSeconds(20));
    }

    /** Dieselben Dateien wie in ERechnungLeserTest. */
    @Test
    @EnabledIfEnvironmentVariable(named = "WUEHLMAUS_TEST_ERECHNUNGEN", matches = ".+")
    void oeffentlicheBeispieleWidersprechenSichNicht() throws Exception {
        try (Stream<Path> dateien = Files.walk(Path.of(System.getenv("WUEHLMAUS_TEST_ERECHNUNGEN")))) {
            for (Path pdf :
                    dateien.filter(datei -> datei.toString().endsWith(".pdf")).toList()) {
                Testrechnungen.Gelesen gelesen = Testrechnungen.lies(pdf);
                List<Seite> sichtbare = Stream.iterate(
                                1, nr -> nr < gelesen.rechnung().seite(), nr -> nr + 1)
                        .map(nr -> new Seite(nr, gelesen.seiten().get(nr - 1)))
                        .toList();
                assertThat(Rechnungsvergleich.vergleiche(gelesen.rechnung(), sichtbare))
                        .as(pdf.toString())
                        .isEmpty();
            }
        }
    }

    private static List<Widerspruch> vergleiche(String seite) {
        return Rechnungsvergleich.vergleiche(RECHNUNG, List.of(new Seite(1, seite)));
    }
}
