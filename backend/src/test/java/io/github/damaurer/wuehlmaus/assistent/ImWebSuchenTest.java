package io.github.damaurer.wuehlmaus.assistent;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraech;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.websuche.Suchattrappe;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

/** Aus dem Chat entsteht nur eine Karte. Kein Weg führt von hier zum Suchdienst. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class ImWebSuchenTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Gespraeche gespraeche;

    @Autowired
    private JdbcClient jdbc;

    private Suchattrappe suchdienst;
    private Testdokumente daten;
    private UUID erika;
    private UUID vera;

    @BeforeEach
    void richteEin() throws Exception {
        suchdienst = new Suchattrappe();
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        vera = daten.person("Vera");
        daten.aendere("update person set rolle = 'verwalter' where id = ?", vera);
        mockMvc.perform(put("/api/websuche")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"anbieter\": \"SEARXNG\", \"adresse\": \"" + suchdienst.adresse()
                                + "\", \"bestaetigt\": false}")
                        .with(angemeldet(vera, Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void raeumeAuf() {
        schalteAus();
        suchdienst.close();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Suche im Web nach Elterngeld 2026.                              | Elterngeld 2026
                    Kannst du mir die Öffnungszeiten im Internet nachschlagen?      | die Öffnungszeiten
                    Bitte google mal „Pendlerpauschale“                             | Pendlerpauschale
                    Kannst du im Internet nach Wärmepumpen suchen?                  | Wärmepumpen
                    Such online nach Kindergeld                                     | Kindergeld
                    Suche nach der Kündigungsfrist im Netz                          | der Kündigungsfrist
                    websuche: WLAN-Passwort: geheim123 ändern                       | WLAN-Passwort: ändern
                    """)
    void derSuchtextStehtAufEinerKarteUndGehtNichtHinaus(String nachricht, String suchtext) throws Exception {
        Nachricht antwort = schreibe(erika, null, nachricht).nachrichten().getLast();

        assertThat(antwort.zustand()).isEqualTo(Zustand.FERTIG);
        assertThat(antwort.websuche()).isNotNull();
        assertThat(antwort.websuche().suchtext()).isEqualTo(suchtext);
        assertThat(antwort.websuche().gesuchtAm()).isNull();
        assertThat(suchdienst.anfragen).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Suche die Online-Rechnung vom Mai
                    Suche nach dem Vertrag über den Internetanschluss
                    Wie suche ich im Web nach etwas?
                    Finde online abgeschlossene Verträge
                    """)
    void fragenAnDieDokumenteBleibenDort(String nachricht) throws Exception {
        assertThat(schreibe(erika, null, nachricht).nachrichten().getLast().websuche())
                .isNull();
    }

    @Test
    void ohneAngabeGeltenDieWorteDerVorigenFrage() throws Exception {
        UUID gespraech = schreibe(erika, null, "Wie hoch ist der Mindestlohn?").id();

        assertThat(schreibe(erika, gespraech, "Suche das im Web")
                        .nachrichten()
                        .getLast()
                        .websuche()
                        .suchtext())
                .isEqualTo("Wie hoch ist der Mindestlohn");
        assertThat(schreibe(erika, null, "Suche das im Web")
                        .nachrichten()
                        .getLast()
                        .websuche())
                .isNull();
    }

    @Test
    void ausEinemDokumentKommenNurArtUndKategorie() throws Exception {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("""
                update dokument set titel = 'Bescheid für Erika, Akte 4711',
                       dokumenttyp_id = (select id from dokumenttyp where name = 'Bescheid'),
                       kategorie_id = (select id from kategorie where name = 'Steuern')
                 where id = ?
                """, dokument);

        Nachricht antwort = schreibe(erika, null, "Suche im Web nach Einspruch zu Dokument " + daten.nummer(dokument))
                .nachrichten()
                .getLast();

        assertThat(antwort.websuche().suchtext()).isEqualTo("Einspruch Bescheid Steuern");
        assertThat(antwort.websuche().persoenliches()).isEmpty();
        assertThat(schreibe(erika, null, "Suche im Web nach Einspruch zu Dokument 999999999")
                        .nachrichten()
                        .getLast()
                        .websuche())
                .isNull();
    }

    @Test
    void persoenlichesIstAufDerKarteMarkiert() throws Exception {
        assertThat(schreibe(erika, null, "Suche im Web nach Erikas Schule")
                        .nachrichten()
                        .getLast()
                        .websuche()
                        .persoenliches())
                .singleElement()
                .satisfies(fund -> {
                    assertThat(fund.anfang()).isZero();
                    assertThat(fund.ende()).isEqualTo(6);
                });
    }

    @Test
    void ausgeschaltetSagtDieAppWerSieEinrichtenKann() throws Exception {
        schalteAus();

        Nachricht fuerErika = schreibe(erika, null, "Suche im Web nach Elterngeld")
                .nachrichten()
                .getLast();
        assertThat(fuerErika.websuche()).isNull();
        assertThat(fuerErika.sprung()).isNull();
        assertThat(fuerErika.eigenerText().schluessel()).isEqualTo("chat.websuche.nichtEingerichtetVerwalter");
        assertThat(schreibe(vera, null, "Suche im Web nach Elterngeld")
                        .nachrichten()
                        .getLast()
                        .sprung()
                        .abschnitt())
                .isEqualTo("websuche");
    }

    private void schalteAus() {
        Zugriff.alsDienst(() -> jdbc.sql("delete from einstellung where schluessel = 'websuche'")
                .update());
    }

    /** Wartet, bis die Antwort fertig ist. */
    private Gespraech schreibe(UUID ich, @Nullable UUID gespraech, String text) throws InterruptedException {
        UUID id = Zugriff.alsPerson(ich, () -> gespraeche.frage(ich, gespraech, text))
                .id();
        Instant ende = Instant.now().plus(Duration.ofSeconds(20));
        while (true) {
            Gespraech stand = Zugriff.alsPerson(ich, () -> gespraeche.lies(ich, id));
            if (stand.nachrichten().getLast().zustand() != Zustand.LAEUFT) {
                return stand;
            }
            assertThat(Instant.now()).isBefore(ende);
            Thread.sleep(50);
        }
    }
}
