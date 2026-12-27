package io.github.damaurer.wuehlmaus.steuern;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Faktart;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.steuern.Belegabfrage.Kandidat;
import io.github.damaurer.wuehlmaus.steuern.Belegregeln.Urteil;
import io.github.damaurer.wuehlmaus.steuern.Belegwuensche.Belegstand;
import io.github.damaurer.wuehlmaus.steuern.Belegwuensche.Wunsch;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Die Belege eines Jahres für die Steuererklärung. Die App rechnet sie jedes Mal aus den Dokumenten, die die Person sehen
 * darf. Gespeichert ist nur, was jemand dazu gesagt hat.
 */
@Component
public class Steuermappen {

    /** Vorher kommt der neue noch. */
    private static final int KARENZ_TAGE = 30;

    /** Danach haben die meisten ihre Erklärung fürs vorige Jahr abgegeben. */
    private static final Month ABGABE = Month.JULY;

    private static final int FRUEHESTENS = 1990;

    private static final BigDecimal BETRAG_HOECHSTENS = new BigDecimal("9999999.99");

    /** „Stadtwerke Musterstadt“ und „Stadtwerke Musterstadt GmbH“ sind derselbe Absender. */
    private static final Pattern RECHTSFORM = Pattern.compile(
            "\\b(?:gmbh|ggmbh|ag|se|kg|ohg|gbr|ug|co|eg|e\\. ?v|e\\. ?k|ev|ek)\\b\\.?",
            Pattern.UNICODE_CHARACTER_CLASS);

    public enum Belegzustand {
        /** Jemand hat ihn aufgenommen */
        AUFGENOMMEN,
        /** Die App hat ihn von selbst aufgenommen */
        GESAMMELT,
        /** Vielleicht gehört er dazu, das entscheidet ein Mensch */
        VORGESCHLAGEN,
        AUSGESCHLOSSEN
    }

    /**
     * @param betrag fehlt, wenn er sich nicht sicher sagen lässt
     * @param abgelesen der Betrag kommt von einem Bild, und niemand hat ihn geprüft
     * @param doppelt Nummer eines anderen Belegs in der Mappe mit demselben Absender, Tag und Betrag
     */
    public record Beleg(
            Dokument dokument,
            Steuerthema thema,
            Belegzustand zustand,
            @Nullable BigDecimal betrag,
            boolean abgelesen,
            @Nullable Long doppelt) {}

    /** @param ohneBetrag so viele fehlen in der Summe */
    public record Belegthema(Steuerthema thema, BigDecimal summe, long ohneBetrag, List<Beleg> belege) {}

    /**
     * Im Jahr davor gab es einen solchen Beleg, in diesem nicht.
     *
     * @param dokument der vom Jahr davor
     * @param erwartet etwa an diesem Tag wäre er gekommen
     */
    public record Fehlbeleg(Dokument dokument, Steuerthema thema, String absender, LocalDate erwartet) {}

    /**
     * @param jahre die zur Wahl stehen, das neueste zuerst
     * @param themen nur solche mit Belegen
     */
    public record Steuermappe(
            int jahr,
            List<Integer> jahre,
            List<Belegthema> themen,
            List<Beleg> vorschlaege,
            List<Beleg> ausgeschlossene,
            List<Fehlbeleg> fehlende) {

        /** Wie viele Belege in der Mappe sind. */
        public int anzahl() {
            return themen.stream().mapToInt(thema -> thema.belege().size()).sum();
        }
    }

    /**
     * Was für ein einzelnes Dokument gilt.
     *
     * @param zustand fehlt, wenn es nichts mit der Steuer zu tun zu haben scheint
     * @param jahr fehlt, wenn es sich nicht sagen lässt, ebenso {@code betrag}
     */
    public record Belegauskunft(
            @Nullable Belegzustand zustand,
            @Nullable Steuerthema thema,
            @Nullable Integer jahr,
            @Nullable BigDecimal betrag) {}

