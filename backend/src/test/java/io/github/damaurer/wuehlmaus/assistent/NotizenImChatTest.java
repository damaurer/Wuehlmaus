package io.github.damaurer.wuehlmaus.assistent;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Aktionen;
import io.github.damaurer.wuehlmaus.aktionen.Aktionen.Aktionskarte;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraech;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** „Merke dir: …“ von der Nachricht bis zur Antwort darauf. Ein LLM ist nicht eingestellt. */
@SpringBootTest(properties = "wuehlmaus.auftraege.nachfrage=50ms")
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class NotizenImChatTest {

    private static final String TEXT = "Der Fahrzeugbrief liegt im Tresor.";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Dokumente dokumente;

    private Testdokumente daten;
    private UUID erika;

    @BeforeEach
    void legeAn() {
        // Gemeinsame Notizen aus anderen Tests gehörten sonst auch hierher.
        Zugriff.alsDienst(() -> jdbc.sql("delete from dokument").update());
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
    }

    @Test
    void erstNachDerBestaetigungGibtEsDieNotizUndSieLaesstSichZuruecknehmen() throws Exception {
        Nachricht antwort = schreibe("Merke dir: " + TEXT);
        Aktionskarte karte = antwort.aktion();
        assertThat(antwort.eigenerText()).isEqualTo(Text.von("chat.vorbereitet"));
        assertThat(karte.vorschau().aenderungen())
                .containsExactly(
                        new Aenderung(Text.von("notiz.text"), null, TEXT),
                        new Aenderung(Text.von("dokument.besitzer"), null, "Erika"));
        assertThat(notizen()).isEmpty();

        fuehreAus(karte, erika, 204);
        assertThat(notizen()).singleElement().satisfies(notiz -> {
            assertThat(notiz.notiz()).isEqualTo(TEXT);
            assertThat(notiz.besitzer()).containsExactly("Erika");
        });

        nimmZurueck(karte, erika, 204);
        assertThat(notizen()).isEmpty();
    }

    @Test
    void eineFrageDanachZeigtSieAlsNotiz() throws Exception {
        fuehreAus(schreibe("Merke dir: " + TEXT).aktion(), erika, 204);
        Dokument notiz = notizen().getFirst();
        long bis = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (Zugriff.alsDienst(() -> jdbc.sql("select not exists (select from abschnitt where dokument_id = ?)")
                .param(notiz.id())
                .query(Boolean.class)
                .single())) {
            assertThat(System.nanoTime()).isLessThan(bis);
            Thread.sleep(20);
        }
        assertThat(schreibe("Wo liegt der Fahrzeugbrief?").karten().getFirst())
                .satisfies(karte -> assertThat(karte.dokument().notiz()).isEqualTo(TEXT));
        assertThat(schreibe("Zeig mir Notiz " + notiz.nummer()).karten())
                .singleElement()
                .satisfies(karte -> assertThat(karte.dokument().id()).isEqualTo(notiz.id()));
        assertThat(Deutsch.von(
                        schreibe("Wo liegt Notiz " + notiz.nummer() + "?").eigenerText()))
                .contains("ist eine Notiz");
    }

    @Test
    void gibtEsDazuEinDokumentStehtDieNotizDaneben() throws Exception {
        UUID ordner = daten.ordner(null);
        UUID brief = daten.dokument(ordner, null);
        Zugriff.alsDienst(() -> jdbc.sql("update dokument set titel = 'Fahrzeugbrief', gemeinsam = true where id = ?")
                .param(brief)
                .update());
        fuehreAus(schreibe("Merke dir: " + TEXT).aktion(), erika, 204);
        Nachricht antwort = schreibe("Wo liegt der Fahrzeugbrief?");
        assertThat(Deutsch.von(antwort.eigenerText())).contains("nicht erfasst").contains("auch Notizen");
        assertThat(antwort.karten())
                .extracting(karte -> karte.dokument().titel())
                .startsWith("Fahrzeugbrief")
                .contains("Der Fahrzeugbrief liegt im Tresor");
    }

    @Test
    void werSieGeaendertOderGeloeschtHatKannBeidesZuruecknehmen() throws Exception {
        fuehreAus(schreibe("Notiere: " + TEXT).aktion(), erika, 204);
        long nummer = notizen().getFirst().nummer();

        Aktionskarte aendern = schreibe("Ändere Notiz " + nummer + " in: Er liegt bei der Bank.")
                .aktion();
        assertThat(aendern.vorschau().aenderungen())
                .containsExactly(new Aenderung(Text.von("notiz.text"), TEXT, "Er liegt bei der Bank."));
        fuehreAus(aendern, erika, 204);
        assertThat(notizen().getFirst().notiz()).isEqualTo("Er liegt bei der Bank.");
        nimmZurueck(aendern, erika, 204);
        assertThat(notizen().getFirst().notiz()).isEqualTo(TEXT);

        Gespraech gespraech = beginne("Lösche die Notiz über den Fahrzeugbrief");
        Aktionskarte loeschen = gespraech.nachrichten().getLast().aktion();
        fuehreAus(loeschen, erika, 204);
        assertThat(notizen()).isEmpty();
        // Die Karte bleibt da, sonst ließe sich nichts mehr zurücknehmen.
        assertThat(lies(gespraech.id()).nachrichten().getLast()).satisfies(antwort -> {
            assertThat(antwort.eigenerText()).isEqualTo(Text.von("chat.vorbereitet"));
            assertThat(antwort.aktion().zustand()).isEqualTo(Aktionen.Zustand.AUSGEFUEHRT);
        });
        nimmZurueck(loeschen, erika, 204);
        assertThat(notizen()).hasSize(1);
    }

    @Test
    void loeschtSieJemandAnderesVerschwindenAlleUebrigenKartenDazu() throws Exception {
        fuehreAus(schreibe("Merke dir für alle: " + TEXT).aktion(), erika, 204);
        Dokument notiz = notizen().getFirst();
        assertThat(notiz.gemeinsam()).isTrue();
        Gespraech gespraech = beginne("Lösche Notiz " + notiz.nummer());
        Aktionskarte karte = gespraech.nachrichten().getLast().aktion();
        rufe(delete("/api/dokumente/" + notiz.nummer()), daten.person("Max"), 204);
        fuehreAus(karte, erika, 404);
        assertThat(lies(gespraech.id()).nachrichten().getLast().aktion()).isNull();
    }

    @Test
    void nachDemEndgueltigenLoeschenIstAuchDieKarteWeg() throws Exception {
        Gespraech gespraech = beginne("Merke dir: " + TEXT);
        Aktionskarte karte = gespraech.nachrichten().getLast().aktion();
        fuehreAus(karte, erika, 204);
        UUID notiz = notizen().getFirst().id();
        nimmZurueck(karte, erika, 204);
        Zugriff.alsDienst(() -> jdbc.sql("update dokument set geloescht_am = now() - interval '31 days' where id = ?")
                .param(notiz)
                .update());
        Zugriff.alsDienst(() -> jdbc.sql("select entferne_dokument(?)")
                .param(notiz)
                .query(Boolean.class)
                .single());
        assertThat(lies(gespraech.id()).nachrichten().getLast().aktion()).isNull();
    }

    @Test
    void hinterMerkeDirKannAllesStehen() throws Exception {
        String max = "Max" + UUID.randomUUID().toString().substring(0, 8);
        daten.person(max);
        for (String text : List.of(
                "Die Nummer 4711 gehört " + max,
                "Meine Steuernummer ist 12/345/67890",
                "Zeig mir Dokument 12",
                "Lösche Dokument 12",
                "Wo ist der Mietvertrag?")) {
            assertThat(schreibe("Merke dir: " + text)
                            .aktion()
                            .vorschau()
                            .aenderungen()
                            .getFirst())
                    .isEqualTo(new Aenderung(Text.von("notiz.text"), null, text));
        }
        assertThat(schreibe("Merke dir für " + max + ": Nüsse kaufen")
                        .aktion()
                        .vorschau()
                        .aenderungen())
                .contains(new Aenderung(Text.von("dokument.besitzer"), null, max));
    }

    @Test
    void ohneTextFragtSieNachUndPasswoerterMerktSieSichNicht() throws Exception {
        assertThat(Deutsch.von(schreibe("Merke dir das").eigenerText())).startsWith("Was soll ich mir merken?");
        Nachricht passwort = schreibe("Merke dir: Das WLAN-Passwort lautet Erdnuss4711!");
        assertThat(passwort.aktion()).isNull();
        assertThat(Deutsch.von(passwort.eigenerText())).startsWith("Passwörter merke ich mir nicht");
    }

    @Test
    void einDokumentMitDateiLaesstSichSoNichtLoeschen() throws Exception {
        UUID brief = daten.dokument(daten.ordner(null), null);
        Nachricht antwort = schreibe("Lösche Notiz " + daten.nummer(brief));
        assertThat(antwort.aktion()).isNull();
        assertThat(antwort.eigenerText())
                .isEqualTo(schreibe("Lösche Notiz 999999999").eigenerText());
    }

    private List<Dokument> notizen() {
        return Zugriff.alsPerson(erika, () -> dokumente.notizenMit(erika, erika, "", 10));
    }

    private String fuehreAus(Aktionskarte karte, UUID person, int status) throws Exception {
        return bestaetige(karte, karte.pruefwert(), person, status);
    }

    private String bestaetige(Aktionskarte karte, String pruefwert, UUID person, int status) throws Exception {
        String inhalt = pruefwert == null ? "{}" : json.writeValueAsString(Map.of("pruefwert", pruefwert));
        return rufe(
                post("/api/aktionen/" + karte.id() + "/ausfuehrung")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(inhalt),
                person,
                status);
    }

    private String nimmZurueck(Aktionskarte karte, UUID person, int status) throws Exception {
        return rufe(post("/api/aktionen/" + karte.id() + "/ruecknahme"), person, status);
    }

    private Nachricht schreibe(String text) throws Exception {
        return beginne(text).nachrichten().getLast();
    }

    private Gespraech beginne(String text) throws Exception {
        return stelle("/api/gespraeche", text);
    }

    /** Wartet, bis die Antwort da ist. */
    private Gespraech stelle(String adresse, String text) throws Exception {
        String antwort = rufe(
                post(adresse)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("text", text))),
                erika,
                200);
        UUID id = json.readValue(antwort, Gespraech.class).id();
        long bis = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (true) {
            Gespraech jetzt = lies(id);
            if (jetzt.nachrichten().getLast().zustand() != Zustand.LAEUFT) {
                return jetzt;
            }
            assertThat(System.nanoTime()).as("Die Antwort endet nicht").isLessThan(bis);
            Thread.sleep(20);
        }
    }

    private Gespraech lies(UUID gespraech) throws Exception {
        return json.readValue(rufe(get("/api/gespraeche/" + gespraech), erika, 200), Gespraech.class);
    }

    private String rufe(MockHttpServletRequestBuilder anfrage, UUID person, int status) throws Exception {
        MockHttpServletResponse antwort = mockMvc.perform(
                        anfrage.with(angemeldet(person, Person.Rolle.NUTZER)).with(csrf()))
                .andReturn()
                .getResponse();
        assertThat(antwort.getStatus()).isEqualTo(status);
        return antwort.getContentAsString(StandardCharsets.UTF_8);
    }
}
