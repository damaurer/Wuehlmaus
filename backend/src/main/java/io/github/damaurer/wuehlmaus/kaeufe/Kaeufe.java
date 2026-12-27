package io.github.damaurer.wuehlmaus.kaeufe;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufabfrage.Entscheidung;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufabfrage.Garantieseite;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufabfrage.Kandidat;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufregeln.Kennzeichen;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufregeln.Naehe;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufregeln.Ware;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufwuensche.Kaufstand;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufwuensche.Wunsch;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Was die Belege an Dingen im Haushalt nennen, mit Garantie und Anleitung. Die App rechnet es jedes Mal aus den Dokumenten,
 * die die Person sehen darf. Gespeichert ist nur, was jemand dazu gesagt hat.
 */
@Component
public class Kaeufe {

    private static final int NAME_HOECHSTENS = 120;
    private static final int VORSCHLAEGE_HOECHSTENS = 10;
    private static final LocalDate FRUEHESTENS = LocalDate.of(1900, 1, 1);
    private static final LocalDate SPAETESTENS = LocalDate.of(2200, 1, 1);

    public enum Garantieart {
        /** Freiwillig, vom Hersteller oder Händler */
        GARANTIE,
        /** Was das Gesetz dem Händler auferlegt */
        GEWAEHRLEISTUNG
    }

    /** Ab wann eine Dauer zählt. */
    public enum Beginn {
        KAUF,
        /** Zum Beispiel ab der Lieferung. Gerechnet ist trotzdem ab dem Kauf */
        ANDERER,
        /** Das Dokument sagt es nicht. Gerechnet ist ab dem Kauf */
        UNGENANNT
    }

    public enum Unterlagenart {
        ANLEITUNG,
        GARANTIEKARTE,
        /** Hat jemand zugeordnet */
        SONSTIGES
    }

    /**
     * Was ein Dokument zur Garantie sagt.
     *
     * @param bis der letzte Tag. Fehlt, wenn nur eine Dauer dasteht und der Tag des Kaufs nicht feststeht
     * @param monate fehlt, wenn der letzte Tag selbst dasteht, ebenso {@code beginn}
     * @param wortlaut die Stelle im Dokument
     * @param vomBild den Text hat die Texterkennung abgelesen
     */
    public record Garantiefund(
            Garantieart art,
            @Nullable LocalDate bis,
            @Nullable Integer monate,
            @Nullable Beginn beginn,
            boolean abgelaufen,
            long nummer,
            String titel,
            int seite,
            String wortlaut,
            boolean vomBild) {}

    /**
     * Ist beides leer, ist unbekannt, wie lange es Garantie gibt.
     *
     * @param eingetragenBis was jemand selbst angegeben hat. Geht vor
     */
    public record Garantie(
            @Nullable LocalDate eingetragenBis, boolean eingetragenAbgelaufen, List<Garantiefund> funde) {

        public boolean unbekannt() {
            return eingetragenBis == null && funde.isEmpty();
        }
    }

    public record Unterlage(Dokument dokument, Unterlagenart art) {}

    /**
     * @param name was gekauft wurde
     * @param weitere was der Beleg außerdem nennt
     * @param gekauftAm fehlt, solange es nicht feststeht
     * @param angaben was jemand selbst eingetragen hat
     * @param vorschlaege Unterlagen, die vielleicht dazugehören. Das entscheidet ein Mensch
     * @param reklamierbar der Verkäufer steht fest, ein Schreiben an ihn lässt sich vorbereiten
     */
    public record Kauf(
            Dokument beleg,
            String name,
            List<String> weitere,
            @Nullable LocalDate gekauftAm,
            Kaufangaben angaben,
            Garantie garantie,
            List<Unterlage> unterlagen,
            List<Unterlage> vorschlaege,
            boolean reklamierbar) {}

    /** Was davon fehlt, liest die App aus den Dokumenten. */
    public record Kaufangaben(
            @Nullable String name,
            @Nullable LocalDate gekauftAm,
            @Nullable LocalDate garantieBis) {}

