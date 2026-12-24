package io.github.damaurer.wuehlmaus.betrieb;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.betrieb.Zugriffssperre.Abgelehnt;
import io.github.damaurer.wuehlmaus.betrieb.Zugriffssperre.Grund;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class ZugriffssperreTest {

    @TempDir
    static Path ordner;

    @DynamicPropertySource
    static void einstellungen(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.zugriff.stand", () -> ordner.resolve("stand").toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Zugriffssperre sperre;

    @Autowired
    private ZugriffVonAussen neuigkeit;

    @Autowired
    private JdbcClient jdbc;

    private final Instant jetzt = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @AfterEach
    void raeumeAuf() throws IOException {
        Files.deleteIfExists(ordner.resolve("stand"));
    }

    @Test
    void liestWasDasFrontendGezaehltHat() throws Exception {
        assertThat(sperre.stand()).isEmpty();

        schreibe(jetzt, "docker ja", "ungueltig 192.168.0/16", "ungueltig *", "");
        assertThat(sperre.stand()).hasValueSatisfying(stand -> {
            assertThat(stand.abgelehnt()).containsOnlyKeys(Grund.FREMD).containsValue(new Abgelehnt(12, jetzt));
            assertThat(stand.dockerErlaubt()).isTrue();
            assertThat(stand.ungueltig()).isEqualTo(List.of("192.168.0/16", "*"));
        });
    }

    @Test
    void zeigtNurDemVerwalterZugriffeVonAussen() throws Exception {
        schreibe(jetzt, "docker nein");
        String schluessel = "$.hinweise[*].schluessel";
        mockMvc.perform(get("/api/zustand").with(angemeldet(Person.Rolle.VERWALTER)))
                .andExpect(jsonPath(schluessel, hasItem("zugriff.vonAussen")))
                .andExpect(jsonPath("$.hinweise[0].werte.anzahl").value(12));
        mockMvc.perform(get("/api/zustand").with(angemeldet()))
                .andExpect(jsonPath(schluessel, not(hasItem("zugriff.vonAussen"))));

        // Nach einer Woche ohne weitere ist die Freigabe wohl entfernt.
        schreibe(jetzt.minus(8, ChronoUnit.DAYS), "docker nein");
        assertThat(sperre.hinweis()).isEmpty();
    }

    @Test
    void meldetSieDemVerwalterBeimOeffnenDerApp() throws Exception {
        schreibe(jetzt, "docker nein");
        UUID verwalter = person("verwalter");
        UUID nutzer = person("nutzer");

        assertThat(neuigkeitFuer(verwalter, jetzt.minusSeconds(1))).isTrue();
        assertThat(neuigkeitFuer(verwalter, jetzt)).isFalse();
        assertThat(neuigkeitFuer(nutzer, jetzt.minusSeconds(1))).isFalse();
    }

    private boolean neuigkeitFuer(UUID person, Instant seit) {
        return Zugriff.alsPerson(person, () -> neuigkeit.meldung(person, seit).isPresent());
    }

    private UUID person(String rolle) {
        return Zugriff.alsDienst(() -> jdbc.sql("""
                        insert into person (anmeldename, name, passwort_hash, rolle)
                        values (?, 'Erfunden', 'hash', ?) returning id""")
                .params("zugriff-" + rolle, rolle)
                .query(UUID.class)
                .single());
    }

    private void schreibe(Instant zuletzt, String... weitere) throws IOException {
        Files.writeString(
                ordner.resolve("stand"),
                "fremd 12 " + zuletzt.getEpochSecond() + "\nverdeckt 0 0\nname 0 0\n" + String.join("\n", weitere));
    }
}
