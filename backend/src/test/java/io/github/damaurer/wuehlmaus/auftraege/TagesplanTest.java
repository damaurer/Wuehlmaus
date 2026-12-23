package io.github.damaurer.wuehlmaus.auftraege;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Das Aufräumen läuft täglich um 3:30 Uhr. */
@SpringBootTest
@Import(Datenbankcontainer.class)
class TagesplanTest {

    @Autowired
    private Auftragsarten arten;

    @Autowired
    private Auftraege auftraege;

    @Autowired
    private Arbeiter arbeiter;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void beginneLeer() {
        arbeiter.stop();
        Zugriff.alsDienst(() -> jdbc.sql("delete from auftrag").update());
    }

    @Test
    void stelltJedenTagGenauEinenAuftragEin() {
        plane("2027-01-10T03:29");
        plane("2027-01-10T03:30");
        plane("2027-01-10T23:59");
        plane("2027-01-11T03:29");
        plane("2027-01-11T03:30");

        assertThat(tage()).containsExactly("2027-01-09", "2027-01-10", "2027-01-11");
    }

    @Test
    void holtNachLaengererPauseNurDenLetztenTerminNach() {
        plane("2027-01-10T12:00");
        plane("2027-01-20T12:00");

        assertThat(tage()).containsExactly("2027-01-10", "2027-01-20");
    }

    @Test
    void laesstBeiDerZeitumstellungKeinenTagAus() {
        plane("2027-03-28T01:59"); // Um 2 Uhr springt die Uhr auf 3 Uhr.
        plane("2027-03-28T03:30");
        plane("2027-10-31T03:30"); // Um 3 Uhr springt die Uhr zurück auf 2 Uhr.

        assertThat(tage()).containsExactly("2027-03-27", "2027-03-28", "2027-10-31");
    }

    private void plane(String zeit) {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        Clock uhr = Clock.fixed(LocalDateTime.parse(zeit).atZone(berlin).toInstant(), berlin);
        Tagesplan plan = new Tagesplan(arten, auftraege, uhr);
        Zugriff.alsDienst(() -> {
            plan.stelleFaelligeEin();
            return null;
        });
    }

    private List<String> tage() {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select split_part(einmalig, ':', 2) from auftrag where art = ? order by einmalig")
                        .param(Aufraeumen.NAME)
                        .query(String.class)
                        .list());
    }
}