    /**
     * Ein Kauf, zu dem ein Dokument gehört.
     *
     * @param nummer die des Belegs
     * @param sicher sonst ist es nur ein Vorschlag
     */
    public record Kaufverweis(long nummer, String name, boolean sicher) {}

    /**
     * Was für ein einzelnes Dokument gilt.
     *
     * @param kauf fehlt, wenn es kein Kaufbeleg ist
     * @param ausgeschlossen jemand hat gesagt, dass es keiner ist
     * @param gehoertZu wenn es eine Unterlage ist
     */
    public record Kaufauskunft(@Nullable Kauf kauf, boolean ausgeschlossen, List<Kaufverweis> gehoertZu) {}

    /** Was zu jedem Kauf passt, solange nur die Dokumente feststehen. */
    private record Zuordnungen(
            Map<UUID, List<Unterlage>> sichere,
            Map<UUID, List<Unterlage>> vermutete,
            Map<UUID, List<Garantieseite>> seiten) {}

    private final Kaufabfrage abfrage;
    private final Kaufwuensche wuensche;
    private final Unterlagenwuensche unterlagenwuensche;
    private final Dokumente dokumente;
    private final TransactionTemplate transaktion;
    private final Clock uhr;

    Kaeufe(
            Kaufabfrage abfrage,
            Kaufwuensche wuensche,
            Unterlagenwuensche unterlagenwuensche,
            Dokumente dokumente,
            TransactionTemplate transaktion,
            Clock uhr) {
        this.abfrage = abfrage;
        this.wuensche = wuensche;
        this.unterlagenwuensche = unterlagenwuensche;
        this.dokumente = dokumente;
        this.transaktion = transaktion;
        this.uhr = uhr;
    }

    /** So viele wie {@link #liste}. */
    public int anzahl(UUID ich, Vorfilter vorfilter) {
        List<UUID> belege = abfrage.belege().stream()
                .filter(Kaeufe::istKauf)
                .map(Kandidat::id)
                .toList();
        return belege.isEmpty() ? 0 : dokumente.finde(ich, belege, vorfilter).size();
    }

    /** Der neueste zuerst. Der Vorfilter gilt für die Belege, Unterlagen können auch jemand anderem gehören. */
    public List<Kauf> liste(UUID ich, Vorfilter vorfilter) {
        return liste(
                ich,
                vorfilter,
                abfrage.belege().stream().filter(Kaeufe::istKauf).toList());
    }

    /**
     * Käufe, die so heißen könnten. Auch solche, in denen die App von selbst keinen erkennt, weil sie das Ding nicht kennt.
     *
     * @param worum Wörter der Person
     */
    public List<Kauf> suche(UUID ich, Vorfilter vorfilter, String worum) {
        Set<String> gefragt = Warenwoerter.woerter(worum);
        if (gefragt.isEmpty()) {
            return List.of();
        }
        List<Kandidat> passende = abfrage.belege().stream()
                .filter(eines -> eines.stand().wunsch() != Wunsch.AUSSCHLIESSEN)
                .filter(eines -> passt(gefragt, eines))
                .toList();
        return liste(ich, vorfilter, passende);
    }

    private static boolean passt(Set<String> gefragt, Kandidat eines) {
        Stream<String> namen;
        if (istKauf(eines)) {
            Ware ware = ware(eines);
            namen = Stream.concat(Stream.of(ware.name(), eines.merkmale().titel()), ware.weitere().stream());
        } else {
            namen = Kaufregeln.kaufbeleg(eines.merkmale())
                    ? Kaufregeln.posten(eines.merkmale().text()).stream()
                    : Stream.empty();
        }
        // Alle Wörter müssen zum selben Ding passen.
        return namen.map(Warenwoerter::woerter).anyMatch(woerter -> {
            Set<Integer> dinge = Warenwoerter.dinge(woerter);
            return gefragt.stream().allMatch(wort -> Warenwoerter.passt(wort, woerter, dinge));
        });
    }

