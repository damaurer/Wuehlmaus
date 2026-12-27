package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufseintrag;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufsseite;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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

/** Eine Notiz verhält sich in allem wie ein Dokument, nur ohne Datei. */
@SpringBootTest(properties = "wuehlmaus.auftraege.nachfrage=50ms")
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class NotizenTest {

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
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
    }

    @Test
    void eineNotizGehoertDerPersonUndLiegtInIhremOrdner() throws Exception {
        long nummer = schreibe(TEXT);
        Einzelheiten notiz = lies(erika, nummer);
        assertThat(notiz.dokument().notiz()).isEqualTo(TEXT);
        assertThat(notiz.dokument().titel()).isEqualTo("Der Fahrzeugbrief liegt im Tresor");
        assertThat(notiz.dokument().besitzer()).singleElement().asString().startsWith("Erika");
        assertThat(notiz.dokument().pfad()).isNull();
        assertThat(notiz.dokument().original().zustand()).isEqualTo(Originalzustand.NUR_DIGITAL);
        assertThat(notiz.kategorie()).isEqualTo("Sonstiges");
        assertThat(notiz.ordner()).hasSize(3).last().isEqualTo("Ohne Jahr");
        assertThat(notiz.einordnung()).isNotNull();
        assertThat(saetze(erika, nummer)).containsExactly("Notiz geschrieben");
        // Wie bei jedem Dokument sehen auch die anderen sie, solange sie niemand beschränkt.
        assertThat(lies(max, nummer).dokument().notiz()).isEqualTo(TEXT);
    }

    @Test
    void dieSucheFindetSieNachDemAendernNurNochMitDemNeuenText() throws Exception {
        String wort = wort();
        String anderes = wort();
        long nummer = schreibe("Das Ersatzteil " + wort + " liegt im Keller.");
        warteBis(() -> findet(erika, wort, nummer));

        aendere(erika, nummer, "Das Ersatzteil " + wort + " liegt im Keller.", "Das Teil " + anderes, 204);
        warteBis(() -> findet(erika, anderes, nummer));
        assertThat(findet(erika, wort, nummer)).isFalse();
        assertThat(lies(erika, nummer).dokument().titel()).isEqualTo("Das Teil " + anderes);

        rufe(erika, delete("/api/dokumente/" + nummer), null, 204);
        assertThat(findet(erika, anderes, nummer)).isFalse();
    }

    @Test
    void beschraenktSiehtUndFindetSieKeinAnderer() throws Exception {
        String wort = wort();
        long nummer = schreibe("Geschenk: " + wort);
        warteBis(() -> findet(max, wort, nummer));
        daten.beschraenkeDokument(id(nummer), erika);
        assertThat(findet(max, wort, nummer)).isFalse();
        assertThat(findet(erika, wort, nummer)).isTrue();
        rufe(max, get("/api/dokumente/" + nummer), null, 404);
        aendere(max, nummer, "Geschenk: " + wort, "Weg", 404);
        rufe(max, delete("/api/dokumente/" + nummer), null, 404);
    }

    @Test
    void sieKannAllenOderEinerAnderenPersonGehoeren() throws Exception {
        assertThat(lies(max, schreibe(Map.of("text", TEXT, "gemeinsam", true)))
                        .dokument()
                        .gemeinsam())
                .isTrue();
        Einzelheiten seine = lies(max, schreibe(Map.of("text", TEXT, "besitzer", max)));
        assertThat(seine.dokument().besitzer()).singleElement().asString().startsWith("Max");
        // Davon erfährt er beim nächsten Öffnen der App.
        assertThat(neu(max)).hasSize(2);
        assertThat(neu(erika)).isEmpty();
        rufe(erika, post("/api/notizen"), Map.of("text", TEXT, "besitzer", UUID.randomUUID()), 404);
    }

    @Test
    void niemandLegtEineNotizAnDieErSelbstNichtSieht() throws Exception {
        UUID ordner =
                daten.neu("insert into ordner (name, person_id) values (gen_random_uuid()::text, ?) returning id", max);
        daten.beschraenkeOrdner(ordner, max);
        String fehler = rufe(erika, post("/api/notizen"), Map.of("text", TEXT, "besitzer", max), 409);
        assertThat(Deutsch.ausFehler(fehler)).contains("selbst nicht mehr sehen");
        assertThat(neu(max)).isEmpty();
    }

    @Test
    void geloeschteSiehtNiemandUndNurWemSieGehoertHoltSieZurueck() throws Exception {
        long nummer = schreibe(TEXT);
        String fremd = rufe(max, delete("/api/dokumente/" + nummer), null, 409);
        assertThat(Deutsch.ausFehler(fremd)).startsWith("Löschen kann die Notiz nur");

        rufe(erika, delete("/api/dokumente/" + nummer), null, 204);
        for (UUID person : List.of(erika, max)) {
            rufe(person, get("/api/dokumente/" + nummer), null, 404);
            assertThat(nummern(person)).doesNotContain(nummer);
        }
        rufe(erika, delete("/api/dokumente/" + nummer), null, 404);
        rufe(max, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 404);

        rufe(erika, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 204);
        assertThat(lies(max, nummer).dokument().notiz()).isEqualTo(TEXT);
        assertThat(saetze(erika, nummer)).containsExactly("Notiz zurückgeholt", "Notiz gelöscht", "Notiz geschrieben");
        rufe(erika, post("/api/papierkorb/" + nummer + "/wiederherstellung"), null, 409);
    }

    @Test
    void nachDreissigTagenBleibtNichtsDavonUebrig() throws Exception {
        String wort = wort();
        long alt = schreibe("Alt " + wort);
        long neuer = schreibe("Neuer " + wort);
        long bleibt = schreibe("Bleibt " + wort);
        aendere(erika, alt, "Alt " + wort, "Uralt " + wort, 204);
        UUID alteId = id(alt);
        rufe(erika, delete("/api/dokumente/" + alt), null, 204);
        rufe(erika, delete("/api/dokumente/" + neuer), null, 204);
        daten.aendere("update dokument set geloescht_am = now() - interval '31 days' where id = ?", alteId);

        assertThat(Zugriff.alsDienst(() -> jdbc.sql("select entferne_dokument(?)")
                        .param(alteId)
                        .query(Boolean.class)
                        .single()))
                .isTrue();

        assertThat(Zugriff.alsDienst(() -> jdbc.sql("select nummer from dokument where nummer = any (?)")
                        .param(new Long[] {alt, neuer, bleibt})
                        .query(Long.class)
                        .list()))
                .containsExactlyInAnyOrder(neuer, bleibt);
        assertThat(Zugriff.alsDienst(() -> jdbc.sql("select count(*) from protokoll where nachher::text like ?")
                        .param("%Uralt " + wort + "%")
                        .query(Long.class)
                        .single()))
                .isZero();
        rufe(erika, post("/api/papierkorb/" + alt + "/wiederherstellung"), null, 404);
        rufe(erika, post("/api/papierkorb/" + neuer + "/wiederherstellung"), null, 204);
    }

    @Test
    void hatJemandSieInzwischenGeaendertBleibtDerNeueText() throws Exception {
        long nummer = schreibe(TEXT);
        aendere(max, nummer, TEXT, "Er liegt bei der Bank.", 204);
        assertThat(Deutsch.ausFehler(aendere(erika, nummer, TEXT, "Er liegt im Auto.", 409)))
                .startsWith("Inzwischen hat jemand");
        assertThat(lies(erika, nummer).dokument().notiz()).isEqualTo("Er liegt bei der Bank.");
    }

    @Test
    void einTitelVonHandBleibtBeimAendern() throws Exception {
        long nummer = schreibe(TEXT);
        rufe(erika, put("/api/dokumente/" + nummer + "/angaben"), Map.of("titel", "Auto"), 204);
        aendere(erika, nummer, TEXT, "Er liegt bei der Bank.", 204);
        assertThat(lies(erika, nummer).dokument().titel()).isEqualTo("Auto");
    }

    @Test
    void sieLiegtNachDemVerschiebenWoandersUndLaesstSichZuruecklegen() throws Exception {
        long nummer = schreibe(TEXT);
        UUID einordnung = lies(erika, nummer).einordnung().id();
        rufe(
                erika,
                post("/api/dokumente/verschiebung"),
                Map.of("dokumente", List.of(Map.of("nummer", nummer, "einordnung", einordnung)), "kategorie", "Auto"),
                204);
        assertThat(lies(erika, nummer).kategorie()).isEqualTo("Auto");
        Verlaufseintrag eintrag = verlauf(erika, nummer).getFirst();
        rufe(erika, post("/api/dokumente/" + nummer + "/verlauf/" + eintrag.id() + "/ruecknahme"), Map.of(), 204);
        assertThat(lies(erika, nummer).kategorie()).isEqualTo("Sonstiges");
    }

    @Test
    void sieZaehltNichtAlsUngelesenesDokument() throws Exception {
        schreibe(TEXT);
        assertThat(Zugriff.alsPerson(
                        erika,
                        () -> jdbc.sql("select count(*) from einlesestand() e join notiz n on n.dokument_id = e.id")
                                .query(Long.class)
                                .single()))
                .isZero();
    }

    @Test
    void derTextBrauchtInhaltUndHatEineHoechstlaenge() throws Exception {
        for (String text : List.of("", " \n ", "x".repeat(4001))) {
            String fehler = rufe(erika, post("/api/notizen"), Map.of("text", text), 400);
            assertThat(Deutsch.ausFehler(fehler)).contains("höchstens 4.000 Zeichen");
        }
        assertThat(schreibe("😀".repeat(4000))).isPositive();
        assertThat(Notizen.pruefe(" a\r\nb\0 ")).isEqualTo("a\nb");
        assertThatThrownBy(() -> Notizen.pruefe(null)).isInstanceOf(Abgelehnt.class);
    }

    @Test
    void derTitelIstDieErsteZeileOhneHalbeWoerter() {
        assertThat(Notizen.titel("Schlüssel\n- Keller\n- Garage")).isEqualTo("Schlüssel");
        assertThat(Notizen.titel("Und so weiter …")).isEqualTo("Und so weiter …");
        assertThat(Notizen.titel("Wort, ".repeat(40))).hasSizeLessThan(85).endsWith("Wort …");
        assertThat(Notizen.titel("😀".repeat(200))).endsWith("😀 …");
    }

    private long schreibe(String text) throws Exception {
        return schreibe(Map.of("text", text));
    }

    private long schreibe(Map<String, ?> notiz) throws Exception {
        return json.readTree(rufe(erika, post("/api/notizen"), notiz, 200))
                .get("nummer")
                .asLong();
    }

    private String aendere(UUID ich, long nummer, String bisher, String text, int status) throws Exception {
        return rufe(ich, put("/api/notizen/" + nummer), Map.of("bisher", bisher, "text", text), status);
    }

    private Einzelheiten lies(UUID ich, long nummer) throws Exception {
        return json.readValue(rufe(ich, get("/api/dokumente/" + nummer), null, 200), Einzelheiten.class);
    }

    private UUID id(long nummer) throws Exception {
        return lies(erika, nummer).dokument().id();
    }

    private List<Verlaufseintrag> verlauf(UUID ich, long nummer) throws Exception {
        return json.readValue(rufe(ich, get("/api/verlauf?dokument=" + nummer), null, 200), Verlaufsseite.class)
                .eintraege();
    }

    private List<String> saetze(UUID ich, long nummer) throws Exception {
        return verlauf(ich, nummer).stream()
                .map(eintrag -> Deutsch.von(eintrag.text()))
                .toList();
    }

    private List<Long> nummern(UUID ich) {
        return Zugriff.alsPerson(ich, () -> dokumente.liste(ich, Vorfilter.ALLE, null, null, 0)).dokumente().stream()
                .map(Dokument::nummer)
                .toList();
    }

    private List<UUID> neu(UUID person) {
        return Zugriff.alsDienst(() -> jdbc.sql("select dokument_id from dokument_neu where person_id = ?")
                .param(person)
                .query(UUID.class)
                .list());
    }

    private boolean findet(UUID ich, String frage, long nummer) throws Exception {
        String antwort = rufe(ich, get("/api/suche?alle=true&frage=" + frage), null, 200);
        for (var treffer : json.readTree(antwort).get("treffer")) {
            if (treffer.get("dokument").get("nummer").asLong() == nummer) {
                return true;
            }
        }
        return false;
    }

    /** Gibt es sonst nirgends. */
    private static String wort() {
        return "Z" + UUID.randomUUID().toString().replaceAll("[^a-f]", "") + System.nanoTime() % 100_000;
    }

    private String rufe(UUID ich, MockHttpServletRequestBuilder anfrage, @Nullable Map<String, ?> inhalt, int status)
            throws Exception {
        if (inhalt != null) {
            anfrage.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt));
        }
        MockHttpServletResponse antwort = mockMvc.perform(
                        anfrage.with(angemeldet(ich, Person.Rolle.NUTZER)).with(csrf()))
                .andReturn()
                .getResponse();
        String text = antwort.getContentAsString(StandardCharsets.UTF_8);
        assertThat(antwort.getStatus()).as(text).isEqualTo(status);
        return text;
    }

    private interface Bedingung {
        boolean gilt() throws Exception;
    }

    private static void warteBis(Bedingung bedingung) throws Exception {
        long ende = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!bedingung.gilt()) {
            assertThat(System.nanoTime()).isLessThan(ende);
            Thread.sleep(20);
        }
    }
}
