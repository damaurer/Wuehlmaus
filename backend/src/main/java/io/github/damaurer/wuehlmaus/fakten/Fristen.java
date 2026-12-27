package io.github.damaurer.wuehlmaus.fakten;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Faktangabe;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.fakten.Fristenquelle.Vertragsfrist;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Was demnächst zu tun ist, aus den Fristen in den Dokumenten. Dass es erledigt ist, weiß die App nur, wenn es ihr
 * jemand sagt. Sonst verschwindet eine Frist erst einige Tage nach ihrem Ende von selbst.
 */
@Component
public class Fristen {

    /** Mehr zeigt die App nicht auf einmal. */
    static final int HOECHSTENS = 200;

    /** So lange steht eine abgelaufene Frist noch da, falls sie jemand übersehen hat. */
    static final int TAGE_DANACH = 7;

    /** So lange steht eine Rechnung noch da, die schon vor ihrer Frist in der App war und die niemand abgehakt hat. */
    static final int RECHNUNG_TAGE_DANACH = 90;

    /** Was später endet, steht nicht an. Oft ist es auch nur falsch gelesen. */
    private static final int TAGE_VORAUS = 365;

    /** So nah muss ein Kündigungstag sein, damit er unter den Verträgen steht. */
    static final int KUENDIGUNG_TAGE_VORAUS = 90;

    /** Worum es bei einer Frist geht. Steht eine zweimal da, zählt die erste Art, die passt. */
    public enum Fristart {
        /** Bis dahin lässt sich ein Vertrag kündigen */
        KUENDIGUNG,
        /** Bis dahin ist etwas zu bezahlen */
        ZAHLUNG,
        /** Bis dahin lässt sich Einspruch gegen einen Steuerbescheid einlegen. Den Tag rechnet die App aus */
        EINSPRUCH,
        /** An diesem Tag findet etwas statt. Zu tun ist bis dahin nichts, siehe {@link Terminregeln} */
        TERMIN,
        SONSTIGE
    }

    /** Warum eine ausgerechnete Frist nicht sicher ist. */
    public enum Zweifel {
        /** Das Bescheiddatum ist von einem Bild abgelesen */
        UNGEPRUEFT,
        /** Im Bescheid stehen mehrere Tage, die es sein könnten. Gerechnet ist mit dem frühesten */
        MEHRERE_TAGE,
        /** Wohl elektronisch bekommen, aber der Tag der Bereitstellung fehlt */
        BEREITSTELLUNG_FEHLT,
        /** Ohne Bundesland zählen nur Feiertage, die überall gelten */
        BUNDESLAND_FEHLT
    }

    /**
     * Wie die App auf das Ende einer Einspruchsfrist kommt, siehe {@link Einspruchsfrist}.
     *
     * @param bescheid Datum des Bescheids
     * @param elektronisch zum Datenabruf bereitgestellt, nicht mit der Post geschickt
     * @param bereitgestellt fehlt, solange es niemand gesagt hat
     * @param bekanntgabe an diesem Tag gilt der Bescheid als bekannt gegeben
     * @param kalendertag dann steht der Eintrag im Kalender, einige Tage vor dem Ende
     * @param zweifel leer, wenn alles feststeht
     */
    public record Rechenweg(
            LocalDate bescheid,
            boolean elektronisch,
            @Nullable LocalDate bereitgestellt,
            LocalDate bekanntgabe,
            LocalDate kalendertag,
            List<Zweifel> zweifel,
            LocalDate rechtsstand) {}

    /** @param person wer es gesagt hat. Fehlt, wenn es das Konto nicht mehr gibt */
    public record Erledigung(@Nullable String person, LocalDate am) {}

    /**
     * @param tag an ihm endet die Frist
     * @param tage bis dahin. 0 ist heute, darunter ist sie vorbei
     * @param angabe die Frist, wie sie im Dokument steht, mit Fundstelle
     * @param betrag was zu bezahlen ist. Fehlt, wenn es sich nicht eindeutig sagen lässt
     * @param erledigt fehlt, solange sie offen ist
     * @param rechenweg nur bei {@link Fristart#EINSPRUCH}. Die Angabe ist dann das Bescheiddatum
     * @param ausVertrag ein ausgerechneter Kündigungstag, siehe {@link Fristenquelle}. Er steht so nicht im Dokument, die
     *     Angabe hat deshalb keine Fundstelle
     * @param uhrzeit wie „19:30“. Fehlt, wenn keine gleich hinter dem Tag steht
     */
    public record Frist(
            LocalDate tag,
            int tage,
            Fristart art,
            Dokument dokument,
            Faktangabe angabe,
            @Nullable Faktangabe betrag,
            @Nullable Erledigung erledigt,
            @Nullable Rechenweg rechenweg,
            boolean ausVertrag,
            @Nullable String uhrzeit) {

        /** Worum es geht. */
        public Text was() {
            return rechenweg != null
                    ? Text.von("frist.einspruch")
                    : ausVertrag ? Text.von("frist.vertrag") : angabe.was();
        }
    }