    /** @param anzahl Belege und Vorschläge */
    public record Kurzstand(int jahr, int anzahl) {}

    /** @param abgelesen siehe {@link Beleg} */
    private record Betragsfund(@Nullable BigDecimal betrag, boolean abgelesen) {

        static final Betragsfund KEINER = new Betragsfund(null, false);
    }

    private final Belegabfrage abfrage;
    private final Belegwuensche wuensche;
    private final Dokumente dokumente;
    private final Faktenauskunft fakten;
    private final TransactionTemplate transaktion;
    private final Clock uhr;

    Steuermappen(
            Belegabfrage abfrage,
            Belegwuensche wuensche,
            Dokumente dokumente,
            Faktenauskunft fakten,
            TransactionTemplate transaktion,
            Clock uhr) {
        this.abfrage = abfrage;
        this.wuensche = wuensche;
        this.dokumente = dokumente;
        this.fakten = fakten;
        this.transaktion = transaktion;
        this.uhr = uhr;
    }

    /** Bis zum Sommer geht es meist noch um das vorige Jahr. */
    public int ueblichesJahr() {
        LocalDate heute = LocalDate.now(uhr);
        return heute.getMonth().compareTo(ABGABE) <= 0 ? heute.getYear() - 1 : heute.getYear();
    }

    /** Fürs übliche Jahr, und wenn dort nichts ist, für das andere der beiden letzten. */
    public Kurzstand kurz(UUID ich, Vorfilter vorfilter) {
        int ueblich = ueblichesJahr();
        int heuer = LocalDate.now(uhr).getYear();
        Kurzstand stand = kurz(ich, vorfilter, ueblich);
        return stand.anzahl() > 0 ? stand : kurz(ich, vorfilter, ueblich == heuer ? heuer - 1 : heuer);
    }

    private Kurzstand kurz(UUID ich, Vorfilter vorfilter, int jahr) {
        List<UUID> belege = abfrage.zu(jahr, jahr).stream()
                .filter(eines -> zustand(eines)
                        .filter(z -> z != Belegzustand.AUSGESCHLOSSEN)
                        .isPresent())
                .map(Kandidat::id)
                .toList();
        return new Kurzstand(
                jahr,
                belege.isEmpty() ? 0 : dokumente.finde(ich, belege, vorfilter).size());
    }

    /** @param jahr {@code null} für das, in dem gerade etwas steht */
    public Steuermappe zeige(UUID ich, Vorfilter vorfilter, @Nullable Integer jahr) {
        int gesucht = jahr == null ? kurz(ich, vorfilter).jahr() : gueltig(jahr);
        // Zwei Jahre davor, denn was zweimal kam, wird auch bei Handwerkern erwartet.
        List<Kandidat> alle = abfrage.zu(gesucht - 2, gesucht);
        Set<UUID> sichtbar =
                dokumente.sichtbare(ich, alle.stream().map(Kandidat::id).toList());
        List<Kandidat> erlaubte =
                alle.stream().filter(eines -> sichtbar.contains(eines.id())).toList();
        List<Kandidat> belege =
                erlaubte.stream().filter(eines -> zustand(eines).isPresent()).toList();
        Map<UUID, Dokument> passende =
                dokumente.finde(ich, belege.stream().map(Kandidat::id).toList(), vorfilter).stream()
                        .collect(toMap(Dokument::id, Function.identity()));

        List<Beleg> dieses = mitBetraegen(
                ich,
                belege.stream()
                        .filter(eines -> gesucht == eines.jahr() && passende.containsKey(eines.id()))
                        .toList(),
                passende);
        Map<Steuerthema, List<Beleg>> jeThema =
                dieses.stream().filter(Steuermappen::inDerMappe).collect(groupingBy(Beleg::thema));
        return new Steuermappe(
                gesucht,
                jahre(gesucht),
                Arrays.stream(Steuerthema.values())
                        .filter(jeThema::containsKey)
                        .map(thema -> thema(thema, jeThema.get(thema)))
                        .toList(),
                mitZustand(dieses, Belegzustand.VORGESCHLAGEN),
                mitZustand(dieses, Belegzustand.AUSGESCHLOSSEN),
                fehlende(gesucht, erlaubte, passende));
    }

