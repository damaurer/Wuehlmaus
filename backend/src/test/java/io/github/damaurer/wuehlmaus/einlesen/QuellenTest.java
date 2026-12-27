package io.github.damaurer.wuehlmaus.einlesen;

import static io.github.damaurer.wuehlmaus.einlesen.BestandTest.warteBis;
import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dateiort;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Quellenart;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Quellenbesitz;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Besitz;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Ordnerwahl;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Quelle;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Unterordner;
import io.github.damaurer.wuehlmaus.einlesen.QuellenController.GeaenderteQuelle;
import io.github.damaurer.wuehlmaus.einlesen.QuellenController.NeueQuelle;
import io.github.damaurer.wuehlmaus.einlesen.QuellenController.Schalterstellung;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** Überwachte Ordner vom Einrichten bis zum Dokument, mit echten Ordnern. */
@SpringBootTest(
        properties = {
            "wuehlmaus.eingang.takt=50ms",
            "wuehlmaus.bestand.takt=100ms",
            "wuehlmaus.bestand.durchsicht=300ms",
            "wuehlmaus.bestand.ruhe=200ms",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class QuellenTest {

    @TempDir
    private static Path ablage;

    @TempDir
    private static Path eingehaengt;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.ablage", ablage::toString);
        angaben.add("wuehlmaus.quellen.ordner", eingehaengt::toString);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private Originale originale;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Ordnerueberwachung ueberwachung;

    private Testdokumente daten;
    private UUID verwalter;
    private UUID max;

    /** Steht in jedem Namen und Inhalt, damit sich die Tests nicht ins Gehege kommen. */
    private String marke;

    @BeforeEach
    void beginne() {
        daten = new Testdokumente(jdbc);
        verwalter = Zugriff.alsDienst(() -> {
            jdbc.sql("""
                            insert into person (anmeldename, name, passwort_hash, rolle)
                            values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                            """).update();
            return jdbc.sql("select id from person where anmeldename = 'erika'")
                    .query(UUID.class)
                    .single();
        });
        max = daten.person("Max");
        marke = UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void einScannerImEigenenOrdnerLiefertOhneZutun() throws Exception {
        String name = "Scanner " + marke;
        legeAn(new NeueQuelle(Quellenart.EINGANGSORDNER, name, null, Besitz.PERSON, max), 204);
        assertThat(quelle(verwalter, name).pfad()).isEqualTo("Eingang/" + name);
        Path ordner = ablage.resolve("Eingang/" + name);
        warteBis(() -> assertThat(ordner).isDirectory());

        Files.writeString(ordner.resolve("Scan.txt"), "Brief " + marke);
        UUID dokument = warteAufDokument(name);
        assertThat(ordner).isEmptyDirectory();
        Einzelheiten einzelheiten = einzelheiten(max, dokument);
        assertThat(einzelheiten.eingeliefertVon()).isEqualTo("Max");
        assertThat(einzelheiten.eingaenge()).singleElement().satisfies(eingang -> {
            assertThat(eingang.quelle()).isEqualTo(Quellenart.EINGANGSORDNER);
            assertThat(eingang.name()).isEqualTo(name);
        });
        assertThat(alsDienst(() -> zuordnungen.quellenbesitz(dokument))).contains(new Quellenbesitz(name, max));

        // Bis zur Zuordnung sieht es nur Max, deshalb zählt es auch nur bei ihm.
        assertThat(quelle(max, name)).satisfies(quelle -> {
            assertThat(quelle.dokumente()).isOne();
            assertThat(quelle.neu()).isOne();
            assertThat(quelle.letztesDokumentAm()).isNotNull();
            assertThat(quelle.person().name()).isEqualTo("Max");
        });
        assertThat(quelle(verwalter, name).dokumente()).isZero();
        assertThat(alle(daten.person("Lina"))).extracting(Quelle::name).doesNotContain(name);
        warteBis(() -> assertThat(quelle(verwalter, name).nachgesehenAm()).isNotNull());
    }

    @Test
    void imEingehaengtenOrdnerBleibenDieDateienLiegen() throws Exception {
        Path handy = Files.createDirectories(eingehaengt.resolve(marke + "/Handy"));
        Files.createDirectories(handy.resolve("2024"));
        Files.writeString(handy.resolve("2024/alt.txt"), "Alt " + marke);
        Files.writeString(eingehaengt.resolve(marke + "/fremd.txt"), "Fremd " + marke);
        // Eine heruntergeladene Notfallmappe soll kein Dokument werden, das alle sehen.
        Files.writeString(handy.resolve("Notfallmappe.txt"), "Notfallmappe " + marke);
        alsDienst(() -> jdbc.sql("insert into ausgegebene_mappe (sha256) values (sha256(convert_to(?, 'UTF8')))")
                .param("Notfallmappe " + marke)
                .update());
        String name = "Fotos " + marke;
        legeAn(new NeueQuelle(Quellenart.ORDNER, name, marke + "/Handy", Besitz.GEMEINSAM, null), 204);

        UUID alt = warteAufDokument(name);
        warteBis(() -> assertThat(quelle(verwalter, name).nachgesehenAm()).isNotNull());
        Files.writeString(handy.resolve("neu.txt"), "Neu " + marke);
        warteBis(() -> assertThat(quelle(verwalter, name))
                .extracting(Quelle::dokumente, Quelle::neu, Quelle::problem)
                .containsExactly(2L, 1L, null));

        assertThat(handy.resolve("2024/alt.txt")).hasContent("Alt " + marke);
        assertThat(einzelheiten(verwalter, alt).dateien())
                .singleElement()
                .extracting(Dateiort::pfad, Dateiort::eigene, Dateiort::quelle)
                .containsExactly("2024/alt.txt", false, name);
        assertThat(Zugriff.alsPerson(verwalter, () -> {
                    try (var inhalt = originale.oeffne(originale.zu(alt).getFirst())) {
                        return new String(inhalt.readAllBytes());
                    }
                }))
                .isEqualTo("Alt " + marke);
        assertThat(alsDienst(() -> zuordnungen.quellenbesitz(alt))).contains(new Quellenbesitz(name, null));
        assertThat(anzahl("select count(*) from datei where sha256 = sha256(convert_to(?, 'UTF8'))", "Fremd " + marke))
                .isZero();
    }

    @Test
    void einLeererOrdnerHeisstNichtDassAllesGeloeschtIst() throws Exception {
        Path ordner = Files.createDirectories(eingehaengt.resolve(marke));
        Files.writeString(ordner.resolve("a.txt"), "Leer " + marke);
        String name = "Freigabe " + marke;
        legeAn(new NeueQuelle(Quellenart.ORDNER, name, marke, Besitz.INHALT, null), 204);
        UUID dokument = warteAufDokument(name);
        // Fehlt die Datei schon beim Lesen des Textes, gilt sie als vermisst, und der Ordner fällt nicht mehr auf.
        warteBis(() -> assertThat(anzahl("""
                        select count(*) from auftrag
                         where art = 'text_gewinnen' and zustand = 'fertig' and angaben ->> 'dokument' = ?
                        """, dokument.toString())).isOne());

        Files.move(ordner.resolve("a.txt"), eingehaengt.resolve(marke + ".txt"));
        warteBis(() -> assertThat(problem(name)).contains("ist leer, obwohl"));
        assertThat(ueberwachung.hinweis()).isPresent();
        assertThat(einzelheiten(verwalter, dokument).dateien().getFirst().vermisstSeit())
                .isNull();

        Files.delete(ordner);
        warteBis(() -> assertThat(problem(name)).contains("lässt sich nicht lesen"));
        Files.createDirectory(ordner);
        Files.move(eingehaengt.resolve(marke + ".txt"), ordner.resolve("a.txt"));
        warteBis(() -> assertThat(quelle(verwalter, name).problem()).isNull());
    }

    @Test
    void halbGeschriebeneDateienWartenAufIhrEnde() throws Exception {
        String name = "Langsam " + marke;
        legeAn(new NeueQuelle(Quellenart.EINGANGSORDNER, name, null, Besitz.INHALT, null), 204);
        Path scan = ablage.resolve("Eingang/" + name + "/Scan.pdf");
        warteBis(() -> assertThat(scan.getParent()).isDirectory());
        String anfang = "%PDF-1.7\n" + marke + "\n";
        Files.writeString(scan, anfang);
        // Mehrmals nachgesehen, aber nie aufgenommen.
        warteBis(() -> assertThat(anzahl("""
                        select count(*) from auftrag a join fund f on f.id::text = a.angaben ->> 'fund'
                         where f.pfad = ? and a.art = 'datei_aufnehmen' and a.zustand = 'fertig'
                        """, "Eingang/" + name + "/Scan.pdf")).isGreaterThan(3));
        assertThat(scan).hasContent(anfang);
        assertThat(quelle(verwalter, name).dokumente()).isZero();

        Files.writeString(scan, anfang + "%%EOF");
        UUID ganz = warteAufDokument(name);
        assertThat(anzahl(
                        "select count(*) from datei where dokument_id = cast(? as uuid) and groesse = 23",
                        ganz.toString()))
                .isOne();

        // Kommt nichts mehr, ist sie beschädigt, und auch das soll jemand erfahren.
        Files.writeString(scan, anfang + "abgebrochen");
        String fund = "select count(*) from fund where pfad = ?";
        warteBis(() -> assertThat(anzahl(fund, "Eingang/" + name + "/Scan.pdf")).isOne());
        alsDienst(() -> jdbc.sql("update fund set unveraendert_seit = now() - interval '2 hours' where pfad = ?")
                .param("Eingang/" + name + "/Scan.pdf")
                .update());
        warteBis(() -> assertThat(quelle(verwalter, name).dokumente()).isEqualTo(2));
    }

    @Test
    void abgeschaltetBleibtAllesLiegen() throws Exception {
        String scanner = "Aus " + marke;
        legeAn(new NeueQuelle(Quellenart.EINGANGSORDNER, scanner, null, Besitz.INHALT, null), 204);
        Path eingehaengter = Files.createDirectories(eingehaengt.resolve(marke));
        String fotos = "Auch aus " + marke;
        legeAn(new NeueQuelle(Quellenart.ORDNER, fotos, marke, Besitz.INHALT, null), 204);
        Path eigener = ablage.resolve("Eingang/" + scanner);
        warteBis(() -> assertThat(eigener).isDirectory());
        for (String name : List.of(scanner, fotos)) {
            schalte(verwalter, Rolle.VERWALTER, name, false, 204);
        }
        Files.writeString(eigener.resolve("a.txt"), "Eigener " + marke);
        Files.writeString(eingehaengter.resolve("b.txt"), "Eingehängter " + marke);
        // Eine andere Quelle läuft weiter, der Eingang darüber holt nichts aus dem abgeschalteten Ordner.
        String andere = "An " + marke;
        legeAn(new NeueQuelle(Quellenart.EINGANGSORDNER, andere, null, Besitz.INHALT, null), 204);
        warteBis(() -> assertThat(ablage.resolve("Eingang/" + andere)).isDirectory());
        Files.writeString(ablage.resolve("Eingang/" + andere + "/c.txt"), "Andere " + marke);
        warteAufDokument(andere);
        assertThat(eigener.resolve("a.txt")).exists();
        assertThat(quelle(verwalter, scanner).dokumente()
                        + quelle(verwalter, fotos).dokumente())
                .isZero();

        for (String name : List.of(scanner, fotos)) {
            schalte(verwalter, Rolle.VERWALTER, name, true, 204);
            warteAufDokument(name);
        }
        assertThat(alsDienst(() -> jdbc.sql("select art from protokoll where vorgang_id = ? order by id")
                        .param(quelle(verwalter, scanner).id())
                        .query(String.class)
                        .list()))
                .containsExactly("quelle_angelegt", "quelle_abgeschaltet", "quelle_eingeschaltet");
    }

    @Test
    void einBesitzerGiltFuerWasDanachKommt() throws Exception {
        String name = "Fax " + marke;
        legeAn(new NeueQuelle(Quellenart.EINGANGSORDNER, name, null, Besitz.INHALT, null), 204);
        Quelle quelle = quelle(verwalter, name);
        var neu = new GeaenderteQuelle("Faxgerät " + marke, Besitz.PERSON, max);
        sende(put("/api/quellen/" + quelle.id()), neu, max, Rolle.NUTZER, 403);
        sende(put("/api/quellen/" + quelle.id()), neu, verwalter, Rolle.VERWALTER, 204);
        assertThat(quelle(max, "Faxgerät " + marke)).satisfies(geaendert -> {
            assertThat(geaendert.besitz()).isEqualTo(Besitz.PERSON);
            // Der Scanner schreibt weiter dorthin.
            assertThat(geaendert.pfad()).isEqualTo("Eingang/" + name);
        });
        // Eingang und Bestand gehören niemandem.
        UUID eingang = quelle(verwalter, "Eingang").id();
        assertThat(sende(put("/api/quellen/" + eingang), neu, verwalter, Rolle.VERWALTER, 400))
                .contains("quellen.fehler.fest");
    }

    @Test
    void nurDerVerwalterRichtetEtwasEin() throws Exception {
        sende(
                post("/api/quellen"),
                new NeueQuelle(Quellenart.EINGANGSORDNER, "Nein " + marke, null, Besitz.INHALT, null),
                max,
                Rolle.NUTZER,
                403);
        schalte(max, Rolle.NUTZER, "Eingang", false, 403);
        mockMvc.perform(get("/api/quellen/ordner").with(angemeldet(max, Rolle.NUTZER)))
                .andExpect(status().isForbidden());
    }

    @Test
    void wasNichtGehtSagtWarum() throws Exception {
        Files.createDirectories(eingehaengt.resolve(marke + "/innen"));
        String name = "Eindeutig " + marke;
        legeAn(new NeueQuelle(Quellenart.ORDNER, name, marke + "/innen", Besitz.INHALT, null), 204);
        assertThat(legeAn(
                        new NeueQuelle(Quellenart.EINGANGSORDNER, name.toUpperCase(), null, Besitz.INHALT, null), 409))
                .contains("quellen.fehler.nameVergeben");
        assertThat(legeAn(new NeueQuelle(Quellenart.EINGANGSORDNER, "Eingang", null, Besitz.INHALT, null), 409))
                .contains("quellen.fehler.nameVergeben");
        for (String pfad : List.of("", marke, marke + "/innen")) {
            assertThat(legeAn(new NeueQuelle(Quellenart.ORDNER, "Quer " + marke, pfad, Besitz.INHALT, null), 409))
                    .contains("quellen.fehler.ueberschneidung");
        }
        assertThat(legeAn(
                        new NeueQuelle(Quellenart.ORDNER, "Fehlt " + marke, marke + "/fehlt", Besitz.INHALT, null),
                        409))
                .contains("quellen.problem.nichtLesbar");
        legeAn(new NeueQuelle(Quellenart.ORDNER, "Hinaus " + marke, "../andere", Besitz.INHALT, null), 404);
        assertThat(legeAn(new NeueQuelle(Quellenart.EINGANGSORDNER, "  ", null, Besitz.INHALT, null), 400))
                .contains("quellen.fehler.nameLaenge");
        assertThat(legeAn(new NeueQuelle(Quellenart.EINGANGSORDNER, "Wem " + marke, null, Besitz.PERSON, null), 400))
                .contains("quellen.fehler.personFehlt");
    }

    @Test
    void zurWahlStehenOrdnerAberNichtDieEigeneAblage() throws Exception {
        Path oben = Files.createDirectories(eingehaengt.resolve(marke));
        for (String name : List.of("b", "A", ".versteckt", "Ablage", "Sicherung")) {
            Files.createDirectory(oben.resolve(name));
        }
        Files.writeString(oben.resolve("datei.txt"), "x");
        Files.createFile(oben.resolve("Ablage/.wuehlmaus-ablage"));
        Files.createFile(oben.resolve("Sicherung/.wuehlmaus-sicherung"));
        Files.createDirectory(oben.resolve("Ablage/Archiv"));
        String antwort = mockMvc.perform(
                        get("/api/quellen/ordner").param("pfad", marke).with(angemeldet(verwalter, Rolle.VERWALTER)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(json.readValue(antwort, Ordnerwahl.class))
                .isEqualTo(new Ordnerwahl(
                        true, List.of(new Unterordner("A", marke + "/A"), new Unterordner("b", marke + "/b"))));
        for (String eigener : List.of("Ablage", "Ablage/Archiv", "Sicherung")) {
            assertThat(legeAn(
                            new NeueQuelle(
                                    Quellenart.ORDNER, "Eigene " + marke, marke + "/" + eigener, Besitz.INHALT, null),
                            409))
                    .contains("quellen.problem.eigenerOrdner");
        }
        // Liegt sie weiter unten, bleibt sie außen vor.
        Files.writeString(oben.resolve("Ablage/Archiv/brief.txt"), "Archiviert " + marke);
        legeAn(new NeueQuelle(Quellenart.ORDNER, "Alles " + marke, marke, Besitz.INHALT, null), 204);
        warteBis(() ->
                assertThat(quelle(verwalter, "Alles " + marke).nachgesehenAm()).isNotNull());
        assertThat(anzahl("select count(*) from fund where pfad like 'Ablage/%' and pfad <> ?", ""))
                .isZero();
    }

    private String legeAn(NeueQuelle neu, int erwartet) throws Exception {
        return sende(post("/api/quellen"), neu, verwalter, Rolle.VERWALTER, erwartet);
    }

    private void schalte(UUID ich, Rolle rolle, String name, boolean aktiv, int erwartet) throws Exception {
        sende(
                put("/api/quellen/" + quelle(verwalter, name).id() + "/aktiv"),
                new Schalterstellung(aktiv),
                ich,
                rolle,
                erwartet);
    }

    private String sende(MockHttpServletRequestBuilder aufruf, Object inhalt, UUID ich, Rolle rolle, int erwartet)
            throws Exception {
        return mockMvc.perform(aufruf.with(angemeldet(ich, rolle))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(inhalt)))
                .andExpect(status().is(erwartet))
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private List<Quelle> alle(UUID ich) throws Exception {
        String antwort = mockMvc.perform(get("/api/quellen").with(angemeldet(ich, Rolle.NUTZER)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return Arrays.asList(json.readValue(antwort, Quelle[].class));
    }

    private Quelle quelle(UUID ich, String name) {
        try {
            return alle(ich).stream()
                    .filter(quelle -> quelle.name().equals(name))
                    .findFirst()
                    .orElseThrow();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private String problem(String name) {
        Text problem = quelle(verwalter, name).problem();
        return problem == null ? "" : Deutsch.von(problem);
    }

    /** Das erste Dokument aus dieser Quelle. */
    private UUID warteAufDokument(String quelle) throws Exception {
        String erstes = """
                select h.dokument_id from herkunft h join quelle q on q.id = h.quelle_id
                 where q.name = ? order by h.eingegangen_am, h.id limit 1
                """;
        warteBis(() -> assertThat(dokument(erstes, quelle)).isNotNull());
        return dokument(erstes, quelle);
    }

    private @Nullable UUID dokument(String sql, String quelle) {
        return alsDienst(
                () -> jdbc.sql(sql).param(quelle).query(UUID.class).optional().orElse(null));
    }

    private Einzelheiten einzelheiten(UUID ich, UUID dokument) {
        long nummer = daten.nummer(dokument);
        return Zugriff.alsPerson(ich, () -> dokumente.einzelheiten(ich, nummer));
    }

    private long anzahl(String sql, String wert) {
        return alsDienst(() -> jdbc.sql(sql).param(wert).query(Long.class).single());
    }

    private static <T> T alsDienst(ScopedValue.CallableOp<T, RuntimeException> arbeit) {
        return Zugriff.alsDienst(arbeit);
    }
}
