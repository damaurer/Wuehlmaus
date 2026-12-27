package io.github.damaurer.wuehlmaus.vergleiche;

import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Takt;
import io.github.damaurer.wuehlmaus.vergleiche.Abrechnungsabfrage.Textseite;
import io.github.damaurer.wuehlmaus.vergleiche.Abrechnungskopf.Zeitraum;
import io.github.damaurer.wuehlmaus.vergleiche.Preiserhoehungen.Erkannt;
import io.github.damaurer.wuehlmaus.vergleiche.Vorgaengersuche.Abrechnung;
import io.github.damaurer.wuehlmaus.vergleiche.Vorgaengersuche.Paar;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Stellt Abrechnungen und Bescheide ihrem Vorgänger gegenüber und nennt Verträge, die teurer geworden sind. Gespeichert
 * ist davon nichts: Die App rechnet es jedes Mal aus den Dokumenten, die die Person sehen darf.
 */
@Component
public class Vergleiche {

    /** Was länger zurückliegt, vergleicht kaum jemand mehr mit heute. */
    private static final int MONATE_ZURUECK = 30;

    /** So viel früher kann der Vorgänger einer Abrechnung geschrieben sein, die noch in der Liste steht. */
    private static final int JAHRE_FUER_VORGAENGER = 5;

    /** Nur was so neu ist, meldet die App: Manche Abrechnung kommt erst ein Jahr nach ihrem Zeitraum. Wer alte Ordner einliest, will nicht jede Abweichung von damals sehen. */
    private static final int MONATE_FUER_MELDUNG = 15;

    /** @param bis einschließlich */
    public record Vergleichszeitraum(LocalDate von, LocalDate bis, int tage) {}

    /**
     * Wo ein Wert steht.
     *
     * @param dokument Nummer
     * @param seite fehlt bei Buchungen, sie haben keine Stelle im Text
     * @param anfang im Text der Seite, bis {@code ende}
     */
    public record Vergleichsstelle(long dokument, @Nullable Integer seite, int anfang, int ende, BigDecimal wert) {}

    /**
     * Ein Wert, der in beiden Dokumenten steht.
     *
     * @param name wie er im neueren heißt
     * @param einheit {@code EUR}, {@code kWh}, {@code MWh}, {@code m³} oder {@code l}
     * @param prozent so viel mehr oder weniger als vorher. Bei verschieden langen Zeiträumen auf den Tag gerechnet. Fehlt,
     *     wenn sich keine Prozente angeben lassen
     * @param hauptwert was alles zusammen kostet, höchstens einer
     */
    public record Vergleichswert(
            String name,
            String einheit,
            Vergleichsstelle jetzt,
            Vergleichsstelle vorher,
            @Nullable Integer prozent,
            boolean hauptwert,
            boolean auffaellig) {}

    /**
     * @param verschiedenLang die Zeiträume sind es, die Beträge lassen sich deshalb nicht einfach vergleichen
     * @param werte wie sie im neueren Dokument aufeinanderfolgen
     * @param abgelesen mindestens eines der Dokumente ist ein Bild, dabei können Fehler entstehen
     * @param auffaellig mindestens ein Wert ist es
     */
    public record Abrechnungsvergleich(
            Dokument dokument,
            Dokument vorgaenger,
            Vergleichszeitraum zeitraum,
            Vergleichszeitraum zeitraumVorher,
            boolean verschiedenLang,
            List<Vergleichswert> werte,
            boolean abgelesen,
            boolean auffaellig) {

        /** Woran man die Abweichung am besten sieht: was auffällt, sonst was alles zusammen kostet. */
        public Optional<Vergleichswert> wichtigster() {
            return Gegenueberstellung.auffaelligster(werte)
                    .or(() -> werte.stream().filter(Vergleichswert::hauptwert).findFirst());
        }
    }

    public enum Preisquelle {
        SCHREIBEN,
        /** Abbuchungen aus Exporten der Bank */
        BUCHUNGEN
    }

