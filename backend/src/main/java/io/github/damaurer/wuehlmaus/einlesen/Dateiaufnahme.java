package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.dokumente.DateiGeaendert;
import io.github.damaurer.wuehlmaus.dokumente.Dateibewegungen;
import io.github.damaurer.wuehlmaus.dokumente.Dateibewegungen.Bewegung;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme.NeueDatei;
import io.github.damaurer.wuehlmaus.einlesen.Funde.Fund;
import io.github.damaurer.wuehlmaus.personen.Konten;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.stereotype.Component;

/**
 * Nimmt eine gefundene Datei auf, sobald sie vollständig ist.
 *
 * <p>Ob noch jemand an ihr schreibt, verrät das Dateisystem nicht. Als vollständig gilt sie, wenn
 * Größe und Zeitpunkt seit dem Fund und auch während des Lesens gleich geblieben sind. War das ein
 * Irrtum, fällt die nächste Änderung bei der Durchsicht auf.
 */
@Component
class Dateiaufnahme implements Auftragsart {

    static final String NAME = "datei_aufnehmen";
    static final String FUND = "fund";

    private final Bestandsordner bestand;
    private final Funde funde;
    private final Dokumentaufnahme aufnahme;
    private final Konten konten;
    private final Dateiablage dateiablage;
    private final Dateibewegungen bewegungen;

    Dateiaufnahme(
            Bestandsordner bestand,
            Funde funde,
            Dokumentaufnahme aufnahme,
            Konten konten,
            Dateiablage dateiablage,
            Dateibewegungen bewegungen) {
        this.dateiablage = dateiablage;
        this.bewegungen = bewegungen;
        this.bestand = bestand;
        this.funde = funde;
        this.aufnahme = aufnahme;
        this.konten = konten;
    }

    @Override
    public String name() {
        return NAME;
    }

    /** Auch sehr große Dateien müssen einmal ganz gelesen werden. */
    @Override
    public Duration hoechstdauer() {
        return Duration.ofHours(3);
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException, InterruptedException {
        Optional<Fund> gefunden = funde.finde(UUID.fromString(auftrag.angaben().get(FUND)));
        if (gefunden.isEmpty()) {
            return Abschluss.NICHTS;
        }
        Fund fund = gefunden.get();
        Optional<UUID> verwalter = konten.ersterVerwalter();
        if (verwalter.isEmpty()) {
            return () -> funde.loesche(fund);
        }
        return fund.imEingang() ? ausDemEingang(fund, verwalter.get()) : ausDemBestand(fund, verwalter.get());
    }

    private Abschluss ausDemBestand(Fund fund, UUID verwalter) throws IOException {
        Ablagepfad pfad = fund.datei().pfad();
        Optional<Dateiquelle> quelle = bestand.quelle();
        if (quelle.isEmpty()) {
            return () -> funde.loesche(fund);
        }
        try {
            Eintrag.Datei stand = quelle.get().angaben(pfad);
            if (!stand.equals(fund.datei())) {
                return () -> funde.warteWeiter(fund, stand);
            }
            Pruefsumme summe = quelle.get().pruefsumme(pfad);
            Eintrag.Datei danach = quelle.get().angaben(pfad);
            if (!danach.equals(stand)) {
                return () -> funde.warteWeiter(fund, danach);
            }
            NeueDatei neu = new NeueDatei(
                    fund.quelleId(),
                    stand,
                    null,
                    false,
                    summe,
                    mime(pfad),
                    Dateiname.titel(pfad),
                    fund.altbestand(),
                    verwalter);
            return () -> {
                aufnahme.nimmAuf(neu);
                funde.loesche(fund);
            };
        } catch (NoSuchFileException | AblageNichtErreichbar e) {
            // Ist die Datei oder der ganze Ordner wieder da, findet sie die nächste Durchsicht.
            return () -> funde.loesche(fund);
        }
    }

    /**
     * Die Datei kommt zuerst in den internen Bereich und wird erst dort ein Dokument. Ist sie schon
     * unterwegs, weil ein früherer Versuch abgebrochen ist, geht es genau da weiter.
     */
    private Abschluss ausDemEingang(Fund fund, UUID verwalter) throws IOException, InterruptedException {
        Ablagepfad pfad = fund.datei().pfad();
        try {
            Ablage ablage = dateiablage.ablage();
            Optional<Bewegung> offen = bewegungen.offene(pfad);
            Optional<Bewegung> beendet = offen.isPresent() ? bewegungen.setzeFort(offen.get()) : Optional.empty();
            Bewegung bewegung;
            if (beendet.isPresent()) {
                bewegung = beendet.get();
            } else {
                Eintrag.Datei stand = ablage.angaben(pfad);
                if (!stand.equals(fund.datei())) {
                    return () -> funde.warteWeiter(fund, stand);
                }
                Pruefsumme summe = ablage.pruefsumme(pfad);
                Eintrag.Datei danach = ablage.angaben(pfad);
                if (!danach.equals(stand)) {
                    return () -> funde.warteWeiter(fund, danach);
                }
                bewegung = bewegungen.holeHerein(pfad, summe);
            }
            NeueDatei neu = new NeueDatei(
                    fund.quelleId(),
                    ablage.angaben(bewegung.nach()),
                    pfad,
                    Dateibewegungen.istDuplikat(bewegung),
                    bewegung.pruefsumme(),
                    mime(pfad),
                    Dateiname.titel(pfad),
                    fund.altbestand(),
                    verwalter);
            return () -> {
                bewegungen.schliesseAb(bewegung, aufnahme.nimmAuf(neu));
                funde.loesche(fund);
            };
        } catch (DateiGeaendert e) {
            // Jemand schreibt noch. Die Datei liegt schon im internen Bereich, dort wird sie fertig.
            return () -> {
                bewegungen.erwarte(e.bewegung(), e.jetzt());
                funde.warteWeiter(fund, fund.datei());
            };
        } catch (NoSuchFileException e) {
            return () -> {
                bewegungen.vergiss(pfad);
                funde.loesche(fund);
            };
        } catch (AblageNichtErreichbar e) {
            if (bewegungen.offene(pfad).isPresent()) {
                throw e; // Im Eingang fände sie niemand mehr.
            }
            return () -> funde.loesche(fund);
        }
    }

    /** Vorläufig nach der Endung, in den Inhalt sieht erst das Modul texte. */
    private static String mime(Ablagepfad pfad) {
        return MediaTypeFactory.getMediaType(Dateiname.von(pfad))
                .orElse(MediaType.APPLICATION_OCTET_STREAM)
                .toString();
    }
}
