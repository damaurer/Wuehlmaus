package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import io.github.damaurer.wuehlmaus.zahlungen.Erkennungszeichen;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Frage;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Entscheidet, ob eine Buchung eine Rechnung bezahlt hat. Sicher ist es nur, wenn Betrag, Konto und Rechnungsnummer
 * stimmen. Kundennummern und Kassenzeichen reichen nicht, denn sie stehen auch auf der Rechnung vom nächsten Monat.
 */
final class Zahlungspruefer {

    enum Urteil {
        SICHER,
        /** Das kann nur ein Mensch entscheiden */
        MOEGLICH,
        NEIN
    }

    /** Ohne Nummer im Verwendungszweck gehört eine spätere Buchung wohl zu einer späteren Rechnung. */
    private static final int TAGE_DANACH = 120;

    /** So lange vor der Frist kommt eine Rechnung höchstens, wenn ihr eigenes Datum fehlt. */
    private static final int TAGE_VOR_FRIST = 60;

    private static final int NUMMER_MINDESTENS = 4;
    private static final Pattern ZEICHENFOLGE = Pattern.compile("[\\p{L}\\d]+");
    private static final Pattern JAHR = Pattern.compile("(?:19|20)\\d\\d");

    private Zahlungspruefer() {}

    /** @param text Verwendungszweck und was sonst die Rechnungsnummer nennen könnte */
    static Urteil pruefe(Erkennungszeichen rechnung, Kontobuchung buchung, String text) {
        Zahlung zahlung = rechnung.zahlung();
        if (zahlung.hindernis() == Zahlung.Hindernis.GUTSCHRIFT
                || zahlung.hindernis() == Zahlung.Hindernis.SCHON_BEZAHLT
                || buchung.betrag().signum() >= 0) {
            return Urteil.NEIN;
        }
        BigDecimal gezahlt = buchung.betrag().negate();
        boolean betragSteht = gleich(zahlung.betrag().wert(), gezahlt);
        if (!betragSteht && zahlung.betrag().weitere().stream().noneMatch(betrag -> gleich(betrag, gezahlt))) {
            return Urteil.NEIN;
        }
        LocalDate datum = zahlung.dokument().datum();
        if (datum != null && buchung.tag().isBefore(datum)) {
            return Urteil.NEIN;
        }
        boolean konto = !buchung.iban().isEmpty()
                && (buchung.iban().equals(zahlung.iban().wert())
                        || zahlung.iban().weitere().contains(buchung.iban()));
        String rechnungsnummer = rechnungsnummer(rechnung);
        Frage frage = zahlung.betrag().frage();
        if (konto
                && betragSteht
                && (frage == null || frage == Frage.ABGELESEN)
                && rechnungsnummer != null
                && nennt(text, rechnungsnummer)) {
            return Urteil.SICHER;
        }
        return rechnung.nummern().stream().anyMatch(nummer -> nennt(text, nummer))
                        || konto && zeitlichNah(buchung.tag(), datum, zahlung.frist())
                ? Urteil.MOEGLICH
                : Urteil.NEIN;
    }

    /** Mahnung und Rechnung nennen dieselbe, dann geht es um dasselbe Geld. */
    static @Nullable String rechnungsnummer(Erkennungszeichen rechnung) {
        List<String> nummern = rechnung.rechnungsnummern().stream()
                .map(Zahlungspruefer::nurZeichen)
                .distinct()
                .toList();
        // Eine Jahreszahl steht auch sonst oft im Verwendungszweck.
        return nummern.size() == 1 && !JAHR.matcher(nummern.getFirst()).matches()
                ? rechnung.rechnungsnummern().getFirst()
                : null;
    }

    private static boolean zeitlichNah(LocalDate tag, @Nullable LocalDate datum, @Nullable Frist frist) {
        LocalDate ab =
                datum != null ? datum : frist == null ? null : frist.tag().minusDays(TAGE_VOR_FRIST);
        return ab != null && !tag.isBefore(ab) && !tag.isAfter(ab.plusDays(TAGE_DANACH));
    }

    private static boolean gleich(String betrag, BigDecimal gezahlt) {
        return !betrag.isEmpty() && new BigDecimal(betrag).compareTo(gezahlt) == 0;
    }

    /**
     * Ob die Nummer dasteht, auch mit anderen Trennzeichen. In {@code 2026-11} steht {@code 2026-1} nicht, und in
     * {@code 47110} nicht {@code 4711}.
     */
    static boolean nennt(String text, String nummer) {
        Matcher teile = ZEICHENFOLGE.matcher(nummer);
        String ausdruck =
                teile.results().map(teil -> Pattern.quote(teil.group())).collect(Collectors.joining("[^\\p{L}\\d]*"));
        String zeichen = nurZeichen(nummer);
        return zeichen.length() >= NUMMER_MINDESTENS
                && zeichen.matches(".*\\d.*")
                && Pattern.compile("(?iu)(?<![\\p{L}\\d])(?<!\\d[-/.])" + ausdruck + "(?![\\p{L}\\d]|[-/.]\\d)")
                        .matcher(text)
                        .find();
    }

    private static String nurZeichen(String nummer) {
        return nummer.replaceAll("[^\\p{L}\\d]", "").toLowerCase(Locale.ROOT);
    }
}
