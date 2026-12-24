package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme.BekannteDatei;
import io.github.damaurer.wuehlmaus.personen.Konten;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Sieht den Bestandsordner oder einen Teil davon durch und merkt sich, was neu oder geändert ist.
 *
 * <p>Gespeichert wird in Schüben, deshalb hängt der Arbeitsspeicher nicht von der Zahl der Dateien ab.
 * Bricht die Durchsicht ab, beginnt die nächste von vorn und übergeht, was schon gemerkt ist.
 *
 * <p>Einmal in der Nacht prüft sie zusätzlich in der Gegenrichtung, ob alles Bekannte noch da ist.
 */
@Component
class Durchsicht implements Auftragsart {

    static final String NAME = "bestand_durchsehen";

    private static final Logger LOG = LoggerFactory.getLogger(Durchsicht.class);

    /** Fehlt beim nächtlichen Abgleich, denn der stellt sich ohne Angaben selbst ein. */
    private static final String ORDNER = "ordner";

    private static final int SCHUB = 500;

    /** PostgreSQL nimmt höchstens rund 2700 Bytes in einen Index auf. */
    private static final int PFAD_HOECHSTENS = 2000;

    private final Bestandsordner bestand;
    private final Funde funde;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;
    private final Konten konten;

    private volatile int nichtLesbar;

    Durchsicht(Bestandsordner bestand, Funde funde, Dokumentaufnahme aufnahme, Auftraege auftraege, Konten konten) {
        this.bestand = bestand;
        this.funde = funde;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
        this.konten = konten;
    }

    static NeuerAuftrag fuer(Ablagepfad ordner) {
        return NeuerAuftrag.fuer(NAME).mitAngaben(Map.of(ORDNER, ordner.wert()));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(LocalTime.of(2, 0));
    }

    /** Ein Durchlauf dauert, so lange er braucht. Die Grenze gibt nur eine hängende Freigabe wieder frei. */
    @Override
    public Duration hoechstdauer() {
        return Duration.ofDays(1);
    }

    /** Ordner, die sich bei der letzten vollständigen Durchsicht nicht lesen ließen, meist mangels Rechten. */
    int nichtLesbar() {
        return nichtLesbar;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws Exception {
        Optional<Dateiquelle> quelle = bestand.quelle();
        // Bis zur Zuordnung sieht ein Dokument nur, wer es eingeliefert hat. Das ist hier der Verwalter.
        if (quelle.isEmpty() || konten.ersterVerwalter().isEmpty()) {
            return Abschluss.NICHTS;
        }
        boolean nachts = !auftrag.angaben().containsKey(ORDNER);
        Ablagepfad ordner = new Ablagepfad(auftrag.angaben().getOrDefault(ORDNER, ""));
        Lauf lauf = new Lauf(quelle.get(), aufnahme.bestandsquelle());
        try {
            lauf.sieDurch(ordner);
            lauf.speichere();
            if (nachts) {
                lauf.sucheVermisste();
            }
        } catch (AblageNichtErreichbar e) {
            // Den Hinweis dazu gibt die Bestandsueberwachung. Was schon gemerkt ist, bleibt.
            return Abschluss.NICHTS;
        }
        if (ordner.istWurzel()) {
            nichtLesbar = lauf.nichtLesbar;
        }
        return () -> {
            // Ein leerer Ordner wird oft erst noch gefüllt, dann ist auch das der Altbestand.
            if (ordner.istWurzel() && lauf.gefunden) {
                aufnahme.vermerkeErfasst(lauf.quelleId);
            }
            if (nachts) {
                auftraege.versucheAlleErneut(Dateiaufnahme.NAME);
            }
        };
    }

    private final class Lauf {

        private final Dateiquelle quelle;
        private final UUID quelleId;
        private final List<Eintrag.Datei> schub = new ArrayList<>(SCHUB);
        private int nichtLesbar;
        private boolean gefunden;

        Lauf(Dateiquelle quelle, UUID quelleId) {
            this.quelle = quelle;
            this.quelleId = quelleId;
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
                    if (Dateiname.uebergehen(eintrag.pfad())) {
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
                LOG.warn("Ein Ordner des Bestands lässt sich nicht lesen", e);
            }
        }

        private void merke(Eintrag.Datei datei) {
            if (datei.groesse() == 0) {
                return; // Noch ohne Inhalt. Kommt er, ändert sich die Größe.
            }
            if (datei.pfad().wert().getBytes(StandardCharsets.UTF_8).length > PFAD_HOECHSTENS) {
                LOG.warn("Eine Datei des Bestands hat einen zu langen Pfad und wird übergangen");
                return;
            }
            gefunden = true;
            schub.add(datei);
            if (schub.size() == SCHUB) {
                speichere();
            }
        }

        void speichere() {
            funde.merke(quelleId, schub);
            schub.clear();
        }

        void sucheVermisste() throws AblageNichtErreichbar, InterruptedException {
            UUID letzte = new UUID(0, 0);
            List<BekannteDatei> bekannte = aufnahme.vorhandene(quelleId, letzte, SCHUB);
            while (!bekannte.isEmpty()) {
                for (BekannteDatei datei : bekannte) {
                    if (Thread.interrupted()) {
                        throw new InterruptedException();
                    }
                    try {
                        quelle.angaben(datei.pfad());
                    } catch (AblageNichtErreichbar e) {
                        throw e;
                    } catch (NoSuchFileException e) {
                        aufnahme.vermisse(datei.id());
                    } catch (IOException e) {
                        // Nicht lesbar heißt nicht, dass sie fehlt.
                    }
                }
                letzte = bekannte.getLast().id();
                bekannte = aufnahme.vorhandene(quelleId, letzte, SCHUB);
            }
        }
    }
}
