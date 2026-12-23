package io.github.damaurer.wuehlmaus.ablage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AblagepfadTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/",
                "/etc/passwd",
                "..",
                "../a",
                "a/../b",
                "a/..",
                ".",
                "a/./b",
                "a//b",
                "a/",
                "a\0b",
                ".wuehlmaus-ablage",
                "a/.wuehlmaus-1.teil"
            })
    void fuehrtNieAusDerAblageHinausOderZuEigenenDateien(String wert) {
        assertThatIllegalArgumentException().isThrownBy(() -> new Ablagepfad(wert));
    }

    @Test
    void setztSichAusNamenZusammen() {
        assertThat(Ablagepfad.WURZEL.mit("Steuer").mit("..2026.pdf")).isEqualTo(new Ablagepfad("Steuer/..2026.pdf"));
        assertThatIllegalArgumentException().isThrownBy(() -> Ablagepfad.WURZEL.mit("a/b"));
    }
}