    private List<Kauf> liste(UUID ich, Vorfilter vorfilter, List<Kandidat> belege) {
        if (belege.isEmpty()) {
            return List.of();
        }
        Map<UUID, Dokument> gefundene =
                dokumente.finde(ich, belege.stream().map(Kandidat::id).toList(), vorfilter).stream()
                        .collect(toMap(Dokument::id, Function.identity()));
        List<Kandidat> passende = belege.stream()
                .filter(eines -> gefundene.containsKey(eines.id()))
                .toList();
        Zuordnungen zuordnungen = ordneZu(ich, passende);
        return passende.stream()
                .map(eines -> kauf(eines, Objects.requireNonNull(gefundene.get(eines.id())), zuordnungen))
                .toList();
    }

    /** Wirft {@link io.github.damaurer.wuehlmaus.api.NichtGefunden}, wenn die Person das Dokument nicht sehen darf. */
    public Kaufauskunft zu(UUID ich, long nummer) {
        Dokument dokument = dokumente.finde(ich, nummer);
        Kandidat eines = abfrage.zu(dokument.id());
        if (istKauf(eines)) {
            return new Kaufauskunft(kauf(eines, dokument, ordneZu(ich, List.of(eines))), false, List.of());
        }
        return new Kaufauskunft(null, eines.stand().wunsch() == Wunsch.AUSSCHLIESSEN, gehoertZu(ich, eines));
    }

    /** Wie der Kauf heißt, wenn das Dokument der Beleg dafür ist. */
    public Optional<String> name(UUID ich, long nummer) {
        return Optional.of(abfrage.zu(dokumente.finde(ich, nummer).id()))
                .filter(Kaeufe::istKauf)
                .map(eines -> ware(eines).name());
    }

    private List<Kaufverweis> gehoertZu(UUID ich, Kandidat unterlage) {
        List<Entscheidung> entscheidungen = abfrage.entscheidungen().stream()
                .filter(eine -> eine.unterlage().equals(unterlage.id()))
                .toList();
        if (entscheidungen.isEmpty() && Kaufregeln.unterlage(unterlage.merkmale()) == null) {
            return List.of();
        }
        List<Kauf> alle = liste(ich, Vorfilter.ALLE);
        return Stream.concat(
                        alle.stream()
                                .filter(kauf -> enthaelt(kauf.unterlagen(), unterlage.id()))
                                .map(kauf -> new Kaufverweis(kauf.beleg().nummer(), kauf.name(), true)),
                        alle.stream()
                                .filter(kauf -> enthaelt(kauf.vorschlaege(), unterlage.id()))
                                .map(kauf -> new Kaufverweis(kauf.beleg().nummer(), kauf.name(), false)))
                .toList();
    }

    private static boolean enthaelt(List<Unterlage> unterlagen, UUID dokument) {
        return unterlagen.stream()
                .anyMatch(unterlage -> unterlage.dokument().id().equals(dokument));
    }

