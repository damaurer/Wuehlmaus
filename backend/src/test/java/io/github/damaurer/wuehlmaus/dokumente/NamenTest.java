package io.github.damaurer.wuehlmaus.dokumente;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Läuft in der Prüfung auch unter Windows und macOS. */
class NamenTest {

    private static final LocalDate TAG = LocalDate.of(2025, 8, 14);

    @Test
    void bestehtAusDatumAbsenderUndTitel() {
        assertThat(Namen.datei(TAG, "Finanzamt Köln", "Steuerbescheid 2024", "pdf", List.of()))
                .isEqualTo("2025-08-14 Finanzamt Köln - Steuerbescheid 2024.pdf");
        assertThat(Namen.datei(null, null, "Notiz", "", List.of())).isEqualTo("Notiz");
        assertThat(Namen.datei(TAG, " ", "???", "jpg", List.of())).isEqualTo("2025-08-14 Dokument.jpg");
    }

    @Test
    void sonderzeichenWerdenErsetztOderEntfallen() {
        assertThat(titel("Rechnung 04/2025: Strom & Gas")).isEqualTo("Rechnung 04-2025 Strom & Gas");
        assertThat(titel("a\\b|c <d> \"e\"\t*f?\u0000 g")).isEqualTo("a-b-c d e f g");
        assertThat(titel("../../etc/passwd")).isEqualTo("etc-passwd");
        assertThat(titel("~$.versteckt. . ")).isEqualTo("versteckt");
        // Dieses Zeichen dreht die Schrift um, aus „gpj.exe“ würde zum Schein „exe.jpg“.
        assertThat(titel("Foto\u202Egpj.exe")).isEqualTo("Fotogpj.exe");
        // Dasselbe Ü, einmal als ein und einmal als zwei Zeichen, wie es macOS liefert
        assertThat(titel(Normalizer.normalize("Übergabe", Normalizer.Form.NFD))).isEqualTo("Übergabe");
        for (String geraet : List.of("con", "NUL", "Com1", "lpt9.txt", "aux .x")) {
            assertThat(titel(geraet)).isEqualTo("_" + geraet);
        }
        assertThat(titel("Contract")).isEqualTo("Contract");
    }

    @Test
    void gleicheNamenBekommenEineNummer() {
        assertThat(Namen.datei(null, null, "Brief", "pdf", List.of("brief.PDF", "Brief (2).pdf", "Brief (4).pdf")))
                .isEqualTo("Brief (3).pdf");
        assertThat(Namen.datei(null, null, "Brief", "pdf", List.of("Brief.jpg")))
                .isEqualTo("Brief.pdf");
        String zerlegt = Normalizer.normalize("Müll.pdf", Normalizer.Form.NFD);
        assertThat(Namen.datei(null, null, "Müll", "pdf", List.of(zerlegt))).isEqualTo("Müll (2).pdf");
    }

    @Test
    void langeNamenBehaltenEndungUndNummer() {
        String lang = "Straßenausbaubeitragsbescheid ".repeat(20);
        String erster = Namen.datei(TAG, lang, lang, "pdf", List.of());
        String zweiter = Namen.datei(TAG, lang, lang, "pdf", List.of(erster));

        assertThat(erster)
                .startsWith("2025-08-14 Straßenausbaubeitragsbescheid - ")
                .endsWith("bescheid.pdf");
        assertThat(zweiter).endsWith("bescheid (2).pdf");
        assertThat(Stream.of(erster, zweiter, titel("ü".repeat(500)), titel("👩‍👩‍👧".repeat(50))))
                .allSatisfy(name -> assertThat(name.getBytes(StandardCharsets.UTF_8))
                        .hasSizeLessThanOrEqualTo(Namen.DATEI_HOECHSTENS));
        assertThat(titel("👩‍👩‍👧".repeat(50))
                        .codePoints()
                        .filter(z -> z == 0xFFFD || Character.getType(z) == Character.SURROGATE))
                .isEmpty();
        assertThat(Namen.ordner(lang, List.of()).length()).isLessThanOrEqualTo(Namen.ORDNER_HOECHSTENS);
    }

    @Test
    void endungKommtNurAusBuchstabenUndZiffern() {
        assertThat(Stream.of("a.PDF", "b.tar.gz", "c", ".pdf", "d.", "e.p?f", "f.sehrlangeendung")
                        .map(Namen::endung))
                .containsExactly("pdf", "gz", "", "", "", "", "");
    }

    @Test
    void derBisherigeNameBleibtUndBekommtNurNotfallsEineNummer() {
        assertThat(Namen.bisheriger("Scan_001 (neu).PDF", List.of())).isEqualTo("Scan_001 (neu).PDF");
        assertThat(Namen.bisheriger("Scan.PDF", List.of("scan.pdf", "Scan (2).PDF")))
                .isEqualTo("Scan (3).PDF");
        assertThat(Namen.bisheriger("ohne Endung", List.of("ohne Endung"))).isEqualTo("ohne Endung (2)");
        assertThat(Namen.bisheriger("ü".repeat(126) + ".pdf", List.of())).endsWith("ü.pdf");
    }

    @Test
    void gleicheNamenErkenntEsWieWindowsUndMacOs() {
        assertThat(Namen.gleich("Müll.pdf", Normalizer.normalize("MÜLL.PDF", Normalizer.Form.NFD)))
                .isTrue();
        assertThat(Namen.gleich("Müll.pdf", "Mull.pdf")).isFalse();
    }

    @Test
    void gehenAufDiesemBetriebssystem(@TempDir Path ordner) throws IOException {
        List<String> namen = new ArrayList<>();
        for (String text : List.of(
                "Rechnung 04/2025: Müll?",
                "RECHNUNG 04/2025 müll",
                "con",
                "NUL.txt",
                "com1",
                "Ende. ",
                "a*b<c>d|e\"f\\g",
                "Straße „Am Zoo“ (Nr. 5) & Söhne 100 % 🐹",
                "ü".repeat(300))) {
            namen.add(Namen.datei(null, null, text, "pdf", namen));
            namen.add(Namen.datei(null, null, text, "", namen));
        }

        for (String name : namen) {
            Files.createFile(ordner.resolve(name));
        }

        try (Stream<Path> da = Files.list(ordner)) {
            assertThat(da.map(d -> Normalizer.normalize(d.getFileName().toString(), Normalizer.Form.NFC)))
                    .containsExactlyInAnyOrderElementsOf(namen);
        }
    }

    private static String titel(String titel) {
        return Namen.datei(null, null, titel, "", List.of());
    }
}
