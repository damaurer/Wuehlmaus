package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.texte.Formulardateien;
import io.github.damaurer.wuehlmaus.texte.TextGelesen;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Sieht nach, ob ein Dokument Felder zum Ausfüllen hat. Das geht ohne LLM. Danach kommt {@link Feldzuordnung}. */
@Component
class Formularlesung implements Auftragsart {

    /** Steht auch in V60__formular.sql. */
    static final String NAME = "formular_lesen";

    static final String DOKUMENT = "dokument";

    /** Nach dem Text und den Mustern darin. Steht auch in V60__formular.sql. */
    private static final int VORRANG = 5 * NeuerAuftrag.NORMALER_VORRANG / 2;

    private final Formulardateien dateien;
    private final Formulare formulare;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;

    Formularlesung(Formulardateien dateien, Formulare formulare, Dokumentaufnahme aufnahme, Auftraege auftraege) {
        this.dateien = dateien;
        this.formulare = formulare;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
    }

    @EventListener
    void beiNeuemText(TextGelesen ereignis) {
        UUID dokument = ereignis.dokument();
        // Bei langen Scans kommt das Ereignis mehrmals.
        dateien.moeglich(dokument)
                .ifPresent(fassung -> auftraege.stelleEin(NeuerAuftrag.fuer(NAME)
                        .mitAngaben(Map.of(DOKUMENT, dokument.toString()))
                        .mitVorrang(VORRANG)
                        .fuerAltbestand(aufnahme.altbestand(dokument))
                        .nurEinmal(NAME + ":" + dokument + ":" + fassung)));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.formularLesen");
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException, InterruptedException {
        UUID dokument = UUID.fromString(auftrag.angaben().get(DOKUMENT));
        boolean altbestand = aufnahme.altbestand(dokument);
        NeuerAuftrag spaeter = NeuerAuftrag.fuer(NAME)
                .mitAngaben(auftrag.angaben())
                .mitVorrang(VORRANG)
                .fuerAltbestand(altbestand);
        return dateien.lies(dokument, spaeter, (datei, inhalt) -> () -> {
            formulare.ersetze(dokument, datei, inhalt);
            if (inhalt != null && !inhalt.gesperrt()) {
                auftraege.stelleEin(Feldzuordnung.ab(dokument, datei, 1, altbestand));
            }
        });
    }
}
