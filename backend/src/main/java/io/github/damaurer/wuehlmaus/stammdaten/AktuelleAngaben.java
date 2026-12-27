package io.github.damaurer.wuehlmaus.stammdaten;

import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Gesucht;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Wertverlauf;
import io.github.damaurer.wuehlmaus.stammdaten.Angabenvorschlaege.Abgelehntes;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Eintrag;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Reihe;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Welcher Wert heute gilt, gleich für Formulare, Chat und Schreiben. Verglichen werden die eigenen Angaben der Person mit
 * denen aus Dokumenten, die sie sehen darf. Der jüngste gültige gewinnt, und was dagegen spricht, steht dabei.
 */
@Component
public class AktuelleAngaben {

    /** Warum sich ein zweiter Blick lohnt. */
    public enum Hinweis {
        /** Der einzige Wert ist abgelaufen, oder ein neuerer als der geltende */
        ABGELAUFEN,
        /** Ein neueres Dokument nennt einen anderen Wert, als die Person angegeben hat */
        NEUER_ALS_ANGABE,
        /** Dokumente aus derselben Zeit nennen verschiedene Werte */
        WIDERSPRUCH,
        /** Bis vor Kurzem galt ein anderer */
        GEWECHSELT
    }

    /**
     * @param seit fehlt, wenn es niemand weiß oder der Wert schon immer gilt. Aus einem Dokument ohne eigene Angabe dazu
     *     dessen Datum
     * @param bestaetigt die Person hat ihn selbst eingetragen oder übernommen
     * @param ungeprueft von einem Bild abgelesen
     * @param fund wo er steht. Fehlt, wenn er nur in den eigenen Angaben steht
     */
    public record Angabenwert(
            String wert,
            @Nullable LocalDate seit,
            @Nullable LocalDate gueltigBis,
            boolean bestaetigt,
            boolean ungeprueft,
            @Nullable Fund fund) {}

    /**
     * @param gilt fehlt, wenn nichts bekannt oder alles abgelaufen ist
     * @param hinweis fehlt, wenn nichts dagegen spricht
     * @param andere Werte, um die es im Hinweis geht, der wichtigste zuerst
     * @param weitere was sonst in Dokumenten steht, auch Früheres und Künftiges, ohne Abgelehntes
     * @param abgelehnte in Dokumenten gefunden, stimmen laut der Person aber nicht
     */
    public record AktuelleAngabe(
            Stammdatenart art,
            @Nullable Angabenwert gilt,
            @Nullable Hinweis hinweis,
            List<Angabenwert> andere,
            List<Fund> weitere,
            List<Fund> abgelehnte) {

        /** Der Hinweis als Satz. */
        public @Nullable Text hinweistext() {
            if (hinweis == null) {
                return null;
            }
            Angabenwert anderer = andere.getFirst();
            return switch (hinweis) {
                case ABGELAUFEN ->
                    Text.von(
                            "angabe.hinweis.abgelaufen",
                            "wert",
                            anderer.wert(),
                            "tag",
                            TAG.format(anderer.gueltigBis()),
                            "aelterer",
                            gilt == null ? "nein" : "ja");
                case NEUER_ALS_ANGABE -> Text.von("angabe.hinweis.neuerAlsAngabe", "wert", anderer.wert());
                case WIDERSPRUCH ->
                    Text.von("angabe.hinweis.widerspruch", "wert", anderer.wert(), "weitere", andere.size() - 1);
                case GEWECHSELT ->
                    Text.von(
                            "angabe.hinweis.gewechselt",
                            "tag",
                            TAG.format(Objects.requireNonNull(gilt).seit()),
                            "wert",
                            anderer.wert());
            };
        }
    }

