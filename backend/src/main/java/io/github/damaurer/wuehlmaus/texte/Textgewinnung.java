package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.DateiAufgenommen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import io.github.damaurer.wuehlmaus.texte.Lesung.Ergebnis;
import io.github.damaurer.wuehlmaus.texte.Lesung.Seite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Liest den Text eines Dokuments, sobald es da ist oder neuen Inhalt hat.
 *
 * <p>Eine Datei, die sich nicht lesen lässt, ist kein gescheiterter Auftrag, sondern ein Ergebnis: Ein
 * weiterer Versuch brächte dasselbe.
 */
@Component
class Textgewinnung implements Auftragsart {

    static final String NAME = "text_gewinnen";
    static final String DOKUMENT = "dokument";

    /** Darüber liegen Filme und Sicherungen, keine Dokumente. Die Kopie braucht so viel Arbeitsspeicher. */
    static final long BYTES_HOECHSTENS = 200L * 1024 * 1024;

    /** Erst alle Dateien erfassen, das geht schnell, dann ihren Text lesen. */
    private static final int VORRANG = 3 * NeuerAuftrag.NORMALER_VORRANG;

    private static final Logger LOG = LoggerFactory.getLogger(Textgewinnung.class);

    private final Originale originale;
    private final Arbeitskopien arbeitskopien;
    private final Leseprozesse leseprozesse;
    private final Texte texte;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;

    Textgewinnung(
            Originale originale,
            Arbeitskopien arbeitskopien,
            Leseprozesse leseprozesse,
            Texte texte,
            Dokumentaufnahme aufnahme,
            Auftraege auftraege) {
        this.originale = originale;
        this.arbeitskopien = arbeitskopien;
        this.leseprozesse = leseprozesse;
        this.texte = texte;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
    }

    @EventListener
    void beiNeuerDatei(DateiAufgenommen ereignis) {
        if (!texte.aktuell(ereignis.dokument())) {
            auftraege.stelleEin(fuer(ereignis.dokument(), aufnahme.altbestand(ereignis.dokument())));
        }
    }

    static NeuerAuftrag fuer(UUID dokument, boolean altbestand) {
        return NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(DOKUMENT, dokument.toString()))
                .mitVorrang(VORRANG)
                .fuerAltbestand(altbestand);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.textGewinnen");
    }

    @Override
    public boolean machtPlatz() {
        return true;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException, InterruptedException {
        UUID dokument = UUID.fromString(auftrag.angaben().get(DOKUMENT));
        if (texte.aktuell(dokument)) {
            return Abschluss.NICHTS;
        }
        List<Original> dateien = originale.zu(dokument);
        if (dateien.isEmpty()) {
            return Abschluss.NICHTS;
        }
        Pruefsumme inhalt = dateien.getFirst().pruefsumme();
        if (dateien.getFirst().groesse() > BYTES_HOECHSTENS) {
            return () -> speichere(dokument, inhalt, Lesung.ohneText(Ergebnis.ZU_GROSS, null));
        }
        return arbeitskopien.mit(dateien, fuer(dokument, aufnahme.altbestand(dokument)), (kopie, name) -> {
            Lesung lesung = lies(kopie, name, auftrag);
            return () -> speichere(dokument, inhalt, lesung);
        });
    }

    private void speichere(UUID dokument, Pruefsumme inhalt, Lesung lesung) {
        if (lesung.ergebnis() != Ergebnis.GELESEN) {
            LOG.info("Text von Dokument {} nicht lesbar: {}", dokument, lesung.ergebnis());
        }
        texte.speichere(dokument, inhalt, lesung);
        if (lesung.seiten().contains(Seite.BILD)) {
            auftraege.stelleEin(Scanlesung.fuer(dokument, aufnahme.altbestand(dokument)));
        }
    }

    private Lesung lies(Path kopie, String name, Auftrag auftrag) throws IOException, InterruptedException {
        try {
            return leseprozesse.lies(kopie, name);
        } catch (Leseprozesse.Abgebrochen e) {
            // Vielleicht war nur das Gerät überlastet. Beim zweiten Mal liegt es an der Datei.
            if (auftrag.versuch() < 2) {
                throw e;
            }
            return Lesung.ohneText(Ergebnis.ABGEBROCHEN, null);
        }
    }
}
