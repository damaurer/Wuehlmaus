package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Orte.Ort;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Papieroriginal;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Ruecknahme;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufseintrag;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufsseite;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** Ablageorte und wo das Original eines Dokuments liegt, über die API. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class PapieroriginaleTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;
    private UUID dokument;
    private String haus;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        max = daten.person("Max");
        dokument = daten.dokument(daten.ordner(null), null);
        haus = "Haus " + UUID.randomUUID();
    }

    @Test
    void orteLiegenFreiIneinander() throws Exception {
        UUID oben = lege(null, haus, "ORT", 204);
        UUID raum = lege(oben, "Arbeitszimmer", "RAUM", 204);
        UUID schrank = lege(raum, "Schrank 1", "SCHRANK", 204);
        lege(schrank, "Ordner 10", "ORDNER", 204);
        lege(schrank, "Ordner 2", "ORDNER", 204);
        // Auch ohne die Stufen dazwischen.
        lege(oben, "Kiste im Flur", "KISTE", 204);
        assertThat(darin(schrank)).extracting(Ort::name).containsExactly("Ordner 2", "Ordner 10");
        assertThat(darin(oben)).extracting(Ort::name).containsExactly("Arbeitszimmer", "Kiste im Flur");

        assertThat(Deutsch.ausFehler(versucheAnzulegen(schrank, " ordner  2 ", "ORDNER", 409)))
                .startsWith("Hier gibt es das schon");
        versucheAnzulegen(null, haus.toUpperCase(), "ORT", 409);
        lege(raum, "Ordner 2", "ORDNER", 204);
        versucheAnzulegen(raum, " ", "ORDNER", 400);
        versucheAnzulegen(raum, "x".repeat(61), "ORDNER", 400);
        versucheAnzulegen(UUID.randomUUID(), "Fach", "FACH", 404);

        // Jede Person verwaltet dieselben Orte.
        sende(max, "PUT", "/api/orte/" + schrank, Map.of("name", "Regal", "art", "SCHRANK"), 204);
        assertThat(darin(raum)).extracting(Ort::name).containsExactly("Ordner 2", "Regal");
        sende(max, "PUT", "/api/orte/" + schrank, Map.of("name", "Ordner 2", "art", "SCHRANK"), 409);
    }

    @Test
    void tieferAlsZehnEbenenGehtEsNicht() throws Exception {
        UUID unterstes = daten.ort(haus, "2", "3", "4", "5", "6", "7", "8", "9");
        UUID zehntes = lege(unterstes, "10", "FACH", 204);
        versucheAnzulegen(zehntes, "11", "FACH", 400);
    }

    @Test
    void bestaetigtTraegtNameUndDatum() throws Exception {
        UUID ort = daten.ort(haus, "Arbeitszimmer", "Schrank 2", "Ordner 5");
        gibAn(erika, "BESTAETIGT", ort, 204);
        Papieroriginal original = original(max);
        assertThat(original.zustand()).isEqualTo(Originalzustand.BESTAETIGT);
        assertThat(original.ort()).containsExactly(haus, "Arbeitszimmer", "Schrank 2", "Ordner 5");
        assertThat(original.ortId()).isEqualTo(ort);
        assertThat(original.bestaetigtVon()).isEqualTo("Erika");
        assertThat(original.bestaetigtAm()).isBetween(Instant.now().minus(Duration.ofMinutes(1)), Instant.now());

        gibAn(erika, "BESTAETIGT", null, 400);
        gibAn(erika, "BESTAETIGT", UUID.randomUUID(), 404);
        gibAn(erika, null, null, 400);
        for (String fremd : List.of("VORGESCHLAGEN", "ZUGEWIESEN", "ENTLIEHEN")) {
            gibAn(erika, fremd, ort, 400);
        }
        assertThat(original(erika)).isEqualTo(original);

        // Auch an der App vorbei nicht.
        UUID anderes = daten.dokument(null, erika);
        for (String luecke : List.of("null, now()", "'" + erika + "'::uuid, null", "null, null")) {
            assertThatThrownBy(() -> daten.aendere(
                            "insert into original (dokument_id, zustand, ort_id, bestaetigt_von, bestaetigt_am)"
                                    + " values (?, 'bestaetigt', ?, " + luecke + ")",
                            anderes,
                            ort))
                    .as(luecke)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void einOrtVerraetNichtsUeberVerborgeneDokumente() throws Exception {
        UUID ordner = daten.ort(haus, "Ordner");
        UUID leer = daten.ort(haus + " leer");
        daten.beschraenkeDokument(dokument, erika);
        String vorher = sende(max, "GET", "/api/orte", null, 200);
        gibAn(erika, "BESTAETIGT", ordner, 204);
        assertThat(sende(max, "GET", "/api/orte", null, 200)).isEqualTo(vorher);
        gibAn(max, "NUR_DIGITAL", null, 404);

        // Entfernen antwortet Max genau wie bei einem Ort, an dem nichts liegt.
        assertThat(sende(max, "POST", "/api/orte/" + ordner + "/entfernung", Map.of(), 204))
                .isEqualTo(sende(max, "POST", "/api/orte/" + leer + "/entfernung", Map.of(), 204));
        Papieroriginal original = original(erika);
        assertThat(original.ort()).containsExactly(haus, "Ordner");
        assertThat(original.ortEntfernt()).isTrue();
    }

    @Test
    void entfernenFragtNachWennDortEtwasLiegt() throws Exception {
        UUID ordner = daten.ort(haus, "Ordner");
        UUID oben = daten.neu("select eltern_id from ort where id = ?", ordner);
        gibAn(erika, "BESTAETIGT", ordner, 204);
        assertThat(Deutsch.ausFehler(entferne(oben, true, 412))).contains("andere Ablageorte");
        assertThat(Deutsch.ausFehler(entferne(ordner, false, 409))).contains("Original eines Dokuments");
        assertThat(darin(oben)).hasSize(1);
        entferne(ordner, true, 204);
        assertThat(darin(oben)).isEmpty();
        entferne(ordner, true, 404);
        gibAn(erika, "BESTAETIGT", ordner, 404);

        // Ein neuer Ort mit demselben Namen ist ein anderer.
        lege(oben, "Ordner", "ORDNER", 204);
        assertThat(original(erika).ortEntfernt()).isTrue();
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            # Seiten der gelesenen Datei,          Zustand,     fragen
            textebene textebene,                   NUR_DIGITAL, false
            struktur,                              NUR_DIGITAL, false
            # Eine leere Rückseite macht noch keinen Scan.
            textebene bild,                        NUR_DIGITAL, false
            textebene_scan,                        UNBEKANNT,   false
            texterkennung bild,                    UNBEKANNT,   false
            bild,                                  UNBEKANNT,   false
            textebene texterkennung,               UNBEKANNT,   true
            # Der Rest wartet noch auf die Texterkennung.
            textebene offen,                       UNBEKANNT,   false
            # Nichts gelesen, weil sie zum Beispiel ein Passwort hat.
            '',                                    UNBEKANNT,   true
            """)
    void obEsPapierGibtFolgtAusDerDatei(String seiten, Originalzustand zustand, boolean fragen) throws Exception {
        assertThat(original(erika)).as("noch nicht gelesen").satisfies(original -> {
            assertThat(original.zustand()).isEqualTo(Originalzustand.UNBEKANNT);
            assertThat(original.fragen()).isFalse();
        });
        daten.aendere(
                "insert into textstand (dokument_id, sha256, ergebnis, unvollstaendig) values (?, sha256('a'), ?, false)",
                dokument,
                seiten.isEmpty() ? "passwort" : "gelesen");
        int nr = 0;
        for (String seite : seiten.isEmpty() ? new String[0] : seiten.split(" ")) {
            daten.aendere(
                    "insert into seite (dokument_id, nr, text, gewinnung, guete) values (?, ?, '', ?, ?)",
                    dokument,
                    ++nr,
                    Map.of("bild", "texterkennung").getOrDefault(seite, seite.equals("offen") ? null : seite),
                    seite.equals("texterkennung") ? 90 : null);
        }
        assertThat(original(erika).zustand()).isEqualTo(zustand);
        assertThat(original(erika).fragen()).isEqualTo(fragen);

        gibAn(erika, "UNBEKANNT", null, 204);
        assertThat(original(erika).zustand()).isEqualTo(Originalzustand.UNBEKANNT);
        assertThat(original(erika).fragen()).as("gefragt wird nur einmal").isFalse();
    }

    @Test
    void rueckgaengigGiltAuchDieFruehereBestaetigungWieder() throws Exception {
        UUID ort = daten.ort(haus, "Ordner");
        Papieroriginal anfang = original(erika);
        gibAn(max, "BESTAETIGT", ort, 204);
        Papieroriginal bestaetigt = original(erika);
        gibAn(erika, "VERNICHTET", null, 204);
        assertThat(verlauf())
                .extracting(eintrag -> Deutsch.von(eintrag.text()))
                .containsExactly("Original auf Papier: Vernichtet", "Original auf Papier: " + haus + " › Ordner");

        nimmZurueck(verlauf().getFirst(), 204);
        assertThat(original(erika)).isEqualTo(bestaetigt);
        nimmZurueck(verlauf().getLast(), 204);
        assertThat(original(erika)).isEqualTo(anfang);
        // Auch das Zurücknehmen.
        nimmZurueck(verlauf().getFirst(), 204);
        assertThat(original(erika)).isEqualTo(bestaetigt);

        gibAn(erika, "NUR_DIGITAL", null, 204);
        entferne(ort, false, 204);
        Verlaufseintrag eintrag = verlauf().getFirst();
        assertThat(eintrag.ruecknahme()).isEqualTo(Ruecknahme.GEHT_NICHT);
        assertThat(Deutsch.von(eintrag.grund())).startsWith("Den früheren Ablageort gibt es nicht mehr");
        nimmZurueck(eintrag, 412);
    }

    private UUID lege(@Nullable UUID eltern, String name, String art, int status) throws Exception {
        versucheAnzulegen(eltern, name, art, status);
        return daten.neu(
                "select id from ort where name = ? and eltern_id is not distinct from ? and entfernt_am is null",
                name,
                eltern);
    }

    private String versucheAnzulegen(@Nullable UUID eltern, String name, String art, int status) throws Exception {
        Map<String, Object> inhalt = new LinkedHashMap<>(Map.of("name", name, "art", art));
        inhalt.put("elternId", eltern);
        return sende(erika, "POST", "/api/orte", inhalt, status);
    }

    private String entferne(UUID ort, boolean bestaetigt, int status) throws Exception {
        return sende(erika, "POST", "/api/orte/" + ort + "/entfernung", Map.of("bestaetigt", bestaetigt), status);
    }

    private List<Ort> darin(UUID eltern) throws Exception {
        return Arrays.stream(json.readValue(sende(erika, "GET", "/api/orte", null, 200), Ort[].class))
                .filter(ort -> eltern.equals(ort.elternId()))
                .toList();
    }

    private void gibAn(UUID ich, @Nullable String zustand, @Nullable UUID ort, int status) throws Exception {
        Map<String, Object> inhalt = new LinkedHashMap<>();
        inhalt.put("zustand", zustand);
        inhalt.put("ort", ort);
        sende(ich, "PUT", "/api/dokumente/" + daten.nummer(dokument) + "/original", inhalt, status);
    }

    private Papieroriginal original(UUID ich) throws Exception {
        String antwort = sende(ich, "GET", "/api/dokumente/" + daten.nummer(dokument), null, 200);
        return json.treeToValue(json.readTree(antwort).get("dokument"), Dokument.class)
                .original();
    }

    private List<Verlaufseintrag> verlauf() throws Exception {
        return json.readValue(
                        sende(erika, "GET", "/api/verlauf?dokument=" + daten.nummer(dokument), null, 200),
                        Verlaufsseite.class)
                .eintraege();
    }

    private void nimmZurueck(Verlaufseintrag eintrag, int status) throws Exception {
        String adresse = "/api/dokumente/" + daten.nummer(dokument) + "/verlauf/" + eintrag.id() + "/ruecknahme";
        sende(erika, "POST", adresse, Map.of(), status);
    }

    private String sende(UUID ich, String methode, String adresse, @Nullable Object inhalt, int status)
            throws Exception {
        MockHttpServletResponse antwort = mockMvc.perform(request(HttpMethod.valueOf(methode), adresse)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(Optional.ofNullable(inhalt)
                                .map(json::writeValueAsString)
                                .orElse(""))
                        .with(angemeldet(ich, Person.Rolle.NUTZER))
                        .with(csrf()))
                .andReturn()
                .getResponse();
        String text = antwort.getContentAsString(StandardCharsets.UTF_8);
        assertThat(antwort.getStatus()).as(text).isEqualTo(status);
        return text;
    }
}