    /**
     * @param zuletzt bis zu diesem Tag weiß die App, dass er stimmte
     * @param verlesen vermutlich nur ein anderer, falsch abgelesen
     */
    private record Kandidat(
            String vergleichswert,
            Angabenwert angabe,
            @Nullable LocalDate zuletzt,
            boolean verlesen) {

        boolean abgelaufen(LocalDate heute) {
            return angabe.gueltigBis() != null && angabe.gueltigBis().isBefore(heute);
        }

        boolean neuerAls(Kandidat anderer) {
            return zuletzt != null && (anderer.zuletzt == null || zuletzt.isAfter(anderer.zuletzt));
        }

        /** Derselbe Wert, noch einmal gefunden. */
        Kandidat und(Kandidat weiterer) {
            boolean gleich = vergleichswert.equals(weiterer.vergleichswert);
            return new Kandidat(
                    vergleichswert,
                    new Angabenwert(
                            angabe.wert(),
                            // Seit wann eine eigene Angabe gilt, sagt die Person.
                            angabe.bestaetigt() ? angabe.seit() : frueher(angabe.seit(), weiterer.angabe.seit()),
                            angabe.bestaetigt() && angabe.gueltigBis() != null
                                    ? angabe.gueltigBis()
                                    : spaeter(angabe.gueltigBis(), weiterer.angabe.gueltigBis()),
                            angabe.bestaetigt(),
                            angabe.ungeprueft(),
                            angabe.fund() == null && gleich ? weiterer.angabe.fund() : angabe.fund()),
                    spaeter(zuletzt, weiterer.zuletzt),
                    verlesen);
        }
    }

    /** So lange nach einem Wechsel nennt die App den früheren Wert dazu. */
    private static final int GEWECHSELT_TAGE = 90;

    /** Ein anderer Wert, der so viel länger nicht mehr vorkam, ist kein Widerspruch mehr. */
    private static final int WIDERSPRUCH_TAGE = 180;

    private static final int WEITERE_HOECHSTENS = 10;

    /** So steht ein Tag auch in den Dokumenten. */
    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private static final Comparator<Kandidat> NEUESTER_ZUERST = Comparator.comparing(
                    Kandidat::zuletzt, Comparator.nullsLast(Comparator.<LocalDate>reverseOrder()))
            .thenComparing(kandidat -> !kandidat.angabe().bestaetigt())
            .thenComparing(kandidat -> kandidat.angabe().ungeprueft());

    private final Stammdaten stammdaten;
    private final Angabenvorschlaege vorschlaege;
    private final Faktenauskunft fakten;
    private final Clock uhr;

    AktuelleAngaben(Stammdaten stammdaten, Angabenvorschlaege vorschlaege, Faktenauskunft fakten, Clock uhr) {
        this.stammdaten = stammdaten;
        this.vorschlaege = vorschlaege;
        this.fakten = fakten;
        this.uhr = uhr;
    }

    /**
     * Was für diese Person heute gilt.
     *
     * @param person wen es betrifft. Der Aufruf muss in ihrem Namen laufen ({@code Zugriff.alsPerson}), auch wenn die App
     *     etwas im Hintergrund vorbereitet. Sonst fehlen ihre eigenen Angaben, und was sie nicht sehen darf, zählte mit
     */
    public AktuelleAngabe zu(UUID person, Stammdatenart art) {
        LocalDate heute = LocalDate.now(uhr);
        Reihe reihe = stammdaten.reihe(person, art);
        Set<String> abgelehnt = vorschlaege.abgelehnt(person).stream()
                .filter(eines -> eines.art() == art)
                .map(Abgelehntes::vergleichswert)
                .collect(toSet());
        return entscheide(art, reihe, abgelehnt, ausDokumenten(person, art, heute), heute);
    }

    private List<Wertverlauf> ausDokumenten(UUID person, Stammdatenart art, LocalDate heute) {
        if (!art.ausDokumenten()) {
            return List.of();
        }
        Stream<@Nullable String> bezeichnungen =
                art.bezeichnungen().isEmpty() ? Stream.of((String) null) : art.bezeichnungen().stream();
        return bezeichnungen
                .flatMap(bezeichnung -> fakten
                        .verlauf(
                                person,
                                new Gesucht(art.faktart(), bezeichnung, Set.of(person), art.auchGemeinsam()),
                                heute)
                        .stream())
                .toList();
    }