    /**
     * @param anzahl so viele sind es insgesamt
     * @param fristen höchstens {@link #HOECHSTENS}, die früheste zuerst
     */
    public record Fristenliste(long anzahl, List<Frist> fristen) {

        /** Nur die ersten, die Anzahl bleibt. */
        public Fristenliste erste(int hoechstens) {
            return new Fristenliste(anzahl, fristen.stream().limit(hoechstens).toList());
        }
    }

    /**
     * Woran sich eine Frist auch dann wiederfinden lässt, wenn das Dokument neu gelesen ist.
     *
     * @param gelesen Vergleichswerte aller Angaben, aus denen sie besteht, sortiert. Nach einer Berichtigung können
     *     es mehrere sein
     */
    record Merkmal(UUID dokument, Fristart art, List<String> gelesen) {}

    /** Eine Frist mit allem, was die Oberfläche nicht braucht. */
    record Fristfund(Merkmal merkmal, Frist frist) {}

    private record Stelle(UUID dokument, String tag) {}

    private record Erledigt(UUID dokument, Fristart art, String gelesen) {}

    /** So viele Tage vor dem Ende steht ein Einspruch im Kalender. */
    private static final int TAGE_VOR_EINSPRUCH = 7;

    /** Mehr liegt nie zwischen Bescheiddatum und Fristende, auch nicht mit Feiertagen. */
    private static final int EINSPRUCH_HOECHSTENS_TAGE = 60;

    private static final DateTimeFormatter AUSGESCHRIEBEN = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    // Wie das Dokument oder das LLM eine Frist oder einen Betrag nennt.
    private static final Pattern KUENDIGUNG = muster("kündig");
    private static final Pattern ZAHLUNG = muster("(?<!an)zahl|anzahlung|fällig|überweis|begleich|skonto");
    private static final Pattern SKONTO = muster("skonto");
    private static final Pattern KEINE_ZAHLUNG =
            muster("wider|einspruch|einwend|rückgabe|umtausch|garantie|gewähr|reklam|angebot|gültig");

    /** Lieber was noch offen ist als die ganze Rechnung. */
    private static final List<Pattern> ZU_ZAHLEN = List.of(
            muster("zahlbetrag|zu zahl|zahlender|nachzahlung|restbetrag|offener betrag|forderung"),
            muster("(?:rechnungs|gesamt|end|brutto)-?(?:betrag|summe)|^(?:betrag|summe)$"));

    private final Faktenauskunft fakten;
    private final Dokumente dokumente;
    private final Bereitstellung bereitstellung;
    private final Bundeslandwahl bundesland;
    private final List<Fristenquelle> quellen;
    private final JdbcClient jdbc;
    private final Clock uhr;

    Fristen(
            Faktenauskunft fakten,
            Dokumente dokumente,
            Bereitstellung bereitstellung,
            Bundeslandwahl bundesland,
            List<Fristenquelle> quellen,
            JdbcClient jdbc,
            Clock uhr) {
        this.bereitstellung = bereitstellung;
        this.bundesland = bundesland;
        this.fakten = fakten;
        this.dokumente = dokumente;
        this.quellen = quellen;
        this.jdbc = jdbc;
        this.uhr = uhr;
    }

    /**
     * @param art {@code null} für alle. Kündigungstage kommen für sich allein nur, wenn sie nah sind. Rechnungen bleiben
     *     für sich allein länger stehen als zwischen den anderen Fristen
     */
    public Fristenliste liste(UUID ich, Vorfilter vorfilter, @Nullable Fristart art) {
        return nurArt(offene(imBlick(ich, vorfilter, art)), art);
    }

    /** Was sonst jetzt dastünde, aber schon erledigt ist. */
    Fristenliste erledigte(UUID ich, Vorfilter vorfilter, @Nullable Fristart art) {
        return nurArt(
                imBlick(ich, vorfilter, art)
                        .filter(frist -> frist.erledigt() != null)
                        .toList(),
                art);
    }

