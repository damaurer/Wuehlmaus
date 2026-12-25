package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Verantwortliche.Artverantwortung;
import io.github.damaurer.wuehlmaus.dokumente.Verantwortliche.Ordnerverantwortung;
import io.github.damaurer.wuehlmaus.dokumente.Verantwortliche.Verantwortungsliste;
import io.github.damaurer.wuehlmaus.dokumente.Verantwortliche.Verantwortungsregel;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Vorschlagsliste;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** Wer sich um welche Dokumente kümmert und deshalb Hinweise dazu bekommt. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class VerantwortlicheTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;
    private UUID lina;
    private UUID ordner;
    private UUID unterordner;
    private UUID art;
    private UUID dokument;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        max = daten.person("Max");
        lina = daten.person("Lina");
        ordner = daten.ordner(null);
        unterordner = daten.ordner(ordner);
        art = daten.neu("insert into dokumenttyp (name) values (gen_random_uuid()::text) returning id");
        dokument = vorschlag(unterordner);
        // Sonst wüsste niemand von der Art.
        daten.aendere(
                "update dokument set dokumenttyp_id = ? where id = ?", art, daten.dokument(daten.ordner(null), null));
    }

    /** Andere Tests kennen die Art nicht. */
    @AfterEach
    void raeumeAuf() {
        daten.aendere("update dokument set dokumenttyp_id = null where dokumenttyp_id = ?", art);
        daten.aendere("delete from dokumenttyp where id = ?", art);
    }

    @Test
    void ohneRegelKuemmernSichAlle() throws Exception {
        for (UUID person : List.of(erika, max, lina)) {
            assertThat(kuemmertSich(person, dokument)).isTrue();
        }
        assertThat(genannt(dokument)).isEmpty();
    }

    @Test
    void eineRegelGiltAuchFuerUnterordnerBisDortEineEigeneSteht() throws Exception {
        lege(erika, "ordner/" + ordner, KEINE, nur(erika), false, 204);
        assertThat(werKuemmertSich(dokument)).containsExactly(erika);
        assertThat(genannt(dokument)).containsExactly("Erika");

        lege(max, "ordner/" + unterordner, KEINE, nur(max), false, 204);
        assertThat(werKuemmertSich(dokument)).containsExactly(max);
        assertThat(werKuemmertSich(vorschlag(ordner))).containsExactly(erika);

        lege(max, "ordner/" + unterordner, nur(max), KEINE, false, 204);
        assertThat(werKuemmertSich(dokument)).containsExactly(erika);
    }

    @Test
    void nennenOrdnerUndArtVerschiedeneKuemmernSichAlleGenannten() throws Exception {
        daten.aendere("update dokument set dokumenttyp_id = ? where id = ?", art, dokument);
        UUID gruppe = daten.gruppe(max);
        lege(erika, "ordner/" + ordner, KEINE, nur(erika), false, 204);
        legeAlsVerwalter(lina, "arten/" + art, KEINE, new Verantwortungsregel(List.of(), List.of(gruppe)), false, 204);
        assertThat(werKuemmertSich(dokument)).containsExactly(erika, max);
        // Wer die Gruppe verlässt, ist auch hier sofort raus.
        daten.aendere("delete from gruppe_person where gruppe_id = ?", gruppe);
        assertThat(werKuemmertSich(dokument)).containsExactly(erika);
        assertThat(werKuemmertSich(vorschlag(daten.ordner(null)))).containsExactly(erika, max, lina);
    }

    @Test
    void verantwortungGibtKeinenEinblickUndOhneZugriffKuemmernSichDieAnderen() throws Exception {
        daten.beschraenkeDokument(dokument, erika, lina);
        lege(erika, "ordner/" + ordner, KEINE, nur(max), false, 204);
        antwort(max, "GET", "/api/dokumente/" + daten.nummer(dokument), null, Rolle.NUTZER, 404);
        assertThat(werKuemmertSich(dokument)).containsExactly(erika, lina);
        assertThat(genannt(dokument)).isEmpty();
        // Um das offene daneben kümmert sich nur Max.
        assertThat(werKuemmertSich(vorschlag(unterordner))).containsExactly(max);

        lege(erika, "ordner/" + ordner, nur(max), nur(max, lina), false, 204);
        assertThat(werKuemmertSich(dokument)).containsExactly(lina);
        assertThat(genannt(dokument)).containsExactly("Lina");
    }

    @Test
    void gesperrteKontenKuemmernSichUmNichts() throws Exception {
        lege(erika, "ordner/" + ordner, KEINE, nur(max), false, 204);
        daten.aendere("update person set aktiv = false where id = ?", max);
        assertThat(kuemmertSich(erika, dokument)).isTrue();
        assertThat(kuemmertSich(lina, dokument)).isTrue();
        assertThat(genannt(dokument)).isEmpty();
    }

    @Test
    void solangeEsImEingangLiegtKuemmertSichWerEsEingeliefertHat() throws Exception {
        UUID neu = daten.dokument(null, erika);
        daten.aendere("update dokument set dokumenttyp_id = ? where id = ?", art, neu);
        legeAlsVerwalter(lina, "arten/" + art, KEINE, nur(max), false, 204);
        assertThat(nummern(erika)).contains(daten.nummer(neu));
        assertThat(nummern(max)).doesNotContain(daten.nummer(neu));
    }

    @Test
    void werDenOrdnerNichtSiehtWirdGenannt() throws Exception {
        daten.beschraenkeOrdner(ordner, erika);
        assertThat(Deutsch.ausFehler(lege(erika, "ordner/" + ordner, KEINE, nur(erika, max), false, 409)))
                .contains("Max");
        assertThat(ordnerzeile(erika, ordner).regel()).isEqualTo(KEINE);
        lege(erika, "ordner/" + ordner, KEINE, nur(erika, max), true, 204);
        assertThat(ordnerzeile(erika, ordner).ohneZugriff()).containsExactly("Max");
        assertThat(ordnerzeile(erika, unterordner).ohneZugriff()).isEmpty();
        // Max erfährt weder vom Ordner noch von der Regel.
        assertThat(liste(max).ordner()).extracting(Ordnerverantwortung::id).doesNotContain(ordner, unterordner);
        lege(max, "ordner/" + ordner, nur(erika, max), KEINE, true, 404);
    }

    @Test
    void dieWarnungZuEinerArtVerraetNichtsVerborgenes() throws Exception {
        daten.aendere("update dokument set dokumenttyp_id = ? where id = ?", art, dokument);
        daten.beschraenkeDokument(dokument, erika);
        legeAlsVerwalter(lina, "arten/" + art, KEINE, nur(max), false, 204);
        assertThat(artzeile(lina).ohneZugriff()).isEmpty();
        assertThat(artzeile(erika).ohneZugriff()).containsExactly("Max");
        assertThat(Deutsch.ausFehler(legeAlsVerwalter(erika, "arten/" + art, nur(max), nur(max, lina), false, 409)))
                .contains("Lina, Max");
    }

    @Test
    void eineArtDieNurVerborgeneDokumenteHabenKenntAuchDerVerwalterNicht() throws Exception {
        daten.aendere("update dokument set dokumenttyp_id = null where dokumenttyp_id = ?", art);
        daten.aendere("update dokument set dokumenttyp_id = ? where id = ?", art, dokument);
        daten.beschraenkeDokument(dokument, erika);
        assertThat(liste(lina).arten()).extracting(Artverantwortung::id).doesNotContain(art);
        legeAlsVerwalter(lina, "arten/" + art, KEINE, nur(max), true, 404);
        assertThat(artzeile(erika).regel()).isEqualTo(KEINE);
    }

    @Test
    void fuerArtenLegtEsNurDerVerwalterFest() throws Exception {
        lege(erika, "arten/" + art, KEINE, nur(erika), true, 403);
        assertThat(artzeile(erika).regel()).isEqualTo(KEINE);
    }

    @Test
    void ungueltigesUndUeberholtesAendertNichts() throws Exception {
        lege(erika, "ordner/" + UUID.randomUUID(), KEINE, nur(erika), true, 404);
        lege(erika, "ordner/" + ordner, KEINE, nur(UUID.randomUUID()), true, 404);
        lege(erika, "ordner/" + ordner, nur(max), nur(erika), true, 412);
        assertThat(ordnerzeile(erika, ordner).regel()).isEqualTo(KEINE);

        lege(erika, "ordner/" + ordner, KEINE, nur(max), false, 204);
        assertThat(Zugriff.alsDienst(() -> jdbc.sql(
                                "select person_id from protokoll where art = 'verantwortliche_geaendert' and vorgang_id = ?")
                        .param(ordner)
                        .query(UUID.class)
                        .list()))
                .containsExactly(erika);
    }

    private static final Verantwortungsregel KEINE = Verantwortungsregel.KEINE;

    private static Verantwortungsregel nur(UUID... personen) {
        return new Verantwortungsregel(List.of(personen), List.of());
    }

    /** Ein Dokument mit offenem Vorschlag. */
    private UUID vorschlag(UUID wo) {
        UUID neu = daten.dokument(wo, null);
        daten.aendere("""
                insert into zuordnung (dokument_id, ordner_id, zustand, unsicher, teilweise_gelesen, gruende, frist_bis)
                values (?, ?, 'vorgeschlagen', false, false, '[]', now() + interval '7 days')
                """, neu, wo);
        return neu;
    }

    private List<UUID> werKuemmertSich(UUID eines) throws Exception {
        List<UUID> ergebnis = new ArrayList<>();
        for (UUID person : List.of(erika, max, lina)) {
            if (kuemmertSich(person, eines)) {
                ergebnis.add(person);
            }
        }
        return ergebnis;
    }

    /** Ob der Eingang der Person den Vorschlag zeigt. */
    private boolean kuemmertSich(UUID person, UUID eines) throws Exception {
        String wo = Zugriff.alsDienst(() -> jdbc.sql("select ordner_id::text from dokument where id = ?")
                .param(eines)
                .query(String.class)
                .single());
        return json
                .readValue(sende(person, "GET", "/api/vorschlaege?ordner=" + wo, null, 200), Vorschlagsliste.class)
                .vorschlaege()
                .stream()
                .anyMatch(vorschlag -> vorschlag.dokument().id().equals(eines));
    }

    /** Was für die Person seit jeher neu ist. */
    private List<Long> nummern(UUID person) throws Exception {
        return json
                .readValue(
                        sende(person, "GET", "/api/dokumente?neuSeit=2020-01-01T00:00:00Z", null, 200),
                        Dokumente.Dokumentliste.class)
                .dokumente()
                .stream()
                .map(Dokumente.Dokument::nummer)
                .toList();
    }

    private List<String> genannt(UUID eines) throws Exception {
        return json.readValue(
                        sende(erika, "GET", "/api/dokumente/" + daten.nummer(eines), null, 200), Einzelheiten.class)
                .verantwortlich();
    }

    private Verantwortungsliste liste(UUID person) throws Exception {
        return json.readValue(sende(person, "GET", "/api/verantwortliche", null, 200), Verantwortungsliste.class);
    }

    private Ordnerverantwortung ordnerzeile(UUID person, UUID id) throws Exception {
        return liste(person).ordner().stream()
                .filter(zeile -> zeile.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private Artverantwortung artzeile(UUID person) throws Exception {
        return liste(person).arten().stream()
                .filter(zeile -> zeile.id().equals(art))
                .findFirst()
                .orElseThrow();
    }

    private String lege(
            UUID person,
            String ziel,
            Verantwortungsregel vorher,
            Verantwortungsregel nachher,
            boolean bestaetigt,
            int status)
            throws Exception {
        return antwort(person, "PUT", ziel, wunsch(vorher, nachher, bestaetigt), Rolle.NUTZER, status);
    }

    private String legeAlsVerwalter(
            UUID person,
            String ziel,
            Verantwortungsregel vorher,
            Verantwortungsregel nachher,
            boolean bestaetigt,
            int status)
            throws Exception {
        return antwort(person, "PUT", ziel, wunsch(vorher, nachher, bestaetigt), Rolle.VERWALTER, status);
    }

    private static Object wunsch(Verantwortungsregel vorher, Verantwortungsregel nachher, boolean bestaetigt) {
        return Map.of("vorher", vorher, "nachher", nachher, "bestaetigt", bestaetigt);
    }

    private String sende(UUID person, String art, String adresse, @Nullable Object inhalt, int status)
            throws Exception {
        return antwort(person, art, adresse, inhalt, Rolle.NUTZER, status);
    }

    private String antwort(
            UUID person, String methode, String adresse, @Nullable Object inhalt, Rolle rolle, int status)
            throws Exception {
        var aufruf = request(
                        HttpMethod.valueOf(methode),
                        adresse.startsWith("/") ? adresse : "/api/verantwortliche/" + adresse)
                .with(angemeldet(person, rolle))
                .with(csrf());
        if (inhalt != null) {
            aufruf.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt));
        }
        MockHttpServletResponse antwort = mockMvc.perform(aufruf).andReturn().getResponse();
        assertThat(antwort.getStatus()).as(antwort.getContentAsString()).isEqualTo(status);
        return antwort.getContentAsString(StandardCharsets.UTF_8);
    }
}
