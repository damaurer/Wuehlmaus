package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Auswahl;
import io.github.damaurer.wuehlmaus.dokumente.VorschlaegeTest.Stelluhr;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeiten.Gesehen;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeiten.Neuigkeit;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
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

/** Was jede Person beim Öffnen der App erfährt. Die Uhr stellt der Test. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({Datenbankcontainer.class, VorschlaegeTest.Uhr.class})
class NeuigkeitenTest {

    private static final String DOKUMENTE = "neue_dokumente";
    private static final String FRIST = "vorschlagsfrist";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Verschieben verschieben;

    @Autowired
    private Einordnungen einordnungen;

    @Autowired
    private Kategorien kategorien;

    @Autowired
    private Stelluhr uhr;

    private Testdokumente daten;
    private UUID verwalter;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        uhr.vor = Duration.ZERO;
        daten = new Testdokumente(jdbc);
        // An gemeinsame aus anderen Tests erinnert die App sonst auch diese Personen.
        daten.aendere("update zuordnung set zustand = 'bestaetigt' where zustand = 'vorgeschlagen'");
        verwalter = daten.person("Verwalter " + UUID.randomUUID());
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
    }

    @Test
    void ohneRegelnErfahrenAlleVonJedemDokument() throws Exception {
        vorgeschlagen(erika, false);
        vorgeschlagen(erika, true);
        vorgeschlagen(max, false);
        vorgeschlagen(null, false);
        for (UUID person : List.of(erika, max, verwalter)) {
            assertThat(zahlen(person)).isEqualTo(Map.of("anzahl", 4, "unsicher", 1));
            assertThat(nummern(person, einzige(person).adresse())).hasSize(4);
        }
    }

    @Test
    void gesperrteDokumenteZaehlenNichtMit() throws Exception {
        UUID dokument = vorgeschlagen(null, true);
        vorgeschlagen(null, false);
        daten.beschraenkeDokument(dokument, erika);
        assertThat(zahlen(erika)).isEqualTo(Map.of("anzahl", 2, "unsicher", 1));
        assertThat(zahlen(max)).isEqualTo(Map.of("anzahl", 1, "unsicher", 0));
        assertThat(nummern(max, einzige(max).adresse())).doesNotContain(daten.nummer(dokument));

        uhr.vor = Zuordnungen.FRIST.minusHours(1);
        assertThat(neuigkeit(erika, FRIST).text().werte()).containsEntry("anzahl", 2);
        assertThat(neuigkeit(max, FRIST).text().werte()).containsEntry("anzahl", 1);
    }

    @Test
    void nachDemAnsehenErscheintNurNochWasDanachKam() throws Exception {
        UUID erstes = vorgeschlagen(erika, false);
        Neuigkeit gemeldet = einzige(erika);
        assertThat(einzige(erika)).as("Lesen allein ändert nichts").isEqualTo(gemeldet);

        // Kommt zwischen der Anzeige und dem Antippen.
        UUID zweites = vorgeschlagen(erika, false);
        merke(erika, new Gesehen(DOKUMENTE, gemeldet.bis()));
        assertThat(zahlen(erika)).containsEntry("anzahl", 1);
        assertThat(nummern(erika, einzige(erika).adresse())).containsExactly(daten.nummer(zweites));
        // Die Liste zur ersten Meldung bleibt über ihre Adresse erreichbar, etwa mit „Zurück“.
        assertThat(nummern(erika, gemeldet.adresse())).containsExactly(daten.nummer(zweites), daten.nummer(erstes));

        merke(erika, new Gesehen(DOKUMENTE, einzige(erika).bis()));
        assertThat(neuigkeiten(erika)).isEmpty();
        // Ein anderes Gerät mit älterem Stand bringt nichts zurück.
        merke(erika, new Gesehen(DOKUMENTE, gemeldet.bis()));
        assertThat(neuigkeiten(erika)).isEmpty();
    }

    @Test
    void werSieGesehenHatEntscheidetNurFuerSich() throws Exception {
        vorgeschlagen(null, false);
        merke(erika, new Gesehen(DOKUMENTE, einzige(erika).bis()));
        assertThat(neuigkeiten(erika)).isEmpty();
        assertThat(zahlen(max)).containsEntry("anzahl", 1);
    }

    @Test
    void einDokumentIstNurEinmalNeu() throws Exception {
        UUID dokument = daten.dokument(null, erika);
        assertThat(zahlen(erika)).isEqualTo(Map.of("anzahl", 1, "unsicher", 0));
        merke(erika, new Gesehen(DOKUMENTE, einzige(erika).bis()));

        ordneZu(dokument, erika, true);
        ordneZu(dokument, erika, false);
        verschiebe(max, dokument, null, "Energie");
        assertThat(neuigkeiten(erika)).isEmpty();
    }

    @Test
    void werSichErstNachDemVerschiebenKuemmertErfaehrtDavon() throws Exception {
        UUID dokument = vorgeschlagen(erika, false);
        kuemmert(ordner(dokument), erika);
        merke(max, new Gesehen(DOKUMENTE, einzigeOderJetzt(max)));
        UUID zweites = vorgeschlagen(erika, false);
        assertThat(neuigkeiten(max)).as("darum kümmert sich Erika").isEmpty();
        assertThat(zahlen(erika)).containsEntry("anzahl", 2);

        // Für den Ordner danach gibt es keine Regel. Wer verschiebt, weiß es schon.
        verschiebe(verwalter, zweites, new Besitz(max), null);
        assertThat(zahlen(max)).containsEntry("anzahl", 1);
        verschiebe(max, zweites, new Besitz(null), null);
        assertThat(neuigkeiten(max)).isEmpty();
    }

    @Test
    void werEinAlteresDokumentBekommtErfaehrtDavon() throws Exception {
        UUID dokument = vorgeschlagen(erika, false);
        // Wie vor dieser Meldung oder vor dem Konto
        daten.aendere("delete from dokument_neu where dokument_id = ?", dokument);
        verschiebe(erika, dokument, new Besitz(max), null);
        assertThat(zahlen(max)).containsEntry("anzahl", 1);
        assertThat(neuigkeiten(verwalter)).isEmpty();
    }

    @Test
    void vonAelterenEmailsErfaehrtNiemandEinzeln() throws Exception {
        UUID dokument = daten.dokument(null, erika);
        daten.aendere("update dokument_neu set seit = '-infinity' where dokument_id = ?", dokument);
        ordneZu(dokument, null, false);
        uhr.vor = Zuordnungen.FRIST.minusHours(1);
        assertThat(neuigkeiten(erika)).isEmpty();
        assertThat(neuigkeiten(max)).isEmpty();
    }

    @Test
    void wasVorDemKontoDaWarIstNichtNeu() throws Exception {
        UUID dokument = vorgeschlagen(null, false);
        UUID neuling = daten.person("Neu " + UUID.randomUUID());
        assertThat(neuigkeiten(neuling)).isEmpty();
        verschiebe(erika, dokument, null, "Energie");
        assertThat(neuigkeiten(neuling)).isEmpty();
    }

    @Test
    void unlesbareStehenNurBeimStandDesEinlesens() throws Exception {
        UUID dokument = daten.dokument(null, erika);
        daten.aendere("update dokument set unlesbar = true where id = ?", dokument);
        assertThat(neuigkeiten(erika)).isEmpty();
    }

    @Test
    void anJedeFristErinnertDieAppEinmal() throws Exception {
        vorgeschlagen(erika, false);
        merke(erika, new Gesehen(DOKUMENTE, einzige(erika).bis()));

        uhr.vor = Zuordnungen.FRIST.minus(EndendeVorschlaege.VORHER).minusMinutes(5);
        assertThat(neuigkeiten(erika)).isEmpty();
        uhr.vor = Zuordnungen.FRIST.minus(EndendeVorschlaege.VORHER).plusMinutes(5);
        Neuigkeit gemeldet = einzige(erika);
        assertThat(gemeldet.art()).isEqualTo(FRIST);
        assertThat(gemeldet.adresse()).isEqualTo("/eingang");
        assertThat(gemeldet.text().werte()).isEqualTo(Map.of("anzahl", 1, "tage", 2));

        merke(erika, new Gesehen(FRIST, gemeldet.bis()));
        assertThat(neuigkeiten(erika)).isEmpty();
        uhr.vor = Zuordnungen.FRIST.minusMinutes(5);
        assertThat(neuigkeiten(erika)).isEmpty();

        UUID anderes = vorgeschlagen(erika, false);
        merke(erika, new Gesehen(DOKUMENTE, neuigkeit(erika, DOKUMENTE).bis()));
        uhr.vor = uhr.vor.plus(Zuordnungen.FRIST).minusHours(1);
        assertThat(einzige(erika).text().werte()).containsEntry("anzahl", 1);
        // Worüber entschieden ist und was abgelaufen ist, daran erinnert niemand mehr.
        verschiebe(erika, anderes, null, "Energie");
        assertThat(neuigkeiten(erika)).isEmpty();
    }

    @Test
    void erfundeneAngabenVerschweigenNichts() throws Exception {
        merke(
                erika,
                new Gesehen(DOKUMENTE, Instant.now().plus(Duration.ofDays(3650))),
                new Gesehen("gibt es nicht", Instant.now()));
        assertThat(Zugriff.alsPerson(
                        erika,
                        () -> jdbc.sql("select art from neuigkeit_gesehen")
                                .query(String.class)
                                .list()))
                .containsExactly(DOKUMENTE);
        vorgeschlagen(erika, false);
        assertThat(zahlen(erika)).containsEntry("anzahl", 1);
        mockMvc.perform(get("/api/dokumente?neuSeit=gestern").with(angemeldet(erika, Person.Rolle.NUTZER)))
                .andExpect(
                        antwort -> assertThat(antwort.getResponse().getStatus()).isEqualTo(400));
    }

    /** Kommt wie im Betrieb zuerst in den Eingang des Verwalters. */
    private UUID vorgeschlagen(@Nullable UUID besitzer, boolean unsicher) {
        UUID dokument = daten.dokument(null, verwalter);
        ordneZu(dokument, besitzer, unsicher);
        return dokument;
    }

    private UUID ordner(UUID dokument) {
        return daten.neu("select ordner_id from dokument where id = ?", dokument);
    }

    private void kuemmert(UUID ordner, UUID person) {
        daten.aendere("insert into verantwortung (ordner_id, person_id) values (?, ?)", ordner, person);
    }

    private Instant einzigeOderJetzt(UUID wer) throws Exception {
        List<Neuigkeit> alle = neuigkeiten(wer);
        return alle.isEmpty() ? Instant.now() : alle.getFirst().bis();
    }

    private void ordneZu(UUID dokument, @Nullable UUID besitzer, boolean unsicher) {
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> zuordnungen.ordneZu(
                    dokument,
                    new Zuordnungen.Vorschlag(
                            "Rechnung",
                            null,
                            null,
                            null,
                            null,
                            ziel(besitzer, "Bank"),
                            List.of(),
                            unsicher,
                            false,
                            List.of())));
            return true;
        });
    }

    private Ziel ziel(@Nullable UUID besitzer, String kategorie) {
        return new Ziel(besitzer, kategorien.finde(kategorie).orElseThrow());
    }

    private void verschiebe(UUID wer, UUID dokument, @Nullable Besitz besitz, @Nullable String kategorie) {
        Zugriff.alsPerson(wer, () -> {
            var einordnung = einordnungen.zu(List.of(dokument)).get(dokument);
            verschieben.verschiebe(
                    wer,
                    List.of(new Auswahl(daten.nummer(dokument), einordnung.id())),
                    new Verschieben.Ziel(
                            besitz,
                            kategorie == null
                                    ? null
                                    : kategorien.finde(kategorie).orElseThrow(),
                            null),
                    true);
            return true;
        });
    }

    private Map<String, Object> zahlen(UUID wer) throws Exception {
        return neuigkeit(wer, DOKUMENTE).text().werte();
    }

    private Neuigkeit einzige(UUID wer) throws Exception {
        assertThat(neuigkeiten(wer)).hasSize(1);
        return neuigkeiten(wer).getFirst();
    }

    private Neuigkeit neuigkeit(UUID wer, String art) throws Exception {
        return neuigkeiten(wer).stream()
                .filter(eine -> eine.art().equals(art))
                .findFirst()
                .orElseThrow();
    }

    private List<Neuigkeit> neuigkeiten(UUID wer) throws Exception {
        return Arrays.asList(json.readValue(lies(wer, "/api/neuigkeiten"), Neuigkeit[].class));
    }

    /** Was die Liste unter dieser Adresse der App zeigt. */
    private List<Long> nummern(UUID wer, String adresse) throws Exception {
        return json.readValue(lies(wer, "/api" + adresse), Dokumente.Dokumentliste.class).dokumente().stream()
                .map(Dokumente.Dokument::nummer)
                .toList();
    }

    private String lies(UUID wer, String adresse) throws Exception {
        var antwort = mockMvc.perform(get(adresse).with(angemeldet(wer, Person.Rolle.NUTZER)))
                .andReturn()
                .getResponse();
        assertThat(antwort.getStatus()).isEqualTo(200);
        return antwort.getContentAsString(StandardCharsets.UTF_8);
    }

    private void merke(UUID wer, Gesehen... gesehen) throws Exception {
        assertThat(mockMvc.perform(post("/api/neuigkeiten/gesehen")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(gesehen))
                                .with(angemeldet(wer, Person.Rolle.NUTZER))
                                .with(csrf()))
                        .andReturn()
                        .getResponse()
                        .getStatus())
                .isEqualTo(204);
    }
}