    /**
     * Ein laufender Vertrag kostet mehr als vorher.
     *
     * @param dokument an ihm hängt der Vertrag
     * @param seit Datum des Schreibens oder Tag der ersten höheren Abbuchung
     * @param takt fehlt, wenn das Schreiben ihn nicht nennt
     * @param kuendbarBis so lange lässt sich der Vertrag laut Schreiben kündigen. Fehlt, wenn es nichts dazu sagt
     * @param abgelesen mindestens ein Preis stammt von einem Bild
     */
    public record Preiserhoehung(
            Dokument dokument,
            String name,
            Preisquelle quelle,
            LocalDate seit,
            Vergleichsstelle vorher,
            Vergleichsstelle jetzt,
            @Nullable Takt takt,
            int prozent,
            @Nullable LocalDate kuendbarBis,
            boolean abgelesen) {}

    /**
     * @param abrechnungen je Reihe die neueste, Auffälliges zuerst
     * @param preise aus den letzten zwölf Monaten, die neueste zuerst
     */
    public record Vergleichsliste(List<Abrechnungsvergleich> abrechnungen, List<Preiserhoehung> preise) {}

    /**
     * @param abrechnung fehlt, wenn es keine ist oder die vorige fehlt
     * @param preis des Vertrags, zu dem das Dokument gehört
     */
    record Dokumentvergleich(
            @Nullable Abrechnungsvergleich abrechnung,
            @Nullable Preiserhoehung preis) {}

    private static final Comparator<Abrechnungsvergleich> REIHENFOLGE = Comparator.comparing(
                    Abrechnungsvergleich::auffaellig)
            .thenComparing(vergleich -> vergleich.zeitraum().bis())
            .reversed()
            .thenComparing(vergleich -> -vergleich.dokument().nummer());

    private final Abrechnungsabfrage abfrage;
    private final Preiserhoehungen preiserhoehungen;
    private final Dokumente dokumente;
    private final Clock uhr;

    Vergleiche(Abrechnungsabfrage abfrage, Preiserhoehungen preiserhoehungen, Dokumente dokumente, Clock uhr) {
        this.abfrage = abfrage;
        this.preiserhoehungen = preiserhoehungen;
        this.dokumente = dokumente;
        this.uhr = uhr;
    }

    public Vergleichsliste liste(UUID ich, Vorfilter vorfilter) {
        return new Vergleichsliste(
                abrechnungen(ich, vorfilter),
                preiserhoehungen.finde(ich, vorfilter).stream()
                        .map(Erkannt::erhoehung)
                        .toList());
    }

    Dokumentvergleich zuDokument(UUID ich, long nummer) {
        UUID gesucht = dokumente.finde(ich, nummer).id();
        List<Abrechnung> alle = sichtbare(ich, abfrage.vomSelbenAbsender(gesucht));
        List<Paar> paar = alle.stream()
                .filter(eine -> eine.id().equals(gesucht))
                .flatMap(eine -> Vorgaengersuche.vorige(eine, alle).stream().map(vorige -> new Paar(eine, vorige)))
                .toList();
        return new Dokumentvergleich(
                vergleiche(ich, Vorfilter.ALLE, paar).stream().findFirst().orElse(null),
                preiserhoehungen.finde(ich, Vorfilter.ALLE).stream()
                        .filter(eine -> eine.quellen().contains(gesucht))
                        .map(Erkannt::erhoehung)
                        .findFirst()
                        .orElse(null));
    }

    /** Wie viel Auffälliges die App seitdem erkannt hat. */
    long neue(UUID ich, Vorfilter vorfilter, Instant seit) {
        if (!abfrage.gibtNeueSeit(seit)) {
            return 0;
        }
        LocalDate grenze = LocalDate.now(uhr).minusMonths(MONATE_FUER_MELDUNG);
        return Stream.concat(
                        abrechnungen(ich, vorfilter).stream()
                                .filter(Abrechnungsvergleich::auffaellig)
                                .filter(vergleich -> !vergleich.zeitraum().bis().isBefore(grenze))
                                .map(vergleich -> bekanntSeit(vergleich)),
                        preiserhoehungen.finde(ich, vorfilter).stream().map(Erkannt::bekanntSeit))
                .filter(zeit -> zeit.isAfter(seit))
                .count();
    }

