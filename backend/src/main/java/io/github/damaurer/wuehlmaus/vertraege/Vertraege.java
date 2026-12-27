package io.github.damaurer.wuehlmaus.vertraege;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.fakten.Fristenquelle;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Feld;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Kosten;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Kuendigungsfrist;
import io.github.damaurer.wuehlmaus.vertraege.Angabensuche.Fundort;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Stelle;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Zuordnung;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Alle laufenden Verträge mit Kosten und Kündigungstag. Nichts davon ist gespeichert: Die App rechnet es jedes Mal aus
 * den Dokumenten, die die Person sehen darf, und aus dem, was jemand selbst angegeben hat.
 */
@Component
public class Vertraege implements Fristenquelle {

    /** Ohne Vertrag und nur mit älteren Rechnungen läuft wohl nichts mehr. Auch eine jährliche käme bis dahin. */
    private static final int MONATE_OHNE_NACHRICHT = 18;

    private static final Set<Feld> FUER_KUENDIGUNG =
            Set.of(Feld.BEGINN, Feld.LAUFZEIT, Feld.VERLAENGERUNG, Feld.FRIST, Feld.KUENDIGUNGSTAG);

    private static final Comparator<Quelldokument> NEUESTES_ZUERST = Comparator.comparing(
                    Quelldokument::datum, Comparator.nullsLast(Comparator.<LocalDate>reverseOrder()))
            .thenComparing(Quelldokument::id);

    public enum Zustand {
        LAEUFT,
        /** Gekündigt oder befristet, läuft aber noch */
        ENDET,
        /** Es gibt keinen Vertrag, und seit langem kam auch keine Rechnung mehr */
        VERMUTLICH_BEENDET,
        BEENDET
    }

    /**
     * @param bis spätestens dann muss die Kündigung ankommen. Fehlt, wenn sie jederzeit möglich ist
     * @param tage bis dahin
     * @param endet dann ist der Vertrag zu Ende, bei {@code jederzeit} gerechnet ab heute
     * @param laufzeitAngenommen das Dokument nennt nur die Verlängerung
     * @param ungeprueft mindestens eine Angabe ist von einem Bild abgelesen
     */
    public record Kuendigung(
            @Nullable LocalDate bis,
            @Nullable Integer tage,
            @Nullable LocalDate endet,
            boolean jederzeit,
            boolean laufzeitAngenommen,
            boolean ungeprueft) {}

    /**
     * @param dokument das wichtigste, mit seiner Nummer findet die App auch den Vertrag
     * @param imMonat die Kosten auf den Monat gerechnet
     * @param einnahme hier kommt Geld herein, zum Beispiel aus einem Arbeitsvertrag
     * @param laufzeit in Monaten, 0 für unbefristet, ebenso {@code verlaengerung}
     * @param kuendigung fehlt, wenn der Vertrag schon endet oder etwas zum Rechnen fehlt
     * @param fehlt was sich aus den Dokumenten nicht ergibt und ergänzt werden kann
     * @param alsFrist der Kündigungstag steht unter den Fristen
     * @param dokumente so viele gehören dazu
     */
    public record Vertrag(
            Dokument dokument,
            String name,
            Zustand zustand,
            @Nullable Kosten kosten,
            @Nullable BigDecimal imMonat,
            @Nullable Kosten einnahme,
            @Nullable LocalDate beginn,
            @Nullable Integer laufzeit,
            @Nullable Integer verlaengerung,
            @Nullable Kuendigungsfrist frist,
            @Nullable LocalDate ende,
            @Nullable Kuendigung kuendigung,
            List<Feld> fehlt,
            boolean alsFrist,
            int dokumente) {

        public boolean laeuft() {
            return zustand == Zustand.LAEUFT || zustand == Zustand.ENDET;
        }
    }

    /**
     * @param nummer die des Vertrags, ohne Leer- und Trennzeichen. Fehlt, wenn kein Dokument eine nennt
     * @param quellen aus diesen Dokumenten kommen die Angaben, das neueste zuerst
     */
    public record Vertragsstamm(Vertrag vertrag, @Nullable String nummer, List<UUID> quellen) {}

