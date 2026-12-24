package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Für Messungen anderer Module: liest ein Testdokument als PDF, Scan oder Foto wie im Betrieb. */
public final class Testlesung {

    /** @param gewinnung wie sie in der Tabelle {@code seite} steht */
    public record Seite(String text, String gewinnung) {}

    private Testlesung() {}

    /** Scans und Fotos brauchen die Programme zur Texterkennung. */
    public static List<Seite> lies(Testdokument dokument, Path ordner) throws IOException {
        Dateileser leser = new Dateileser();
        Path datei = Testsatz.schreibe(dokument, ordner);
        List<Seite> ergebnis = new ArrayList<>();
        for (Lesung.Seite seite : leser.lies(datei, dokument.dateiname()).seiten()) {
            ergebnis.add(
                    seite.gewinnung() == null
                            ? new Seite(
                                    leser.erkenne(datei, dokument.dateiname(), ergebnis.size() + 1)
                                            .text(),
                                    "texterkennung")
                            : new Seite(seite.text(), seite.gewinnung().name().toLowerCase(Locale.ROOT)));
        }
        return ergebnis;
    }
}
