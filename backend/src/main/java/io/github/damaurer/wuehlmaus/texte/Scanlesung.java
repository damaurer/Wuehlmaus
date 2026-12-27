package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Erkennt den Text auf Seiten, die nur ein Bild sind. {@link Textgewinnung} stellt den Auftrag ein, wenn
 * ein Dokument solche Seiten hat.
 *
 * <p>Eine Seite dauert Sekunden, ein Ordner mit Hunderten also zu lange für einen Auftrag. Deshalb
 * speichert er nach einigen Minuten, was er hat, und stellt den Rest als neuen Auftrag ein.
 */
@Component
class Scanlesung implements Auftragsart {

    static final String NAME = "text_erkennen";

    /** Erst von allen Dokumenten den Text lesen, der schon da ist. */
    private static final int VORRANG = 4 * NeuerAuftrag.NORMALER_VORRANG;

    /** Danach beginnt keine neue Seite. Die letzte darf dann noch so lange dauern wie jede Datei. */
    private static final Duration AM_STUECK = Duration.ofMinutes(3);

    private final Originale originale;
    private final Arbeitskopien arbeitskopien;
    private final Leseprozesse leseprozesse;
    private final Texte texte;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;

    Scanlesung(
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

    static NeuerAuftrag fuer(UUID dokument, boolean altbestand) {
        return NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(Textgewinnung.DOKUMENT, dokument.toString()))
                .mitVorrang(VORRANG)
                .fuerAltbestand(altbestand);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.textErkennen");
    }

    @Override
    public boolean machtPlatz() {
        return true;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException, InterruptedException {
        UUID dokument = UUID.fromString(auftrag.angaben().get(Textgewinnung.DOKUMENT));
        List<Integer> offen = texte.wartendeSeiten(dokument);
        // Mit neuem Inhalt kommt nach dem Lesen auch ein neuer Auftrag.
        if (offen.isEmpty() || !texte.aktuell(dokument)) {
            return Abschluss.NICHTS;
        }
        if (!Tesseract.vorhanden()) {
            // Im Image ist beides immer da. Ohne diese Prüfung gälten alle Seiten als unlesbar.
            throw new IOException("Tesseract oder sein deutsches Sprachpaket fehlt");
        }
        List<Original> dateien = originale.zu(dokument);
        NeuerAuftrag rest = fuer(dokument, aufnahme.altbestand(dokument));
        return arbeitskopien.mit(dateien, rest, (kopie, name) -> {
            Map<Integer, Erkennung> erkannt = erkenne(kopie, name, offen, auftrag.versuch() > 1);
            return () -> {
                texte.speichereErkannte(dokument, dateien.getFirst().pruefsumme(), erkannt);
                if (erkannt.size() < offen.size()) {
                    auftraege.stelleEin(rest);
                }
            };
        });
    }

    /** @param wiederholt dann liegt ein Abbruch an der Seite und nicht am überlasteten Gerät */
    private Map<Integer, Erkennung> erkenne(Path kopie, String name, List<Integer> seiten, boolean wiederholt)
            throws IOException, InterruptedException {
        long beginn = System.nanoTime();
        Map<Integer, Erkennung> erkannt = new TreeMap<>();
        for (int nr : seiten) {
            if (System.nanoTime() - beginn > AM_STUECK.toNanos()) {
                break;
            }
            try {
                erkannt.put(nr, leseprozesse.erkenne(kopie, name, nr));
            } catch (Leseprozesse.Abgebrochen e) {
                if (!erkannt.isEmpty()) {
                    break; // Mit dieser Seite beginnt der nächste Auftrag.
                }
                if (!wiederholt) {
                    throw e;
                }
                erkannt.put(nr, Erkennung.UNLESBAR);
            } catch (InterruptedException e) {
                // Meist fragt gerade jemand etwas im Chat. Fertige Seiten sollen nicht noch einmal rechnen.
                if (erkannt.isEmpty()) {
                    throw e;
                }
                break;
            }
        }
        return erkannt;
    }
}