    /**
     * Fristen, die erst seitdem gelesen wurden oder um deren Dokument sich die Person erst seitdem kümmert. Was in
     * wenigen Tagen endet, fehlt, denn daran erinnern schon die {@link EndendeFristen}.
     */
    List<Frist> neue(UUID ich, Vorfilter vorfilter, Instant seit) {
        List<Frist> spaetere = alle(ich, vorfilter).stream()
                .filter(frist -> frist.tage() > EndendeFristen.TAGE_VORHER)
                .toList();
        Set<UUID> neue = neueAngaben(ich, spaetere, seit);
        return spaetere.stream()
                .filter(frist -> neue.contains(frist.angabe().id()))
                .toList();
    }

    /** Welche Angaben dieser Fristen für die Person nach diesem Zeitpunkt dazukamen. */
    Set<UUID> neueAngaben(UUID ich, List<Frist> fristen, Instant seit) {
        return fristen.isEmpty()
                ? Set.of()
                : jdbc.sql("""
                        select f.id from fakt f
                         where f.id = any (:ids) and (uuid_extract_timestamp(f.id) > :seit or exists (
                           select from dokument_neu n
                            where n.dokument_id = f.dokument_id and n.person_id = :ich and n.seit > :seit))
                        """)
                        .param(
                                "ids",
                                fristen.stream()
                                        .map(frist -> frist.angabe().id())
                                        .toArray(UUID[]::new))
                        .param("ich", ich)
                        .param("seit", seit.atOffset(ZoneOffset.UTC))
                        .query(UUID.class)
                        .set();
    }

    /** Alle offenen, die ab heute und in höchstens so vielen Tagen enden. */
    List<Frist> bald(UUID ich, Vorfilter vorfilter, int tageVoraus) {
        LocalDate heute = LocalDate.now(uhr);
        LocalDate bis = heute.plusDays(tageVoraus);
        return offene(zwischen(ich, vorfilter, heute, bis, bis));
    }

    /**
     * Alle offenen von heute und morgen, dazu gerade vergangene. Ein Termin, der vorbei ist, fehlt, ebenso eine Frist,
     * die beim Einlesen schon vorbei war.
     */
    List<Frist> faellige(UUID ich, Vorfilter vorfilter) {
        LocalDate heute = LocalDate.now(uhr);
        LocalDate morgen = heute.plusDays(1);
        return offene(zwischen(ich, vorfilter, heute.minusDays(TAGE_DANACH), morgen, morgen)
                .filter(frist -> frist.tage() >= 0 || frist.art() != Fristart.TERMIN && warVorherDa(frist)));
    }

    /** Alles, was an diesen Tagen im Kalender steht, auch Vergangenes und Erledigtes, das früheste zuerst. */
    List<Frist> kalender(UUID ich, Vorfilter vorfilter, LocalDate von, LocalDate bis) {
        return zwischen(ich, vorfilter, von, bis, bis).toList();
    }

    /** Alle offenen, für mehrere Listen auf einmal, siehe {@link #nurArt}. */
    public List<Frist> alle(UUID ich, Vorfilter vorfilter) {
        return offene(imBlick(ich, vorfilter, null));
    }

