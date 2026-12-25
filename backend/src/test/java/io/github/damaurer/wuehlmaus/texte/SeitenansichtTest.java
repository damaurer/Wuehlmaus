package io.github.damaurer.wuehlmaus.texte;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.ByteArrayInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Ein echtes Dokument aus dem Bestand, so wie es die Oberfläche abruft. */
@SpringBootTest(
        properties = {
            "wuehlmaus.bestand.takt=100ms",
            "wuehlmaus.bestand.durchsicht=500ms",
            "wuehlmaus.bestand.ruhe=200ms",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class SeitenansichtTest {

    private static final String PFAD = "Behörden/Bescheid für Müll.pdf";

    @TempDir
    private static Path bestand;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.bestand.ordner", bestand::toString);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    private UUID erika;
    private String adresse;

    @BeforeEach
    void legeAn() throws Exception {
        erika = Zugriff.alsDienst(() -> {
            jdbc.sql("""
                            insert into person (anmeldename, name, passwort_hash, rolle)
                            values ('erika', 'Erika', 'hash', 'verwalter') on conflict do nothing
                            """).update();
            return jdbc.sql("select id from person where anmeldename = 'erika'")
                    .query(UUID.class)
                    .single();
        });
        Path datei = bestand.resolve(PFAD);
        if (Files.notExists(datei)) {
            Files.createDirectories(datei.getParent());
            Files.copy(DateileserTest.datei("brief.pdf"), datei);
            Files.writeString(bestand.resolve("notiz.txt"), "Kein festes Blatt");
        }
        adresse = "/api/dokumente/" + nummer(PFAD);
    }

    @Test
    void zeigtOrtHerkunftUndInhalt() throws Exception {
        hole(erika, adresse)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dokument.titel").value("Bescheid für Müll"))
                .andExpect(jsonPath("$.dokument.pfad").value(PFAD))
                .andExpect(jsonPath("$.eingeliefertVon").value("Erika"))
                .andExpect(jsonPath("$.dateien[0].eigene").value(false))
                .andExpect(jsonPath("$.eingaenge[0].quelle").value("BESTAND"));
        hole(erika, adresse + "/inhalt")
                .andExpect(jsonPath("$.ergebnis").value("GELESEN"))
                .andExpect(jsonPath("$.seiten").value(2))
                .andExpect(jsonPath("$.alsBild").value(true));
        hole(erika, adresse + "/seiten/2")
                .andExpect(jsonPath("$.text").value("Zweite Seite mit Rechtsbehelfsbelehrung."))
                .andExpect(jsonPath("$.woerter.length()").value(4))
                .andExpect(jsonPath("$.woerter[1][0]").value(7))
                .andExpect(jsonPath("$.woerter[1][1]").value(12));
        hole(erika, adresse + "/seiten/3").andExpect(status().isNotFound());
        hole(erika, "/api/dokumente/" + nummer("notiz.txt") + "/inhalt")
                .andExpect(jsonPath("$.alsBild").value(false));
    }

    @Test
    void zeichnetSeitenUndGibtDasOriginalUnveraendertHeraus() throws Exception {
        byte[] seite = hole(erika, adresse + "/seiten/2/bild")
                .andExpect(content().contentType("image/jpeg"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(ImageIO.read(new ByteArrayInputStream(seite)).getHeight()).isGreaterThan(2000);
        hole(erika, adresse + "/vorschau").andExpect(content().contentType("image/jpeg"));

        String name = hole(erika, adresse + "/datei")
                .andExpect(content().bytes(Files.readAllBytes(bestand.resolve(PFAD))))
                .andExpect(content().contentType("application/octet-stream"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andReturn()
                .getResponse()
                .getHeader("Content-Disposition");
        assertThat(URLDecoder.decode(name, StandardCharsets.UTF_8)).contains("Bescheid für Müll.pdf");
    }

    @Test
    void ohneDateiGibtEsEineErklaerungUndDenTextTrotzdem() throws Exception {
        Path datei = Files.writeString(bestand.resolve("fluechtig.txt"), "bald weg");
        String weg = "/api/dokumente/" + nummer("fluechtig.txt");
        Files.delete(datei);

        hole(erika, weg + "/datei")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.text")
                        .value(Deutsch.lautet(equalTo("Die Datei liegt nicht mehr dort, wo sie war."))));
        hole(erika, weg + "/seiten/1/bild").andExpect(status().isServiceUnavailable());
        hole(erika, weg + "/seiten/1").andExpect(jsonPath("$.text").value("bald weg"));
    }

    /** Vom Einlesen bis zu dem, was die Oberfläche bekommt. */
    @Test
    void zeigtBeiERechnungenDieDatenUndWasIhnenWiderspricht() throws Exception {
        Path xml = Testrechnungen.beispiel("xrechnung-ubl-discount.xml");
        Files.copy(xml, bestand.resolve("xrechnung.xml"));
        Testrechnungen.pdf(
                bestand.resolve("zugferd.pdf"),
                "factur-x.xml",
                Files.readAllBytes(xml),
                "Rechnungsnummer 2026-000144 vom 09.08.2026",
                "Rechnungsbetrag 2.179,53 EUR, noch zu zahlen 1.680,00 EUR",
                "Bitte auf das Konto DE89 3704 0044 0532 0130 00");

        String nurDaten = "/api/dokumente/" + nummer("xrechnung.xml");
        hole(erika, nurDaten + "/inhalt")
                .andExpect(jsonPath("$.rechnungsseite").value(1))
                .andExpect(jsonPath("$.alsBild").value(false));
        hole(erika, nurDaten + "/seiten/1")
                .andExpect(jsonPath("$.text").value(containsString("Zahlbetrag: 1.680,00 EUR")));
        hole(erika, nurDaten + "/widersprueche")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        String beides = "/api/dokumente/" + nummer("zugferd.pdf");
        hole(erika, beides + "/inhalt")
                .andExpect(jsonPath("$.seiten").value(2))
                .andExpect(jsonPath("$.rechnungsseite").value(2))
                .andExpect(jsonPath("$.alsBild").value(true));
        hole(erika, beides + "/seiten/1/bild").andExpect(status().isOk());
        hole(erika, beides + "/seiten/2/bild").andExpect(status().isNotFound());
        hole(erika, beides + "/widersprueche")
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].feld").value("IBAN"))
                .andExpect(jsonPath("$[0].inDaten").value("DE02 1203 0000 0000 2020 51"))
                .andExpect(jsonPath("$[0].seite").value(2))
                .andExpect(jsonPath("$[0].aufSeite.wert").value("DE89 3704 0044 0532 0130 00"))
                .andExpect(jsonPath("$[0].aufSeite.seite").value(1));
        hole(erika, adresse + "/inhalt").andExpect(jsonPath("$.rechnungsseite").doesNotExist());
    }

    @Test
    void werEsNichtSehenDarfBekommtUeberallNichtGefunden() throws Exception {
        UUID max = new Testdokumente(jdbc).person("Max");
        for (String ziel : new String[] {"", "/inhalt", "/vorschau", "/seiten/1", "/seiten/1/bild", "/datei"}) {
            hole(max, adresse + ziel).andExpect(status().isNotFound());
        }
    }

    private ResultActions hole(UUID person, String ziel) throws Exception {
        return mockMvc.perform(get(ziel).with(angemeldet(person, Person.Rolle.NUTZER)));
    }

    /** Wartet, bis das Dokument gelesen ist. */
    private long nummer(String pfad) throws InterruptedException {
        long ende = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < ende) {
            var nummer = Zugriff.alsDienst(
                    () -> jdbc.sql("""
                            select nummer from dokument d join datei f on f.dokument_id = d.id
                              join textstand t on t.dokument_id = d.id where f.pfad = ?
                            """).param(pfad).query(Long.class).optional());
            if (nummer.isPresent()) {
                return nummer.get();
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Nicht eingelesen: " + pfad);
    }
}
