package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Regeln.Besitzer;
import io.github.damaurer.wuehlmaus.dokumente.Regeln.Einordnungsregel;
import io.github.damaurer.wuehlmaus.dokumente.Regeln.Regelzustand;
import io.github.damaurer.wuehlmaus.dokumente.Regeln.Vorgabe;
import io.github.damaurer.wuehlmaus.dokumente.Regeln.Wirkung;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Auswahl;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Was die Wühlmaus aus Korrekturen lernt und wann eine Regel wirkt. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class RegelnTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private Einordnungen einordnungen;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Kategorien kategorien;

    @Autowired
    private Vorschlaege vorschlaege;

    @Autowired
    private Verschieben verschieben;

    @Autowired
    private Regeln regeln;

    private Testdokumente daten;
    private String firma;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        String zusatz = " " + UUID.randomUUID().toString().substring(0, 13);
        firma = "Stadtwerke" + zusatz;
        erika = daten.person("Erika" + zusatz);
        max = daten.person("Max" + zusatz);
    }

    @Test
    void ausEinerAenderungEntstehtEineRegelFuerDieseArt() throws Exception {
        UUID dokument = vorgeschlagen("Rechnung", null, "Wohnen");
        assertThat(liste(erika)).isEmpty();
        verschiebe(dokument, null, "Energie");

        assertThat(liste(max)).singleElement().satisfies(regel -> {
            assertThat(regel.absender()).isEqualTo(firma);
            assertThat(regel.art()).isEqualTo("Rechnung");
            assertThat(regel.wirkung()).isEqualTo(Wirkung.KATEGORIE);
            assertThat(regel.kategorie()).isEqualTo("Energie");
            assertThat(regel.zustand()).isEqualTo(Regelzustand.WIRKT);
            assertThat(regel.vonHand()).isFalse();
            assertThat(regel.gelerntAus()).isEqualTo(daten.nummer(dokument));
        });
        assertThat(vorgabe("Rechnung")).isEqualTo(new Vorgabe(kategorie("Energie"), null));
        assertThat(Zugriff.alsDienst(() -> regeln.fuer(firma + " GmbH", "Rechnung")))
                .isEqualTo(new Vorgabe(kategorie("Energie"), null));
        assertThat(vorgabe("Vertrag")).isEqualTo(Vorgabe.KEINE);
    }

    @Test
    void auchDerBesitzerLaesstSichLernen() throws Exception {
        verschiebe(vorgeschlagen("Rechnung", erika, "Energie"), new Besitz(null), null);
        assertThat(liste(erika)).singleElement().satisfies(regel -> {
            assertThat(regel.wirkung()).isEqualTo(Wirkung.BESITZ);
            assertThat(regel.besitzerId()).isNull();
        });
        assertThat(vorgabe("Rechnung")).isEqualTo(new Vorgabe(null, new Besitzer(null)));

        verschiebe(vorgeschlagen("Vertrag", null, "Energie"), new Besitz(max), null);
        assertThat(vorgabe("Vertrag")).isEqualTo(new Vorgabe(null, new Besitzer(max)));
    }

    @Test
    void bestaetigteUndAngenommeneErgebenKeineRegel() {
        UUID bestaetigt = vorgeschlagen("Rechnung", null, "Wohnen");
        bestaetige(bestaetigt);
        UUID angenommen = vorgeschlagen("Vertrag", null, "Wohnen");
        daten.aendere("update zuordnung set zustand = 'automatisch' where dokument_id = ?", angenommen);
        assertThat(liste(erika)).isEmpty();
        assertThat(vorgabe("Rechnung")).isEqualTo(Vorgabe.KEINE);
        assertThat(vorgabe("Vertrag")).isEqualTo(Vorgabe.KEINE);
    }

    @Test
    void widersprichtEinBestaetigtesDokumentRuhtDieRegel() {
        verschiebe(vorgeschlagen("Rechnung", null, "Wohnen"), null, "Energie");
        // Nur angenommen hat noch niemand etwas dazu gesagt.
        UUID anderes = vorgeschlagen("Rechnung", null, "Wohnen");
        assertThat(vorgabe("Rechnung").kategorie()).isEqualTo(kategorie("Energie"));
        bestaetige(anderes);
        assertThat(vorgabe("Rechnung")).isEqualTo(Vorgabe.KEINE);
        assertThat(liste(erika)).extracting(Einordnungsregel::zustand).containsExactly(Regelzustand.UNEINIG);

        // Entscheidet sich jemand für den anderen Ort um, wirkt sie wieder.
        verschiebe(anderes, null, "Energie");
        assertThat(liste(erika)).extracting(Einordnungsregel::zustand).containsExactly(Regelzustand.WIRKT);
        assertThat(vorgabe("Rechnung").kategorie()).isEqualTo(kategorie("Energie"));
    }

    @Test
    void werSichBeimSelbenDokumentUmentscheidetAendertDieRegelMit() {
        UUID dokument = vorgeschlagen("Rechnung", null, "Wohnen");
        verschiebe(dokument, null, "Energie");
        verschiebe(dokument, null, "Einkauf");
        assertThat(liste(erika))
                .extracting(Einordnungsregel::kategorie, Einordnungsregel::zustand)
                .containsExactly(tuple("Einkauf", Regelzustand.WIRKT));
    }

    @Test
    void wirdDieAenderungZurueckgenommenGiltDieRegelNichtMehr() {
        UUID dokument = vorgeschlagen("Rechnung", null, "Wohnen");
        var plan = Zugriff.alsPerson(
                erika,
                () -> verschieben.plane(
                        erika,
                        dokumente.finde(erika, daten.nummer(dokument)),
                        new Verschieben.Ziel(null, kategorie("Energie"), null)));
        assertThat(liste(erika)).as("Geplant ist noch nichts geändert").isEmpty();
        Verschieben.Angaben angaben = angaben(plan);
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> verschieben.fuehreAus(erika, angaben));
            return true;
        });
        assertThat(liste(erika)).hasSize(1);
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> verschieben.nimmZurueck(erika, angaben));
            return true;
        });
        assertThat(liste(erika)).isEmpty();
        assertThat(vorgabe("Rechnung")).isEqualTo(Vorgabe.KEINE);
    }

    @Test
    void ausBeschraenktenDokumentenLerntSieNichts() {
        UUID geheim = vorgeschlagen("Rechnung", null, "Wohnen");
        daten.beschraenkeDokument(geheim, erika);
        verschiebe(geheim, null, "Energie");
        assertThat(liste(erika)).isEmpty();
        assertThat(vorgabe("Rechnung")).isEqualTo(Vorgabe.KEINE);

        // Auch nicht, wenn die Beschränkung erst später kommt, und kein anderes Dokument verrät sie durch Widerspruch.
        UUID offen = vorgeschlagen("Rechnung", null, "Wohnen");
        verschiebe(offen, null, "Einkauf");
        assertThat(liste(max)).extracting(Einordnungsregel::zustand).containsExactly(Regelzustand.WIRKT);
        daten.beschraenkeDokument(offen, erika);
        assertThat(liste(erika)).isEmpty();
        assertThat(liste(max)).isEmpty();
        assertThat(vorgabe("Rechnung")).isEqualTo(Vorgabe.KEINE);
    }

    @Test
    void eineSelbstFestgelegteRegelSiehtNurWerDenAbsenderKennt() throws Exception {
        UUID dokument = vorgeschlagen("Rechnung", null, "Wohnen");
        verschiebe(dokument, null, "Energie");
        UUID regel = liste(erika).getFirst().id();
        aendere(erika, 204, regel, Map.of("kategorie", "Bank"));
        daten.beschraenkeDokument(dokument, erika);
        assertThat(liste(erika)).hasSize(1);
        assertThat(liste(max)).isEmpty();
        aendere(max, 404, regel, Map.of("kategorie", "Bank"));
        schalte(max, 404, regel, false);
    }

    @Test
    void festgelegtesGiltImmerUndBleibt() throws Exception {
        UUID dokument = vorgeschlagen("Rechnung", null, "Wohnen");
        verschiebe(dokument, null, "Energie");
        UUID regel = liste(erika).getFirst().id();
        aendere(max, 400, regel, Map.of());
        aendere(max, 400, regel, Map.of("kategorie", "Gibt es nicht"));
        aendere(max, 400, regel, Map.of("gemeinsam", true));
        aendere(max, 204, regel, Map.of("kategorie", "Bank", "alleArten", true));

        assertThat(liste(erika)).singleElement().satisfies(eine -> {
            assertThat(eine.art()).isNull();
            assertThat(eine.kategorie()).isEqualTo("Bank");
            assertThat(eine.vonHand()).isTrue();
            assertThat(eine.gelerntAus()).isNull();
            // Obwohl das Dokument in Energie liegt.
            assertThat(eine.zustand()).isEqualTo(Regelzustand.WIRKT);
        });
        assertThat(vorgabe("Vertrag").kategorie()).isEqualTo(kategorie("Bank"));

        // Für eine Art lässt sich danach etwas Genaueres lernen, das geht vor.
        verschiebe(vorgeschlagen("Vertrag", null, "Bank"), null, "Wohnen");
        assertThat(vorgabe("Vertrag").kategorie()).isEqualTo(kategorie("Wohnen"));
        assertThat(vorgabe("Rechnung").kategorie()).isEqualTo(kategorie("Bank"));
        UUID genauere = liste(erika).getLast().id();
        aendere(erika, 409, genauere, Map.of("kategorie", "Wohnen", "alleArten", true));
    }

    @Test
    void abgeschaltetBleibtAbgeschaltetBisSieJemandWill() throws Exception {
        UUID dokument = vorgeschlagen("Rechnung", null, "Wohnen");
        verschiebe(dokument, null, "Energie");
        UUID regel = liste(erika).getFirst().id();
        schalte(max, 204, regel, false);
        assertThat(vorgabe("Rechnung")).isEqualTo(Vorgabe.KEINE);

        verschiebe(vorgeschlagen("Rechnung", null, "Wohnen"), null, "Einkauf");
        assertThat(liste(erika)).singleElement().satisfies(eine -> {
            assertThat(eine.kategorie()).isEqualTo("Energie");
            assertThat(eine.zustand()).isEqualTo(Regelzustand.ABGESCHALTET);
        });
        schalte(erika, 204, regel, true);
        assertThat(liste(erika)).extracting(Einordnungsregel::vonHand).containsExactly(true);
        assertThat(vorgabe("Rechnung").kategorie()).isEqualTo(kategorie("Energie"));
    }

    private static Verschieben.Angaben angaben(Plan<?> plan) {
        return (Verschieben.Angaben) plan.angaben();
    }

    private UUID vorgeschlagen(String art, @Nullable UUID besitzer, String kategorie) {
        UUID dokument = daten.dokument(null, erika);
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> zuordnungen.ordneZu(
                    dokument,
                    new Zuordnungen.Vorschlag(
                            art,
                            firma,
                            LocalDate.of(2025, 8, 3),
                            null,
                            null,
                            new Ziel(besitzer, kategorie(kategorie)),
                            List.of(),
                            false,
                            false,
                            List.of())));
            return true;
        });
        return dokument;
    }

    private void verschiebe(UUID dokument, @Nullable Besitz besitz, @Nullable String kategorie) {
        Zugriff.alsPerson(erika, () -> {
            verschieben.verschiebe(
                    erika,
                    List.of(auswahl(dokument)),
                    new Verschieben.Ziel(besitz, kategorie == null ? null : kategorie(kategorie), null),
                    true);
            return true;
        });
    }

    private void bestaetige(UUID dokument) {
        Zugriff.alsPerson(erika, () -> {
            vorschlaege.bestaetige(erika, List.of(auswahl(dokument)));
            return true;
        });
    }

    private Auswahl auswahl(UUID dokument) {
        UUID einordnung = Zugriff.alsDienst(
                () -> einordnungen.zu(List.of(dokument)).get(dokument).id());
        return new Auswahl(daten.nummer(dokument), einordnung);
    }

    private UUID kategorie(String name) {
        return Zugriff.alsDienst(() -> kategorien.finde(name).orElseThrow());
    }

    private Vorgabe vorgabe(String art) {
        return Zugriff.alsDienst(() -> regeln.fuer(firma, art));
    }

    /** Nur die zu diesem Test. */
    private List<Einordnungsregel> liste(UUID ich) {
        try {
            String antwort = mockMvc.perform(get("/api/regeln").with(angemeldet(ich, Person.Rolle.NUTZER)))
                    .andReturn()
                    .getResponse()
                    .getContentAsString(StandardCharsets.UTF_8);
            return List.of(json.readValue(antwort, Einordnungsregel[].class)).stream()
                    .filter(regel -> regel.absender().equals(firma))
                    .toList();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void aendere(UUID ich, int status, UUID regel, Map<String, Object> inhalt) throws Exception {
        rufe(ich, status, "/api/regeln/" + regel, inhalt);
    }

    private void schalte(UUID ich, int status, UUID regel, boolean aktiv) throws Exception {
        rufe(ich, status, "/api/regeln/" + regel + "/aktiv", Map.of("aktiv", aktiv));
    }

    private void rufe(UUID ich, int status, String adresse, Map<String, Object> inhalt) throws Exception {
        assertThat(mockMvc.perform(put(adresse)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(inhalt))
                                .with(angemeldet(ich, Person.Rolle.NUTZER))
                                .with(csrf()))
                        .andReturn()
                        .getResponse()
                        .getStatus())
                .isEqualTo(status);
    }
}
