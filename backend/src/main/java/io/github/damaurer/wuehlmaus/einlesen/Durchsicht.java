package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Archivierung;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme.BekannteDatei;
import io.github.damaurer.wuehlmaus.dokumente.Umsortierungslauf;
import io.github.damaurer.wuehlmaus.personen.Konten;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Sieht den Bestandsordner oder einen Teil davon durch und merkt sich, was neu oder geändert ist.
 *
 * <p>Bricht die Durchsicht ab, beginnt die nächste von vorn und übergeht, was schon gemerkt ist.
 *
 * <p>Einmal in der Nacht prüft sie zusätzlich in der Gegenrichtung, ob alles Bekannte noch da ist.
 */
@Component
class Durchsicht implements Auftragsart {

    static final String NAME = "bestand_durchsehen";

    /** Fehlt beim nächtlichen Abgleich, denn der stellt sich ohne Angaben selbst ein. */
    private static final String ORDNER = "ordner";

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
        boolean nachts = !auftrag.angaben().containsKey(ORDNER);
        // Bis zur Zuordnung sieht ein Dokument nur, wer es eingeliefert hat. Das ist hier der Verwalter.
        if (quelle.isEmpty() || konten.ersterVerwalter().isEmpty()) {
            return nachts ? this::versucheErneut : Abschluss.NICHTS;
        }
        Ablagepfad ordner = new Ablagepfad(auftrag.angaben().getOrDefault(ORDNER, ""));
        UUID quelleId = aufnahme.bestandsquelle();
        Rundgang lauf = new Rundgang(quelle.get(), quelleId, funde);
        try {
            lauf.sieDurch(ordner);
            lauf.speichere();
            if (nachts) {
                sucheVermisste(quelle.get(), quelleId);
            }
        } catch (AblageNichtErreichbar e) {
            // Den Hinweis dazu gibt die Bestandsueberwachung. Was schon gemerkt ist, bleibt.
            return nachts ? this::versucheErneut : Abschluss.NICHTS;
        }
        if (ordner.istWurzel()) {
            nichtLesbar = lauf.nichtLesbar();
        }
        return () -> {
            // Ein leerer Ordner wird oft erst noch gefüllt, dann ist auch das der Altbestand.
            if (ordner.istWurzel() && lauf.gefunden()) {
                aufnahme.vermerkeErfasst(quelleId);
            }
            if (nachts) {
                versucheErneut();
            }
        };
    }

    /** Auch für den Eingang: Was dort oder beim Verschieben gescheitert ist, beginnt nachts von vorn. */
    private void versucheErneut() {
        auftraege.versucheAlleErneut(Dateiaufnahme.NAME);
        auftraege.versucheAlleErneut(Archivierung.NAME);
        auftraege.versucheAlleErneut(Umsortierungslauf.NAME);
    }

    private void sucheVermisste(Dateiquelle quelle, UUID quelleId) throws AblageNichtErreichbar, InterruptedException {
        UUID letzte = new UUID(0, 0);
        List<BekannteDatei> bekannte = aufnahme.vorhandene(quelleId, letzte, Rundgang.SCHUB);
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
            bekannte = aufnahme.vorhandene(quelleId, letzte, Rundgang.SCHUB);
        }
    }
}