    /**
     * Woher eine Angabe kommt, für die Oberfläche.
     *
     * @param dokument Nummer. Fehlt, wenn jemand sie selbst gemacht hat, ebenso {@code seite}
     * @param anfang Stelle im Text der Seite, bis {@code ende}
     */
    public record Herkunft(
            Feld feld, @Nullable Long dokument, @Nullable Integer seite, int anfang, int ende, boolean ungeprueft) {}

    /** @param haupt an ihm hängt der Vertrag */
    public record Zugehoerig(Dokument dokument, @Nullable String art, boolean haupt) {}

    /** @param dokumente das neueste zuerst */
    public record Vertragseinzelheiten(Vertrag vertrag, List<Herkunft> herkunft, List<Zugehoerig> dokumente) {}

    /** @param person Name, fehlt für gemeinsame Verträge */
    record Personensumme(@Nullable String person, BigDecimal imMonat) {}

    /**
     * Was alle laufenden Verträge zusammen im Monat kosten, unabhängig vom Vorfilter. Einnahmen zählen nicht.
     *
     * @param ohneKosten so viele fehlen in der Summe, weil ihre Kosten nicht feststehen
     */
    record Summen(BigDecimal haushalt, List<Personensumme> personen, int ohneKosten) {}

    /**
     * @param laufend der nächste Kündigungstag zuerst
     * @param beendet auch vermutlich beendete
     */
    record Vertragsliste(List<Vertrag> laufend, List<Vertrag> beendet, Summen summen) {}

    /**
     * @param quellen alle Dokumente dazu, das neueste zuerst
     * @param dokumente nach Id, mindestens die aus {@code quellen}
     */
    private record Berechnet(
            Vertrag vertrag, List<Fundort> fundorte, List<Quelldokument> quellen, Map<UUID, Dokument> dokumente) {}

    private final Vertragsdokumente vertragsdokumente;
    private final Dokumente dokumente;
    private final Faktenauskunft fakten;
    private final Clock uhr;

    Vertraege(Vertragsdokumente vertragsdokumente, Dokumente dokumente, Faktenauskunft fakten, Clock uhr) {
        this.vertragsdokumente = vertragsdokumente;
        this.dokumente = dokumente;
        this.fakten = fakten;
        this.uhr = uhr;
    }

    Vertragsliste liste(UUID ich, Vorfilter vorfilter) {
        List<Vertrag> alle = alle(ich);
        List<Vertrag> passende = passende(ich, vorfilter, alle);
        return new Vertragsliste(
                passende.stream().filter(Vertrag::laeuft).toList(),
                passende.stream().filter(vertrag -> !vertrag.laeuft()).toList(),
                summen(alle));
    }

    /** Der nächste Kündigungstag zuerst. Was Geld bringt, will kaum jemand kündigen und steht am Ende. */
    public List<Vertrag> laufende(UUID ich, Vorfilter vorfilter) {
        return passende(ich, vorfilter, alle(ich)).stream()
                .filter(Vertrag::laeuft)
                .toList();
    }

    /** Dieselben wie {@link #laufende} mit Nummer und allen Dokumenten dazu, ohne bestimmte Reihenfolge. */
    public List<Vertragsstamm> laufendeMitQuellen(UUID ich, Vorfilter vorfilter) {
        return mitQuellen(ich, vorfilter, Vertrag::laeuft);
    }

    /** Wie {@link #laufendeMitQuellen}, dazu alle, von denen die App nur vermutet, dass sie beendet sind. */
    public List<Vertragsstamm> nichtBeendeteMitQuellen(UUID ich, Vorfilter vorfilter) {
        return mitQuellen(ich, vorfilter, vertrag -> vertrag.zustand() != Zustand.BEENDET);
    }