    static AktuelleAngabe entscheide(
            Stammdatenart art, Reihe reihe, Set<String> abgelehnt, List<Wertverlauf> gefunden, LocalDate heute) {
        Eintrag eigener = reihe.aktuell();
        List<Kandidat> kandidaten = new ArrayList<>();
        if (eigener != null) {
            kandidaten.add(aus(eigener));
        }
        // Wer etwas berichtigt oder abgelöst hat, will es nicht wieder. Und ab wann ein künftiger Wert gilt, steht
        // fest.
        Set<String> ausgeschlossen = Stream.concat(reihe.fruehere().stream(), reihe.kuenftige().stream())
                .map(Eintrag::vergleichswert)
                .collect(toSet());
        ausgeschlossen.addAll(abgelehnt);
        List<Kandidat> ueberholt = new ArrayList<>();
        List<Fund> abgelehnte = new ArrayList<>();
        // Zuerst, was sicher so dasteht. Daran zeigt sich, was nur verlesen ist.
        for (Wertverlauf verlauf : gefunden.stream()
                .sorted(Comparator.<Wertverlauf, Boolean>comparing(AktuelleAngaben::ungeprueft)
                        .thenComparing(
                                Wertverlauf::zuletzt, Comparator.nullsLast(Comparator.<LocalDate>reverseOrder())))
                .toList()) {
            Fund fund = verlauf.fund();
            Kandidat neuer = aus(art, verlauf).orElse(null);
            if (neuer == null) {
                continue;
            }
            String vergleichswert = neuer.vergleichswert();
            boolean eigenerWert = eigener != null && eigener.vergleichswert().equals(vergleichswert);
            if (!eigenerWert && abgelehnt.contains(vergleichswert)) {
                abgelehnte.add(fund);
            }
            if (verlauf.kuenftig() || verlauf.falsch() || !eigenerWert && ausgeschlossen.contains(vergleichswert)) {
                continue;
            }
            int bekannter = 0;
            while (bekannter < kandidaten.size()
                    && !Lesefehler.istDerselbe(
                            kandidaten.get(bekannter).vergleichswert(), vergleichswert, fund.angabe())) {
                bekannter++;
            }
            if (bekannter < kandidaten.size()) {
                kandidaten.set(bekannter, kandidaten.get(bekannter).und(neuer));
            } else if (eigener != null
                    && (neuer.zuletzt() == null || !neuer.zuletzt().isAfter(eigener.stand()))) {
                ueberholt.add(neuer);
            } else {
                boolean verlesen = kandidaten.stream()
                        .anyMatch(kandidat -> !kandidat.angabe().ungeprueft()
                                && Lesefehler.istVermutlichDerselbe(
                                        kandidat.vergleichswert(), vergleichswert, fund.angabe()));
                kandidaten.add(new Kandidat(vergleichswert, neuer.angabe(), neuer.zuletzt(), verlesen));
            }
        }
        kandidaten.sort(NEUESTER_ZUERST);

        Kandidat abgelaufen = kandidaten.stream()
                .filter(kandidat -> kandidat.abgelaufen(heute) && !kandidat.verlesen())
                .findFirst()
                .orElse(null);
        Kandidat gilt = kandidaten.stream()
                .filter(kandidat -> !kandidat.abgelaufen(heute) && !kandidat.verlesen())
                // Solche Angaben ändern sich nie. Steht irgendwo etwas anderes, ist das eher ein Fehler.
                .min(Comparator.comparing(
                        kandidat -> !(art.bleibtGleich() && kandidat.angabe().bestaetigt())))
                .orElse(null);
        // Ältere Ausweise sind erst recht abgelaufen, auch wenn das nirgends steht.
        if (art == Stammdatenart.AUSWEISNUMMER && gilt != null && abgelaufen != null && !gilt.neuerAls(abgelaufen)) {
            gilt = null;
        }

        Hinweis hinweis = null;
        List<Kandidat> andere = List.of();
        if (gilt == null) {
            if (abgelaufen != null) {
                hinweis = Hinweis.ABGELAUFEN;
                andere = List.of(abgelaufen);
            }
        } else {
            Kandidat geltend = gilt;
            List<Kandidat> dagegen = kandidaten.stream()
                    .filter(kandidat ->
                            kandidat != geltend && !kandidat.abgelaufen(heute) && widerspricht(art, kandidat, geltend))
                    .toList();
            if (eigener != null && !geltend.angabe().bestaetigt()) {
                hinweis = Hinweis.NEUER_ALS_ANGABE;
                andere = kandidaten.stream()
                        .filter(kandidat -> kandidat.angabe().bestaetigt())
                        .toList();
            } else if (abgelaufen != null && abgelaufen.neuerAls(geltend)) {
                hinweis = Hinweis.ABGELAUFEN;
                andere = List.of(abgelaufen);
            } else if (!dagegen.isEmpty()) {
                hinweis = Hinweis.WIDERSPRUCH;
                andere = dagegen;
            } else {
                Kandidat vorher = vorher(art, geltend, reihe, Stream.concat(kandidaten.stream(), ueberholt.stream()));
                LocalDate seit = geltend.angabe().seit();
                if (vorher != null && seit != null && seit.isAfter(heute.minusDays(GEWECHSELT_TAGE))) {
                    hinweis = Hinweis.GEWECHSELT;
                    andere = List.of(vorher);
                }
            }
        }
        return new AktuelleAngabe(
                art,
                gilt == null ? null : gilt.angabe(),
                hinweis,
                andere.stream().map(Kandidat::angabe).toList(),
                weitere(gilt, gefunden, abgelehnte, heute),
                abgelehnte);
    }

