package io.github.damaurer.wuehlmaus.auftraege;

import static io.github.damaurer.wuehlmaus.auftraege.AuftraegeTest.warteBis;
import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Was der Verwalter sieht und tun kann, wenn Hintergrundarbeit endgültig gescheitert ist. */
@SpringBootTest(properties = "wuehlmaus.auftraege.nachfrage=20ms")
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class GescheiterteAuftraegeTest {

    private static final String LISTE = "/api/auftraege/gescheitert";
    private static final String GEHEIM = "Kündigung Müller.pdf";

    private interface Arbeit {
        Abschluss fuehreAus() throws Exception;
    }

    private static volatile Arbeit arbeit;

    private record Probe(String name) implements Auftragsart {

        @Override
        public Text bezeichnung() {
            return Text.von("auftrag.art.textGewinnen");
        }

        @Override
        public Abschluss fuehreAus(Auftrag auftrag) throws Exception {
            return arbeit.fuehreAus();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Arten {

        @Bean
        Auftragsart probe() {
            return new Probe("probe");
        }

        @Bean
        Auftragsart andere() {
            return new Probe("andere");
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Auftraege auftraege;

    @Autowired
    private Arbeiter arbeiter;

    @Autowired
    private Fehlerursachen ursachen;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private UUID verwalter;

    @BeforeEach
    void beginneLeer() {
        arbeiter.stop();
        arbeit = () -> Abschluss.NICHTS;
        verwalter = UUID.randomUUID();
        Zugriff.alsDienst(() -> {
            jdbc.sql("delete from auftrag").update();
            return jdbc.sql("""
                            insert into person (id, name, anmeldename, passwort_hash, rolle)
                            values (?, 'Verwalter', ?, 'x', 'verwalter')
                            """).params(verwalter, verwalter.toString()).update();
        });
    }

    @AfterEach
    void halteAn() {
        arbeiter.stop();
    }

    @Test
    void einGescheiterterErscheintLaeuftNachDemWiederholenUndVerschwindet() throws Exception {
        arbeit = () -> {
            throw new UncheckedIOException(new NoSuchFileException("/ablage/" + GEHEIM));
        };
        stelleEin("probe", Map.of("datei", GEHEIM));
        arbeiter.start();
        warteBis(() -> {
            ueberspringePausen();
            return anzahl("gescheitert") == 1;
        });

        String antwort = hole(0);
        assertThat(antwort).doesNotContain("Müller").doesNotContain("ablage/");
        JsonNode eintrag = json.readTree(antwort).get("eintraege").get(0);
        assertThat(eintrag.get("lage").asString()).isEqualTo("GESCHEITERT");
        assertThat(eintrag.get("versuche").asInt()).isEqualTo(Warteschlange.VERSUCHE);
        assertThat(eintrag.at("/bezeichnung/schluessel").asString()).isEqualTo("auftrag.art.textGewinnen");
        assertThat(eintrag.at("/ursache/schluessel").asString()).isEqualTo("auftrag.ursache.dateiFehlt");
        assertThat(eintrag.get("fehlerklassen").asString()).isEqualTo("UncheckedIOException, NoSuchFileException");

        AtomicInteger laeufe = new AtomicInteger();
        CountDownLatch weiter = new CountDownLatch(1);
        arbeit = () -> {
            laeufe.incrementAndGet();
            weiter.await();
            return Abschluss.NICHTS;
        };
        String versuch = "/" + eintrag.get("id").asString() + "/versuch";
        assertThat(sende(HttpMethod.POST, versuch)).isEqualTo(204);
        assertThat(sende(HttpMethod.POST, versuch)).as("zweites Tippen").isEqualTo(404);
        warteBis(() -> laeufe.get() == 1);
        JsonNode dabei = liste();
        assertThat(dabei.at("/eintraege/0/lage").asString()).isEqualTo("LAEUFT");
        assertThat(dabei.get("arten")).isEmpty();
        weiter.countDown();

        warteBis(() -> anzahl("fertig") == 1);
        assertThat(liste().get("gesamt").asInt()).isZero();
        assertThat(laeufe).hasValue(1);
        assertThat(protokoll()).containsExactly("auftrag_wiederholt probe 1");
    }

    @Test
    void scheitertEsWiederStehtDerNaechsteVersuchDa() throws Exception {
        UUID id = gescheitert("probe");
        arbeit = () -> {
            throw new IllegalStateException(GEHEIM);
        };
        sende(HttpMethod.POST, "/" + id + "/versuch");
        assertThat(liste().at("/eintraege/0/lage").asString()).isEqualTo("WARTET");
        arbeiter.start();

        warteBis(() -> anzahlMitFehler() == 1);
        JsonNode eintrag = liste().get("eintraege").get(0);
        assertThat(eintrag.get("lage").asString()).isEqualTo("PAUSE");
        assertThat(eintrag.get("versuche").asInt()).isEqualTo(1);
        assertThat(eintrag.hasNonNull("naechster")).isTrue();
        assertThat(eintrag.toString()).doesNotContain("Müller");
    }

    @Test
    void wiederholtAlleEinerArtUndNurDiese() throws Exception {
        gescheitert("probe");
        gescheitert("probe");
        gescheitert("andere");
        verwirf(gescheitert("probe"));

        assertThat(liste().get("arten"))
                .extracting(gruppe -> gruppe.get("art").asString() + " " + gruppe.get("anzahl"))
                .containsExactly("probe 2", "andere 1");
        String alle = "/versuch?art=probe";
        assertThat(sende(HttpMethod.POST, alle)).isEqualTo(200);
        assertThat(sende(HttpMethod.POST, alle)).isEqualTo(200);

        assertThat(anzahl("bereit")).isEqualTo(2);
        assertThat(anzahl("gescheitert")).isEqualTo(2);
        assertThat(protokoll()).containsExactly("auftrag_verworfen probe 1", "auftrag_wiederholt probe 2");
    }

    @Test
    void verworfeneFehlenInDerListeUndLaufenNurWiederWennJemandEsBeimDokumentVerlangt() throws Exception {
        UUID id = gescheitert("probe");
        Zugriff.alsDienst(() -> jdbc.sql("update auftrag set angaben = '{\"dokument\": \"eins\"}'")
                .update());

        assertThat(verwirf(id)).isEqualTo(204);
        assertThat(verwirf(id)).isEqualTo(404);
        assertThat(sende(HttpMethod.POST, "/" + id + "/versuch")).isEqualTo(404);
        assertThat(liste().get("gesamt").asInt()).isZero();
        assertThat(Zugriff.alsDienst(auftraege::hinweis)).isEmpty();
        assertThat(anzahl("gescheitert")).as("Das Dokument behält seinen Grund").isEqualTo(1);

        Zugriff.alsDienst(() -> {
            auftraege.versucheAlleErneut("probe");
            return null;
        });
        assertThat(anzahl("bereit")).as("nachts von selbst").isZero();
        assertThat(Zugriff.alsDienst(() -> auftraege.versucheErneut("probe", "dokument", "eins")))
                .isEqualTo(1);
        assertThat(anzahl("bereit")).isEqualTo(1);
    }

    @Test
    void blaettertDurchLangeListen() throws Exception {
        for (int i = 0; i <= GescheiterteAuftraege.JE_SEITE; i++) {
            gescheitert("probe");
        }

        assertThat(liste().get("gesamt").asInt()).isEqualTo(GescheiterteAuftraege.JE_SEITE + 1);
        assertThat(liste().get("eintraege")).hasSize(GescheiterteAuftraege.JE_SEITE);
        assertThat(json.readTree(hole(1)).get("eintraege")).hasSize(1);
    }

    @Test
    void werNichtVerwalterIstErfaehrtUndAendertNichts() throws Exception {
        UUID id = gescheitert("probe");
        for (var aufruf : List.of(
                request(HttpMethod.GET, LISTE),
                request(HttpMethod.POST, LISTE + "/versuch").param("art", "probe"),
                request(HttpMethod.POST, LISTE + "/" + id + "/versuch"),
                request(HttpMethod.DELETE, LISTE + "/" + id))) {
            var antwort = mockMvc.perform(
                            aufruf.with(angemeldet(verwalter, Rolle.NUTZER)).with(csrf()))
                    .andReturn()
                    .getResponse();
            assertThat(antwort.getStatus()).isEqualTo(403);
            assertThat(antwort.getContentAsString()).doesNotContain("probe").doesNotContain("textGewinnen");
        }
        assertThat(anzahl("gescheitert")).isEqualTo(1);
        assertThat(liste().get("gesamt").asInt()).isEqualTo(1);
    }

    @Test
    void erkenntHaeufigeUrsachen() {
        assertThat(ursachen.zu(new IOException(new AblageNichtErreichbar(GEHEIM))))
                .isEqualTo(Fehlerursache.ABLAGE_FEHLT);
        assertThat(ursachen.zu(new AccessDeniedException(GEHEIM))).isEqualTo(Fehlerursache.KEIN_RECHT);
        assertThat(ursachen.zu(new FileSystemException(GEHEIM, null, "No space left on device")))
                .isEqualTo(Fehlerursache.KEIN_PLATZ);
        assertThat(ursachen.zu(new IllegalStateException(new InterruptedException())))
                .isEqualTo(Fehlerursache.ZU_LANGSAM);
        assertThat(ursachen.zu(new IllegalStateException(new IOException(GEHEIM))))
                .isEqualTo(Fehlerursache.LESEN_SCHREIBEN);
        assertThat(ursachen.zu(new IllegalStateException(GEHEIM))).isEqualTo(Fehlerursache.UNBEKANNT);
    }

    private void stelleEin(String art, Map<String, String> angaben) {
        Zugriff.alsDienst(() -> auftraege.stelleEin(NeuerAuftrag.fuer(art).mitAngaben(angaben)));
    }

    private UUID gescheitert(String art) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("""
                        insert into auftrag (art, vorrang, braucht_llm, zustand, versuche, fruehestens_am, beendet_am)
                        values (?, 100, false, 'gescheitert', 5, now(), now()) returning id
                        """).param(art).query(UUID.class).single());
    }

    private String hole(int seite) throws Exception {
        return mockMvc.perform(request(HttpMethod.GET, LISTE)
                        .param("seite", Integer.toString(seite))
                        .with(angemeldet(verwalter, Rolle.VERWALTER)))
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private JsonNode liste() throws Exception {
        return json.readTree(hole(0));
    }

    private int sende(HttpMethod methode, String pfad) throws Exception {
        return mockMvc.perform(request(methode, LISTE + pfad)
                        .with(angemeldet(verwalter, Rolle.VERWALTER))
                        .with(csrf()))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private int verwirf(UUID id) throws Exception {
        return sende(HttpMethod.DELETE, "/" + id);
    }

    private List<String> protokoll() {
        return Zugriff.alsDienst(
                () -> jdbc.sql("""
                        select concat_ws(' ', art, nachher ->> 'auftragsart', nachher ->> 'anzahl') from protokoll
                         where person_id = ? order by zeit, id
                        """).param(verwalter).query(String.class).list());
    }

    private long anzahl(String zustand) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select count(*) from auftrag where zustand = ? and art in ('probe', 'andere')")
                        .param(zustand)
                        .query(Long.class)
                        .single());
    }

    private long anzahlMitFehler() {
        return Zugriff.alsDienst(() -> jdbc.sql("select count(*) from auftrag where letzter_fehler is not null")
                .query(Long.class)
                .single());
    }

    private void ueberspringePausen() {
        Zugriff.alsDienst(() -> jdbc.sql("update auftrag set fruehestens_am = now() where zustand = 'bereit'")
                .update());
    }
}
