package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Quellenordner;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.personen.Konten;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Überwacht einen einzelnen eingehängten Ordner in einem eigenen Thread. Antwortet eine Freigabe nicht mehr, hält
 * das deshalb keine andere Quelle auf.
 */
final class Ordnerwaechter {

    private static final Logger LOG = LoggerFactory.getLogger(Ordnerwaechter.class);

    private static final Duration GEDULD = Duration.ofSeconds(10);
    private static final Duration ABGLEICH = Duration.ofDays(1);

    /**
     * @param takt so oft wird nachgesehen, ob der Ordner da ist und sich etwas gemeldet hat
     * @param abstand so oft wird er ganz durchgesehen
     */
    record Umgebung(
            Quellenordner quellen,
            Quellenverzeichnis verzeichnis,
            Funde funde,
            Dokumentaufnahme aufnahme,
            Konten konten,
            Duration takt,
            Duration abstand) {}

    private final Umgebung umgebung;
    private final UUID id;
    private final Ablagepfad pfad;
    private final Thread thread;

    private final Ordnermeldungen meldungen = new Ordnermeldungen();
    private @Nullable Long letzteDurchsicht;
    private @Nullable Long letzterAbgleich;

    private volatile boolean beendet;
    private volatile @Nullable Text problem;

    /** Was bei der letzten ganzen Durchsicht auffiel. */
    private volatile @Nullable Text auffaellig;

    private volatile long pruefungSeit;
    private volatile boolean prueftGerade;

    Ordnerwaechter(Umgebung umgebung, UUID id, Ablagepfad pfad) {
        this.umgebung = umgebung;
        this.id = id;
        this.pfad = pfad;
        this.thread = Thread.ofPlatform().daemon().name("quelle-" + id).unstarted(this::laufe);
    }

    void beginne() {
        thread.start();
    }

    /** Wartet nicht: Hängt der Zugriff auf die Freigabe, lässt er sich auch nicht unterbrechen. */
    void beende() {
        beendet = true;
        thread.interrupt();
    }

    /** Antwortet sofort. */
    Optional<Text> problem() {
        if (prueftGerade && System.nanoTime() - pruefungSeit > GEDULD.toNanos()) {
            return Optional.of(Text.von("quellen.problem.antwortetNicht"));
        }
        return Optional.ofNullable(problem).or(() -> Optional.ofNullable(auffaellig));
    }

    private void laufe() {
        try {
            while (!beendet) {
                try {
                    sieNach();
                } catch (RuntimeException e) {
                    // Meist ist die Datenbank kurz weg.
                    LOG.error("Ein überwachter Ordner ließ sich nicht prüfen", e);
                }
                Thread.sleep(umgebung.takt());
            }
        } catch (InterruptedException e) {
            // Die Quelle ist abgeschaltet, oder die Anwendung endet.
        } finally {
            meldungen.beende();
        }
    }

    private void sieNach() throws InterruptedException {
        pruefungSeit = System.nanoTime();
        prueftGerade = true;
        try {
            Text neu = umgebung.quellen().sucheProblem(pfad).orElse(null);
            if (neu != null && problem == null) {
                LOG.warn("Ein überwachter Ordner ist nicht zu lesen, Näheres steht unter „Quellen“");
            }
            problem = neu;
        } finally {
            prueftGerade = false;
        }
        if (problem != null) {
            // Danach ist womöglich etwas anderes eingehängt, von dem die alte Beobachtung nichts erfährt.
            meldungen.beende();
            letzteDurchsicht = null;
            return;
        }
        Dateiquelle quelle = umgebung.quellen().quelle(pfad).orElseThrow();
        meldungen.beobachte(quelle);
        Zugriff.alsDienst(() -> {
            // Bis zur Zuordnung sieht ein Dokument nur, wer es eingeliefert hat.
            if (umgebung.konten().ersterVerwalter().isPresent()) {
                try {
                    sieDurch(quelle);
                    umgebung.verzeichnis().vermerkeNachgesehen(id);
                } catch (AblageNichtErreichbar e) {
                    letzteDurchsicht = null; // Beim nächsten Mal steht fest, woran es liegt.
                }
            }
            return null;
        });
    }

    private void sieDurch(Dateiquelle quelle) throws AblageNichtErreichbar, InterruptedException {
        if (!faellig(letzteDurchsicht, umgebung.abstand())) {
            Rundgang teil = new Rundgang(quelle, id, umgebung.funde());
            for (Ablagepfad ordner : meldungen.hole()) {
                teil.sieDurch(ordner);
            }
            teil.speichere();
            return;
        }
        meldungen.hole();
        Rundgang lauf = new Rundgang(quelle, id, umgebung.funde());
        lauf.sieDurch(Ablagepfad.WURZEL);
        lauf.speichere();
        // Anders als im Bestand auch, wenn er leer war: In den Ordner eines Scanners kommt erst später etwas.
        umgebung.aufnahme().vermerkeErfasst(id);
        letzteDurchsicht = System.nanoTime();
        if (!lauf.gefunden() && Abgleich.kenntDateien(umgebung.aufnahme(), id)) {
            // Meist fehlt die Freigabe dahinter. Dann ist nichts gelöscht.
            auffaellig = Text.von("quellen.problem.leer");
            return;
        }
        auffaellig = lauf.nichtLesbar() == 0
                ? null
                : Text.von("quellen.problem.unterordnerNichtLesbar", "anzahl", lauf.nichtLesbar());
        if (faellig(letzterAbgleich, ABGLEICH)) {
            Abgleich.sucheVermisste(umgebung.aufnahme(), quelle, id);
            letzterAbgleich = System.nanoTime();
        }
    }

    private static boolean faellig(@Nullable Long zuletzt, Duration abstand) {
        return zuletzt == null || System.nanoTime() - zuletzt > abstand.toNanos();
    }
}
