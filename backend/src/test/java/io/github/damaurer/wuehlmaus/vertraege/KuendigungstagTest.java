package io.github.damaurer.wuehlmaus.vertraege;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Feld;
import io.github.damaurer.wuehlmaus.vertraege.Kuendigungstag.Bekannt;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Jeder Tag hier ist von Hand am Kalender nachgezählt. */
class KuendigungstagTest {

    private static final LocalDate HEUTE = LocalDate.of(2026, 5, 10);

    @ParameterizedTest(name = "{0}")
    @CsvSource(textBlock = """
            # Vertrag,                       Beginn,     Laufzeit, Verl., Frist,                    bis,        Ende
            zwei Jahre dann ein Jahr,        2023-08-01, 24,       12,    3 MONATE LAUFZEITENDE,    2027-04-30, 2027-07-31
            noch in der ersten Laufzeit,     2025-03-01, 24,       12,    3 MONATE LAUFZEITENDE,    2026-11-30, 2027-02-28
            letzter Tag ist heute,           2025-08-11, 12,       12,    3 MONATE LAUFZEITENDE,    2026-05-10, 2026-08-10
            seit gestern zu spät,            2025-08-10, 12,       12,    3 MONATE LAUFZEITENDE,    2027-05-09, 2027-08-09
            ohne Zeitpunkt gilt Laufzeit,    2025-08-15, 12,       12,    1 MONATE,                 2026-07-14, 2026-08-14
            Wochen,                          2025-10-01, 12,       12,    6 WOCHEN LAUFZEITENDE,    2026-08-19, 2026-09-30
            Tage,                            2026-01-01, 6,        6,     14 TAGE LAUFZEITENDE,     2026-06-16, 2026-06-30
            Ende im kurzen Februar,          2025-03-01, 12,       12,    1 MONATE LAUFZEITENDE,    2027-01-31, 2027-02-28
            Schaltjahr,                      2027-03-01, 12,       12,    1 MONATE LAUFZEITENDE,    2028-01-31, 2028-02-29
            nur die Verlängerung bekannt,    2020-01-01, ,         12,    3 MONATE LAUFZEITENDE,    2026-09-30, 2026-12-31
            Quartalsende,                    ,           0,        ,      6 WOCHEN QUARTALSENDE,    2026-05-19, 2026-06-30
            Halbjahresende,                  ,           0,        ,      2 MONATE HALBJAHRESENDE,  2026-10-31, 2026-12-31
            Jahresende,                      ,           0,        ,      3 MONATE JAHRESENDE,      2026-09-30, 2026-12-31
            feste Termine,                   ,           0,        ,      6 WOCHEN TERMIN 01-31 07-31, 2026-06-19, 2026-07-31
            Termin knapp vorbei,             ,           0,        ,      3 MONATE TERMIN 07-31,    2027-04-30, 2027-07-31
            Mindestlaufzeit vor Jahresende,  2026-02-01, 12,       ,      3 MONATE JAHRESENDE,      2027-09-30, 2027-12-31
            Mindestlaufzeit dann jederzeit,  2025-12-01, 24,       0,     1 MONATE,                 2027-10-31, 2027-11-30
            """)
    void rechnetDenLetztenTagAus(
            String vertrag,
            @Nullable LocalDate beginn,
            @Nullable Integer laufzeit,
            @Nullable Integer verlaengerung,
            String frist,
            LocalDate bis,
            LocalDate ende) {
        Kuendigungstag tag = rechne(beginn, laufzeit, verlaengerung, frist);

        assertThat(tag.bis()).isEqualTo(bis);
        assertThat(tag.endet()).isEqualTo(ende);
        assertThat(tag.jederzeit()).isFalse();
        assertThat(tag.fehlt()).isEmpty();
        assertThat(tag.laufzeitAngenommen()).isEqualTo(laufzeit == null);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(textBlock = """
            nach zwei Jahren unbefristet,    2023-08-01, 24, 0, 1 MONATE LAUFZEITENDE, , 2026-06-10
            Mindestlaufzeit vorbei,          2023-08-01, 24, 0, 1 MONATE JEDERZEIT,    , 2026-06-10
            unbefristet,                     ,            0, ,  2 WOCHEN,              , 2026-05-24
            immer zum Monatsende,            ,            0, ,  1 MONATE MONATSENDE,   2026-05-31, 2026-06-30
            Miete,                           2015-01-01,  0, ,  3 MONATE MONATSENDE,   2026-05-31, 2026-08-31
            """)
    void sagtWennEsJederzeitGeht(
            String vertrag,
            @Nullable LocalDate beginn,
            @Nullable Integer laufzeit,
            @Nullable Integer verlaengerung,
            String frist,
            @Nullable LocalDate bis,
            LocalDate ende) {
        Kuendigungstag tag = rechne(beginn, laufzeit, verlaengerung, frist);

        assertThat(tag.jederzeit()).isTrue();
        assertThat(tag.bis()).isEqualTo(bis);
        assertThat(tag.endet()).isEqualTo(ende);
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            2023-08-01, 24, 12, ,                      FRIST
            ,           24, 12, 3 MONATE,              BEGINN
            2023-08-01, ,   ,   3 MONATE LAUFZEITENDE, LAUFZEIT
            ,           ,   ,   3 MONATE LAUFZEITENDE, BEGINN LAUFZEIT
            2023-08-01, 24, ,   3 MONATE LAUFZEITENDE, VERLAENGERUNG
            """)
    void sagtWasFehltStattZuRaten(
            @Nullable LocalDate beginn,
            @Nullable Integer laufzeit,
            @Nullable Integer verlaengerung,
            @Nullable String frist,
            String fehlt) {
        Kuendigungstag tag = rechne(beginn, laufzeit, verlaengerung, frist);

        assertThat(tag.bis()).isNull();
        assertThat(tag.endet()).isNull();
        assertThat(tag.fehlt())
                .isEqualTo(List.of(fehlt.split(" ")).stream().map(Feld::valueOf).toList());
    }

    @Test
    void einGenannterTagGehtVorWennErFrueherIst() {
        LocalDate sonderkuendigung = LocalDate.of(2026, 5, 31);
        Bekannt vertrag = new Bekannt(LocalDate.of(2023, 8, 1), 24, 12, frist("3 MONATE"), sonderkuendigung, null);

        assertThat(Kuendigungstag.rechne(vertrag, HEUTE).bis()).isEqualTo(sonderkuendigung);
        assertThat(Kuendigungstag.rechne(vertrag, sonderkuendigung.plusDays(1)).bis())
                .isEqualTo(LocalDate.of(2027, 4, 30));
    }

    @Test
    void einGekuendigterVertragHatKeinenKuendigungstag() {
        LocalDate ende = LocalDate.of(2026, 7, 31);

        assertThat(Kuendigungstag.rechne(
                        new Bekannt(LocalDate.of(2023, 8, 1), 24, 12, frist("3 MONATE"), null, ende), HEUTE))
                .isEqualTo(new Kuendigungstag(null, ende, false, false, List.of()));
    }

    private static Kuendigungstag rechne(
            @Nullable LocalDate beginn,
            @Nullable Integer laufzeit,
            @Nullable Integer verlaengerung,
            @Nullable String frist) {
        return Kuendigungstag.rechne(
                new Bekannt(beginn, laufzeit, verlaengerung, frist == null ? null : frist(frist), null, null), HEUTE);
    }

    private static Vertragsangabe.Kuendigungsfrist frist(String frist) {
        return new Vertragsangabe(Feld.FRIST, frist).frist();
    }
}
