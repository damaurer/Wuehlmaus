package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument.Wiedergabe;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.testsatz.Vergleich;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Misst die Texterkennung an allen Scans und Fotos des Testsatzes, getrennt nach ihrer Art. Der Bericht
 * liegt danach in {@code target/testsatz/texterkennung.md}, die bewertete Fassung in {@code
 * docs/messungen/texterkennung.md}.
 */
@ExtendWith(MitProgrammen.class)
class TestsatzErkennungTest {

    private static final List<Wiedergabe> ARTEN = List.of(Wiedergabe.SCAN, Wiedergabe.SCAN_SCHLECHT, Wiedergabe.FOTO);

    /**
     * @param woerter wie viele Wörter auf der Seite stehen
     * @param richtige wie viele davon genau so erkannt sind
     */
    private record Seite(Testdokument dokument, int nr, int woerter, int richtige, Erkennung erkannt, long dauer) {

        String bezeichnung() {
            return dokument.name() + ", " + nr;
        }

        double anteil() {
            return (double) richtige / woerter;
        }
    }

    @TempDir
    private static Path ordner;

    private static Map<Wiedergabe, List<Seite>> seiten;

    @BeforeAll
    static void miss() throws IOException {
        Dateileser leser = new Dateileser();
        seiten = new HashMap<>();
        List<Seite> alle = Testsatz.dokumente().parallelStream()
                .filter(dokument -> dokument.wiedergabe() != Wiedergabe.TEXT)
                .flatMap(dokument -> miss(dokument, leser))
                .toList();
        alle.forEach(seite -> seiten.computeIfAbsent(seite.dokument().wiedergabe(), art -> new ArrayList<>())
                .add(seite));
        Path bericht = Path.of("target", "testsatz", "texterkennung.md");
        Files.createDirectories(bericht.getParent());
        Files.writeString(bericht, bericht());
    }

    /** Etwas unter den gemessenen Werten, denn andere Fassungen von Tesseract lesen etwas anders. */
    @ParameterizedTest
    @CsvSource({"SCAN, 0.95, 0.97", "SCAN_SCHLECHT, 0.85, 0.75", "FOTO, 0.95, 0.95"})
    void erkenntGenugWoerterUndFakten(Wiedergabe art, double woerter, double fakten) {
        assertThat(anteilWoerter(seiten.get(art))).isGreaterThan(woerter);
        assertThat((double) gefundeneFakten(seiten.get(art)) / fakten(seiten.get(art)))
                .isGreaterThan(fakten);
    }

    /** Sonst stünden Fundstellen und Ausschnitte bei verdrehten Seiten falsch. */
    @Test
    void jedesWortStehtImTextUndAufDerSeite() {
        assertThat(alle())
                .allSatisfy(seite -> assertThat(seite.erkannt().woerter())
                        .isNotEmpty()
                        .allSatisfy(wort -> {
                            assertThat(seite.erkannt().text().substring(wort.anfang(), wort.ende()))
                                    .isNotBlank()
                                    .doesNotContainAnyWhitespaces();
                            assertThat(wort.links()).isLessThan(wort.rechts());
                            assertThat(wort.oben()).isLessThan(wort.unten());
                        }));
    }

    /** Was schlecht gelesen ist, muss gekennzeichnet sein. Umgekehrt darf auch Gutes dabei sein. */
    @Test
    void schlechtGeleseneSeitenSindGekennzeichnet() {
        assertThat(alle().filter(seite ->
                                seite.anteil() < 0.85 && !seite.erkannt().unsicher())
                        .map(Seite::bezeichnung))
                .isEmpty();
        assertThat(seiten.get(Wiedergabe.SCAN).stream()
                        .filter(seite -> seite.erkannt().unsicher())
                        .map(Seite::bezeichnung))
                .isEmpty();
    }

    private static Stream<Seite> alle() {
        return seiten.values().stream().flatMap(List::stream);
    }