    private static boolean widerspricht(Stammdatenart art, Kandidat anderer, Kandidat geltend) {
        if (anderer.verlesen()) {
            return anderer.neuerAls(geltend);
        }
        LocalDate zuletzt = anderer.zuletzt();
        if (art.bleibtGleich() || zuletzt == null || geltend.zuletzt() == null) {
            return true;
        }
        LocalDate seit = geltend.angabe().seit();
        // Nach einer eigenen Angabe sind nur noch Dokumente im Rennen, die jünger sind als sie.
        boolean gleichzeitig = geltend.angabe().bestaetigt() || seit == null || !zuletzt.isBefore(seit);
        return gleichzeitig && !zuletzt.isBefore(geltend.zuletzt().minusDays(WIDERSPRUCH_TAGE));
    }

    private static @Nullable Kandidat vorher(
            Stammdatenart art, Kandidat geltend, Reihe reihe, Stream<Kandidat> ausDokumenten) {
        if (art.bleibtGleich()) {
            return null;
        }
        return Stream.concat(
                        reihe.fruehere().stream().map(AktuelleAngaben::aus),
                        ausDokumenten
                                .filter(kandidat -> kandidat.zuletzt() != null && !kandidat.verlesen())
                                .sorted(NEUESTER_ZUERST))
                .filter(kandidat -> !kandidat.vergleichswert().equals(geltend.vergleichswert()))
                .findFirst()
                .orElse(null);
    }

    private static List<Fund> weitere(
            @Nullable Kandidat gilt, List<Wertverlauf> gefunden, List<Fund> abgelehnte, LocalDate heute) {
        return gefunden.stream()
                .filter(verlauf ->
                        gilt == null || !verlauf.fund().vergleichswert().equals(gilt.vergleichswert()))
                .filter(verlauf -> !abgelehnte.contains(verlauf.fund()))
                .sorted(Comparator.comparing(Wertverlauf::falsch)
                        .thenComparing(verlauf -> verlauf.kuenftig()
                                || verlauf.gueltigBis() != null
                                        && verlauf.gueltigBis().isBefore(heute))
                        .thenComparing(
                                verlauf -> verlauf.fund().angabe().giltAb(),
                                Comparator.nullsLast(Comparator.reverseOrder())))
                .map(Wertverlauf::fund)
                .distinct()
                .limit(WEITERE_HOECHSTENS)
                .toList();
    }

    private static Kandidat aus(Eintrag eintrag) {
        return new Kandidat(
                eintrag.vergleichswert(),
                new Angabenwert(eintrag.wert(), eintrag.gueltigAb(), eintrag.gueltigBis(), true, false, null),
                eintrag.stand(),
                false);
    }

    /** Leer, wenn der Wert nicht so aussieht, wie eine solche Angabe aussehen muss. */
    private static Optional<Kandidat> aus(Stammdatenart art, Wertverlauf verlauf) {
        try {
            String wert = art.bereinige(verlauf.fund().angabe().wert());
            return Optional.of(new Kandidat(
                    art.vergleichswert(wert),
                    new Angabenwert(
                            wert,
                            art.bleibtGleich() ? null : verlauf.zuerst(),
                            art.bleibtGleich() ? null : verlauf.gueltigBis(),
                            false,
                            ungeprueft(verlauf),
                            verlauf.fund()),
                    verlauf.zuletzt(),
                    false));
        } catch (Abgelehnt e) {
            return Optional.empty();
        }
    }

    private static boolean ungeprueft(Wertverlauf verlauf) {
        return verlauf.fund().angabe().pruefung() == Pruefstand.OFFEN;
    }

    private static @Nullable LocalDate frueher(@Nullable LocalDate a, @Nullable LocalDate b) {
        return a == null || b != null && b.isBefore(a) ? b : a;
    }

    private static @Nullable LocalDate spaeter(@Nullable LocalDate a, @Nullable LocalDate b) {
        return a == null || b != null && b.isAfter(a) ? b : a;
    }
}
