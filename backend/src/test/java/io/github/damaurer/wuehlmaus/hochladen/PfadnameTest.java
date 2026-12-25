package io.github.damaurer.wuehlmaus.hochladen;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PfadnameTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "..",
                "../..",
                "../../a.txt",
                "/etc/a.txt",
                "..\\..\\a.txt",
                "C:\\a.txt",
                "a/..",
                "...",
                "a....pdf",
                "a..",
                "",
                "/",
                "\u0000/.."
            })
    void bleibtImOrdner(String pfad) {
        assertThat(Pfadname.datei(pfad)).isNotBlank().doesNotContain("/", "\\", "..");
    }

    @Test
    void behaeltNamenUndEndung() {
        assertThat(Pfadname.datei("Steuer/Bescheid 2024.pdf")).isEqualTo("Bescheid 2024.pdf");
        assertThat(Pfadname.datei("Rechnung..pdf")).isEqualTo("Rechnung.pdf");
        assertThat(Pfadname.datei("ä".repeat(300) + ".pdf"))
                .hasSizeLessThanOrEqualTo(200)
                .endsWith("ä.pdf");
    }
}