    /**
     * Gilt für alle, die den Beleg sehen, und jeder von ihnen darf es.
     *
     * @param angaben zählen nur beim Aufnehmen
     */
    void entscheide(UUID ich, long nummer, Wunsch wunsch, Kaufangaben angaben) {
        UUID beleg = dokumente.finde(ich, nummer).id();
        Kaufstand neu = neuerStand(wunsch, angaben);
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            wuensche.aendere(ich, beleg, bisher -> neu);
            return null;
        }));
    }

    /** Lehnt ab, was nicht sein kann. */
    static Kaufstand neuerStand(Wunsch wunsch, Kaufangaben angaben) {
        String name = angaben.name() == null
                ? ""
                : angaben.name().replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (name.length() > NAME_HOECHSTENS) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("kauf.fehler.name", "hoechstens", NAME_HOECHSTENS));
        }
        LocalDate gekauftAm = angaben.gekauftAm();
        LocalDate garantieBis = angaben.garantieBis();
        if (unmoeglich(gekauftAm)
                || unmoeglich(garantieBis)
                || gekauftAm != null && garantieBis != null && garantieBis.isBefore(gekauftAm)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("kauf.fehler.tag"));
        }
        return Kaufstand.von(wunsch, name.isEmpty() ? null : name, gekauftAm, garantieBis);
    }

    private static boolean unmoeglich(@Nullable LocalDate tag) {
        return tag != null && (tag.isBefore(FRUEHESTENS) || tag.isAfter(SPAETESTENS));
    }

    /**
     * @param nummer die des Belegs
     * @param unterlage Nummer eines anderen Dokuments
     */
    void setzeUnterlage(UUID ich, long nummer, long unterlage, boolean passt) {
        UUID beleg = dokumente.finde(ich, nummer).id();
        UUID dokument = dokumente.finde(ich, unterlage).id();
        if (beleg.equals(dokument)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("kauf.fehler.selbst"));
        }
        if (passt && !istKauf(abfrage.zu(beleg))) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("kauf.fehler.keinKauf"));
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            unterlagenwuensche.setze(ich, beleg, dokument, passt);
            return null;
        }));
    }

    private static boolean istKauf(Kandidat eines) {
        return switch (eines.stand().wunsch()) {
            case AUFNEHMEN -> true;
            case AUSSCHLIESSEN -> false;
            case OFFEN -> Kaufregeln.istKauf(eines.merkmale());
        };
    }

    private static Ware ware(Kandidat eines) {
        Ware erkannt = Kaufregeln.ware(eines.merkmale());
        String eigener = eines.stand().name();
        return eigener == null ? erkannt : new Ware(eigener, erkannt.weitere());
    }

    private Zuordnungen ordneZu(UUID ich, List<Kandidat> kaeufe) {
        List<Kandidat> kandidaten = kaeufe.isEmpty() ? List.of() : abfrage.unterlagen();
        Set<UUID> belege = new HashSet<>();
        kaeufe.forEach(kauf -> belege.add(kauf.id()));
        Map<UUID, Dokument> gefundene = kandidaten.isEmpty()
                ? Map.of()
                : dokumente.finde(ich, kandidaten.stream().map(Kandidat::id).toList()).stream()
                        .collect(toMap(Dokument::id, Function.identity()));
        Map<UUID, Map<UUID, Boolean>> entscheidungen = new HashMap<>();
        if (!kandidaten.isEmpty()) {
            abfrage.entscheidungen()
                    .forEach(eine -> entscheidungen
                            .computeIfAbsent(eine.kauf(), id -> new HashMap<>())
                            .put(eine.unterlage(), eine.passt()));
        }
        Map<UUID, Kennzeichen> kennzeichen = new HashMap<>();
        Map<UUID, Unterlagenart> arten = new HashMap<>();
        for (Kandidat eines : kandidaten) {
            kennzeichen.put(eines.id(), Kaufregeln.kennzeichenUnterlage(eines.merkmale()));
            Unterlagenart art = Kaufregeln.unterlage(eines.merkmale());
            if (art != null) {
                arten.put(eines.id(), art);
            }
        }

        Map<UUID, List<Unterlage>> sichere = new HashMap<>();
        Map<UUID, List<Unterlage>> vermutete = new HashMap<>();
        Set<UUID> gelesene = new HashSet<>(belege);
        for (Kandidat kauf : kaeufe) {
            Kennzeichen eigene =
                    Kaufregeln.kennzeichen(ware(kauf), kauf.merkmale().text());
            Map<UUID, Boolean> gesagt = entscheidungen.getOrDefault(kauf.id(), Map.of());
            for (Kandidat eines : kandidaten) {
                Dokument dokument = gefundene.get(eines.id());
                if (dokument == null || eines.id().equals(kauf.id())) {
                    continue;
                }
                Unterlagenart art = arten.get(eines.id());
                Boolean passt = gesagt.get(eines.id());
                Naehe naehe = passt != null
                        ? (passt ? Naehe.SICHER : Naehe.KEINE)
                        : art == null
                                ? Naehe.KEINE
                                : Kaufregeln.naehe(eigene, Objects.requireNonNull(kennzeichen.get(eines.id())));
                if (naehe != Naehe.KEINE) {
                    (naehe == Naehe.SICHER ? sichere : vermutete)
                            .computeIfAbsent(kauf.id(), id -> new ArrayList<>())
                            .add(new Unterlage(dokument, art == null ? Unterlagenart.SONSTIGES : art));
                }
                if (naehe == Naehe.SICHER) {
                    gelesene.add(eines.id());
                }
            }
        }
        return new Zuordnungen(
                sichere,
                vermutete,
                gelesene.isEmpty()
                        ? Map.of()
                        : abfrage.garantieseiten(gelesene).stream().collect(groupingBy(Garantieseite::dokument)));
    }

    private Kauf kauf(Kandidat eines, Dokument beleg, Zuordnungen zuordnungen) {
        Ware ware = ware(eines);
        Kaufstand stand = eines.stand();
        LocalDate gekauftAm = stand.gekauftAm() != null ? stand.gekauftAm() : eines.tag();
        List<Unterlage> unterlagen = sortiert(zuordnungen.sichere().getOrDefault(eines.id(), List.of()));
        List<Dokument> quellen = new ArrayList<>(List.of(beleg));
        unterlagen.forEach(unterlage -> quellen.add(unterlage.dokument()));
        return new Kauf(
                beleg,
                ware.name(),
                ware.weitere(),
                gekauftAm,
                new Kaufangaben(stand.name(), stand.gekauftAm(), stand.garantieBis()),
                new Garantie(
                        stand.garantieBis(),
                        abgelaufen(stand.garantieBis()),
                        funde(quellen, gekauftAm, zuordnungen.seiten())),
                unterlagen,
                sortiert(zuordnungen.vermutete().getOrDefault(eines.id(), List.of())).stream()
                        .limit(VORSCHLAEGE_HOECHSTENS)
                        .toList(),
                beleg.absender() != null);
    }

    private static List<Unterlage> sortiert(List<Unterlage> unterlagen) {
        return unterlagen.stream().sorted(Comparator.comparing(Unterlage::art)).toList();
    }

    /** Widersprechen sich die Dokumente, stehen alle da. */
    private List<Garantiefund> funde(
            List<Dokument> quellen, @Nullable LocalDate gekauftAm, Map<UUID, List<Garantieseite>> seiten) {
        List<Garantiefund> funde = new ArrayList<>();
        Collection<List<@Nullable Object>> bekannte = new HashSet<>();
        for (Dokument quelle : quellen) {
            for (Garantieseite seite : seiten.getOrDefault(quelle.id(), List.of())) {
                for (Garantieangabe angabe : Garantieangabe.lies(seite.text())) {
                    LocalDate bis = angabe.bis() != null || angabe.monate() == null || gekauftAm == null
                            ? angabe.bis()
                            : gekauftAm.plusMonths(angabe.monate());
                    List<@Nullable Object> inhalt = new ArrayList<>();
                    inhalt.add(angabe.art());
                    inhalt.add(bis == null ? angabe.monate() : bis);
                    if (bekannte.add(inhalt)) {
                        funde.add(new Garantiefund(
                                angabe.art(),
                                bis,
                                angabe.monate(),
                                angabe.beginn(),
                                abgelaufen(bis),
                                quelle.nummer(),
                                quelle.titel(),
                                seite.nummer(),
                                angabe.wortlaut(),
                                seite.vomBild()));
                    }
                }
            }
        }
        return funde.stream().sorted(Comparator.comparing(Garantiefund::art)).toList();
    }

    private boolean abgelaufen(@Nullable LocalDate bis) {
        return bis != null && bis.isBefore(LocalDate.now(uhr));
    }
}
