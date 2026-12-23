package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.DateiAufgenommen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import io.github.damaurer.wuehlmaus.texte.Lesung.Ergebnis;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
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

    private static final Duration PAUSE_OHNE_ABLAGE = Duration.ofMinutes(10);
    private static final Logger LOG = LoggerFactory.getLogger(Textgewinnung.class);

    private final Originale originale;
    private final Dokumentaufnahme aufnahme;
    private final Leseprozesse leseprozesse;
    private final Texte texte;
    private final Auftraege auftraege;

    Textgewinnung(
            Originale originale,
            Dokumentaufnahme aufnahme,
            Leseprozesse leseprozesse,
            Texte texte,
            Auftraege auftraege) {
        this.originale = originale;
        this.aufnahme = aufnahme;
        this.leseprozesse = leseprozesse;
        this.texte = texte;
        this.auftraege = auftraege;
    }

    @EventListener
    void beiNeuerDatei(DateiAufgenommen ereignis) {
        if (!texte.aktuell(ereignis.dokument())) {
            auftraege.stelleEin(fuer(ereignis.dokument()));
        }
    }

    static NeuerAuftrag fuer(UUID dokument) {
        return NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(DOKUMENT, dokument.toString()))
                .mitVorrang(VORRANG);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException, InterruptedException {
        UUID dokument = UUID.fromString(auftrag.angaben().get(DOKUMENT));
        if (texte.aktuell(dokument)) {
            return Abschluss.NICHTS;
        }
        for (Original original : originale.zu(dokument)) {
            try {
                Lesung lesung = lies(original, auftrag);
                if (lesung.ergebnis() != Ergebnis.GELESEN) {
                    LOG.info("Text von Dokument {} nicht lesbar: {}", dokument, lesung.ergebnis());
                }
                return () -> texte.speichere(dokument, original.pruefsumme(), lesung);
            } catch (AblageNichtErreichbar e) {
                // Kein Fehler dieses Dokuments. Den Hinweis dazu geben Dateiablage und Bestand.
                return () -> auftraege.stelleEin(
                        fuer(dokument).fruehestensAm(Instant.now().plus(PAUSE_OHNE_ABLAGE)));
            } catch (NoSuchFileException e) {
                // Mit diesem Vermerk fällt sie der Durchsicht auf, wenn sie wieder da ist.
                aufnahme.vermisse(original.id());
            }
        }
        return Abschluss.NICHTS;
    }

    private Lesung lies(Original original, Auftrag auftrag) throws IOException, InterruptedException {
        if (original.groesse() > BYTES_HOECHSTENS) {
            return Lesung.ohneText(Ergebnis.ZU_GROSS, null);
        }
        Path kopie = Files.createTempFile("wuehlmaus-text", null);
        try {
            Pruefsumme gelesen;
            try (InputStream inhalt = originale.oeffne(original);
                    OutputStream ziel = Files.newOutputStream(kopie)) {
                gelesen = Pruefsumme.uebertrage(inhalt, ziel);
            }
            if (!gelesen.equals(original.pruefsumme())) {
                // Die Durchsicht bemerkt das auch und nimmt den neuen Inhalt auf.
                throw new IOException("Die Datei hat sich inzwischen geändert");
            }
            return leseprozesse.lies(kopie, name(original.pfad()));
        } catch (Leseprozesse.Abgebrochen e) {
            // Vielleicht war nur das Gerät überlastet. Beim zweiten Mal liegt es an der Datei.
            if (auftrag.versuch() < 2) {
                throw e;
            }
            return Lesung.ohneText(Ergebnis.ABGEBROCHEN, null);
        } finally {
            Files.deleteIfExists(kopie);
        }
    }

    private static String name(Ablagepfad pfad) {
        return pfad.wert().substring(pfad.wert().lastIndexOf('/') + 1);
    }
}
