package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Ortsinhalte.Ortsinhalt;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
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
import tools.jackson.databind.json.JsonMapper;

/** Etiketten für Ablageorte und was jemand sieht, der eines scannt. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class EtikettenTest {

    private static final int PUNKTE_JE_ZOLL = 200;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private Testdokumente daten;
    private String haus;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        haus = "Haus " + UUID.randomUUID();
        erika = daten.person("Erika");
        max = daten.person("Max");
    }

    /** Sie gelten sonst auch für Dokumente anderer Tests. */
    @AfterEach
    void entferneRegeln() {
        daten.aendere("delete from papierregel");
    }

    @Test
    void derGedruckteCodeFuehrtZumRichtigenOrtUndEnthaeltSonstNichts() throws Exception {
        List<Long> orte = LongStream.range(0, Etiketten.JE_REIHE * Etiketten.REIHEN + 1)
                .mapToObj(nr -> nummer(daten.ort(haus + nr, "Ordner Größe " + nr)))
                .toList();
        try (PDDocument pdf = Loader.loadPDF(etiketten(200, orte).getContentAsByteArray())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            assertThat(new PDFTextStripper().getText(pdf))
                    .contains("Ordner Größe 0")
                    .contains("Ordner Größe 16");
            BufferedImage erstes = drucke(pdf, 0);
            for (int platz : new int[] {0, 3, 12, 15}) {
                assertThat(lies(erstes, platz)).isEqualTo("http://wuehlmaus.local:8480/ablageorte/" + orte.get(platz));
            }
            assertThat(lies(drucke(pdf, 1), 0)).endsWith("/ablageorte/" + orte.getLast());
        }
    }

    @Test
    void auchLangeUndFremdeNamenPassenDarauf() throws Exception {
        List<Long> orte = List.of(
                nummer(daten.ort(haus, "Donaudampfschifffahrtsgesellschaftskapitänsmützenablagefach")),
                nummer(daten.ort(haus + "W", "W".repeat(60))),
                nummer(daten.ort(haus + "k", "Папка 📁 文件")));
        try (PDDocument pdf = Loader.loadPDF(etiketten(200, orte).getContentAsByteArray())) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Donau", "WW…", "Папка ? ??");
            BufferedImage blatt = drucke(pdf, 0);
            for (int platz = 0; platz < orte.size(); platz++) {
                assertThat(lies(blatt, platz)).endsWith("/" + orte.get(platz));
            }
        }
    }

    @Test
    void ohneOrtOderFuerEntfernteGibtEsKeinEtikett() throws Exception {
        UUID ort = daten.ort(haus);
        long nummer = nummer(ort);
        etiketten(400, List.of());
        etiketten(404, List.of(nummer, 999_999_999L));
        daten.aendere("update ort set entfernt_am = now() where id = ?", ort);
        etiketten(404, List.of(nummer));
        antwort(erika, nummer, "", 404);
    }

    @Test
    void ohneAnmeldungAntwortetJederCodeGleich() throws Exception {
        for (long nummer : new long[] {nummer(daten.ort(haus)), 999_999_999}) {
            for (String adresse : List.of("/api/orte/" + nummer + "/inhalt", "/api/orte/etiketten?ort=" + nummer)) {
                MockHttpServletResponse antwort =
                        mockMvc.perform(get(adresse)).andReturn().getResponse();
                assertThat(antwort.getStatus()).as(adresse).isEqualTo(401);
                assertThat(antwort.getContentAsString(StandardCharsets.UTF_8))
                        .doesNotContain(haus)
                        .doesNotContain(String.valueOf(nummer));
            }
        }
    }

    @Test
    void derInhaltUmfasstAllesDarinAberNurSichtbares() throws Exception {
        UUID ordner = daten.ort(haus, "Ordner 5");
        UUID register =
                daten.neu("insert into ort (eltern_id, name, art) values (?, 'A', 'register') returning id", ordner);
        UUID imOrdner = bestaetigt(erika, ordner);
        UUID imRegister = bestaetigt(erika, register);
        UUID vonMax = bestaetigt(max, register);
        UUID geheim = bestaetigt(max, ordner);
        daten.beschraenkeDokument(geheim, max);
        bestaetigt(erika, daten.ort(haus + " anderes"));

        Ortsinhalt eigene = inhalt(erika, nummer(ordner), "");
        assertThat(eigene.pfad()).containsExactly(haus, "Ordner 5");
        assertThat(nummern(eigene.liegtHier().dokumente()))
                .containsExactly(daten.nummer(imRegister), daten.nummer(imOrdner));
        assertThat(eigene.liegtHier().gesamt()).isEqualTo(2);
        assertThat(eigene.weitere()).as("nur was Erika sehen darf").isOne();
        Ortsinhalt alle = inhalt(erika, nummer(ordner), "?alle=true");
        assertThat(nummern(alle.liegtHier().dokumente()))
                .contains(daten.nummer(vonMax))
                .hasSize(3);
        assertThat(alle.weitere()).isZero();
        assertThat(inhalt(max, nummer(ordner), "").liegtHier().gesamt()).isEqualTo(2);
        assertThat(nummern(inhalt(erika, nummer(register), "").liegtHier().dokumente()))
                .containsExactly(daten.nummer(imRegister));
        assertThat(inhalt(erika, nummer(ordner), "?seite=1").liegtHier().dokumente())
                .isEmpty();
    }

    @Test
    void werDasEtikettScanntBestaetigtMehrereBlaetter() throws Exception {
        UUID ordner = daten.ort(haus, "Bank");
        UUID kategorie = daten.neu("select id from kategorie where name = 'Bank'");
        daten.aendere(
                "insert into papierregel (ort_id, kategorie_id, besitz, person_id) values (?, ?, 'person', ?)",
                ordner,
                kategorie,
                erika);
        UUID archiv = daten.neu(
                "insert into ordner (name, person_id) values (gen_random_uuid()::text, ?) returning id", erika);
        UUID bank = daten.neu(
                "insert into ordner (eltern_id, name, kategorie_id) values (?, 'Bank', ?) returning id",
                archiv,
                kategorie);
        UUID jahr = daten.neu("insert into ordner (eltern_id, name) values (?, '2025') returning id", bank);
        List<Long> blaetter = List.of(papier(jahr), papier(jahr));

        Ortsinhalt vorher = inhalt(erika, nummer(ordner), "");
        assertThat(nummern(vorher.fehltNoch().dokumente())).containsExactlyElementsOf(blaetter);
        assertThat(vorher.liegtHier().gesamt()).isZero();
        assertThat(inhalt(erika, nummer(daten.ort(haus + " leer")), "")
                        .fehltNoch()
                        .anzahl())
                .isZero();
        assertThat(inhalt(max, nummer(ordner), "").weitere()).isEqualTo(2);

        String inhalt = blaetter.stream()
                .map(nr -> "{\"nummer\": " + nr + ", \"ort\": \"" + ordner + "\"}")
                .collect(Collectors.joining(",", "{\"zustand\": \"BESTAETIGT\", \"dokumente\": [", "]}"));
        assertThat(mockMvc.perform(post("/api/abheften")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(inhalt)
                                .with(angemeldet(erika, Person.Rolle.NUTZER))
                                .with(csrf()))
                        .andReturn()
                        .getResponse()
                        .getStatus())
                .isEqualTo(204);
        Ortsinhalt nachher = inhalt(erika, nummer(ordner), "");
        assertThat(nachher.fehltNoch().anzahl()).isZero();
        assertThat(nachher.liegtHier().gesamt()).isEqualTo(2);
    }

    private long papier(UUID ordner) {
        UUID dokument = daten.dokument(ordner, erika);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        daten.aendere("insert into original (dokument_id, zustand) values (?, 'unbekannt')", dokument);
        return daten.nummer(dokument);
    }

    private UUID bestaetigt(UUID besitzer, UUID ort) {
        UUID dokument = daten.dokument(daten.ordner(null), besitzer);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, besitzer);
        daten.aendere(
                "insert into original (dokument_id, zustand, ort_id, bestaetigt_von, bestaetigt_am) values (?, 'bestaetigt', ?, ?, now())",
                dokument,
                ort,
                besitzer);
        return dokument;
    }

    private long nummer(UUID ort) {
        return Zugriff.alsDienst(() -> jdbc.sql("select nummer from ort where id = ?")
                .param(ort)
                .query(Long.class)
                .single());
    }

    private static List<Long> nummern(List<Dokument> dokumente) {
        return dokumente.stream().map(Dokument::nummer).toList();
    }

    private Ortsinhalt inhalt(UUID ich, long nummer, String filter) throws Exception {
        return json.readValue(antwort(ich, nummer, filter, 200), Ortsinhalt.class);
    }

    private String antwort(UUID ich, long nummer, String filter, int status) throws Exception {
        MockHttpServletResponse antwort = mockMvc.perform(
                        get("/api/orte/" + nummer + "/inhalt" + filter).with(angemeldet(ich, Person.Rolle.NUTZER)))
                .andReturn()
                .getResponse();
        assertThat(antwort.getStatus()).isEqualTo(status);
        return antwort.getContentAsString(StandardCharsets.UTF_8);
    }

    private MockHttpServletResponse etiketten(int status, List<Long> orte) throws Exception {
        MockHttpServletResponse antwort = mockMvc.perform(get("/api/orte/etiketten")
                        .param("ort", orte.stream().map(String::valueOf).collect(Collectors.joining(",")))
                        .header("Host", "wuehlmaus.local:8480")
                        .with(angemeldet(erika, Person.Rolle.NUTZER)))
                .andReturn()
                .getResponse();
        assertThat(antwort.getStatus()).isEqualTo(status);
        return antwort;
    }

    private static BufferedImage drucke(PDDocument pdf, int blatt) throws Exception {
        return new PDFRenderer(pdf).renderImageWithDPI(blatt, PUNKTE_JE_ZOLL);
    }

    /** Nur was innerhalb der Schnittmarken liegt, so wie nach dem Ausschneiden. */
    private static String lies(BufferedImage blatt, int platz) throws Exception {
        float massstab = PUNKTE_JE_ZOLL / 72f;
        int breite = (int) (Etiketten.BREITE * massstab);
        int hoehe = (int) (Etiketten.HOEHE * massstab);
        int x = (int) (Etiketten.links(platz) * massstab);
        int y = blatt.getHeight() - (int) (Etiketten.unten(platz) * massstab) - hoehe;
        int[] punkte = blatt.getRGB(x, y, breite, hoehe, null, 0, breite);
        return new MultiFormatReader()
                .decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(breite, hoehe, punkte))))
                .getText();
    }
}
