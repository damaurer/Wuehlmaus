package io.github.damaurer.wuehlmaus.datenbank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=1")
@Import(Datenbankcontainer.class)
class ZugriffTest {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    private UUID erika;
    private UUID max;

    @BeforeEach
    void legePersonenAn() {
        erika = Zugriff.alsDienst(() -> legeAn("Erika"));
        max = Zugriff.alsDienst(() -> legeAn("Max"));
    }

    @Test
    void ohneAngabeGiltDiePersonenrolleUndSiehtNichts() {
        assertThat(angemeldeteRolle()).isEqualTo("wm_person");
        assertThat(anzahl("person")).isZero();
        assertThat(anzahl("protokoll")).isZero();
    }

    @Test
    void personSiehtNurEigeneProtokolleintraege() {
        assertThat(Zugriff.alsPerson(erika, this::protokollPersonen)).containsExactly(erika);
        assertThat(Zugriff.alsPerson(max, this::protokollPersonen)).containsExactly(max);
        assertThat(Zugriff.alsPerson(UUID.randomUUID(), this::protokollPersonen))
                .isEmpty();
    }

    @Test
    void dieVorigePersonBleibtNichtAnDerVerbindungHaengen() {
        assertThat(Zugriff.alsPerson(erika, () -> anzahl("protokoll"))).isEqualTo(1);
        assertThat(anzahl("protokoll")).isZero();
    }

    @Test
    void dienstSiehtAlles() {
        assertThat(Zugriff.alsDienst(this::angemeldeteRolle)).isEqualTo("wm_dienst");
        assertThat(Zugriff.alsDienst(this::protokollPersonen)).contains(erika, max);
    }

    @Test
    void personSchreibtNurInsEigeneProtokoll() {
        assertThat(Zugriff.alsPerson(erika, () -> protokolliere(erika))).isEqualTo(1);
        assertVerweigert(() -> Zugriff.alsPerson(erika, () -> protokolliere(max)), "row-level security");
        assertVerweigert(
                () -> Zugriff.alsPerson(
                        erika, () -> jdbc.sql("delete from protokoll").update()),
                "permission denied");
    }

    @Test
    void personLiestKeineGeheimnisse() {
        assertThat(Zugriff.alsPerson(
                        erika,
                        () -> jdbc.sql("select name from person where id = ?")
                                .param(max)
                                .query(String.class)
                                .single()))
                .isEqualTo("Max");
        for (String abfrage :
                List.of("select passwort_hash from person", "select * from person", "select * from einstellung")) {
            assertVerweigert(
                    () -> Zugriff.alsPerson(
                            erika, () -> jdbc.sql(abfrage).query().listOfRows()),
                    "permission denied");
        }
    }

    @Test
    void wechseltDenZugriffNichtInEinerTransaktion() {
        Zugriff.alsPerson(
                erika,
                () -> transaktion.execute(status -> {
                    assertThat(Zugriff.alsPerson(erika, () -> anzahl("protokoll")))
                            .isEqualTo(1);
                    assertThatThrownBy(() -> Zugriff.alsDienst(() -> anzahl("protokoll")))
                            .isInstanceOf(IllegalStateException.class);
                    return null;
                }));
    }

    private UUID legeAn(String name) {
        UUID id = jdbc.sql(
                        "insert into person (anmeldename, name, passwort_hash, rolle) values (?, ?, 'hash', 'nutzer') returning id")
                .params(UUID.randomUUID().toString(), name)
                .query(UUID.class)
                .single();
        protokolliere(id);
        return id;
    }

    private int protokolliere(UUID person) {
        return jdbc.sql("insert into protokoll (person_id, art) values (?, 'test')")
                .param(person)
                .update();
    }

    private List<UUID> protokollPersonen() {
        return jdbc.sql("select person_id from protokoll").query(UUID.class).list();
    }

    private long anzahl(String tabelle) {
        return jdbc.sql("select count(id) from " + tabelle).query(Long.class).single();
    }

    private String angemeldeteRolle() {
        return jdbc.sql("select current_user").query(String.class).single();
    }

    private static void assertVerweigert(ThrowingCallable zugriff, String meldung) {
        assertThatThrownBy(zugriff).rootCause().hasMessageContaining(meldung);
    }
}
