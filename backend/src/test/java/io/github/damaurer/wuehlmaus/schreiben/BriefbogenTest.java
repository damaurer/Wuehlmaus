package io.github.damaurer.wuehlmaus.schreiben;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.schreiben.Briefbogen.Brief;
import io.github.damaurer.wuehlmaus.texte.Testunterschrift;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class BriefbogenTest {

    @Test
    void setztAllesAufEineSeite() throws IOException {
        byte[] pdf = Briefbogen.pdf(brief("Guten Tag 😀,\n\nbis bald.", null));
        assertThat(text(pdf))
                .containsSubsequence(
                        "Mira Beispiel",
                        "Ahornweg 7",
                        "Stadtwerke",
                        "Energieweg 1",
                        "26.12.2026",
                        "Kündigung: Strom",
                        "Vertragsnummer: S-1",
                        "Guten Tag ?,",
                        "bis bald.",
                        "Mira Beispiel")
                .doesNotContain("Seite 1");
        assertThat(Testunterschrift.in(pdf)).isEmpty();
        assertThat(ImageIO.read(new ByteArrayInputStream(Briefbogen.bild(pdf, 1, 50))))
                .satisfies(bild -> assertThat(bild.getHeight()).isBetween(580, 590));
    }

    @Test
    void langesGehtAufWeitereSeitenUndDieUnterschriftBleibtBeimNamen() throws IOException {
        byte[] pdf =
                Briefbogen.pdf(brief("Ein Satz mit einigen Wörtern. ".repeat(300), Testunterschrift.png(600, 240)));
        int seiten = Briefbogen.seiten(pdf);
        assertThat(seiten).isGreaterThan(1);
        assertThat(text(pdf)).contains("Seite 1 von " + seiten, "Seite " + seiten + " von " + seiten);
        assertThat(Testunterschrift.in(pdf)).hasSize(1);
    }

    private static Brief brief(String text, byte @Nullable [] unterschrift) {
        return new Brief(
                List.of("Mira Beispiel", "Ahornweg 7", "54321 Ahausen"),
                List.of("Stadtwerke", "Energieweg 1", "12345 Musterstadt"),
                "26.12.2026",
                "Kündigung: Strom",
                List.of("Vertragsnummer: S-1"),
                text,
                "Mira Beispiel",
                unterschrift);
    }

    private static String text(byte[] pdf) throws IOException {
        try (var dokument = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(dokument);
        }
    }
}
