package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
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

    Dateiaufnahme(Bestandsordner bestand, Funde funde, Dokumentaufnahme aufnahme, Konten konten) {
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
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException {
        Optional<Fund> gefunden = funde.finde(UUID.fromString(auftrag.angaben().get(FUND)));
        if (gefunden.isEmpty()) {
            return Abschluss.NICHTS;
        }
        Fund fund = gefunden.get();
        Ablagepfad pfad = fund.datei().pfad();
        Optional<Dateiquelle> quelle = bestand.quelle();
        Optional<UUID> verwalter = konten.ersterVerwalter();
        if (quelle.isEmpty() || verwalter.isEmpty()) {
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
                    summe,
                    mime(pfad),
                    Dateiname.titel(pfad),
                    fund.altbestand(),
                    verwalter.get());
            return () -> {
                aufnahme.nimmAuf(neu);
                funde.loesche(fund);
            };
        } catch (NoSuchFileException | AblageNichtErreichbar e) {
            // Ist die Datei oder der ganze Ordner wieder da, findet sie die nächste Durchsicht.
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
