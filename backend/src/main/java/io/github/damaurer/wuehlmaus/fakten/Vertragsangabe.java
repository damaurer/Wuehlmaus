package io.github.damaurer.wuehlmaus.fakten;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Was ein Dokument über einen Vertrag sagt. In {@code fakt.vergleichswert} steht das Feld und dahinter der Wert, zum
 * Beispiel {@code KOSTEN 39.95 MONAT} oder {@code FRIST 6 WOCHEN TERMIN 01-31 07-31}.
 *
 * @param wert so, wie ihn die Methoden hier lesen
 */
public record Vertragsangabe(Feld feld, String wert) {

    public enum Feld {
        /** Nummer des Vertrags, der Versicherung, des Darlehens oder der Mitgliedschaft */
        NUMMER,
        /** Kundennummer. Dahinter können mehrere Verträge stehen */
        KUNDE,
        KOSTEN,
        /** Was regelmäßig hereinkommt, zum Beispiel das Gehalt */
        EINNAHME,
        BEGINN,
        /** In Monaten, 0 für unbefristet */
        LAUFZEIT,
        /** Um so viele Monate geht es danach jedes Mal weiter, 0 für unbefristet */
        VERLAENGERUNG,
        FRIST,
        /** Ein Tag, bis zu dem sich kündigen lässt, zum Beispiel wegen einer Preiserhöhung */
        KUENDIGUNGSTAG,
        /** An diesem Tag endet der Vertrag, weil er gekündigt oder befristet ist */
        ENDE
    }

    /** Wie oft etwas zu bezahlen ist. */
    public enum Takt {
        WOCHE(52, 12),
        VIER_WOCHEN(13, 12),
        MONAT(1, 1),
        QUARTAL(1, 3),
        HALBJAHR(1, 6),
        JAHR(1, 12);

        private final int mal;
        private final int durch;

        Takt(int mal, int durch) {
            this.mal = mal;
            this.durch = durch;
        }

        /** Auf den Cent gerundet. */
        public BigDecimal imMonat(BigDecimal betrag) {
            return betrag.multiply(BigDecimal.valueOf(mal)).divide(BigDecimal.valueOf(durch), 2, RoundingMode.HALF_UP);
        }
    }

    public record Kosten(BigDecimal betrag, Takt takt) {}

    public enum Einheit {
        TAGE,
        WOCHEN,
        MONATE
    }

    /** Zu welchem Tag sich ein Vertrag kündigen lässt. */
    public enum Zeitpunkt {
        /** Zum Ende der Laufzeit */
        LAUFZEITENDE,
        MONATSENDE,
        QUARTALSENDE,
        HALBJAHRESENDE,
        JAHRESENDE,
        /** An festen Tagen im Jahr, zum Beispiel am 31. Januar und am 31. Juli */
        TERMIN,
        /** An jedem Tag, nach der Mindestlaufzeit */
        JEDERZEIT
    }

    /** Ein Tag, der jedes Jahr wiederkommt. */
    public record Termin(int monat, int tag) {}

    /**
     * @param zeitpunkt fehlt, wenn das Dokument nichts dazu sagt
     * @param termine nur bei {@link Zeitpunkt#TERMIN}
     */
    public record Kuendigungsfrist(
            int anzahl, Einheit einheit, @Nullable Zeitpunkt zeitpunkt, List<Termin> termine) {}

    static Vertragsangabe von(Kosten kosten, boolean einnahme) {
        return new Vertragsangabe(einnahme ? Feld.EINNAHME : Feld.KOSTEN, kosten.betrag() + " " + kosten.takt());
    }

    static Vertragsangabe von(Kuendigungsfrist frist) {
        String wert = frist.anzahl() + " " + frist.einheit();
        if (frist.zeitpunkt() != null) {
            wert += " " + frist.zeitpunkt();
        }
        for (Termin termin : frist.termine()) {
            wert += " %02d-%02d".formatted(termin.monat(), termin.tag());
        }
        return new Vertragsangabe(Feld.FRIST, wert);
    }

    public static Vertragsangabe aus(String vergleichswert) {
        String[] teile = vergleichswert.split(" ", 2);
        return new Vertragsangabe(Feld.valueOf(teile[0]), teile[1]);
    }

    String vergleichswert() {
        return feld + " " + wert;
    }

    public Kosten kosten() {
        String[] teile = wert.split(" ");
        return new Kosten(new BigDecimal(teile[0]), Takt.valueOf(teile[1]));
    }

    public Kuendigungsfrist frist() {
        String[] teile = wert.split(" ");
        return new Kuendigungsfrist(
                Integer.parseInt(teile[0]),
                Einheit.valueOf(teile[1]),
                teile.length > 2 ? Zeitpunkt.valueOf(teile[2]) : null,
                Arrays.stream(teile)
                        .skip(3)
                        .map(tag -> MonthDay.parse("--" + tag))
                        .map(tag -> new Termin(tag.getMonthValue(), tag.getDayOfMonth()))
                        .toList());
    }

    public LocalDate tag() {
        return LocalDate.parse(wert);
    }

    public int monate() {
        return Integer.parseInt(wert);
    }
}
