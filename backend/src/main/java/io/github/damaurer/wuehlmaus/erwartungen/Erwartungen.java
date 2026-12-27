package io.github.damaurer.wuehlmaus.erwartungen;

import static java.util.stream.Collectors.partitioningBy;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.erwartungen.Entscheidungen.Entscheidung;
import io.github.damaurer.wuehlmaus.erwartungen.Entscheidungen.Erwartungsstand;
import io.github.damaurer.wuehlmaus.erwartungen.Entscheidungen.Wunsch;
import io.github.damaurer.wuehlmaus.erwartungen.Reihendokument.Nummernart;
import io.github.damaurer.wuehlmaus.erwartungen.Reihendokument.Reihe;
import io.github.damaurer.wuehlmaus.erwartungen.Zeitreihe.Luecken;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Dokumente, die regelmäßig kommen, und was davon fehlt. Die Reihen rechnet die App jedes Mal aus den Dokumenten, die die
 * Person sehen darf. Gespeichert ist nur, was jemand dazu entschieden hat.
 */
@Component
public class Erwartungen {

    /** Was noch länger fehlt, beschafft kaum jemand mehr. */
    private static final int JAHRE_ZURUECK = 3;

    /** Mit weniger Dokumenten erkennt die App keinen Rhythmus. */
    private static final int MINDESTENS = 3;

    /** So viele Zeichen einer Nummer genügen, um zwei Konten zu unterscheiden. */
    private static final int ZEICHEN_DER_NUMMER = 4;

    public enum Zustand {
        /** Kommt regelmäßig, aber noch hat niemand gesagt, dass die App darauf achten soll */
        VORSCHLAG,
        /** Die App meldet, wenn eines fehlt */
        ERWARTET,
        /** Kommt nicht mehr, oder niemand will erinnert werden */
        AUS
    }

    /**
     * @param dokument das neueste, mit der Nummer jedes Dokuments der Reihe findet die App auch die Erwartung
     * @param art zum Beispiel Kontoauszug
     * @param nummer die letzten Zeichen, wenn sich die Reihe nur daran von einer anderen unterscheidet
     * @param dokumente so viele gehören dazu
     * @param letztes Datum des neuesten
     * @param fehlt etwa an diesen Tagen wäre eines zu erwarten gewesen, der neueste zuerst
     * @param entfallen ebenso, aber jemand hat gesagt, dass keines fehlt
     * @param naechstes etwa dann kommt das nächste. Fehlt, wenn keines mehr erwartet wird
     */
    public record Erwartung(
            Dokument dokument,
            String art,
            String absender,
            @Nullable String nummer,
            Rhythmus rhythmus,
            Zustand zustand,
            int dokumente,
            LocalDate letztes,
            List<LocalDate> fehlt,
            List<LocalDate> entfallen,
            @Nullable LocalDate naechstes) {}

    /**
     * @param ort an diesem Dokument hängt die Entscheidung oder hinge sie
     * @param seit wann die App die Reihe erkennen konnte
     */
    record Berechnet(Erwartung erwartung, List<UUID> dokumente, UUID ort, Instant seit) {}

    private record Vorlaeufig(
            Reihe reihe,
            Zustand zustand,
            Rhythmus rhythmus,
            @Nullable Reihendokument entschieden) {}

    private final Reihenabfrage abfrage;
    private final Entscheidungen entscheidungen;
    private final Dokumente dokumente;
    private final TransactionTemplate transaktion;
    private final Clock uhr;

    Erwartungen(
            Reihenabfrage abfrage,
            Entscheidungen entscheidungen,
            Dokumente dokumente,
            TransactionTemplate transaktion,
            Clock uhr) {
        this.abfrage = abfrage;
        this.entscheidungen = entscheidungen;
        this.dokumente = dokumente;
        this.transaktion = transaktion;
        this.uhr = uhr;
    }

    /** Alle, auch abgeschaltete. Wo etwas fehlt, steht oben, danach die Vorschläge. */
    public List<Erwartung> liste(UUID ich, Vorfilter vorfilter) {
        return berechne(ich, vorfilter).stream().map(Berechnet::erwartung).toList();
    }

    List<Berechnet> berechne(UUID ich, Vorfilter vorfilter) {
        List<Berechnet> alle = berechne(ich);
        Set<UUID> passende =
                dokumente
                        .finde(
                                ich,
                                alle.stream()
                                        .map(eine -> eine.erwartung().dokument().id())
                                        .toList(),
                                vorfilter)
                        .stream()
                        .map(Dokument::id)
                        .collect(toSet());
        return alle.stream()
                .filter(eine -> passende.contains(eine.erwartung().dokument().id()))
                .sorted(Comparator.comparing(Berechnet::erwartung, REIHENFOLGE))
                .toList();
    }