    /** Erst als beide da waren, fiel es auf. */
    private Instant bekanntSeit(Abrechnungsvergleich vergleich) {
        Instant neue = abfrage.bekanntSeit(vergleich.dokument().id());
        Instant vorige = abfrage.bekanntSeit(vergleich.vorgaenger().id());
        return neue.isAfter(vorige) ? neue : vorige;
    }

    private List<Abrechnungsvergleich> abrechnungen(UUID ich, Vorfilter vorfilter) {
        LocalDate heute = LocalDate.now(uhr);
        List<Paar> paare =
                Vorgaengersuche.neueste(sichtbare(ich, abfrage.seit(heute.minusYears(JAHRE_FUER_VORGAENGER)))).stream()
                        .filter(paar -> !paar.neue().zeitraum().bis().isBefore(heute.minusMonths(MONATE_ZURUECK)))
                        .toList();
        return vergleiche(ich, vorfilter, paare).stream().sorted(REIHENFOLGE).toList();
    }

    /** Der Zeilenschutz lässt nichts anderes durch. Er soll aber nur das zweite Netz sein. */
    private List<Abrechnung> sichtbare(UUID ich, List<Abrechnung> alle) {
        Set<UUID> erlaubt =
                dokumente.sichtbare(ich, alle.stream().map(Abrechnung::id).toList());
        return alle.stream().filter(eine -> erlaubt.contains(eine.id())).toList();
    }

    private List<Abrechnungsvergleich> vergleiche(UUID ich, Vorfilter vorfilter, List<Paar> paare) {
        if (paare.isEmpty()) {
            return List.of();
        }
        Map<UUID, Dokument> neue = jeId(dokumente.finde(
                ich, paare.stream().map(paar -> paar.neue().id()).toList(), vorfilter));
        List<Paar> passende = paare.stream()
                .filter(paar -> neue.containsKey(paar.neue().id()))
                .toList();
        Map<UUID, Dokument> vorige = jeId(dokumente.finde(
                ich, passende.stream().map(paar -> paar.vorige().id()).toList()));
        Map<UUID, List<Textseite>> seiten =
                abfrage.seiten(Stream.concat(neue.keySet().stream(), vorige.keySet().stream())
                        .distinct()
                        .toList());
        return passende.stream()
                .filter(paar -> vorige.containsKey(paar.vorige().id()))
                .flatMap(paar -> vergleiche(
                        paar,
                        neue.get(paar.neue().id()),
                        vorige.get(paar.vorige().id()),
                        seiten.getOrDefault(paar.neue().id(), List.of()),
                        seiten.getOrDefault(paar.vorige().id(), List.of()))
                        .stream())
                .toList();
    }

    private static Optional<Abrechnungsvergleich> vergleiche(
            Paar paar, Dokument neue, Dokument vorige, List<Textseite> jetzt, List<Textseite> vorher) {
        List<Vergleichswert> werte = Gegenueberstellung.vergleiche(paar, jetzt, vorher);
        if (werte.isEmpty()) {
            return Optional.empty();
        }
        Zeitraum zeitraum = paar.neue().zeitraum();
        Zeitraum zeitraumVorher = paar.vorige().zeitraum();
        return Optional.of(new Abrechnungsvergleich(
                neue,
                vorige,
                zeitraum(zeitraum),
                zeitraum(zeitraumVorher),
                Vorgaengersuche.verschiedenLang(zeitraum, zeitraumVorher),
                werte,
                Stream.concat(jetzt.stream(), vorher.stream()).anyMatch(Textseite::vomBild),
                werte.stream().anyMatch(Vergleichswert::auffaellig)));
    }

    private static Vergleichszeitraum zeitraum(Zeitraum zeitraum) {
        return new Vergleichszeitraum(zeitraum.von(), zeitraum.bis(), zeitraum.tage());
    }

    private static Map<UUID, Dokument> jeId(List<Dokument> dokumente) {
        return dokumente.stream().collect(toMap(Dokument::id, Function.identity()));
    }
}
