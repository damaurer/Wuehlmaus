package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.ablage.Quellenordner;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.dokumente.AusgegebeneMappen;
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
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.stereotype.Component;

/**
 * Nimmt eine gefundene Datei auf, sobald sie vollständig ist.
 *
 * <p>Ob noch jemand an ihr schreibt, verrät das Dateisystem nicht. Als vollständig gilt sie, wenn
 * Größe und Zeitpunkt seit dem Fund und auch während des Lesens gleich geblieben sind und ihr nicht das Ende
 * fehlt, siehe {@link Vollstaendigkeit}. War das ein Irrtum, fällt die nächste Änderung bei der Durchsicht auf.
 */
@Component
class Dateiaufnahme implements Auftragsart {

    static final String NAME = "datei_aufnehmen";
    static final String FUND = "fund";

    private final Bestandsordner bestand;
    private final Quellenordner quellen;
    private final Funde funde;
    private final Dokumentaufnahme aufnahme;
    private final AusgegebeneMappen mappen;
    private final Konten konten;
    private final Dateiablage dateiablage;
    private final Dateibewegungen bewegungen;
    private final Duration geduld;

    Dateiaufnahme(
            Bestandsordner bestand,
            Quellenordner quellen,
            Funde funde,
            Dokumentaufnahme aufnahme,
            AusgegebeneMappen mappen,
            Konten konten,
            Dateiablage dateiablage,
            Dateibewegungen bewegungen,
            @Value("${wuehlmaus.bestand.unvollstaendig}") Duration geduld) {
        this.geduld = geduld;
        this.quellen = quellen;
        this.dateiablage = dateiablage;
        this.bewegungen = bewegungen;
        this.bestand = bestand;
        this.funde = funde;
        this.aufnahme = aufnahme;
        this.mappen = mappen;
        this.konten = konten;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.dateiAufnehmen");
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
        UUID person = fund.quelle().person();
        UUID einlieferer = person == null ? verwalter.get() : person;
        if (!fund.quelle().imEingang()) {
            return fund.quelle().aktiv() ? ausDerQuelle(fund, einlieferer) : () -> funde.loesche(fund);
        }
        // Was schon unterwegs ist, fände im Eingang niemand mehr.
        return fund.quelle().aktiv() || bewegungen.offene(fund.datei().pfad()).isPresent()
                ? ausDemEingang(fund, einlieferer)
                : () -> funde.loesche(fund);
    }

    /** Die Datei bleibt, wo sie ist. */
    private Abschluss ausDerQuelle(Fund fund, UUID einlieferer) throws IOException {
        Ablagepfad pfad = fund.datei().pfad();
        Optional<Dateiquelle> quelle = fund.quelle().pfad() == null
                ? bestand.quelle()
                : quellen.quelle(fund.quelle().pfad());
        if (quelle.isEmpty()) {
            return () -> funde.loesche(fund);
        }
        try {
            Eintrag.Datei stand = quelle.get().angaben(pfad);
            if (!stand.equals(fund.datei())) {
                return () -> funde.warteWeiter(fund, stand);
            }
            if (halbfertig(quelle.get(), fund)) {
                return () -> funde.warteWeiter(fund, stand);
            }
            Pruefsumme summe = quelle.get().pruefsumme(pfad);
            Eintrag.Datei danach = quelle.get().angaben(pfad);
            if (!danach.equals(stand)) {
                return () -> funde.warteWeiter(fund, danach);
            }
            NeueDatei neu = neu(fund, stand, null, false, summe, einlieferer);
            return () -> {
                if (!aufnahme.bleibtGeloescht(neu)) {
                    aufnahme.nimmAuf(neu);
                }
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
    private Abschluss ausDemEingang(Fund fund, UUID einlieferer) throws IOException, InterruptedException {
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
                if (halbfertig(ablage, fund)) {
                    return () -> funde.warteWeiter(fund, stand);
                }
                Pruefsumme summe = ablage.pruefsumme(pfad);
                Eintrag.Datei danach = ablage.angaben(pfad);
                if (!danach.equals(stand)) {
                    return () -> funde.warteWeiter(fund, danach);
                }
                if (mappen.enthalten(summe)) {
                    NeueDatei mappe = neu(fund, stand, null, false, summe, einlieferer);
                    return () -> {
                        aufnahme.bleibtGeloescht(mappe);
                        funde.loesche(fund);
                    };
                }
                bewegung = bewegungen.holeHerein(pfad, summe);
            }
            NeueDatei neu = neu(
                    fund,
                    ablage.angaben(bewegung.nach()),
                    pfad,
                    Dateibewegungen.istDuplikat(bewegung),
                    bewegung.pruefsumme(),
                    einlieferer);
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

    private static NeueDatei neu(
            Fund fund,
            Eintrag.Datei stand,
            @Nullable Ablagepfad vorher,
            boolean duplikat,
            Pruefsumme summe,
            UUID einlieferer) {
        Ablagepfad pfad = fund.datei().pfad();
        return new NeueDatei(
                fund.quelle().id(),
                stand,
                vorher,
                duplikat,
                summe,
                mime(pfad),
                Dateiname.titel(pfad),
                fund.altbestand(),
                einlieferer);
    }

    /**
     * Ob ihr das Ende fehlt und es noch kommen kann. Ändert sich lange nichts, ist sie wohl beschädigt und wird so
     * aufgenommen, wie sie ist. Sonst erführe niemand davon.
     */
    private boolean halbfertig(Dateiquelle quelle, Fund fund) throws IOException {
        Instant grenze = Instant.now().minus(geduld);
        boolean langeSo = fund.unveraendertSeit().isBefore(grenze)
                || fund.altbestand() && fund.datei().geaendertAm().isBefore(grenze);
        return !langeSo && Vollstaendigkeit.fehltDasEnde(quelle, fund.datei());
    }

    /** Vorläufig nach der Endung, in den Inhalt sieht erst das Modul texte. */
    private static String mime(Ablagepfad pfad) {
        return MediaTypeFactory.getMediaType(Dateiname.von(pfad))
                .orElse(MediaType.APPLICATION_OCTET_STREAM)
                .toString();
    }
}
