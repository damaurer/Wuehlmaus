package io.github.damaurer.wuehlmaus.personen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(Datenbankcontainer.class)
class PersonRepositoryTest {

    @Autowired
    private PersonRepository personen;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void speichertUndLiestEinePerson() {
        Zugriff.alsDienst(() -> {
            Person gespeichert = personen.save(neu("erika"));

            assertThat(gespeichert.id()).isNotNull();
            assertThat(personen.findById(gespeichert.id())).contains(gespeichert);
            assertThat(jdbc.sql("select rolle from person where id = ?")
                            .param(gespeichert.id())
                            .query(String.class)
                            .single())
                    .isEqualTo("verwalter");
            return null;
        });
    }

    @Test
    void unterscheidetAnmeldenamenNichtNachGrossschreibung() {
        Zugriff.alsDienst(() -> {
            personen.save(neu("max"));
            assertThatThrownBy(() -> personen.save(neu("Max"))).isInstanceOfAny(DuplicateKeyException.class);
            return null;
        });
    }

    private static Person neu(String anmeldename) {
        return new Person(null, anmeldename, "Beispiel", "hash", Person.Rolle.VERWALTER, true, false);
    }
}