    private List<Vertragsstamm> mitQuellen(UUID ich, Vorfilter vorfilter, Predicate<Vertrag> welche) {
        List<Berechnet> alle = berechne(ich)
                .filter(berechnet -> welche.test(berechnet.vertrag()))
                .toList();
        Set<Vertrag> passende = Set.copyOf(
                passende(ich, vorfilter, alle.stream().map(Berechnet::vertrag).toList()));
        return alle.stream()
                .filter(berechnet -> passende.contains(berechnet.vertrag()))
                .map(berechnet -> new Vertragsstamm(
                        berechnet.vertrag(),
                        berechnet.quellen().stream()
                                .map(Quelldokument::nummer)
                                .filter(Objects::nonNull)
                                .findFirst()
                                .orElse(null),
                        berechnet.quellen().stream().map(Quelldokument::id).toList()))
                .toList();
    }

    @Override
    public List<Fristenquelle.Vertragsfrist> kuendigungsfristen(UUID ich, Vorfilter vorfilter) {
        if (!vertragsdokumente.gibtFristen()) {
            return List.of();
        }
        return laufende(ich, vorfilter).stream()
                .filter(Vertrag::alsFrist)
                .filter(vertrag -> alsFristMoeglich(vertrag.kuendigung()))
                .map(vertrag -> new Fristenquelle.Vertragsfrist(
                        vertrag.dokument(), vertrag.kuendigung().bis()))
                .toList();
    }

    /** @param nummer irgendeines der Dokumente, die dazugehören. Wirft {@link NichtGefunden}, wenn es keines ist */
    public Vertragseinzelheiten einzelheiten(UUID ich, long nummer) {
        return finde(ich, nummer).orElseThrow(NichtGefunden::new);
    }

    /** Leer, wenn das Dokument zu keinem Vertrag gehört. */
    public Optional<Vertragseinzelheiten> finde(UUID ich, long nummer) {
        return zuDokument(ich, nummer)
                .map(berechnet -> new Vertragseinzelheiten(
                        berechnet.vertrag(),
                        berechnet.fundorte().stream()
                                .map(ort -> herkunft(ort, berechnet.dokumente()))
                                .toList(),
                        berechnet.quellen().stream()
                                .map(quelle -> new Zugehoerig(
                                        berechnet.dokumente().get(quelle.id()),
                                        quelle.art(),
                                        quelle.id()
                                                .equals(berechnet
                                                        .vertrag()
                                                        .dokument()
                                                        .id())))
                                .toList()));
    }

    private static Herkunft herkunft(Fundort ort, Map<UUID, Dokument> dokumente) {
        Stelle stelle = ort.stelle();
        return stelle == null
                ? new Herkunft(ort.feld(), null, null, 0, 0, false)
                : new Herkunft(
                        ort.feld(),
                        dokumente.get(ort.dokument()).nummer(),
                        stelle.seite(),
                        stelle.anfang(),
                        stelle.ende(),
                        stelle.ungeprueft());
    }

    Optional<Vertrag> vertragZu(UUID ich, long nummer) {
        return zuDokument(ich, nummer).map(Berechnet::vertrag);
    }

    static boolean alsFristMoeglich(@Nullable Kuendigung kuendigung) {
        return kuendigung != null && kuendigung.bis() != null && !kuendigung.jederzeit();
    }

    private Optional<Berechnet> zuDokument(UUID ich, long nummer) {
        UUID gesucht = dokumente.finde(ich, nummer).id();
        return berechne(ich)
                .filter(berechnet -> berechnet.quellen().stream()
                        .anyMatch(quelle -> quelle.id().equals(gesucht)))
                .findFirst();
    }

