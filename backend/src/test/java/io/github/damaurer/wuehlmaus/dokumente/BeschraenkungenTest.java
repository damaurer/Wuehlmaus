package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Ordnerzeile;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtbarkeit;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtregel;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtvorschau;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtziel;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufseintrag;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufsseite;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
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

/** Wer Dokumente und Ordner sieht, über die API eingestellt. Dass dann nichts durchsickert, zeigt RechteTest. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class BeschraenkungenTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Beschraenkungen beschraenkungen;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;
    private UUID lina;
    private UUID ordner;
    private UUID unterordner;
    private UUID dokument;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        max = daten.person("Max");
        lina = daten.person("Lina");
        ordner = daten.ordner(null);
        unterordner = daten.ordner(ordner);
        dokument = daten.dokument(unterordner, null);
    }

    @Test
    void werNichtDabeiIstBekommtDieselbeAntwortWieBeiEinemUnbekanntenDokument() throws Exception {
        String unbekannt = sende(max, "GET", "/api/dokumente/999999999", null, 404);
        beschraenke(erika, dokument, Sichtregel.OFFEN, nur(erika), false, 204);

        String adresse = "/api/dokumente/" + daten.nummer(dokument);
        assertThat(sende(max, "GET", adresse, null, 404).replace("" + daten.nummer(dokument), "999999999"))
                .isEqualTo(unbekannt);
        sende(max, "GET", adresse + "/beschraenkung", null, 404);
        beschraenke(max, dokument, nur(erika), nur(erika, max), true, 404);
        sende(max, "POST", adresse + "/beschraenkung/vorschau", wunsch(nur(erika), nur(max), true), 404);
        sende(erika, "GET", adresse, null, 200);
        assertThat(ordnerliste(max)).isEmpty();
        assertThat(ordnerliste(erika)).extracting(Ordnerzeile::id).containsExactlyInAnyOrder(ordner, unterordner);
    }

    @Test
    void dieVorschauSagtWasGeschiehtUndAendertNichts() throws Exception {
        UUID gruppe = daten.gruppe(max);
        Sichtregel neu = new Sichtregel(true, List.of(erika), List.of(gruppe));
        Sichtvorschau vorschau = vorschau(Sichtziel.dokument(dokument), Sichtregel.OFFEN, neu);
        assertThat(vorschau.alle()).isFalse();
        assertThat(vorschau.sehen()).containsExactly("Erika", "Max");
        assertThat(vorschau.neu()).isEmpty();
        // Aus anderen Tests gibt es weitere Personen, auch mit denselben Namen.
        assertThat(vorschau.nichtMehr()).contains("Lina");
        assertThat(vorschau.dokumente()).isOne();
        assertThat(vorschau.hinweis()).isNull();
        assertThat(sichtbarkeit(dokument).alle()).isTrue();
        assertThat(sichtbarkeit(dokument).regel()).isEqualTo(Sichtregel.OFFEN);

        beschraenke(erika, dokument, Sichtregel.OFFEN, neu, false, 204);
        Sichtbarkeit danach = sichtbarkeit(dokument);
        assertThat(danach.regel()).isEqualTo(neu);
        assertThat(danach.sehen()).containsExactly("Erika", "Max");
        assertThat(danach.ordner())
                .extracting(Beschraenkungen.Ordnerebene::ordner)
                .containsExactly(unterordner, ordner);
    }

    @Test
    void ordnerVererbenUndDarinGehtEsEngerAberNichtWeiter() throws Exception {
        beschraenkeOrdner(erika, ordner, Sichtregel.OFFEN, nur(erika, max), false, 204);
        // Gilt auch für das, was später dazukommt.
        UUID spaeter = daten.dokument(daten.ordner(unterordner), null);
        sende(lina, "GET", "/api/dokumente/" + daten.nummer(spaeter), null, 404);
        sende(max, "GET", "/api/dokumente/" + daten.nummer(spaeter), null, 200);

        Sichtvorschau weiter = vorschau(Sichtziel.dokument(dokument), Sichtregel.OFFEN, nur(erika, lina));
        assertThat(weiter.sehen()).containsExactly("Erika");
        assertThat(weiter.neu()).isEmpty();
        assertThat(Deutsch.von(weiter.hinweis())).startsWith("Lina sieht es trotzdem nicht");
        beschraenke(erika, dokument, Sichtregel.OFFEN, nur(erika), false, 204);
        sende(max, "GET", "/api/dokumente/" + daten.nummer(dokument), null, 404);
        // Vom verborgenen Dokument und seinem Ordner erfährt Max auch in der Liste nichts.
        assertThat(ordnerliste(max))
                .filteredOn(zeile -> zeile.id().equals(ordner))
                .singleElement()
                .satisfies(zeile -> {
                    assertThat(zeile.dokumente()).isOne();
                    assertThat(zeile.sehen()).containsExactly("Erika", "Max");
                });

        Sichtvorschau offen = vorschau(Sichtziel.dokument(dokument), nur(erika), Sichtregel.OFFEN);
        assertThat(offen.neu()).containsExactly("Max");
        assertThat(Deutsch.von(offen.hinweis())).contains("weiterhin nur: Erika, Max");
    }

    @Test
    void sehenEsDanachMehrFragtDieAppErstNach() throws Exception {
        beschraenkeOrdner(erika, ordner, Sichtregel.OFFEN, nur(erika), false, 204);
        assertThat(Deutsch.ausFehler(beschraenkeOrdner(erika, ordner, nur(erika), nur(erika, max), false, 409)))
                .startsWith("Danach kann auch Max sehen");
        assertThat(ordnerliste(max)).isEmpty();
        beschraenkeOrdner(erika, ordner, nur(erika), nur(erika, max), true, 204);
        assertThat(ordnerliste(max)).hasSize(2);
        // Auch zurück auf offen.
        beschraenkeOrdner(max, ordner, nur(erika, max), Sichtregel.OFFEN, false, 409);
    }

    @Test
    void niemandSperrtSichSelbstOderDieBesitzerinAus() throws Exception {
        assertThat(Deutsch.ausFehler(beschraenke(erika, dokument, Sichtregel.OFFEN, nur(max), true, 400)))
                .contains("selbst aussperren");
        beschraenke(erika, dokument, Sichtregel.OFFEN, nur(), true, 400);
        beschraenkeOrdner(erika, ordner, Sichtregel.OFFEN, nur(max), true, 400);

        daten.aendere("insert into dokument_besitzer values (?, ?)", dokument, erika);
        assertThat(Deutsch.ausFehler(beschraenke(max, dokument, Sichtregel.OFFEN, nur(max), true, 400)))
                .contains("gehört auch Erika");
        assertThat(Deutsch.ausFehler(beschraenkeOrdner(max, ordner, Sichtregel.OFFEN, nur(max), true, 400)))
                .contains("Erika");
        beschraenke(max, dokument, Sichtregel.OFFEN, nur(erika, max), true, 204);
        // Sie selbst darf es vor allen anderen verbergen.
        beschraenke(erika, dokument, nur(erika, max), nur(erika), false, 204);

        // Dass im Ordner etwas Verborgenes von Erika liegt, erfährt Max nicht.
        daten.dokument(unterordner, null);
        beschraenkeOrdner(max, ordner, Sichtregel.OFFEN, nur(max), false, 204);
    }

    @Test
    void auchDenOrdnerEinerPersonVerbirgtNiemandVorIhr() throws Exception {
        UUID ihrer = daten.neu(
                "insert into ordner (name, person_id) values (gen_random_uuid()::text, ?) returning id", erika);
        daten.dokument(daten.ordner(ihrer), null);
        assertThat(Deutsch.ausFehler(beschraenkeOrdner(max, ihrer, Sichtregel.OFFEN, nur(max), true, 400)))
                .contains("Erika");
        assertThat(ordnerliste(max))
                .allSatisfy(zeile -> assertThat(zeile.alle()).isTrue());
        beschraenkeOrdner(erika, ihrer, Sichtregel.OFFEN, nur(erika), false, 204);
    }

    @Test
    void ungueltigesAendertNichts() throws Exception {
        Sichtregel fremd = new Sichtregel(true, List.of(erika), List.of(UUID.randomUUID()));
        beschraenke(erika, dokument, Sichtregel.OFFEN, fremd, true, 404);
        beschraenke(erika, dokument, Sichtregel.OFFEN, nur(erika, UUID.randomUUID()), true, 404);
        beschraenkeOrdner(erika, UUID.randomUUID(), Sichtregel.OFFEN, nur(erika), true, 404);
        // Jemand war schneller.
        assertThat(Deutsch.ausFehler(beschraenke(erika, dokument, nur(max), nur(erika), true, 412)))
                .startsWith("Inzwischen");
        assertThat(sichtbarkeit(dokument).regel()).isEqualTo(Sichtregel.OFFEN);
    }

    @Test
    void imEingangGiltEsErstNachDemEinordnen() throws Exception {
        UUID neues = daten.dokument(null, erika);
        assertThat(Deutsch.von(vorschau(Sichtziel.dokument(neues), Sichtregel.OFFEN, nur(erika, max))
                        .hinweis()))
                .startsWith("Solange");
        beschraenke(erika, neues, Sichtregel.OFFEN, nur(erika, max), false, 204);
        assertThat(sichtbarkeit(neues).imEingang()).isTrue();
        assertThat(sichtbarkeit(neues).sehen()).containsExactly("Erika");
        daten.aendere("update dokument set ordner_id = ? where id = ?", ordner, neues);
        assertThat(sichtbarkeit(neues).sehen()).containsExactly("Erika", "Max");
    }

    @Test
    void dieDateiZiehtNurUmWennSichDerBereichAendert() throws Exception {
        UUID ablage = Zugriff.alsDienst(() -> {
            jdbc.sql("insert into ablage (id, art) values (gen_random_uuid(), 'ordner') on conflict do nothing")
                    .update();
            return jdbc.sql("select id from ablage").query(UUID.class).single();
        });
        UUID einzeln = daten.dokument(unterordner, null);
        beschraenke(erika, einzeln, Sichtregel.OFFEN, nur(erika), false, 204);
        for (UUID eines : List.of(dokument, einzeln)) {
            daten.aendere("""
                    insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, mime)
                    values (?, ?, ?, sha256('x'), 1, 'application/pdf')
                    """, eines, ablage, eines + ".pdf");
        }
        beschraenkeOrdner(erika, ordner, Sichtregel.OFFEN, nur(erika), false, 204);
        assertThat(umzuege(dokument)).isOne();
        assertThat(umzuege(einzeln)).as("war schon beschränkt").isZero();
    }

    @Test
    void sagtWennDieDateiOhneDieAppErreichbarBleibt() throws Exception {
        assertThat(sichtbarkeit(dokument).ausserhalb()).isNull();
        UUID quelle = Zugriff.alsDienst(() -> jdbc.sql("select id from quelle where art = 'bestand' limit 1")
                .query(UUID.class)
                .optional()
                .orElseGet(() -> jdbc.sql("insert into quelle (art, name) values ('bestand', 'Bestand') returning id")
                        .query(UUID.class)
                        .single()));
        daten.aendere("""
                insert into datei (dokument_id, quelle_id, pfad, sha256, groesse, mime)
                values (?, ?, ?, sha256('x'), 1, 'application/pdf')
                """, dokument, quelle, dokument + ".pdf");
        assertThat(sichtbarkeit(dokument).ausserhalb())
                .as("Es dürfen ohnehin alle")
                .isNull();

        assertThat(Deutsch.von(vorschau(Sichtziel.dokument(dokument), Sichtregel.OFFEN, nur(erika))
                        .hinweis()))
                .contains("weiterhin öffnen");
        beschraenke(erika, dokument, Sichtregel.OFFEN, nur(erika), false, 204);
        assertThat(Deutsch.von(sichtbarkeit(dokument).ausserhalb())).contains("weiterhin öffnen");
    }

    @Test
    void amDokumentStehtEsImVerlaufUndGehtNurMitNachfrageZurueck() throws Exception {
        beschraenke(erika, dokument, Sichtregel.OFFEN, nur(erika), false, 204);
        Verlaufseintrag eintrag = verlauf().getFirst();
        assertThat(Deutsch.von(eintrag.text())).isEqualTo("Nur noch sichtbar für: Erika");
        String ruecknahme = "/api/dokumente/" + daten.nummer(dokument) + "/verlauf/" + eintrag.id() + "/ruecknahme";
        sende(erika, "POST", ruecknahme, Map.of(), 409);
        sende(erika, "POST", ruecknahme, Map.of("sichtBestaetigt", true), 204);
        assertThat(sichtbarkeit(dokument).alle()).isTrue();
        assertThat(Deutsch.von(verlauf().getFirst().text())).startsWith("Rückgängig gemacht: Nur noch sichtbar");
    }

    @Test
    void fehltInzwischenDieGruppeGehtEsNichtZurueck() throws Exception {
        UUID gruppe = daten.gruppe(max);
        Sichtregel mitGruppe = new Sichtregel(true, List.of(erika), List.of(gruppe));
        beschraenke(erika, dokument, Sichtregel.OFFEN, mitGruppe, false, 204);
        beschraenke(erika, dokument, mitGruppe, nur(erika), false, 204);
        daten.aendere("delete from gruppe where id = ?", gruppe);
        assertThat(Deutsch.von(verlauf().getFirst().grund())).contains("Gruppe").contains("nicht mehr");
    }

    @Test
    void ordnerAenderungenStehenNurBeiDerPersonImProtokoll() throws Exception {
        beschraenkeOrdner(erika, ordner, Sichtregel.OFFEN, nur(erika), false, 204);
        for (UUID person : List.of(erika, max)) {
            assertThat(Zugriff.alsPerson(
                            person,
                            () -> jdbc.sql("select count(*) from protokoll where vorgang_id = ?")
                                    .param(ordner)
                                    .query(Integer.class)
                                    .single()))
                    .isEqualTo(person.equals(erika) ? 1 : 0);
        }
    }

    @Test
    void gleichzeitigesAendernBlockiertSichNichtUndEinerGewinnt() throws Exception {
        try (var gleichzeitig = Executors.newFixedThreadPool(8)) {
            for (int runde = 0; runde < 5; runde++) {
                UUID eines = daten.dokument(unterordner, null);
                Sichtregel vorher = regel(ordner);
                var ergebnisse = gleichzeitig.invokeAll(List.of(
                        () -> versuche(Sichtziel.dokument(eines), Sichtregel.OFFEN, nur(erika)),
                        () -> versuche(Sichtziel.dokument(eines), Sichtregel.OFFEN, nur(erika, max)),
                        () -> versuche(Sichtziel.ordner(ordner), vorher, nur(erika)),
                        () -> versuche(Sichtziel.ordner(ordner), vorher, nur(erika, max))));
                assertThat(List.of(ergebnisse.get(0).get(), ergebnisse.get(1).get()))
                        .containsExactlyInAnyOrder(true, false);
                if (runde == 0) {
                    assertThat(List.of(
                                    ergebnisse.get(2).get(), ergebnisse.get(3).get()))
                            .containsExactlyInAnyOrder(true, false);
                }
            }
        }
    }

    private boolean versuche(Sichtziel ziel, Sichtregel vorher, Sichtregel nachher) {
        try {
            beschraenkungen.aendere(erika, ziel, vorher, nachher, true);
            return true;
        } catch (io.github.damaurer.wuehlmaus.api.Abgelehnt e) {
            return false;
        }
    }

    private Sichtregel regel(UUID ordner) {
        return beschraenkungen.ordner(erika).stream()
                .filter(zeile -> zeile.id().equals(ordner))
                .findFirst()
                .orElseThrow()
                .regel();
    }

    private static Sichtregel nur(UUID... personen) {
        return new Sichtregel(true, List.of(personen), List.of());
    }

    private static Map<String, Object> wunsch(Sichtregel vorher, Sichtregel nachher, boolean bestaetigt) {
        return Map.of("vorher", vorher, "nachher", nachher, "sichtBestaetigt", bestaetigt);
    }

    private String beschraenke(
            UUID ich, UUID dokument, Sichtregel vorher, Sichtregel nachher, boolean bestaetigt, int status)
            throws Exception {
        return sende(
                ich,
                "PUT",
                "/api/dokumente/" + daten.nummer(dokument) + "/beschraenkung",
                wunsch(vorher, nachher, bestaetigt),
                status);
    }

    private String beschraenkeOrdner(
            UUID ich, UUID ordner, Sichtregel vorher, Sichtregel nachher, boolean bestaetigt, int status)
            throws Exception {
        return sende(
                ich, "PUT", "/api/ordner/" + ordner + "/beschraenkung", wunsch(vorher, nachher, bestaetigt), status);
    }

    private Sichtvorschau vorschau(Sichtziel ziel, Sichtregel vorher, Sichtregel nachher) {
        return beschraenkungen.vorschau(erika, ziel, vorher, nachher);
    }

    private Sichtbarkeit sichtbarkeit(UUID dokument) throws Exception {
        return json.readValue(
                sende(erika, "GET", "/api/dokumente/" + daten.nummer(dokument) + "/beschraenkung", null, 200),
                Sichtbarkeit.class);
    }

    /** Ohne die Ordner anderer Tests. */
    private List<Ordnerzeile> ordnerliste(UUID ich) throws Exception {
        String anfang =
                daten.neu("select name::uuid from ordner where id = ?", ordner).toString();
        return List.of(json.readValue(sende(ich, "GET", "/api/ordner", null, 200), Ordnerzeile[].class)).stream()
                .filter(zeile -> zeile.pfad().getFirst().equals(anfang))
                .toList();
    }

    private List<Verlaufseintrag> verlauf() throws Exception {
        return json.readValue(
                        sende(erika, "GET", "/api/verlauf?dokument=" + daten.nummer(dokument), null, 200),
                        Verlaufsseite.class)
                .eintraege();
    }

    private int umzuege(UUID dokument) {
        return Zugriff.alsDienst(() -> jdbc.sql(
                        "select count(*) from auftrag where art = 'dokument_ablegen' and angaben ->> 'dokument' = ?")
                .param(dokument.toString())
                .query(Integer.class)
                .single());
    }

    private String sende(UUID ich, String methode, String adresse, Object inhalt, int status) throws Exception {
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