    /**
     * Wirft {@link NichtGefunden}, auch wenn das Dokument inzwischen neu gelesen ist und die Angabe deshalb fehlt.
     *
     * @param angabe Id der Angabe, mit der die Liste die Frist zeigt
     */
    Fristfund finde(UUID ich, long nummer, UUID angabe) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        return Stream.concat(
                        Stream.concat(gelesene(ich, dokument).stream(), ausDaten(fakten.daten(ich, dokument)).stream()),
                        Stream.concat(
                                ausBescheiden(fakten.bescheiddaten(ich, Set.of(dokument)))
                                        .map(Berechnet::fund),
                                angabe.equals(dokument) ? ausVertraegen(ich, Vorfilter.ALLE) : Stream.empty()))
                .filter(fund -> fund.frist().angabe().id().equals(angabe))
                .findFirst()
                .orElseThrow(NichtGefunden::new);
    }

    /** Alles, was mit dieser Frist zusammen erledigt ist. Wer mit Skonto zahlt, muss später nicht noch einmal zahlen. */
    Merkmal zuErledigen(UUID ich, long nummer, UUID angabe) {
        Merkmal merkmal = finde(ich, nummer, angabe).merkmal();
        if (merkmal.art() != Fristart.ZAHLUNG) {
            return merkmal;
        }
        List<Fristfund> zahlungen = zahlungsfunde(ich, merkmal.dokument());
        return zahlungen.stream().noneMatch(Fristen::nenntSkonto)
                ? merkmal
                : new Merkmal(
                        merkmal.dokument(),
                        merkmal.art(),
                        zahlungen.stream()
                                .flatMap(fund -> fund.merkmal().gelesen().stream())
                                .distinct()
                                .sorted()
                                .toList());
    }

    /** Alle Tage zum Bezahlen, die in einem Dokument stehen, auch längst vergangene, der früheste zuerst. */
    public List<Frist> zahlungen(UUID ich, long nummer) {
        return zahlungsfunde(ich, dokumente.finde(ich, nummer).id()).stream()
                .map(Fristfund::frist)
                .toList();
    }

    /** Bis wann ein Dokument beantwortet sein will: die früheste offene Frist ab heute, an der nichts zu bezahlen ist. */
    public Optional<LocalDate> antwort(UUID ich, long nummer) {
        return gelesene(ich, dokumente.finde(ich, nummer).id()).stream()
                .map(Fristfund::frist)
                .filter(frist -> frist.erledigt() == null && frist.tage() >= 0 && frist.art() != Fristart.ZAHLUNG)
                .map(Frist::tag)
                .min(Comparator.naturalOrder());
    }

    private List<Fristfund> zahlungsfunde(UUID ich, UUID dokument) {
        return gelesene(ich, dokument).stream()
                .filter(fund -> fund.frist().art() == Fristart.ZAHLUNG)
                .sorted(Comparator.comparing(fund -> fund.frist().tag()))
                .toList();
    }

    private List<Fristfund> gelesene(UUID ich, UUID dokument) {
        return ausFunden(
                ich,
                fakten.betraegeUndFristen(ich, Set.of(dokument)).stream()
                        .filter(fund -> fund.kennung().art() == Faktart.FRIST && hatTag(fund))
                        .toList());
    }

    private static boolean nenntSkonto(Fristfund fund) {
        String bezeichnung = fund.frist().angabe().bezeichnung();
        return bezeichnung != null && SKONTO.matcher(bezeichnung).find();
    }

    private static List<Frist> offene(Stream<Frist> fristen) {
        return fristen.filter(frist -> frist.erledigt() == null).toList();
    }

    private Stream<Frist> imBlick(UUID ich, Vorfilter vorfilter, @Nullable Fristart art) {
        LocalDate heute = LocalDate.now(uhr);
        if (art == Fristart.ZAHLUNG) {
            return ausFunden(
                            ich,
                            fakten.fristen(
                                    ich, vorfilter, heute.minusDays(RECHNUNG_TAGE_DANACH), heute.plusDays(TAGE_VORAUS)))
                    .stream()
                    .map(Fristfund::frist)
                    .filter(frist -> frist.tage() >= -TAGE_DANACH || warVorherDa(frist))
                    .sorted(Comparator.comparing(Frist::tag));
        }
        // Wer einen Kündigungstag übernommen hat, will ihn auch dann sehen, wenn er noch weit weg ist.
        return zwischen(ich, vorfilter, heute.minusDays(TAGE_DANACH), heute.plusDays(TAGE_VORAUS), LocalDate.MAX)
                // Nach einem Termin ist nichts mehr nachzuholen.
                .filter(frist -> frist.art() != Fristart.TERMIN || frist.tage() >= 0);
    }

    /** Sonst stünde nach dem ersten Einlesen jede alte Rechnung als offen da. */
    private boolean warVorherDa(Frist frist) {
        return !frist.dokument()
                .erstelltAm()
                .atZone(uhr.getZone())
                .toLocalDate()
                .isAfter(frist.tag());
    }

    /** @param vertraegeBis so weit reichen die Kündigungstage aus {@link Fristenquelle} */
    private Stream<Frist> zwischen(
            UUID ich, Vorfilter vorfilter, LocalDate von, LocalDate bis, LocalDate vertraegeBis) {
        Stream<Frist> einsprueche = ausBescheiden(
                        fakten.bescheiddaten(ich, vorfilter, von.minusDays(EINSPRUCH_HOECHSTENS_TAGE), bis))
                .filter(berechnet -> !berechnet.spaetestens().isBefore(von)
                        && !berechnet.fund().frist().tag().isAfter(bis))
                .map(berechnet -> berechnet.fund().frist());
        List<Frist> gelesen = ausFunden(ich, fakten.fristen(ich, vorfilter, von, bis)).stream()
                .map(Fristfund::frist)
                .toList();
        // Steht derselbe Kündigungstag auch im Dokument, reicht er einmal.
        Set<Stelle> kuendigungen = gelesen.stream()
                .filter(frist -> frist.art() == Fristart.KUENDIGUNG)
                .map(frist -> new Stelle(frist.dokument().id(), frist.tag().toString()))
                .collect(toSet());
        Stream<Frist> ausVertraegen = ausVertraegen(ich, vorfilter)
                .map(Fristfund::frist)
                .filter(frist -> !frist.tag().isBefore(von) && !frist.tag().isAfter(vertraegeBis))
                .filter(frist -> !kuendigungen.contains(
                        new Stelle(frist.dokument().id(), frist.tag().toString())));
        // Mal liest das LLM denselben Tag als Frist, mal als Datum. Steht beides da, reicht die Frist.
        Set<Stelle> fristtage = gelesen.stream()
                .map(frist -> new Stelle(frist.dokument().id(), frist.tag().toString()))
                .collect(toSet());
        Stream<Frist> termine = ausDaten(fakten.daten(ich, vorfilter, von, bis)).stream()
                .map(Fristfund::frist)
                .filter(frist -> !fristtage.contains(
                        new Stelle(frist.dokument().id(), frist.tag().toString())));
        return Stream.of(gelesen.stream(), termine, einsprueche, ausVertraegen)
                .flatMap(Function.identity())
                .sorted(Comparator.comparing(Frist::tag)
                        .thenComparing(Frist::uhrzeit, Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    private Stream<Fristfund> ausVertraegen(UUID ich, Vorfilter vorfilter) {
        List<Vertragsfrist> berechnet = quellen.stream()
                .flatMap(quelle -> quelle.kuendigungsfristen(ich, vorfilter).stream())
                .toList();
        Map<Erledigt, Erledigung> erledigt =
                erledigt(berechnet.stream().map(frist -> frist.dokument().id()).toArray(UUID[]::new));
        LocalDate heute = LocalDate.now(uhr);
        return berechnet.stream().map(frist -> {
            Dokument dokument = frist.dokument();
            // Läuft der Vertrag weiter, ist der nächste Kündigungstag wieder offen.
            Merkmal merkmal = new Merkmal(
                    dokument.id(), Fristart.KUENDIGUNG, List.of(frist.tag().toString()));
            return new Fristfund(
                    merkmal,
                    new Frist(
                            frist.tag(),
                            (int) ChronoUnit.DAYS.between(heute, frist.tag()),
                            Fristart.KUENDIGUNG,
                            dokument,
                            ohneFundstelle(dokument, frist.tag()),
                            null,
                            erledigt(merkmal, erledigt),
                            null,
                            true,
                            null));
        });
    }

    private static Faktangabe ohneFundstelle(Dokument dokument, LocalDate tag) {
        return new Faktangabe(
                dokument.id(),
                dokument.nummer(),
                Faktart.FRIST,
                null,
                AUSGESCHRIEBEN.format(tag),
                Pruefstand.TEXT,
                false,
                null,
                List.of(),
                false,
                false,
                null,
                null,
                1,
                0,
                0);
    }

    /** @param spaetestens Ende mit dem spätesten Tag, der das Bescheiddatum sein könnte */
    private record Berechnet(Fristfund fund, LocalDate spaetestens) {}

    /** @param funde Bescheiddaten, das früheste zuerst */
    private Stream<Berechnet> ausBescheiden(List<Fund> funde) {
        if (funde.isEmpty()) {
            return Stream.empty();
        }
        Bundesland land = bundesland.gewaehlt().orElse(null);
        Map<UUID, LocalDate> bereitgestellt = bereitstellung.zu(List.of(ids(funde)));
        Map<Erledigt, Erledigung> erledigt = erledigt(ids(funde));
        return funde.stream()
                .collect(groupingBy(fund -> fund.dokument().id(), LinkedHashMap::new, toList()))
                .entrySet()
                .stream()
                .flatMap(bescheid ->
                        berechne(bescheid.getValue(), bereitgestellt.get(bescheid.getKey()), land, erledigt).stream());
    }

    private Optional<Berechnet> berechne(
            List<Fund> alle,
            @Nullable LocalDate bereitgestellt,
            @Nullable Bundesland land,
            Map<Erledigt, Erledigung> erledigt) {
        List<Fund> geprueft = alle.stream()
                .filter(fund -> fund.angabe().pruefung() == Pruefstand.MENSCH)
                .toList();
        List<Fund> moegliche = geprueft.isEmpty() ? alle : geprueft;
        Fund erster = moegliche.getFirst();
        LocalDate bescheid = LocalDate.parse(erster.vergleichswert());
        LocalDate letzter = LocalDate.parse(moegliche.getLast().vergleichswert());
        if (bescheid.isBefore(Einspruchsfrist.AB)) {
            return Optional.empty();
        }
        // Was als Text in der Datei steht, kam nicht auf Papier.
        boolean elektronisch = bereitgestellt != null || !erster.angabe().vomBild();
        Function<LocalDate, Einspruchsfrist> rechnung = tag -> elektronisch
                ? Einspruchsfrist.nachDatenabruf(bereitgestellt == null ? tag : bereitgestellt, land)
                : Einspruchsfrist.nachBrief(tag, land);
        Einspruchsfrist frist = rechnung.apply(bescheid);

        List<Zweifel> zweifel = new ArrayList<>();
        if (bereitgestellt == null) {
            if (erster.angabe().pruefung() == Pruefstand.OFFEN) {
                zweifel.add(Zweifel.UNGEPRUEFT);
            }
            if (!letzter.equals(bescheid)) {
                zweifel.add(Zweifel.MEHRERE_TAGE);
            }
            if (elektronisch) {
                zweifel.add(Zweifel.BEREITSTELLUNG_FEHLT);
            }
        }
        if (land == null) {
            zweifel.add(Zweifel.BUNDESLAND_FEHLT);
        }

        LocalDate heute = LocalDate.now(uhr);
        LocalDate vorher = frist.ende().minusDays(TAGE_VOR_EINSPRUCH);
        LocalDate kalendertag = !vorher.isBefore(heute) ? vorher : heute.isBefore(frist.ende()) ? heute : frist.ende();
        UUID dokument = erster.dokument().id();
        Merkmal merkmal = new Merkmal(
                dokument,
                Fristart.EINSPRUCH,
                alle.stream()
                        .map(fund -> fund.kennung().gelesen())
                        .distinct()
                        .sorted()
                        .toList());
        return Optional.of(new Berechnet(
                new Fristfund(
                        merkmal,
                        new Frist(
                                frist.ende(),
                                (int) ChronoUnit.DAYS.between(heute, frist.ende()),
                                Fristart.EINSPRUCH,
                                erster.dokument(),
                                erster.angabe(),
                                null,
                                erledigt(merkmal, erledigt),
                                new Rechenweg(
                                        bescheid,
                                        elektronisch,
                                        bereitgestellt,
                                        frist.bekanntgabe(),
                                        kalendertag,
                                        List.copyOf(zweifel),
                                        Einspruchsfrist.RECHTSSTAND),
                                false,
                                null)),
                rechnung.apply(letzter).ende()));
    }

    private static @Nullable Erledigung erledigt(Merkmal merkmal, Map<Erledigt, Erledigung> erledigt) {
        return merkmal.gelesen().stream()
                .map(gelesen -> erledigt.get(new Erledigt(merkmal.dokument(), merkmal.art(), gelesen)))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    /** „2026-03“ ist nur ein Monat. */
    private static boolean hatTag(Fund fund) {
        return fund.vergleichswert().length() == 10;
    }

    public static Fristenliste nurArt(List<Frist> alle, @Nullable Fristart art) {
        List<Frist> passende = alle.stream()
                .filter(frist -> art == null || frist.art() == art)
                .filter(frist -> art != Fristart.KUENDIGUNG || frist.tage() <= KUENDIGUNG_TAGE_VORAUS)
                .toList();
        return new Fristenliste(passende.size(), passende).erste(HOECHSTENS);
    }

    private List<Fristfund> ausFunden(UUID ich, List<Fund> funde) {
        Set<UUID> rechnungen = rechnungen(funde);
        // Oft steht derselbe Tag mehrmals in einem Dokument, zum Beispiel oben und im Text.
        Map<Stelle, Map<Fristart, List<Fund>>> jeStelle = new LinkedHashMap<>();
        for (Fund fund : funde) {
            Fristart art =
                    art(fund.angabe(), rechnungen.contains(fund.dokument().id()));
            jeStelle.computeIfAbsent(
                            new Stelle(fund.dokument().id(), fund.vergleichswert()), s -> new EnumMap<>(Fristart.class))
                    .computeIfAbsent(art, a -> new ArrayList<>())
                    .add(fund);
        }
        jeStelle.values().stream().filter(arten -> arten.size() > 1).forEach(arten -> arten.remove(Fristart.SONSTIGE));

        Map<UUID, List<Fund>> angaben = zuZahlungen(ich, jeStelle.values());
        Map<Erledigt, Erledigung> erledigt = erledigt(ids(funde));
        Map<UUID, String> danach = fakten.danach(funde, Terminregeln.ZEICHEN_DANACH);
        LocalDate heute = LocalDate.now(uhr);
        List<Fristfund> fristen = new ArrayList<>();
        jeStelle.forEach((stelle, arten) -> arten.forEach((art, gleiche) -> {
            Fund fund = gleiche.getFirst();
            Merkmal merkmal = new Merkmal(
                    stelle.dokument(),
                    art,
                    gleiche.stream()
                            .map(einer -> einer.kennung().gelesen())
                            .distinct()
                            .sorted()
                            .toList());
            LocalDate tag = LocalDate.parse(stelle.tag());
            Fund betrag = art == Fristart.ZAHLUNG
                    ? betrag(angaben.getOrDefault(stelle.dokument(), List.of()), rechnungen.contains(stelle.dokument()))
                    : null;
            if (betrag == null || new BigDecimal(betrag.vergleichswert()).signum() > 0) {
                fristen.add(new Fristfund(
                        merkmal,
                        new Frist(
                                tag,
                                (int) ChronoUnit.DAYS.between(heute, tag),
                                art,
                                fund.dokument(),
                                fund.angabe(),
                                betrag == null ? null : betrag.angabe(),
                                erledigt(merkmal, erledigt),
                                null,
                                false,
                                uhrzeit(gleiche, danach))));
            }
        }));
        return fristen;
    }

    private static @Nullable String uhrzeit(List<Fund> gleiche, Map<UUID, String> danach) {
        return gleiche.stream()
                .map(fund -> danach.getOrDefault(fund.angabe().id(), ""))
                .flatMap(text -> Terminregeln.uhrzeit(text).stream())
                .map(LocalTime::toString)
                .findFirst()
                .orElse(null);
    }

    /** Was davon ein Termin ist. Steht derselbe Tag mehrmals in einem Dokument, erscheint er einmal. */
    private List<Fristfund> ausDaten(List<Fund> daten) {
        List<Fund> kuenftige = daten.stream().filter(this::liegtNachDemDokument).toList();
        Map<UUID, String> danach = fakten.danach(kuenftige, Terminregeln.ZEICHEN_DANACH);
        Map<Stelle, List<Fund>> jeStelle = kuenftige.stream()
                .filter(fund -> Terminregeln.istTermin(
                        fund.angabe().bezeichnung(),
                        danach.getOrDefault(fund.angabe().id(), "")))
                .collect(groupingBy(
                        fund -> new Stelle(fund.dokument().id(), fund.vergleichswert()), LinkedHashMap::new, toList()));
        Map<Erledigt, Erledigung> erledigt = erledigt(ids(kuenftige));
        LocalDate heute = LocalDate.now(uhr);
        return jeStelle.entrySet().stream()
                .map(eintrag -> {
                    List<Fund> gleiche = eintrag.getValue();
                    Fund fund = gleiche.getFirst();
                    LocalDate tag = LocalDate.parse(eintrag.getKey().tag());
                    Merkmal merkmal = new Merkmal(
                            fund.dokument().id(),
                            Fristart.TERMIN,
                            gleiche.stream()
                                    .map(einer -> einer.kennung().gelesen())
                                    .distinct()
                                    .sorted()
                                    .toList());
                    return new Fristfund(
                            merkmal,
                            new Frist(
                                    tag,
                                    (int) ChronoUnit.DAYS.between(heute, tag),
                                    Fristart.TERMIN,
                                    fund.dokument(),
                                    fund.angabe(),
                                    null,
                                    erledigt(merkmal, erledigt),
                                    null,
                                    false,
                                    uhrzeit(gleiche, danach)));
                })
                .toList();
    }

    /** Ein Brief lädt nicht zu etwas ein, das schon vorbei ist. Meist ist es dann der Tag des Briefs selbst. */
    private boolean liegtNachDemDokument(Fund fund) {
        Dokument dokument = fund.dokument();
        LocalDate stand = dokument.datum() != null
                ? dokument.datum()
                : dokument.erstelltAm().atZone(uhr.getZone()).toLocalDate().minusDays(1);
        return LocalDate.parse(fund.vergleichswert()).isAfter(stand);
    }

    private Map<UUID, List<Fund>> zuZahlungen(UUID ich, Collection<Map<Fristart, List<Fund>>> fristen) {
        Set<UUID> dokumente = fristen.stream()
                .filter(arten -> arten.containsKey(Fristart.ZAHLUNG))
                .map(arten -> arten.get(Fristart.ZAHLUNG).getFirst().dokument().id())
                .collect(toSet());
        return dokumente.isEmpty()
                ? Map.of()
                : fakten.betraegeUndFristen(ich, dokumente).stream()
                        .collect(groupingBy(fund -> fund.dokument().id()));
    }

    private Map<Erledigt, Erledigung> erledigt(UUID[] dokumente) {
        Map<Erledigt, Erledigung> ergebnis = new HashMap<>();
        if (dokumente.length > 0) {
            jdbc.sql("""
                            select e.dokument_id, e.art, e.gelesen, e.erledigt_am, p.name
                              from frist_erledigt e left join person p on p.id = e.person_id
                             where e.dokument_id = any (?)
                            """).param(dokumente).query(satz -> {
                ergebnis.put(
                        new Erledigt(
                                satz.getObject("dokument_id", UUID.class),
                                Fristart.valueOf(satz.getString("art").toUpperCase(Locale.ROOT)),
                                satz.getString("gelesen")),
                        new Erledigung(
                                satz.getString("name"),
                                satz.getObject("erledigt_am", OffsetDateTime.class)
                                        .atZoneSameInstant(uhr.getZone())
                                        .toLocalDate()));
            });
        }
        return ergebnis;
    }

    private static UUID[] ids(List<Fund> funde) {
        return funde.stream().map(fund -> fund.dokument().id()).distinct().toArray(UUID[]::new);
    }

    private Set<UUID> rechnungen(List<Fund> funde) {
        return funde.isEmpty()
                ? Set.of()
                : jdbc.sql("""
                        select d.id from dokument d join dokumenttyp t on t.id = d.dokumenttyp_id
                         where d.id = any (?) and t.name in ('Rechnung', 'Mahnung')
                        """).param(ids(funde)).query(UUID.class).set();
    }

    /** @param rechnung dann ist jede Frist eine zum Bezahlen, die nicht ausdrücklich etwas anderes sagt */
    static Fristart art(@Nullable String bezeichnung, boolean rechnung) {
        String name = bezeichnung == null ? "" : bezeichnung;
        return KUENDIGUNG.matcher(name).find()
                ? Fristart.KUENDIGUNG
                : ZAHLUNG.matcher(name).find()
                                || rechnung && !KEINE_ZAHLUNG.matcher(name).find()
                        ? Fristart.ZAHLUNG
                        : Fristart.SONSTIGE;
    }

    private static Fristart art(Faktangabe angabe, boolean rechnung) {
        return art(angabe.bezeichnung(), rechnung);
    }

    /**
     * Der eine Betrag, um den es geht. Bei Raten und Skonto gehört zu jedem Tag ein anderer, und welcher, steht nicht
     * fest. Dann nennt die App lieber keinen.
     */
    private static @Nullable Fund betrag(List<Fund> angaben, boolean rechnung) {
        Betragswahl wahl = zahlbetrag(angaben, rechnung);
        return wahl.tage() == 1
                        && wahl.moegliche().stream()
                                        .map(Fund::vergleichswert)
                                        .distinct()
                                        .count()
                                == 1
                ? wahl.moegliche().getFirst()
                : null;
    }

    /**
     * @param tage so viele verschiedene Tage zum Bezahlen nennt das Dokument
     * @param moegliche Beträge, die am ehesten zu zahlen sind. Leer, wenn keiner danach klingt
     */
    public record Betragswahl(int tage, List<Fund> moegliche) {}

    /** @param angaben alle Beträge und Fristen eines Dokuments */
    public static Betragswahl zahlbetrag(List<Fund> angaben, boolean rechnung) {
        long tage = angaben.stream()
                .filter(fund ->
                        fund.kennung().art() == Faktart.FRIST && art(fund.angabe(), rechnung) == Fristart.ZAHLUNG)
                .map(Fund::vergleichswert)
                .distinct()
                .count();
        for (Pattern name : ZU_ZAHLEN) {
            List<Fund> passende = angaben.stream()
                    .filter(fund -> fund.kennung().art() == Faktart.BETRAG
                            && fund.angabe().bezeichnung() != null
                            && name.matcher(fund.angabe().bezeichnung()).find())
                    .toList();
            if (!passende.isEmpty()) {
                return new Betragswahl((int) tage, passende);
            }
        }
        return new Betragswahl((int) tage, List.of());
    }

    private static Pattern muster(String ausdruck) {
        return Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
