package io.github.damaurer.wuehlmaus.vertraege;

import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Feld;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Kuendigungsfrist;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Zeitpunkt;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Bis wann ein Vertrag spätestens zu kündigen ist. Fester Code, das LLM ist daran nicht beteiligt.
 *
 * <p>Gerechnet wird rückwärts vom Ende des Vertrags (§ 187 Abs. 1, § 188 Abs. 2 BGB): Bei drei Monaten zum 30.
 * September muss die Kündigung am 30. Juni da sein. Dass ein Tag auf ein Wochenende fällt, verlängert Kündigungsfristen
 * nicht, denn § 193 BGB gilt für sie nicht.
 *
 * @param bis letzter Tag, an dem die Kündigung ankommen muss
 * @param endet dann endet der Vertrag, bei {@code jederzeit} frühestens
 * @param jederzeit es läuft keine Zeit ab: Wer später kündigt, kommt auch entsprechend später heraus
 * @param laufzeitAngenommen das Dokument nennt nur die Verlängerung. Die erste Laufzeit gilt dann als ebenso lang
 * @param fehlt was noch zum Rechnen fehlt
 */
record Kuendigungstag(
        @Nullable LocalDate bis,
        @Nullable LocalDate endet,
        boolean jederzeit,
        boolean laufzeitAngenommen,
        List<Feld> fehlt) {

    /** Längere Verträge gibt es kaum. Danach hat sich jemand verlesen. */
    private static final int VERLAENGERUNGEN_HOECHSTENS = 1200;

    /**
     * @param laufzeit in Monaten, 0 für unbefristet, {@code null}, wenn unbekannt
     * @param verlaengerung ebenso
     * @param genannt ein Tag, den ein Dokument selbst als letzten nennt
     * @param ende der Vertrag ist gekündigt oder befristet
     */
    record Bekannt(
            @Nullable LocalDate beginn,
            @Nullable Integer laufzeit,
            @Nullable Integer verlaengerung,
            @Nullable Kuendigungsfrist frist,
            @Nullable LocalDate genannt,
            @Nullable LocalDate ende) {}

    static Kuendigungstag rechne(Bekannt vertrag, LocalDate heute) {
        if (vertrag.ende() != null) {
            return new Kuendigungstag(null, vertrag.ende(), false, false, List.of());
        }
        Kuendigungstag gerechnet = ausFrist(vertrag, heute);
        LocalDate genannt = vertrag.genannt();
        return genannt != null
                        && !genannt.isBefore(heute)
                        && (gerechnet.bis() == null || genannt.isBefore(gerechnet.bis()))
                ? new Kuendigungstag(genannt, null, false, false, List.of())
                : gerechnet;
    }

    private static Kuendigungstag ausFrist(Bekannt vertrag, LocalDate heute) {
        Kuendigungsfrist frist = vertrag.frist();
        if (frist == null) {
            return fehlt(Feld.FRIST);
        }
        Integer verlaengerung = vertrag.verlaengerung();
        boolean verlaengertSich = verlaengerung != null && verlaengerung > 0;
        boolean angenommen = vertrag.laufzeit() == null && verlaengertSich;
        Integer laufzeit = angenommen ? verlaengerung : vertrag.laufzeit();
        boolean hatLaufzeit = laufzeit != null && laufzeit > 0;
        Zeitpunkt zeitpunkt = frist.zeitpunkt() != null
                ? frist.zeitpunkt()
                : hatLaufzeit ? Zeitpunkt.LAUFZEITENDE : Zeitpunkt.JEDERZEIT;

        if (zeitpunkt == Zeitpunkt.LAUFZEITENDE && laufzeit == null) {
            return vertrag.beginn() == null ? fehlt(Feld.BEGINN, Feld.LAUFZEIT) : fehlt(Feld.LAUFZEIT);
        }
        if (hatLaufzeit && vertrag.beginn() == null) {
            return fehlt(Feld.BEGINN);
        }
        LocalDate ende = hatLaufzeit ? ende(vertrag.beginn(), laufzeit) : null;
        if (zeitpunkt == Zeitpunkt.LAUFZEITENDE && ende != null) {
            for (int i = 1; letzterTag(ende, frist).isBefore(heute); i++) {
                if (verlaengerung == null) {
                    return fehlt(Feld.VERLAENGERUNG);
                }
                if (verlaengerung == 0 || i > VERLAENGERUNGEN_HOECHSTENS) {
                    return jederzeit(frist, heute);
                }
                ende = ende(vertrag.beginn(), laufzeit + i * verlaengerung);
            }
            return new Kuendigungstag(letzterTag(ende, frist), ende, false, angenommen, List.of());
        }
        if (zeitpunkt == Zeitpunkt.JEDERZEIT || zeitpunkt == Zeitpunkt.LAUFZEITENDE) {
            return ende == null || letzterTag(ende, frist).isBefore(heute)
                    ? jederzeit(frist, heute)
                    : new Kuendigungstag(letzterTag(ende, frist), ende, false, angenommen, List.of());
        }
        boolean gebunden = ende != null && !letzterTag(ende, frist).isBefore(heute);
        LocalDate fruehestens = gebunden ? ende : heute;
        LocalDate moeglich = naechstes(zeitpunkt, frist, fruehestens);
        while (letzterTag(moeglich, frist).isBefore(heute)) {
            moeglich = naechstes(zeitpunkt, frist, moeglich.plusDays(1));
        }
        return new Kuendigungstag(
                letzterTag(moeglich, frist),
                moeglich,
                zeitpunkt == Zeitpunkt.MONATSENDE && !gebunden,
                angenommen,
                List.of());
    }

    /** Die Laufzeit endet am Tag vor dem gleichen Kalendertag. */
    private static LocalDate ende(LocalDate beginn, int monate) {
        return beginn.plusMonths(monate).minusDays(1);
    }

    private static LocalDate letzterTag(LocalDate ende, Kuendigungsfrist frist) {
        return switch (frist.einheit()) {
            case TAGE -> ende.minusDays(frist.anzahl());
            case WOCHEN -> ende.minusWeeks(frist.anzahl());
            // Vom Tag danach aus: Ein Monat zum 28. Februar ist der 31. Januar, nicht der 28.
            case MONATE -> ende.plusDays(1).minusMonths(frist.anzahl()).minusDays(1);
        };
    }

    private static Kuendigungstag jederzeit(Kuendigungsfrist frist, LocalDate heute) {
        LocalDate endet = switch (frist.einheit()) {
            case TAGE -> heute.plusDays(frist.anzahl());
            case WOCHEN -> heute.plusWeeks(frist.anzahl());
            case MONATE -> heute.plusMonths(frist.anzahl());
        };
        return new Kuendigungstag(null, endet, true, false, List.of());
    }

    /** Der erste solche Tag, der nicht davor liegt. */
    private static LocalDate naechstes(Zeitpunkt zeitpunkt, Kuendigungsfrist frist, LocalDate ab) {
        return switch (zeitpunkt) {
            case MONATSENDE -> periodenende(ab, 1);
            case QUARTALSENDE -> periodenende(ab, 3);
            case HALBJAHRESENDE -> periodenende(ab, 6);
            case JAHRESENDE -> periodenende(ab, 12);
            case TERMIN ->
                frist.termine().stream()
                        .map(termin -> MonthDay.of(termin.monat(), termin.tag()))
                        .map(tag -> tag.atYear(ab.getYear()).isBefore(ab)
                                ? tag.atYear(ab.getYear() + 1)
                                : tag.atYear(ab.getYear()))
                        .min(LocalDate::compareTo)
                        .orElseThrow();
            case LAUFZEITENDE, JEDERZEIT -> throw new IllegalArgumentException(zeitpunkt.name());
        };
    }

    private static LocalDate periodenende(LocalDate ab, int monate) {
        int letzter = (ab.getMonthValue() - 1) / monate * monate + monate;
        return LocalDate.of(ab.getYear(), letzter, 1).plusMonths(1).minusDays(1);
    }

    private static Kuendigungstag fehlt(Feld... felder) {
        return new Kuendigungstag(null, null, false, false, List.of(felder));
    }
}