    /** Wirft {@link io.github.damaurer.wuehlmaus.api.NichtGefunden}, wenn die Person das Dokument nicht sehen darf. */
    public Belegauskunft zu(UUID ich, long nummer) {
        Dokument dokument = dokumente.finde(ich, nummer);
        Kandidat eines = abfrage.zu(dokument.id());
        Belegzustand zustand = zustand(eines).orElse(null);
        return new Belegauskunft(
                zustand,
                zustand == null ? null : thema(eines),
                eines.jahr(),
                zustand == null
                        ? null
                        : betraege(ich, List.of(eines)).get(eines.id()).betrag());
    }

    /**
     * Gilt für alle, die das Dokument sehen, und jeder von ihnen darf es.
     *
     * @param thema {@code null} für das, was die App erkennt, ebenso {@code jahr} und {@code betrag}
     */
    void entscheide(
            UUID ich,
            long nummer,
            Wunsch wunsch,
            @Nullable Steuerthema thema,
            @Nullable Integer jahr,
            @Nullable BigDecimal betrag) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        aendere(ich, dokument, neuerStand(dokument, wunsch, thema, jahr, betrag));
    }

    /** Lehnt ab, was nicht sein kann. */
    UnaryOperator<Belegstand> neuerStand(
            UUID dokument,
            Wunsch wunsch,
            @Nullable Steuerthema thema,
            @Nullable Integer jahr,
            @Nullable BigDecimal betrag) {
        if (jahr != null) {
            gueltig(jahr);
        }
        if (betrag != null && (betrag.signum() < 0 || betrag.compareTo(BETRAG_HOECHSTENS) > 0)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("steuer.fehler.betrag"));
        }
        if (wunsch == Wunsch.AUFNEHMEN && jahr == null && abfrage.zu(dokument).jahr() == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("steuer.fehler.ohneJahr"));
        }
        BigDecimal gerundet = betrag == null ? null : betrag.setScale(2, RoundingMode.HALF_UP);
        return bisher -> bisher.mit(wunsch, thema, jahr, gerundet);
    }

    /** Für welches Jahr es damit zählt. */
    @Nullable
    Integer jahr(UUID dokument, Belegstand stand) {
        return stand.jahr() != null ? stand.jahr() : abfrage.zu(dokument).jahr();
    }

    /**
     * Zu diesem Beleg kommt im Jahr darauf keiner, oder doch.
     *
     * @param nummer die des Belegs vom Jahr davor, siehe {@link Fehlbeleg}
     */
    void setzeOhneNachfolger(UUID ich, long nummer, boolean ohne) {
        aendere(ich, dokumente.finde(ich, nummer).id(), bisher -> bisher.mitNachfolger(ohne));
    }

    private void aendere(UUID ich, UUID dokument, UnaryOperator<Belegstand> aenderung) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            wuensche.aendere(ich, dokument, aenderung);
            return null;
        }));
    }

    private int gueltig(int jahr) {
        if (jahr < FRUEHESTENS || jahr > LocalDate.now(uhr).getYear() + 1) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("steuer.fehler.jahr"));
        }
        return jahr;
    }

    private List<Integer> jahre(int gesucht) {
        int heuer = LocalDate.now(uhr).getYear();
        Set<Integer> jahre = new TreeSet<>(abfrage.jahre(heuer + 1));
        jahre.addAll(List.of(gesucht, heuer, heuer - 1));
        return jahre.stream().sorted((a, b) -> b - a).toList();
    }

    private static Optional<Belegzustand> zustand(Kandidat eines) {
        Urteil urteil = eines.urteil();
        return switch (eines.stand().wunsch()) {
            case AUFNEHMEN -> Optional.of(Belegzustand.AUFGENOMMEN);
            case AUSSCHLIESSEN -> Optional.of(Belegzustand.AUSGESCHLOSSEN);
            case OFFEN ->
                urteil == null
                        ? Optional.empty()
                        : Optional.of(urteil.sicher() ? Belegzustand.GESAMMELT : Belegzustand.VORGESCHLAGEN);
        };
    }

    private static Steuerthema thema(Kandidat eines) {
        Steuerthema eigenes = eines.stand().thema();
        return eigenes != null
                ? eigenes
                : eines.urteil() != null ? eines.urteil().thema() : Steuerthema.SONSTIGES;
    }

    private static boolean inDerMappe(Beleg beleg) {
        return beleg.zustand() == Belegzustand.AUFGENOMMEN || beleg.zustand() == Belegzustand.GESAMMELT;
    }

    private static List<Beleg> mitZustand(List<Beleg> belege, Belegzustand zustand) {
        return belege.stream().filter(beleg -> beleg.zustand() == zustand).toList();
    }

    private static Belegthema thema(Steuerthema thema, List<Beleg> belege) {
        return new Belegthema(
                thema,
                belege.stream().map(Beleg::betrag).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add),
                belege.stream().filter(beleg -> beleg.betrag() == null).count(),
                belege);
    }

    private List<Beleg> mitBetraegen(UUID ich, List<Kandidat> belege, Map<UUID, Dokument> gefundene) {
        Map<UUID, Betragsfund> betraege = betraege(ich, belege);
        Map<List<Object>, Long> bekannte = new HashMap<>();
        List<Beleg> ergebnis = new ArrayList<>();
        for (Kandidat eines : belege) {
            Dokument dokument = Objects.requireNonNull(gefundene.get(eines.id()));
            Betragsfund fund = Objects.requireNonNull(betraege.get(eines.id()));
            Beleg beleg = new Beleg(
                    dokument, thema(eines), zustand(eines).orElseThrow(), fund.betrag(), fund.abgelesen(), null);
            String absender = eines.merkmale().absender();
            if (inDerMappe(beleg) && absender != null && eines.tag() != null && fund.betrag() != null) {
                Long anderer =
                        bekannte.putIfAbsent(List.of(firma(absender), eines.tag(), fund.betrag()), dokument.nummer());
                beleg = new Beleg(dokument, beleg.thema(), beleg.zustand(), beleg.betrag(), beleg.abgelesen(), anderer);
            }
            ergebnis.add(beleg);
        }
        return ergebnis;
    }

    /** Was jemand eingetragen hat, geht vor, danach die ausgelesenen Fakten, zuletzt eindeutig Beschriftetes im Text. */
    private Map<UUID, Betragsfund> betraege(UUID ich, Collection<Kandidat> belege) {
        List<UUID> offene = belege.stream()
                .filter(eines -> eines.stand().betrag() == null)
                .map(Kandidat::id)
                .toList();
        Map<UUID, List<Fund>> funde = offene.isEmpty()
                ? Map.of()
                : fakten.betraegeUndFristen(ich, offene).stream()
                        .filter(fund -> fund.kennung().art() == Faktart.BETRAG)
                        .collect(groupingBy(fund -> fund.dokument().id()));
        return belege.stream().collect(toMap(Kandidat::id, eines -> {
            BigDecimal eigener = eines.stand().betrag();
            return eigener != null
                    ? new Betragsfund(eigener, false)
                    : betrag(eines, funde.getOrDefault(eines.id(), List.of()));
        }));
    }

    private static Betragsfund betrag(Kandidat eines, List<Fund> funde) {
        for (Pattern bezeichnung : Belegregeln.bezeichnungen(thema(eines))) {
            List<Fund> passende = funde.stream()
                    .filter(fund -> fund.angabe().bezeichnung() != null
                            && bezeichnung.matcher(fund.angabe().bezeichnung()).find())
                    .toList();
            if (!passende.isEmpty()) {
                Set<String> werte = new HashSet<>();
                passende.forEach(fund -> werte.add(fund.vergleichswert()));
                BigDecimal wert = new BigDecimal(passende.getFirst().vergleichswert());
                return werte.size() > 1 || wert.signum() <= 0
                        ? Betragsfund.KEINER
                        : new Betragsfund(
                                wert,
                                passende.stream()
                                        .allMatch(fund -> fund.angabe().vomBild()
                                                && fund.angabe().pruefung() == Pruefstand.OFFEN));
            }
        }
        return Belegregeln.betrag(thema(eines), eines.merkmale().text())
                .filter(wert -> wert.signum() > 0)
                .map(wert -> new Betragsfund(wert, eines.vomBild()))
                .orElse(Betragsfund.KEINER);
    }

    private List<Fehlbeleg> fehlende(int jahr, List<Kandidat> alle, Map<UUID, Dokument> passende) {
        LocalDate heute = LocalDate.now(uhr);
        Map<List<Object>, Kandidat> letzte = new HashMap<>();
        for (Kandidat eines : alle) {
            String absender = eines.merkmale().absender();
            if (Objects.requireNonNull(eines.jahr()) == jahr - 1
                    && absender != null
                    && eines.tag() != null
                    && zaehlt(eines)
                    && passende.containsKey(eines.id())) {
                // Nach dem Tag sortiert, es bleibt also der neueste.
                letzte.put(List.of(firma(absender), thema(eines), eines.besitz()), eines);
            }
        }
        return letzte.values().stream()
                .filter(eines -> !eines.stand().ohneNachfolger())
                .filter(eines -> !Objects.requireNonNull(eines.tag())
                        .plusYears(1)
                        .plusDays(KARENZ_TAGE)
                        .isAfter(heute))
                .filter(eines -> thema(eines).jaehrlich()
                        || alle.stream()
                                .anyMatch(anderer -> Objects.requireNonNull(anderer.jahr()) == jahr - 2
                                        && zaehlt(anderer)
                                        && gleichartig(eines, anderer)))
                .filter(eines -> alle.stream()
                        .noneMatch(anderer ->
                                Objects.requireNonNull(anderer.jahr()) == jahr && gleichartig(eines, anderer)))
                .map(eines -> new Fehlbeleg(
                        Objects.requireNonNull(passende.get(eines.id())),
                        thema(eines),
                        Objects.requireNonNull(eines.merkmale().absender()),
                        Objects.requireNonNull(eines.tag()).plusYears(1)))
                .sorted(Comparator.comparing(Fehlbeleg::thema)
                        .thenComparing(Fehlbeleg::erwartet)
                        .thenComparing(fehlt -> fehlt.dokument().nummer()))
                .toList();
    }

    private static boolean zaehlt(Kandidat eines) {
        return Stream.of(Belegzustand.AUFGENOMMEN, Belegzustand.GESAMMELT)
                .anyMatch(zustand -> zustand(eines).filter(zustand::equals).isPresent());
    }

    /** Vom selben Absender für dieselben Personen. Lieber keinen als fehlend melden, der doch da ist. */
    private static boolean gleichartig(Kandidat eines, Kandidat anderer) {
        String absender = eines.merkmale().absender();
        String andererAbsender = anderer.merkmale().absender();
        return absender != null
                && andererAbsender != null
                && firma(absender).equals(firma(andererAbsender))
                && (eines.besitz().equals(anderer.besitz())
                        || eines.besitz().isEmpty()
                        || anderer.besitz().isEmpty())
                && (zustand(anderer).isPresent() && thema(eines) == thema(anderer)
                        || Objects.equals(
                                eines.merkmale().art(), anderer.merkmale().art()));
    }

    private static String firma(String absender) {
        String klein = absender.toLowerCase(Locale.GERMAN);
        String ohne = RECHTSFORM.matcher(klein).replaceAll("").replaceAll("[^\\p{L}\\p{N}]", "");
        return ohne.isEmpty() ? klein : ohne;
    }
}
