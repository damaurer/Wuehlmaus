package io.github.damaurer.wuehlmaus.kontobewegungen;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Welche Spalte einer CSV-Tabelle was bedeutet, gezählt ab 0. Steht als JSON in der Tabelle {@code csvzuordnung}.
 *
 * @param betrag Gibt es für Ausgaben und Einnahmen je eine Spalte, dann die für Ausgaben
 * @param haben die Spalte für Einnahmen, wenn es zwei gibt
 * @param richtung Spalte mit S oder H, wenn der Betrag kein Vorzeichen hat
 * @param name wer das Geld bekommen oder geschickt hat
 * @param zahler wer es geschickt hat, wenn das eine eigene Spalte ist. Dann zählt {@code name} nur bei Ausgaben
 * @param konto die eigene IBAN
 */
record Spaltenwahl(
        int tag,
        int betrag,
        @Nullable Integer haben,
        @Nullable Integer richtung,
        @Nullable Integer name,
        @Nullable Integer zahler,
        @Nullable Integer iban,
        @Nullable List<Integer> zweck,
        @Nullable Integer konto,
        @Nullable Integer waehrung) {

    Spaltenwahl {
        zweck = zweck == null ? List.of() : List.copyOf(zweck);
    }

    // Was zuerst passt, gilt. Immer steht vorn, was genauer ist.
    private static final List<Pattern> TAG = muster(
            "buchungs(?:tag|datum)|buchung|booking date|completed date", "datum|date", "wertstellung.*|valuta.*|wert");
    private static final List<Pattern> BETRAG = muster(
            "betrag|betrag ?(?:\\(.*\\)|in .*)|umsatz|umsatz in .*", "amount.*", "brutto", ".*betrag.*", "netto");
    private static final List<Pattern> SOLL = muster("soll", "ausgaben?|belastung|lastschrift");
    private static final List<Pattern> HABEN = muster("haben", "einnahmen?|gutschrift");
    private static final List<Pattern> RICHTUNG = muster("soll/haben.*|s/h|h/s|soll-/haben.*");
    private static final List<Pattern> EMPFAENGER = muster("zahlungsempfänger.*");
    private static final List<Pattern> ZAHLER = muster("zahlungspflichtige.*");
    private static final List<Pattern> NAME = muster(
            "(?:beg(?:ü|ue)nstigte).*|.*auftraggeber.*|.*empf(?:ä|ae)nger.*|.*zahlungsbeteiligter?|partner name|payee",
            "name|description|beschreibung");
    private static final List<Pattern> EIGENES =
            muster("iban auftragskonto|iban kontoinhaber|auftragskonto|eigenes konto|account");
    private static final List<Pattern> IBAN = muster(".*iban.*", "kontonummer.*|konto-?nr.*");
    private static final List<Pattern> ZWECK =
            muster("verwendungszweck.*|payment reference|reference", "buchungstext|vorgang.*|umsatzart|memo");
    private static final List<Pattern> WAEHRUNG = muster("w(?:ä|ae)hrung|currency");
    private static final Pattern FREMD = Pattern.compile("(?iu).*(?:urspr|original|fremd|abweichend|bic|saldo|bank).*");

    /** Was die Überschriften nahelegen. Bestätigen muss es jemand, der die Umsätze kennt. */
    static Spaltenwahl vermute(List<String> kopf) {
        Integer betrag = finde(kopf, BETRAG, i -> true);
        Integer soll = finde(kopf, SOLL, i -> true);
        Integer haben = finde(kopf, HABEN, i -> true);
        boolean getrennt = betrag == null && soll != null && haben != null;
        int geld = getrennt ? soll : Objects.requireNonNullElse(betrag, 0);
        Integer eigenes = finde(kopf, EIGENES, i -> true);
        Integer empfaenger = finde(kopf, EMPFAENGER, i -> true);
        Integer zahler = finde(kopf, ZAHLER, i -> true);
        boolean zweiNamen = empfaenger != null && zahler != null;
        Integer name = zweiNamen ? empfaenger : finde(kopf, NAME, i -> !Objects.equals(i, eigenes));
        Integer zweck = finde(kopf, ZWECK, i -> !Objects.equals(i, name));
        // Die Währung des Saldos hat bei manchen Banken eine eigene Spalte. Die richtige steht hinter dem Betrag.
        Integer waehrung = finde(kopf, WAEHRUNG, i -> i > geld);
        return new Spaltenwahl(
                Objects.requireNonNullElse(finde(kopf, TAG, i -> true), 0),
                geld,
                getrennt ? haben : null,
                finde(kopf, RICHTUNG, i -> true),
                name,
                zweiNamen ? zahler : null,
                finde(kopf, IBAN, i -> !Objects.equals(i, eigenes)),
                zweck == null ? List.of() : List.of(zweck),
                eigenes,
                waehrung == null ? finde(kopf, WAEHRUNG, i -> true) : waehrung);
    }

    private static @Nullable Integer finde(List<String> kopf, List<Pattern> namen, IntPredicate erlaubt) {
        for (Pattern name : namen) {
            Integer treffer = IntStream.range(0, kopf.size())
                    .filter(erlaubt)
                    .filter(i -> name.matcher(kopf.get(i)).matches()
                            && !FREMD.matcher(kopf.get(i)).matches())
                    .boxed()
                    .findFirst()
                    .orElse(null);
            if (treffer != null) {
                return treffer;
            }
        }
        return null;
    }

    /** Ob es jede gewählte Spalte gibt. */
    boolean passtZu(int spalten) {
        return Stream.concat(
                        Stream.of(tag, betrag, haben, richtung, name, zahler, iban, konto, waehrung)
                                .filter(Objects::nonNull),
                        zweck.stream())
                .allMatch(spalte -> spalte >= 0 && spalte < spalten);
    }

    private static List<Pattern> muster(String... ausdruecke) {
        List<Pattern> ergebnis = new ArrayList<>();
        for (String ausdruck : ausdruecke) {
            ergebnis.add(Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
        }
        return List.copyOf(ergebnis);
    }
}