    private List<Vertrag> alle(UUID ich) {
        return berechne(ich)
                .map(Berechnet::vertrag)
                .sorted(Comparator.comparing((Vertrag vertrag) -> vertrag.einnahme() != null)
                        .thenComparing(
                                vertrag -> vertrag.kuendigung() == null
                                                || vertrag.kuendigung().jederzeit()
                                        ? null
                                        : vertrag.kuendigung().bis(),
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Vertrag::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(vertrag -> vertrag.dokument().nummer()))
                .toList();
    }

    private List<Vertrag> passende(UUID ich, Vorfilter vorfilter, List<Vertrag> alle) {
        Set<UUID> passende =
                dokumente
                        .finde(
                                ich,
                                alle.stream()
                                        .map(vertrag -> vertrag.dokument().id())
                                        .toList(),
                                vorfilter)
                        .stream()
                        .map(Dokument::id)
                        .collect(toSet());
        return alle.stream()
                .filter(vertrag -> passende.contains(vertrag.dokument().id()))
                .toList();
    }

    private Stream<Berechnet> berechne(UUID ich) {
        List<Vertragsdokumente.Zeile> zeilen = vertragsdokumente.alle();
        List<UUID> ids = zeilen.stream().map(Vertragsdokumente.Zeile::id).toList();
        // Der Zeilenschutz lässt nichts anderes durch. Er soll aber nur das zweite Netz sein.
        Map<UUID, Dokument> sichtbar =
                dokumente.finde(ich, ids).stream().collect(toMap(Dokument::id, Function.identity()));
        Map<UUID, List<Stelle>> stellen = fakten.vertragsangaben(ich, ids).stream()
                .collect(groupingBy(
                        fund -> fund.dokument().id(),
                        mapping(
                                fund -> new Stelle(
                                        Vertragsangabe.aus(fund.vergleichswert()),
                                        fund.angabe().pruefung() == Pruefstand.OFFEN,
                                        fund.angabe().seite(),
                                        fund.angabe().anfang(),
                                        fund.angabe().ende()),
                                toList())));
        List<Quelldokument> quellen = zeilen.stream()
                .filter(zeile -> sichtbar.containsKey(zeile.id()))
                .map(zeile -> new Quelldokument(
                        zeile.id(),
                        sichtbar.get(zeile.id()).titel(),
                        zeile.art(),
                        zeile.absender(),
                        sichtbar.get(zeile.id()).datum(),
                        zeile.hand(),
                        stellen.getOrDefault(zeile.id(), List.of())))
                .toList();
        LocalDate heute = LocalDate.now(uhr);
        return Buendelung.buendle(quellen).stream().map(buendel -> berechne(buendel, sichtbar, heute));
    }

    /** Was jemand angegeben hat, hängt daran. Es bleibt deshalb dasselbe, auch wenn neue Rechnungen dazukommen. */
    private static Quelldokument hauptdokument(List<Quelldokument> dokumente) {
        return dokumente.stream()
                .min(Comparator.comparing((Quelldokument eines) -> eines.hand().zuordnung() == Zuordnung.MIT)
                        .thenComparing(eines -> eines.hand().zuordnung() != Zuordnung.EIGENER)
                        .thenComparing(eines -> eines.hand().am(), Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(eines -> !eines.hand().alsFrist())
                        .thenComparing(eines -> !eines.istVertragsdokument())
                        .thenComparing((einer, anderer) -> einer.istVertragsdokument()
                                ? NEUESTES_ZUERST.compare(anderer, einer)
                                : NEUESTES_ZUERST.compare(einer, anderer)))
                .orElseThrow();
    }

    private static Berechnet berechne(List<Quelldokument> buendel, Map<UUID, Dokument> sichtbar, LocalDate heute) {
        List<Quelldokument> neueste = buendel.stream().sorted(NEUESTES_ZUERST).toList();
        Quelldokument haupt = hauptdokument(buendel);
        Dokument dokument = sichtbar.get(haupt.id());
        Handangaben hand = haupt.hand().angaben() == null
                ? Handangaben.KEINE
                : haupt.hand().angaben();

        Angabensuche suche = new Angabensuche(neueste, haupt.hand().am());
        Kosten kosten = suche.finde(Feld.KOSTEN, hand.kosten(), Vertragsangabe::kosten);
        Kosten einnahme = kosten == null ? suche.finde(Feld.EINNAHME, null, Vertragsangabe::kosten) : null;
        LocalDate beginn = suche.finde(Feld.BEGINN, hand.beginn(), Vertragsangabe::tag);
        Integer laufzeit = suche.finde(Feld.LAUFZEIT, hand.laufzeit(), Vertragsangabe::monate);
        Integer verlaengerung = suche.finde(Feld.VERLAENGERUNG, hand.verlaengerung(), Vertragsangabe::monate);
        Kuendigungsfrist frist = suche.finde(Feld.FRIST, hand.frist(), Vertragsangabe::frist);
        LocalDate genannt = suche.finde(Feld.KUENDIGUNGSTAG, null, Vertragsangabe::tag);
        LocalDate ende = suche.finde(Feld.ENDE, hand.ende(), Vertragsangabe::tag);

        Zustand zustand = ende != null
                ? ende.isBefore(heute) ? Zustand.BEENDET : Zustand.ENDET
                : istVerstummt(haupt, neueste, heute) ? Zustand.VERMUTLICH_BEENDET : Zustand.LAEUFT;
        Kuendigungstag tag = Kuendigungstag.rechne(
                new Kuendigungstag.Bekannt(beginn, laufzeit, verlaengerung, frist, genannt, ende), heute);
        boolean ungeprueft =
                suche.fundorte().stream().anyMatch(ort -> FUER_KUENDIGUNG.contains(ort.feld()) && ort.ungeprueft());
        Kuendigung kuendigung = ende != null || !tag.fehlt().isEmpty()
                ? null
                : new Kuendigung(
                        tag.bis(),
                        tag.bis() == null ? null : (int) ChronoUnit.DAYS.between(heute, tag.bis()),
                        tag.endet(),
                        tag.jederzeit(),
                        tag.laufzeitAngenommen(),
                        ungeprueft);
        List<Feld> fehlt = new ArrayList<>();
        if (kosten == null && einnahme == null) {
            fehlt.add(Feld.KOSTEN);
        }
        fehlt.addAll(tag.fehlt());

        Vertrag vertrag = new Vertrag(
                dokument,
                hand.name() == null ? dokument.titel() : hand.name(),
                zustand,
                kosten,
                kosten == null ? null : kosten.takt().imMonat(kosten.betrag()),
                einnahme,
                beginn,
                laufzeit,
                verlaengerung,
                frist,
                ende,
                kuendigung,
                List.copyOf(fehlt),
                haupt.hand().alsFrist(),
                buendel.size());
        return new Berechnet(vertrag, suche.fundorte(), neueste, sichtbar);
    }

    private static boolean istVerstummt(Quelldokument haupt, List<Quelldokument> neueste, LocalDate heute) {
        LocalDate zuletzt = neueste.getFirst().datum();
        return haupt.hand().am() == null
                && haupt.hand().zuordnung() != Zuordnung.EIGENER
                && neueste.stream().allMatch(eines -> eines.datum() != null && !eines.istVertragsdokument())
                && zuletzt != null
                && zuletzt.isBefore(heute.minusMonths(MONATE_OHNE_NACHRICHT));
    }

    private static Summen summen(List<Vertrag> alle) {
        Map<String, BigDecimal> jePerson = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        BigDecimal gemeinsam = BigDecimal.ZERO;
        BigDecimal haushalt = BigDecimal.ZERO;
        int ohneKosten = 0;
        for (Vertrag vertrag : alle) {
            BigDecimal imMonat = vertrag.imMonat();
            if (!vertrag.laeuft() || vertrag.einnahme() != null) {
                continue;
            }
            if (imMonat == null) {
                ohneKosten++;
                continue;
            }
            haushalt = haushalt.add(imMonat);
            List<String> besitzer = vertrag.dokument().besitzer();
            if (besitzer.size() == 1) {
                jePerson.merge(besitzer.getFirst(), imMonat, BigDecimal::add);
            } else {
                gemeinsam = gemeinsam.add(imMonat);
            }
        }
        List<Personensumme> personen = new ArrayList<>();
        jePerson.forEach((person, summe) -> personen.add(new Personensumme(person, summe)));
        if (gemeinsam.signum() > 0) {
            personen.add(new Personensumme(null, gemeinsam));
        }
        return new Summen(haushalt, List.copyOf(personen), ohneKosten);
    }
}
