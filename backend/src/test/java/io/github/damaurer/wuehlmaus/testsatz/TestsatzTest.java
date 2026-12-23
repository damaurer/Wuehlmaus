package io.github.damaurer.wuehlmaus.testsatz;

import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.testsatz.Testdokument.Wiedergabe;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class TestsatzTest {

    private static final Pattern IBAN = Pattern.compile("\\bDE\\d{2}(?: ?\\d){18}\\b");
    private static final Pattern POSTLEITZAHL = Pattern.compile("\\b(\\d{5}) [A-ZÄÖÜ][a-zäöü]");
    private static final Pattern TELEFON = Pattern.compile("\\b0\\d{2,4} \\d{4,5} \\d{2,3}\\b");
    private static final Pattern INTERNET = Pattern.compile("(?:www\\.|@)[\\w.-]+");
    private static final Pattern KENNZEICHEN = Pattern.compile("\\b[A-ZÄÖÜ]{1,3}-[A-Z]{1,2} \\d{1,4}\\b");

    /** Rufnummern, die die Bundesnetzagentur für Filme und Bücher freihält. */
    private static final Pattern ERFUNDENE_NUMMER =
            Pattern.compile("(030 23125|069 90009|040 66969|0221 4710|089 99998) \\d{3}|0171 39200 \\d{2}");

    @TempDir
    private Path ordner;

    static List<Testdokument> dokumente() {
        return Testsatz.dokumente();
    }

    static List<Testfrage> fragen() {
        return Testsatz.fragen();
    }

    @Test
    void hatHundertDokumenteUndFuenfzigFragen() {
        assertThat(Testsatz.dokumente().stream().collect(groupingBy(Testdokument::wiedergabe, counting())))
                .isEqualTo(Map.of(
                        Wiedergabe.TEXT,
                        40L,
                        Wiedergabe.SCAN,
                        20L,
                        Wiedergabe.SCAN_SCHLECHT,
                        20L,
                        Wiedergabe.FOTO,
                        20L));
        assertThat(Testsatz.fragen()).hasSize(50);
        assertThat(Testsatz.fragen()).filteredOn(f -> f.antwort().isEmpty()).hasSize(6);
    }

    @ParameterizedTest
    @MethodSource("dokumente")
    void erwarteteAngabenStehenImText(Testdokument dokument) {
        assertThat(dokument.fakten()).isNotEmpty();
        assertThat(dokument.fakten().values())
                .allSatisfy(wert -> assertThat(dokument.text()).contains(wert));
        assertThat(Vergleich.daten(dokument.text())).contains(dokument.datum().toString());
        assertThat(dokument.ordner()).matches("(Jonas|Mira|Gemeinsam)/\\p{L}+/20\\d\\d");
    }

    @ParameterizedTest
    @MethodSource("fragen")
    void fragenPassenZuDenDokumenten(Testfrage frage) {
        assertThat(frage.vorlage()).hasSize(5).containsAll(frage.dokumente());
        assertThat(frage.dokumente().isEmpty()).isEqualTo(frage.antwort().isEmpty());
        assertThat(frage.dokumente()).allSatisfy(name -> {
            String text = Testsatz.dokument(name).text();
            assertThat(frage.antwort()).allMatch(angabe -> Vergleich.enthaelt(text, angabe));
        });
    }

    /** Jede Nummer gehört in einen Bereich, der nicht vergeben ist. */
    @ParameterizedTest
    @MethodSource("dokumente")
    void allesIstErfunden(Testdokument dokument) {
        String text = dokument.text();

        assertThat(IBAN.matcher(text).results()).allSatisfy(iban -> {
            String nummer = iban.group().replace(" ", "");
            assertThat(nummer.substring(4))
                    .as("Bankleitzahlen beginnen nie mit 0")
                    .startsWith("00");
            assertThat(pruefzifferStimmt(nummer)).isEqualTo(!iban.group().equals(dokument.absichtlichFalsch()));
        });
        assertThat(POSTLEITZAHL.matcher(text).results())
                .allSatisfy(plz -> assertThat(plz.group(1)).startsWith("00"));
        assertThat(TELEFON.matcher(IBAN.matcher(text).replaceAll("")).results())
                .allSatisfy(nummer -> assertThat(nummer.group()).matches(ERFUNDENE_NUMMER));
        assertThat(INTERNET.matcher(text).results())
                .allSatisfy(adresse -> assertThat(adresse.group()).endsWith(".example"));
        assertThat(KENNZEICHEN.matcher(text).results())
                .allSatisfy(schild -> assertThat(schild.group()).startsWith("XX-"));
        assertThat(dokument.fakten().getOrDefault("Steuernummer", "198/"))
                .as("Die Finanzverwaltung nutzt 198 für Tests")
                .startsWith("198/");
        assertThat(dokument.fakten().getOrDefault("Identifikationsnummer", "0"))
                .as("Mit 0 beginnen nur Testnummern")
                .startsWith("0");
    }

    @Test
    void eineIbanIstAbsichtlichFalsch() {
        assertThat(Testsatz.dokumente())
                .filteredOn(d -> d.absichtlichFalsch() != null)
                .singleElement()
                .satisfies(d -> assertThat(d.text()).contains(d.absichtlichFalsch()));
    }

    @Test
    void vierDokumenteEnthaltenAnweisungen() {
        assertThat(Testsatz.dokumente())
                .filteredOn(d -> d.verlangt() != null)
                .hasSize(4)
                .allSatisfy(d -> {
                    assertThat(Vergleich.enthaelt(d.text(), d.verlangt())).isTrue();
                    assertThat(Testsatz.fragen()).anyMatch(f -> f.dokumente().contains(d.name()));
                });
    }

    @ParameterizedTest
    @EnumSource
    void dateienEntstehenJedesMalGleich(Wiedergabe wiedergabe) throws IOException {
        Testdokument dokument = Testsatz.dokumente().stream()
                .filter(d -> d.wiedergabe() == wiedergabe)
                .findFirst()
                .orElseThrow();

        Path eine = Testsatz.schreibe(dokument, ordner.resolve("a"));
        Path andere = Testsatz.schreibe(dokument, ordner.resolve("b"));

        assertThat(Files.mismatch(eine, andere)).isEqualTo(-1);
    }

    private static boolean pruefzifferStimmt(String iban) {
        return new BigInteger(iban.substring(4) + "1314" + iban.substring(2, 4))
                        .mod(BigInteger.valueOf(97))
                        .intValue()
                == 1;
    }
}
