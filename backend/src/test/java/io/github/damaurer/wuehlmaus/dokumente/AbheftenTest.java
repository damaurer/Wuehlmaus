package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Abheften.Abheftliste;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Papieroriginal;
import io.github.damaurer.wuehlmaus.dokumente.Papierregeln.Papierregel;
import io.github.damaurer.wuehlmaus.dokumente.VorschlaegeTest.Stelluhr;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeiten.Gesehen;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeiten.Neuigkeit;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Wohin Papier gehört, und dass es erst nach einer Bestätigung auch dort liegt. Die Uhr stellt der Test. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({Datenbankcontainer.class, VorschlaegeTest.Uhr.class})
class AbheftenTest {

    private static final Duration NACH_DER_FRIST = Zuordnungen.FRIST.plusSeconds(1);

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
    private Kategorien kategorien;

    @Autowired
    private Vorschlaege vorschlaege;

    @Autowired
    private Stelluhr uhr;

    private Testdokumente daten;
    private String haus;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() throws InterruptedException {
        uhr.vor = Duration.ZERO;
        warteAufTagesaufgabe();
        daten = new Testdokumente(jdbc);
        entferneRegeln();
        haus = "Haus " + UUID.randomUUID();
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
    }

    /** Sie gelten sonst auch für Dokumente anderer Tests. */
    @AfterEach
    void entferneRegeln() {
        uhr.vor = Duration.ZERO;
        daten.aendere("delete from papierregel");
    }