    private static final Comparator<Erwartung> REIHENFOLGE = Comparator.comparing(
                    (Erwartung eine) -> eine.zustand() == Zustand.AUS)
            .thenComparing(eine -> eine.fehlt().isEmpty() || eine.zustand() != Zustand.ERWARTET)
            .thenComparing(Erwartung::zustand)
            .thenComparing(Erwartung::absender, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Erwartung::art)
            .thenComparing(eine -> eine.dokument().nummer());

    /** Gilt für alle, die das Dokument sehen, und jeder von ihnen darf es. Wirft {@link NichtGefunden} ohne Reihe. */
    void erinnere(UUID ich, long nummer, boolean erinnern) {
        Berechnet reihe = zuDokument(ich, nummer);
        Rhythmus rhythmus = reihe.erwartung().rhythmus();
        aendere(
                ich,
                reihe.ort(),
                bisher -> new Erwartungsstand(erinnern ? Wunsch.ERINNERN : Wunsch.AUS, rhythmus, bisher.entfallen()));
    }

    /**
     * Diesmal kam keines, und das ist in Ordnung.
     *
     * @param tag einer aus {@link Erwartung#fehlt} oder {@link Erwartung#entfallen}
     */
    void setzeEntfallen(UUID ich, long nummer, LocalDate tag, boolean entfallen) {
        Berechnet reihe = zuDokument(ich, nummer);
        Erwartung erwartung = reihe.erwartung();
        if (erwartung.zustand() != Zustand.ERWARTET
                || Stream.concat(erwartung.fehlt().stream(), erwartung.entfallen().stream())
                        .noneMatch(tag::equals)) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("erwartung.fehler.fehltNicht"));
        }
        if (erwartung.entfallen().contains(tag) == entfallen) {
            return;
        }
        aendere(ich, reihe.ort(), bisher -> {
            List<LocalDate> tage = new ArrayList<>(bisher.entfallen());
            tage.removeIf(einer -> Zeitreihe.istDasselbe(einer, tag, erwartung.rhythmus()));
            if (entfallen) {
                tage.add(tag);
            }
            return new Erwartungsstand(
                    bisher.wunsch(), bisher.rhythmus(), tage.stream().sorted().toList());
        });
    }

    private void aendere(UUID ich, UUID dokument, UnaryOperator<Erwartungsstand> aenderung) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            entscheidungen.aendere(ich, dokument, aenderung);
            return null;
        }));
    }

    private Berechnet zuDokument(UUID ich, long nummer) {
        UUID gesucht = dokumente.finde(ich, nummer).id();
        return berechne(ich).stream()
                .filter(eine -> eine.dokumente().contains(gesucht))
                .findFirst()
                .orElseThrow(NichtGefunden::new);
    }

    private List<Berechnet> berechne(UUID ich) {
        LocalDate heute = LocalDate.now(uhr);
        List<List<Reihendokument>> moegliche =
                Reihenbildung.gleichartige(abfrage.dokumente(heute.plusMonths(1))).stream()
                        .filter(gruppe -> gruppe.size() >= MINDESTENS
                                || gruppe.stream().anyMatch(dokument -> dokument.entscheidung() != null))
                        .toList();
        Map<UUID, Map<Nummernart, String>> nummern = abfrage.nummern(moegliche.stream()
                .flatMap(Collection::stream)
                .map(Reihendokument::id)
                .toList());
        List<Vorlaeufig> reihen = moegliche.stream()
                .map(gruppe -> gruppe.stream()
                        .map(dokument -> mitNummern(dokument, nummern.getOrDefault(dokument.id(), Map.of())))
                        .toList())
                .flatMap(gruppe -> Reihenbildung.trenne(gruppe).stream())
                .flatMap(reihe -> beurteile(reihe, heute).stream())
                .toList();
        // Der Zeilenschutz lässt nichts anderes durch. Er soll aber nur das zweite Netz sein.
        Set<UUID> sichtbar = dokumente.sichtbare(
                ich,
                reihen.stream()
                        .flatMap(eine -> eine.reihe().dokumente().stream())
                        .map(Reihendokument::id)
                        .toList());
        List<Vorlaeufig> erlaubte = reihen.stream()
                .filter(eine ->
                        eine.reihe().dokumente().stream().allMatch(dokument -> sichtbar.contains(dokument.id())))
                .toList();
        Map<UUID, Dokument> neueste =
                dokumente
                        .finde(
                                ich,
                                erlaubte.stream()
                                        .map(eine -> neuestes(eine).id())
                                        .toList())
                        .stream()
                        .collect(toMap(Dokument::id, Function.identity()));
        return erlaubte.stream().map(eine -> berechne(eine, neueste, heute)).toList();
    }

    private static Reihendokument neuestes(Vorlaeufig eine) {
        return eine.reihe().dokumente().stream()
                .max(Comparator.comparing(Reihendokument::tag))
                .orElseThrow();
    }

    private static Reihendokument mitNummern(Reihendokument dokument, Map<Nummernart, String> nummern) {
        return new Reihendokument(
                dokument.id(),
                dokument.absender(),
                dokument.art(),
                dokument.tag(),
                dokument.bekanntSeit(),
                dokument.besitz(),
                nummern,
                dokument.entscheidung());
    }

    /** Hat jemand entschieden, gilt der Rhythmus von damals. Sonst verschwände die Erwartung gerade dann, wenn viel fehlt. */
    private static Optional<Vorlaeufig> beurteile(Reihe reihe, LocalDate heute) {
        Reihendokument entschieden = reihe.dokumente().stream()
                .filter(dokument -> dokument.entscheidung() != null)
                .max(Comparator.comparing(dokument -> dokument.entscheidung().am()))
                .orElse(null);
        Entscheidung entscheidung = entschieden == null ? null : entschieden.entscheidung();
        if (entscheidung != null && entscheidung.stand().rhythmus() != null) {
            Zustand zustand = entscheidung.stand().wunsch() == Wunsch.ERINNERN ? Zustand.ERWARTET : Zustand.AUS;
            return Optional.of(
                    new Vorlaeufig(reihe, zustand, entscheidung.stand().rhythmus(), entschieden));
        }
        return Zeitreihe.erkenne(tage(reihe), heute)
                .map(rhythmus -> new Vorlaeufig(reihe, Zustand.VORSCHLAG, rhythmus, null));
    }

    private static Berechnet berechne(Vorlaeufig eine, Map<UUID, Dokument> neueste, LocalDate heute) {
        Reihe reihe = eine.reihe();
        Rhythmus rhythmus = eine.rhythmus();
        Reihendokument neuestes = neuestes(eine);
        Reihendokument entschieden = eine.entschieden();
        List<LocalDate> nichtNoetig = entschieden == null || entschieden.entscheidung() == null
                ? List.of()
                : entschieden.entscheidung().stand().entfallen();
        boolean aus = eine.zustand() == Zustand.AUS;
        Luecken luecken = Zeitreihe.luecken(tage(reihe), rhythmus, heute);
        Map<Boolean, List<LocalDate>> fehlt = luecken.fehlt().stream()
                .filter(tag -> !aus && !tag.isBefore(heute.minusYears(JAHRE_ZURUECK)))
                .filter(tag -> reihe.unklar().stream().noneMatch(einer -> Zeitreihe.istDasselbe(einer, tag, rhythmus)))
                .sorted(Comparator.reverseOrder())
                .collect(partitioningBy(
                        tag -> nichtNoetig.stream().anyMatch(einer -> Zeitreihe.istDasselbe(einer, tag, rhythmus))));
        Erwartung erwartung = new Erwartung(
                Objects.requireNonNull(neueste.get(neuestes.id())),
                neuestes.art(),
                neuestes.absender(),
                ende(reihe.nummer()),
                rhythmus,
                eine.zustand(),
                reihe.dokumente().size(),
                neuestes.tag(),
                fehlt.get(false),
                fehlt.get(true),
                aus ? null : luecken.naechstes());
        return new Berechnet(
                erwartung,
                reihe.dokumente().stream().map(Reihendokument::id).toList(),
                entschieden == null ? neuestes.id() : entschieden.id(),
                erkennbarSeit(reihe, rhythmus));
    }

    private static Instant erkennbarSeit(Reihe reihe, Rhythmus rhythmus) {
        List<Instant> zeiten = reihe.dokumente().stream()
                .map(Reihendokument::bekanntSeit)
                .sorted()
                .toList();
        return zeiten.get(Math.min(rhythmus.mindestens(), zeiten.size()) - 1);
    }

    private static List<LocalDate> tage(Reihe reihe) {
        return reihe.dokumente().stream().map(Reihendokument::tag).toList();
    }

    private static @Nullable String ende(@Nullable String nummer) {
        return nummer == null ? null : nummer.substring(Math.max(0, nummer.length() - ZEICHEN_DER_NUMMER));
    }
}