    private static Stream<Seite> miss(Testdokument dokument, Dateileser leser) {
        try {
            Path datei = Testsatz.schreibe(dokument, ordner);
            List<Seite> ergebnis = new ArrayList<>();
            for (String soll : dokument.seiten()) {
                int nr = ergebnis.size() + 1;
                long beginn = System.nanoTime();
                Erkennung erkannt = leser.erkenne(datei, dokument.dateiname(), nr);
                long dauer = System.nanoTime() - beginn;
                Map<String, Integer> erwartet = zaehle(soll);
                Map<String, Integer> gelesen = zaehle(erkannt.text());
                int richtige = erwartet.entrySet().stream()
                        .mapToInt(wort -> Math.min(wort.getValue(), gelesen.getOrDefault(wort.getKey(), 0)))
                        .sum();
                ergebnis.add(new Seite(dokument, nr, summe(erwartet), richtige, erkannt, dauer));
            }
            return ergebnis.stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Ohne Trennpunkte und Striche zwischen den Wörtern, sie bedeuten nichts. */
    private static Map<String, Integer> zaehle(String text) {
        Map<String, Integer> anzahl = new HashMap<>();
        Arrays.stream(text.split("\\s+"))
                .filter(wort -> wort.codePoints().anyMatch(Character::isLetterOrDigit))
                .forEach(wort -> anzahl.merge(wort, 1, Integer::sum));
        return anzahl;
    }

    private static int summe(Map<String, Integer> anzahl) {
        return anzahl.values().stream().mapToInt(Integer::intValue).sum();
    }

    private static double anteilWoerter(List<Seite> seiten) {
        return (double) summe(seiten, Seite::richtige) / summe(seiten, Seite::woerter);
    }

    private static int summe(List<Seite> seiten, ToIntFunction<Seite> wert) {
        return seiten.stream().mapToInt(wert).sum();
    }

    private static Map<Testdokument, String> texte(List<Seite> seiten) {
        Map<Testdokument, String> texte = new HashMap<>();
        seiten.forEach(seite -> texte.merge(seite.dokument(), seite.erkannt().text(), (a, b) -> a + "\n\n" + b));
        return texte;
    }

    private static int fakten(List<Seite> seiten) {
        return texte(seiten).keySet().stream()
                .mapToInt(dokument -> dokument.fakten().size())
                .sum();
    }

    private static int gefundeneFakten(List<Seite> seiten) {
        return (int) texte(seiten).entrySet().stream()
                .flatMap(e ->
                        e.getKey().fakten().values().stream().filter(fakt -> Vergleich.enthaelt(e.getValue(), fakt)))
                .count();
    }

    private static int falscheNummern(List<Seite> seiten) {
        return texte(seiten).entrySet().stream()
                .mapToInt(
                        e -> Vergleich.unbelegt(e.getValue(), e.getKey().text()).size())
                .sum();
    }

    private static String bericht() {
        StringBuilder text =
                new StringBuilder("| | Sauberer Scan | Schlechter Scan | Handyfoto |\n| --- | --- | --- | --- |\n");
        zeile(text, "Seiten", s -> "" + s.size());
        zeile(text, "Richtige Wörter", s -> prozent(anteilWoerter(s)));
        zeile(
                text,
                "Schlechteste Seite",
                s -> prozent(s.stream().mapToDouble(Seite::anteil).min().orElseThrow()));
        zeile(text, "Gefundene Fakten", s -> gefundeneFakten(s) + " von " + fakten(s));
        zeile(text, "Falsch gelesene Nummern, Beträge und Daten", s -> "" + falscheNummern(s));
        zeile(text, "Mittlere Güte", s -> "" + summe(s, seite -> seite.erkannt().guete()) / s.size());
        zeile(
                text,
                "Als unsicher gekennzeichnet",
                s -> s.stream().filter(seite -> seite.erkannt().unsicher()).count() + " von " + s.size());
        text.append("\nKennung des Testsatzes: `").append(Testsatz.kennung()).append("`\n\n");
        text.append(
                "| Seite | Art | Richtige Wörter | Güte | Drehung | Sekunden |\n| --- | --- | --- | --- | --- | --- |\n");
        alle().sorted(Comparator.comparing(Seite::anteil))
                .forEach(seite -> text.append("| %s | %s | %s | %d | %d | %.1f |\n"
                        .formatted(
                                seite.bezeichnung(),
                                seite.dokument().wiedergabe(),
                                prozent(seite.anteil()),
                                seite.erkannt().guete(),
                                seite.erkannt().drehung(),
                                seite.dauer() / 1e9)));
        return text.toString();
    }

    private static void zeile(StringBuilder text, String name, Function<List<Seite>, String> wert) {
        text.append("| ").append(name);
        ARTEN.forEach(art -> text.append(" | ").append(wert.apply(seiten.get(art))));
        text.append(" |\n");
    }

    private static String prozent(double anteil) {
        return String.format(Locale.GERMAN, "%.1f %%", anteil * 100);
    }
}