    @Test
    void nachDerFristIstDerOrtZugewiesenAberNieBestaetigt() throws Exception {
        UUID ort = daten.ort(haus, "Steuern 2025");
        legeAn(ort, "Steuern", "ALLE", null, 2025, 204);
        UUID dokument = scan(erika, "Steuern", 2025);
        assertThat(original(dokument).zustand()).isEqualTo(Originalzustand.VORGESCHLAGEN);
        assertThat(original(dokument).ort()).containsExactly(haus, "Steuern 2025");
        assertThat(original(dokument).ortId()).isEqualTo(ort);

        // Schon bevor die nächtliche Arbeit es einträgt, danach und auch nach Jahren.
        uhr.vor = NACH_DER_FRIST;
        pruefeZugewiesen(dokument);
        nimmAbgelaufeneAn();
        pruefeZugewiesen(dokument);
        uhr.vor = Duration.ofDays(4000);
        nimmAbgelaufeneAn();
        pruefeZugewiesen(dokument);
        assertThat(nummern(erika, "")).containsExactly(daten.nummer(dokument));

        // Auch an der App vorbei kann die Wühlmaus es nicht eintragen.
        for (String werte : List.of("'zugewiesen', null", "'vorgeschlagen', null", "'bestaetigt', now()")) {
            assertThatThrownBy(() -> daten.aendere(
                            "insert into original (dokument_id, ort_id, zustand, bestaetigt_am) values (?, ?, " + werte
                                    + ")",
                            dokument,
                            ort))
                    .as(werte)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    private void pruefeZugewiesen(UUID dokument) throws Exception {
        Papieroriginal original = original(dokument);
        assertThat(original.zustand()).isEqualTo(Originalzustand.ZUGEWIESEN);
        assertThat(original.bestaetigtVon()).isNull();
        assertThat(original.bestaetigtAm()).isNull();
    }

    @Test
    void werDenOrdnerInDerAppBestaetigtBestaetigtNichtDasPapier() throws Exception {
        legeAn(daten.ort(haus), "Bank", "ALLE", null, null, 204);
        UUID dokument = scan(erika, "Bank", 2025);
        UUID einordnung =
                daten.neu("select id from zuordnung where dokument_id = ? and zustand <> 'ersetzt'", dokument);
        Object auswahl = Map.of("nummer", daten.nummer(dokument), "einordnung", einordnung);
        sende(erika, "POST", "/api/vorschlaege/bestaetigung", Map.of("dokumente", List.of(auswahl)), 204);
        pruefeZugewiesen(dokument);
    }

    @Test
    void dieGenauereRegelGewinnt() throws Exception {
        legeAn(platz("Alle"), "Bank", "ALLE", null, null, 204);
        UUID vonErika = scan(erika, "Bank", 2025);
        UUID gemeinsam = scan(null, "Bank", 2025);
        assertThat(ort(vonErika)).isEqualTo("Alle");
        assertThat(ort(gemeinsam)).isEqualTo("Alle");

        legeAn(platz("Alle 2025"), "Bank", "ALLE", null, 2025, 204);
        assertThat(ort(vonErika)).isEqualTo("Alle 2025");
        legeAn(platz("Erika"), "Bank", "PERSON", erika, null, 204);
        assertThat(ort(vonErika)).isEqualTo("Erika");
        assertThat(ort(gemeinsam)).isEqualTo("Alle 2025");
        legeAn(platz("Erika 2025"), "Bank", "PERSON", erika, 2025, 204);
        assertThat(ort(vonErika)).isEqualTo("Erika 2025");
        assertThat(ort(scan(erika, "Bank", 2024))).isEqualTo("Erika");
        legeAn(platz("Gemeinsam"), "Bank", "GEMEINSAM", null, null, 204);
        assertThat(ort(gemeinsam)).isEqualTo("Gemeinsam");
        assertThat(ort(scan(max, "Bank", 2024))).isEqualTo("Alle");
        assertThat(original(scan(max, "Energie", 2025)).zustand()).isEqualTo(Originalzustand.UNBEKANNT);
    }

    @Test
    void fuerDieselbenDokumenteGiltEineRegel() throws Exception {
        UUID alt = platz("Alt");
        UUID neu = platz("Neu");
        legeAn(alt, "Bank", "PERSON", erika, null, 204);
        legeAn(alt, "Bank", "PERSON", erika, null, 204);
        assertThat(regeln(erika)).hasSize(1);
        assertThat(Deutsch.ausFehler(legeAn(neu, "Bank", "PERSON", erika, null, 409)))
                .contains(haus + " Alt › Alt");
        Map<String, Object> ersetzt = regel(neu, "Bank", "PERSON", erika, null);
        ersetzt.put("ersetzen", true);
        // Jede Person verwaltet dieselben Regeln.
        sende(max, "POST", "/api/papierregeln", ersetzt, 204);
        assertThat(regeln(erika)).singleElement().satisfies(regel -> {
            assertThat(regel.ortId()).isEqualTo(neu);
            assertThat(regel.kategorie()).isEqualTo("Bank");
            assertThat(regel.person()).startsWith("Erika");
        });

        legeAn(neu, "Raumfahrt", "ALLE", null, null, 400);
        legeAn(neu, null, "ALLE", null, null, 400);
        legeAn(neu, "Bank", "ALLE", erika, null, 400);
        legeAn(neu, "Bank", "PERSON", null, null, 400);
        legeAn(neu, "Bank", null, null, null, 400);
        legeAn(neu, "Bank", "ALLE", null, 1800, 400);
        legeAn(neu, "Bank", "PERSON", UUID.randomUUID(), null, 404);
        legeAn(UUID.randomUUID(), "Bank", "ALLE", null, null, 404);

        String adresse = "/api/papierregeln/" + regeln(erika).getFirst().id() + "/entfernung";
        sende(max, "POST", adresse, Map.of(), 204);
        assertThat(regeln(erika)).isEmpty();
        sende(max, "POST", adresse, Map.of(), 404);
    }

    @Test
    void mitDemOrtVerschwindenSeineRegeln() throws Exception {
        UUID ort = daten.ort(haus, "Ordner");
        legeAn(ort, "Bank", "ALLE", null, null, 204);
        UUID dokument = scan(erika, "Bank", 2025);
        // Bestätigt ist nichts, deshalb fragt auch niemand nach.
        sende(erika, "POST", "/api/orte/" + ort + "/entfernung", Map.of(), 204);
        assertThat(regeln(erika)).isEmpty();
        assertThat(original(dokument).zustand()).isEqualTo(Originalzustand.UNBEKANNT);
        assertThat(nummern(erika, "")).isEmpty();
    }

    @Test
    void nurWasEsAufPapierGibtMussAbgeheftetWerden() throws Exception {
        legeAn(daten.ort(haus), "Bank", "PERSON", erika, null, 204);
        UUID digital = eingeordnet(erika, "Bank", 2025, "struktur");
        assertThat(original(digital).zustand()).isEqualTo(Originalzustand.NUR_DIGITAL);
        UUID gemischt = eingeordnet(erika, "Bank", 2025, "textebene", "texterkennung");
        assertThat(original(gemischt).fragen()).isTrue();
        UUID ausEmail = scan(erika, "Bank", 2025);
        herkunft(ausEmail, "postfach");
        assertThat(original(ausEmail).zustand()).isEqualTo(Originalzustand.NUR_DIGITAL);
        assertThat(nummern(erika, "")).isEmpty();

        // Kam dasselbe auch über den Scanner, gibt es das Papier.
        herkunft(ausEmail, "ordner");
        // Ein Mensch sagt, dass es das Papier gibt.
        for (UUID dokument : List.of(digital, gemischt)) {
            sende(erika, "PUT", adresse(dokument), Map.of("zustand", "UNBEKANNT"), 204);
        }
        assertThat(nummern(erika, ""))
                .containsExactly(daten.nummer(digital), daten.nummer(gemischt), daten.nummer(ausEmail));
        sende(erika, "PUT", adresse(digital), Map.of("zustand", "NUR_DIGITAL"), 204);
        assertThat(nummern(erika, "")).doesNotContain(daten.nummer(digital));
    }

    @Test
    void mehrereAufEinmalUndEineBestaetigungGiltFuerAlle() throws Exception {
        UUID ort = platz("Bank");
        UUID anderer = platz("Kiste");
        legeAn(ort, "Energie", "ALLE", null, null, 204);
        UUID eines = scan(null, "Energie", 2025);
        UUID zweites = scan(null, "Energie", 2025);
        UUID drittes = scan(null, "Energie", 2025);
        uhr.vor = NACH_DER_FRIST;
        assertThat(liste(max, "").anzahl()).isEqualTo(3);

        hefteAb(erika, "BESTAETIGT", 400);
        hefteAb(erika, "BESTAETIGT", 400, blatt(eines, null));
        // Alles oder nichts.
        hefteAb(erika, "BESTAETIGT", 404, blatt(eines, ort), Map.of("nummer", 999_999_999, "ort", ort));
        assertThat(liste(max, "").anzahl()).isEqualTo(3);

        hefteAb(erika, "BESTAETIGT", 204, blatt(eines, ort), blatt(zweites, anderer));
        assertThat(original(eines).zustand()).isEqualTo(Originalzustand.BESTAETIGT);
        assertThat(original(eines).bestaetigtVon()).startsWith("Erika");
        assertThat(ort(zweites)).isEqualTo("Kiste");
        assertThat(nummern(max, "")).containsExactly(daten.nummer(drittes));

        // Max hatte die Liste noch offen. Dasselbe zu sagen schadet nicht, etwas anderes fragt nach.
        hefteAb(max, "BESTAETIGT", 204, blatt(eines, ort));
        assertThat(original(eines).bestaetigtVon()).startsWith("Erika");
        hefteAb(max, "VERNICHTET", 412, blatt(eines, null), blatt(drittes, null));
        assertThat(nummern(max, "")).containsExactly(daten.nummer(drittes));
        hefteAb(max, "VERNICHTET", 204, blatt(drittes, null));
        assertThat(original(drittes).zustand()).isEqualTo(Originalzustand.VERNICHTET);
        assertThat(liste(max, "").anzahl()).isZero();
    }

    @Test
    void werEtwasNichtSehenDarfErfaehrtNichtDassEsAbzuheftenIst() throws Exception {
        UUID ort = daten.ort(haus);
        legeAn(ort, "Bank", "PERSON", erika, null, 204);
        UUID geheim = scan(erika, "Bank", 2025);
        UUID offen = scan(erika, "Bank", 2025);
        daten.beschraenkeDokument(geheim, erika);
        assertThat(nummern(erika, "")).containsExactly(daten.nummer(geheim), daten.nummer(offen));
        assertThat(nummern(max, "")).as("ohne Regel kümmern sich alle").containsExactly(daten.nummer(offen));
        assertThat(nummern(max, "?besitzer=" + erika)).containsExactly(daten.nummer(offen));
        assertThat(nummern(max, "?alle=true")).contains(daten.nummer(offen)).doesNotContain(daten.nummer(geheim));
        hefteAb(max, "BESTAETIGT", 404, blatt(geheim, ort));
        daten.aendere(
                "insert into verantwortung (ordner_id, person_id) select ordner_id, ? from dokument where id = ?",
                erika,
                offen);
        assertThat(nummern(max, "")).isEmpty();
        assertThat(nummern(erika, "")).contains(daten.nummer(geheim));
    }

    @Test
    void dieZusammenfassungNenntWieVielFehlt() throws Exception {
        UUID ort = daten.ort(haus);
        legeAn(ort, "Bank", "PERSON", erika, null, 204);
        UUID eines = scan(erika, "Bank", 2025);
        UUID anderes = scan(erika, "Bank", 2025);
        assertThat(meldung(erika)).as("der Ordner ist noch ein Vorschlag").isNull();

        uhr.vor = NACH_DER_FRIST;
        Neuigkeit gemeldet = meldung(erika);
        assertThat(gemeldet.text().werte()).isEqualTo(Map.of("anzahl", 2));
        assertThat(gemeldet.adresse()).isEqualTo("/eingang/abheften");
        assertThat(meldung(max).text().werte())
                .as("ohne Regel kümmern sich alle")
                .isEqualTo(Map.of("anzahl", 2));
        sende(erika, "POST", "/api/neuigkeiten/gesehen", List.of(new Gesehen(gemeldet.art(), gemeldet.bis())), 204);
        assertThat(meldung(erika)).isNull();

        // Einmal in der Woche erinnert sie daran.
        uhr.vor = NACH_DER_FRIST.plusDays(6);
        assertThat(meldung(erika)).isNull();
        uhr.vor = NACH_DER_FRIST.plusDays(8);
        hefteAb(erika, "BESTAETIGT", 204, blatt(eines, ort));
        assertThat(meldung(erika).text().werte()).isEqualTo(Map.of("anzahl", 1));
        hefteAb(erika, "BESTAETIGT", 204, blatt(anderes, ort));
        assertThat(meldung(erika)).isNull();
        assertThat(meldung(max)).isNull();
    }

    private UUID platz(String name) {
        return daten.ort(haus + " " + name, name);
    }

    private UUID scan(@Nullable UUID besitzer, String kategorie, int jahr) {
        return eingeordnet(besitzer, kategorie, jahr, "texterkennung");
    }

    private UUID eingeordnet(@Nullable UUID besitzer, String kategorie, int jahr, String... seiten) {
        UUID dokument = daten.dokument(null, erika);
        daten.aendere(
                "insert into textstand (dokument_id, sha256, ergebnis, unvollstaendig) values (?, sha256('a'), 'gelesen', false)",
                dokument);
        for (int nr = 1; nr <= seiten.length; nr++) {
            daten.aendere(
                    "insert into seite (dokument_id, nr, text, gewinnung, guete) values (?, ?, '', ?, ?)",
                    dokument,
                    nr,
                    seiten[nr - 1],
                    seiten[nr - 1].equals("texterkennung") ? 90 : null);
        }
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> zuordnungen.ordneZu(
                    dokument,
                    new Zuordnungen.Vorschlag(
                            "Rechnung",
                            null,
                            LocalDate.of(jahr, 8, 3),
                            null,
                            null,
                            new Ziel(besitzer, kategorien.finde(kategorie).orElseThrow()),
                            List.of(),
                            false,
                            false,
                            List.of())));
            return true;
        });
        return dokument;
    }

    private void herkunft(UUID dokument, String art) {
        UUID quelle = daten.neu(
                art.equals("postfach")
                        ? "insert into quelle (art, name, besitz, person_id) values ('postfach', gen_random_uuid(), 'person', ?) returning id"
                        : "insert into quelle (art, name, pfad) select 'ordner', id, id from gen_random_uuid() id where ?::uuid is not null returning id",
                erika);
        daten.aendere(
                "insert into herkunft (dokument_id, quelle_id, externer_schluessel) values (?, ?, 'x')",
                dokument,
                quelle);
    }

    private Map<String, Object> regel(
            @Nullable UUID ort,
            @Nullable String kategorie,
            @Nullable String besitz,
            @Nullable UUID person,
            @Nullable Integer jahr) {
        Map<String, Object> regel = new HashMap<>();
        regel.put("ort", ort);
        regel.put("kategorie", kategorie);
        regel.put("besitz", besitz);
        regel.put("person", person);
        regel.put("jahr", jahr);
        return regel;
    }

    private String legeAn(
            UUID ort,
            @Nullable String kategorie,
            @Nullable String besitz,
            @Nullable UUID person,
            @Nullable Integer jahr,
            int status)
            throws Exception {
        return sende(erika, "POST", "/api/papierregeln", regel(ort, kategorie, besitz, person, jahr), status);
    }

    private List<Papierregel> regeln(UUID ich) throws Exception {
        return Arrays.asList(json.readValue(sende(ich, "GET", "/api/papierregeln", null, 200), Papierregel[].class));
    }

    private Map<String, Object> blatt(UUID dokument, @Nullable UUID ort) {
        Map<String, Object> blatt = new HashMap<>(Map.of("nummer", daten.nummer(dokument)));
        blatt.put("ort", ort);
        return blatt;
    }

    @SafeVarargs
    private void hefteAb(UUID ich, String zustand, int status, Map<String, Object>... blaetter) throws Exception {
        sende(ich, "POST", "/api/abheften", Map.of("dokumente", blaetter, "zustand", zustand), status);
    }

    private Abheftliste liste(UUID ich, String filter) throws Exception {
        return json.readValue(sende(ich, "GET", "/api/abheften" + filter, null, 200), Abheftliste.class);
    }

    private List<Long> nummern(UUID ich, String filter) throws Exception {
        return liste(ich, filter).dokumente().stream().map(Dokument::nummer).toList();
    }

    private String adresse(UUID dokument) {
        return "/api/dokumente/" + daten.nummer(dokument) + "/original";
    }

    private Papieroriginal original(UUID dokument) throws Exception {
        String antwort = sende(erika, "GET", "/api/dokumente/" + daten.nummer(dokument), null, 200);
        return json.treeToValue(json.readTree(antwort).get("dokument"), Dokument.class)
                .original();
    }

    private String ort(UUID dokument) throws Exception {
        return original(dokument).ort().getLast();
    }

    private @Nullable Neuigkeit meldung(UUID ich) throws Exception {
        return Arrays.stream(json.readValue(sende(ich, "GET", "/api/neuigkeiten", null, 200), Neuigkeit[].class))
                .filter(eine -> eine.art().equals("abzuheften"))
                .findFirst()
                .orElse(null);
    }

    private void nimmAbgelaufeneAn() throws Exception {
        var abschluss = vorschlaege.fuehreAus(new Auftrag(UUID.randomUUID(), Vorschlaege.NAME, Map.of(), 1));
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> abschluss.speichere());
            return true;
        });
    }

    /** Nach dem Start läuft sie einmal von selbst, siehe VorschlaegeTest. */
    private void warteAufTagesaufgabe() throws InterruptedException {
        long ende = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!Zugriff.alsDienst(
                () -> jdbc.sql("select exists (select from auftrag where art = ? and zustand = 'fertig')")
                        .param(Vorschlaege.NAME)
                        .query(Boolean.class)
                        .single())) {
            assertThat(System.nanoTime()).as("Die Tagesaufgabe lief nicht").isLessThan(ende);
            Thread.sleep(20);
        }
    }

    private String sende(UUID ich, String methode, String adresse, @Nullable Object inhalt, int status)
            throws Exception {
        var antwort = mockMvc.perform(request(HttpMethod.valueOf(methode), adresse)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(inhalt == null ? "" : json.writeValueAsString(inhalt))
                        .with(angemeldet(ich, Person.Rolle.NUTZER))
                        .with(csrf()))
                .andReturn()
                .getResponse();
        String text = antwort.getContentAsString(StandardCharsets.UTF_8);
        assertThat(antwort.getStatus())
                .as(methode + " " + adresse + ": " + text)
                .isEqualTo(status);
        return text;
    }
}
