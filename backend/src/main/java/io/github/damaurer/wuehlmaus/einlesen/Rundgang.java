package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Geht einmal durch einen Ordner samt Unterordnern und merkt sich, was neu oder geändert ist.
 *
 * <p>Gespeichert wird in Schüben, deshalb hängt der Arbeitsspeicher nicht von der Zahl der Dateien ab.
 */
final class Rundgang {

    static final int SCHUB = 500;

    /** PostgreSQL nimmt höchstens rund 2700 Bytes in einen Index auf. */
    private static final int PFAD_HOECHSTENS = 2000;

    private static final Logger LOG = LoggerFactory.getLogger(Rundgang.class);

    private final Dateiquelle quelle;
    private final UUID quelleId;
    private final Funde funde;
    private final Set<Ablagepfad> ausser;
    private final List<Eintrag.Datei> schub = new ArrayList<>(SCHUB);
    private int nichtLesbar;
    private boolean gefunden;

    Rundgang(Dateiquelle quelle, UUID quelleId, Funde funde) {
        this(quelle, quelleId, funde, Set.of());
    }

    /** @param ausser Ordner, um die sich jemand anderes kümmert */
    Rundgang(Dateiquelle quelle, UUID quelleId, Funde funde, Set<Ablagepfad> ausser) {
        this.ausser = ausser;
        this.quelle = quelle;
        this.quelleId = quelleId;
        this.funde = funde;
    }

    /** Ordner, die sich nicht lesen ließen, meist mangels Rechten. */
    int nichtLesbar() {
        return nichtLesbar;
    }

    boolean gefunden() {
        return gefunden;
    }

    /** Hält je Ebene nur eine offene Auflistung, nie eine Liste aller Dateien oder Ordner. */
    void sieDurch(Ablagepfad ordner) throws AblageNichtErreichbar, InterruptedException {
        try (Stream<Eintrag> inhalt = quelle.listeAuf(ordner)) {
            Iterator<Eintrag> eintraege = inhalt.iterator();
            while (eintraege.hasNext()) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                Eintrag eintrag = eintraege.next();
                if (Dateiname.uebergehen(eintrag.pfad()) || ausser.contains(eintrag.pfad())) {
                    continue;
                }
                switch (eintrag) {
                    case Eintrag.Ordner unterordner -> sieDurch(unterordner.pfad());
                    case Eintrag.Datei datei -> merke(datei);
                }
            }
        } catch (AblageNichtErreichbar e) {
            throw e;
        } catch (NoSuchFileException e) {
            // Inzwischen gelöscht oder verschoben.
        } catch (IOException | UncheckedIOException e) {
            // Ein einzelner Ordner hält die übrigen nicht auf.
            nichtLesbar++;
            LOG.warn("Ein Ordner lässt sich nicht lesen", e);
        }
    }

    private void merke(Eintrag.Datei datei) {
        if (datei.groesse() == 0) {
            return; // Noch ohne Inhalt. Kommt er, ändert sich die Größe.
        }
        if (datei.pfad().wert().getBytes(StandardCharsets.UTF_8).length > PFAD_HOECHSTENS) {
            LOG.warn("Eine Datei hat einen zu langen Pfad und wird übergangen");
            return;
        }
        gefunden = true;
        schub.add(datei);
        if (schub.size() == SCHUB) {
            speichere();
        }
    }

    /** Am Ende aufzurufen, für den letzten Schub. */
    void speichere() {
        funde.merke(quelleId, schub);
        schub.clear();
    }
}
