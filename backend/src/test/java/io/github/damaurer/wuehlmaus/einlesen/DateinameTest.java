package io.github.damaurer.wuehlmaus.einlesen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DateinameTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Steuer/.DS_Store",
                "Steuer/~$Brief.docx",
                "Bilder/Thumbs.db",
                "Bilder/@eaDir",
                "#recycle",
                "Rechnung.pdf.part",
                "Rechnung.pdf.CRDOWNLOAD"
            })
    void uebergehtWasKeinDokumentIst(String pfad) {
        assertThat(Dateiname.uebergehen(new Ablagepfad(pfad))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Steuer/Bescheid 2025.pdf", "ohne Endung", "Teil.partitur", "a.b/Brief~.docx"})
    void nimmtAllesAndere(String pfad) {
        assertThat(Dateiname.uebergehen(new Ablagepfad(pfad))).isFalse();
    }

    @Test
    void derTitelIstDerNameOhneEndung() {
        assertThat(Dateiname.titel(new Ablagepfad("a.b/Bescheid 1.2.2025.pdf"))).isEqualTo("Bescheid 1.2.2025");
        assertThat(Dateiname.titel(new Ablagepfad("a.b/ohne Endung"))).isEqualTo("ohne Endung");
    }
}
