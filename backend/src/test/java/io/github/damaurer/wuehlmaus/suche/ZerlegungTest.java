package io.github.damaurer.wuehlmaus.suche;

import static io.github.damaurer.wuehlmaus.suche.Zerlegung.UEBERLAPPUNG;
import static io.github.damaurer.wuehlmaus.suche.Zerlegung.ZEICHEN_HOECHSTENS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ZerlegungTest {

    @Test
    void kurzerTextBleibtGanzUndLeererErgibtNichts() {
        assertThat(Zerlegung.zerlege("  Rechnung\n\nNummer 471 \n")).containsExactly("Rechnung\n\nNummer 471");
        assertThat(Zerlegung.zerlege("")).isEmpty();
        assertThat(Zerlegung.zerlege(" \n\u00a0\t")).isEmpty();
        assertThat(Zerlegung.zerlege("a".repeat(ZEICHEN_HOECHSTENS))).hasSize(1);
    }

    @Test
    void trenntAnZeilenUndWiederholtGanzeZeilen() {
        List<String> zeilen = IntStream.range(0, 100)
                .mapToObj(i -> "Zeile " + i + " mit Betrag")
                .toList();

        List<String> abschnitte = Zerlegung.zerlege(String.join("\n", zeilen));

        assertThat(abschnitte)
                .hasSizeGreaterThan(1)
                .allSatisfy(abschnitt -> assertThat(abschnitt.split("\n")).isSubsetOf(zeilen));
        assertThat(abschnitte.get(1).lines().findFirst().orElseThrow())
                .isIn(abschnitte.getFirst().lines().toList());
    }

    @Test
    void trenntLieberAmAbsatzAlsAnDerZeile() {
        String erster = "Zeile\n".repeat(150).strip();

        assertThat(Zerlegung.zerlege(erster + "\n\n" + "Danach\n".repeat(150)))
                .first()
                .isEqualTo(erster);
    }

    /** Nichts geht verloren, kein Abschnitt ist zu lang, und die Überlappung bleibt klein. */
    @ParameterizedTest
    @ValueSource(strings = {"Wort ", "Ein Satz. Noch einer! ", "ohneluecke", "漢字", "😀", "a😀", "Zeile\n", "x\n\n\n"})
    void decktDenGanzenTextAb(String muster) {
        // Die Zahlen machen jede Stelle im Text eindeutig.
        String text = IntStream.range(0, 1000)
                .mapToObj(i -> i % 7 == 0 ? muster + i : muster)
                .collect(Collectors.joining())
                .strip();

        List<String> abschnitte = Zerlegung.zerlege(text);

        int bis = 0;
        int ab = 0;
        for (String abschnitt : abschnitte) {
            assertThat(abschnitt.length()).isBetween(1, ZEICHEN_HOECHSTENS);
            assertThat(Character.isLowSurrogate(abschnitt.charAt(0))).isFalse();
            assertThat(Character.isHighSurrogate(abschnitt.charAt(abschnitt.length() - 1)))
                    .isFalse();
            int stelle = text.indexOf(abschnitt, Math.max(ab, bis - UEBERLAPPUNG - 1));
            assertThat(stelle).isNotNegative();
            assertThat(text.substring(Math.min(bis, stelle), stelle)).isBlank();
            ab = stelle + 1;
            bis = stelle + abschnitt.length();
        }
        assertThat(bis).isEqualTo(text.length());
    }

    @Test
    void millionenLeerzeichenHaltenNichtAuf() {
        String text = "Anfang" + " ".repeat(5_000_000) + "Ende" + "\n".repeat(5_000_000);

        List<String> abschnitte = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> Zerlegung.zerlege(text));

        assertThat(abschnitte.stream().collect(Collectors.joining(" "))).isEqualTo("Anfang Ende");
    }
}
