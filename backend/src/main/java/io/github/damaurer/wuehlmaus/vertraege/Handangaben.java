package io.github.damaurer.wuehlmaus.vertraege;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Kosten;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Kuendigungsfrist;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Zeitpunkt;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;

/**
 * Was jemand selbst zu einem Vertrag angegeben hat. Was fehlt, kommt aus den Dokumenten.
 *
 * @param laufzeit in Monaten, 0 für unbefristet, ebenso {@code verlaengerung}
 */
record Handangaben(
        @Nullable String name,
        @Nullable Kosten kosten,
        @Nullable LocalDate beginn,
        @Nullable Integer laufzeit,
        @Nullable Integer verlaengerung,
        @Nullable Kuendigungsfrist frist,
        @Nullable LocalDate ende) {

    static final Handangaben KEINE = new Handangaben(null, null, null, null, null, null, null);

    static final int NAME_HOECHSTENS = 120;
    private static final int MONATE_HOECHSTENS = 600;
    private static final BigDecimal BETRAG_HOECHSTENS = new BigDecimal("9999999.99");
    private static final int ANZAHL_HOECHSTENS = 999;
    private static final LocalDate FRUEHESTENS = LocalDate.of(1900, 1, 1);
    private static final LocalDate SPAETESTENS = LocalDate.of(2200, 1, 1);

    static Handangaben nurName(String name) {
        return new Handangaben(name, null, null, null, null, null, null);
    }

    /** Wirft {@link Abgelehnt}, wenn etwas davon nicht sein kann. */
    Handangaben geprueft() {
        String kurz =
                name == null ? "" : name.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (kurz.length() > NAME_HOECHSTENS) {
            throw abgelehnt(Text.von("vertrag.fehler.name", "hoechstens", NAME_HOECHSTENS));
        }
        if (falsch(laufzeit) || falsch(verlaengerung)) {
            throw abgelehnt(Text.von("vertrag.fehler.monate", "hoechstens", MONATE_HOECHSTENS));
        }
        if (falsch(beginn) || falsch(ende) || beginn != null && ende != null && ende.isBefore(beginn)) {
            throw abgelehnt(Text.von("vertrag.fehler.tag"));
        }
        return new Handangaben(
                kurz.isEmpty() ? null : kurz, geprueft(kosten), beginn, laufzeit, verlaengerung, geprueft(frist), ende);
    }

    private static @Nullable Kosten geprueft(@Nullable Kosten kosten) {
        if (kosten == null) {
            return null;
        }
        if (kosten.betrag() == null
                || kosten.takt() == null
                || kosten.betrag().signum() < 0
                || kosten.betrag().compareTo(BETRAG_HOECHSTENS) > 0) {
            throw abgelehnt(Text.von("vertrag.fehler.betrag"));
        }
        return new Kosten(kosten.betrag().setScale(2, RoundingMode.HALF_UP), kosten.takt());
    }

    private static @Nullable Kuendigungsfrist geprueft(@Nullable Kuendigungsfrist frist) {
        if (frist == null) {
            return null;
        }
        boolean mitTermin = frist.zeitpunkt() == Zeitpunkt.TERMIN;
        if (frist.einheit() == null || frist.anzahl() < 0 || frist.anzahl() > ANZAHL_HOECHSTENS) {
            throw abgelehnt(Text.von("vertrag.fehler.frist", "hoechstens", ANZAHL_HOECHSTENS));
        }
        if (mitTermin && (frist.termine() == null || frist.termine().isEmpty())) {
            throw abgelehnt(Text.von("vertrag.fehler.termin"));
        }
        if (mitTermin) {
            try {
                frist.termine().forEach(termin -> MonthDay.of(termin.monat(), termin.tag()));
            } catch (DateTimeException e) {
                throw abgelehnt(Text.von("vertrag.fehler.termin"));
            }
        }
        return new Kuendigungsfrist(
                frist.anzahl(),
                frist.einheit(),
                frist.zeitpunkt(),
                mitTermin ? List.copyOf(frist.termine()) : List.of());
    }

    private static boolean falsch(@Nullable Integer monate) {
        return monate != null && (monate < 0 || monate > MONATE_HOECHSTENS);
    }

    private static boolean falsch(@Nullable LocalDate tag) {
        return tag != null && (tag.isBefore(FRUEHESTENS) || tag.isAfter(SPAETESTENS));
    }

    private static Abgelehnt abgelehnt(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
