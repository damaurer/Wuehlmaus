package io.github.damaurer.wuehlmaus.vertraege;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.jayway.jsonpath.JsonPath;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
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
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Vom Text der Dokumente bis zur Übersicht, samt eigenen Angaben, Fristen und Verlauf. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class VertraegeTest {

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    private final List<UUID> angelegt = new ArrayList<>();
    private Testdokumente daten;
    private LocalDate heute;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        heute = LocalDate.now(uhr);
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
        // Gemeinsame Verträge aus anderen Tests stünden hier mit in den Listen.
        aendere("delete from fakt where art = 'vertrag'");
        aendere("update dokument set dokumenttyp_id = null");
    }

    /** Sonst zählen die Summen anderer Tests diese Verträge mit. */
    @AfterEach
    void raeumeAuf() {
        aendere("delete from vertragsdokument");
        aendere("delete from fakt where dokument_id = any (?)", (Object) angelegt.toArray(UUID[]::new));
        aendere("update dokument set dokumenttyp_id = null where id = any (?)", (Object) angelegt.toArray(UUID[]::new));
    }

    @Test
    void zeigtKostenUndKuendigungstagUndMarkiertWasFehlt() {
        // Endet in zehn Monaten, drei Monate vorher ist zu kündigen.
        LocalDate beginn = heute.minusMonths(14);
        vertrag(
                erika,
                "Internet",
                "NUMMER A1",
                "KOSTEN 39.95 MONAT",
                "BEGINN " + beginn,
                "LAUFZEIT 24",
                "VERLAENGERUNG 12",
                "FRIST 3 MONATE LAUFZEITENDE");
        vertrag(null, "Versicherung", "KOSTEN 120.00 JAHR", "FRIST 3 MONATE LAUFZEITENDE");
        UUID miete = vertrag(max, "Miete", "KOSTEN 700.00 MONAT", "FRIST 3 MONATE MONATSENDE");
        vertrag(max, "Arbeitsvertrag", "EINNAHME 3000.00 MONAT", "FRIST 1 MONATE MONATSENDE");
        vertrag(erika, "Verein", "NUMMER V", "FRIST 1 MONATE JEDERZEIT");
        vertrag(erika, "Altes Abo", "KOSTEN 5.00 MONAT", "ENDE " + heute.minusDays(1));

        Object liste = lies(erika, "/api/vertraege");
        assertThat(JsonPath.<List<String>>read(liste, "$.laufend[*].name"))
                .containsExactly("Internet", "Verein", "Versicherung");
        LocalDate ende = beginn.plusMonths(24);
        assertThat(JsonPath.<String>read(liste, "$.laufend[0].kuendigung.bis"))
                .isEqualTo(ende.minusMonths(3).minusDays(1).toString());
        assertThat(JsonPath.<List<String>>read(liste, "$.laufend[0].fehlt")).isEmpty();
        assertThat(JsonPath.<Boolean>read(liste, "$.laufend[1].kuendigung.jederzeit"))
                .isTrue();
        assertThat(JsonPath.<List<String>>read(liste, "$.laufend[1].fehlt")).containsExactly("KOSTEN");
        assertThat(JsonPath.<Double>read(liste, "$.laufend[2].imMonat")).isEqualTo(10.0);
        assertThat(JsonPath.<List<String>>read(liste, "$.laufend[2].fehlt")).containsExactly("BEGINN", "LAUFZEIT");
        assertThat(JsonPath.<Map<String, Object>>read(liste, "$.laufend[2]")).doesNotContainKey("kuendigung");
        assertThat(JsonPath.<List<String>>read(liste, "$.beendet[*].name")).containsExactly("Altes Abo");

        // Die Summen gelten für den ganzen Haushalt. Einnahmen und Beendetes zählen nicht.
        assertThat(JsonPath.<Double>read(liste, "$.summen.haushalt")).isEqualTo(749.95);
        assertThat(JsonPath.<List<Double>>read(liste, "$.summen.personen[*].imMonat"))
                .containsExactly(39.95, 700.0, 10.0);
        assertThat(JsonPath.<Integer>read(liste, "$.summen.ohneKosten")).isEqualTo(1);

        assertThat(JsonPath.<List<String>>read(lies(max, "/api/vertraege"), "$.laufend[*].name"))
                .containsExactly("Miete", "Versicherung", "Arbeitsvertrag");
        assertThat(JsonPath.<List<Integer>>read(
                        lies(erika, "/api/ueberblick"), "$.bereiche[?(@.art == 'VERTRAEGE')].anzahl"))
                .containsExactly(3);
        daten.beschraenkeDokument(miete, max);
        assertThat(JsonPath.<Double>read(lies(erika, "/api/vertraege"), "$.summen.haushalt"))
                .isEqualTo(49.95);
    }

    @Test
    void neuereDokumenteGehenVorUndDieFundstelleStehtDabei() {
        UUID vertrag = vertrag(erika, "Strom", "NUMMER S1", "KOSTEN 50.00 MONAT", "FRIST 6 WOCHEN JAHRESENDE");
        datiere(vertrag, heute.minusYears(2));
        UUID erhoehung = dokument(erika, "Neuer Preis", "Brief", "NUMMER S1", "KOSTEN 58.00 MONAT");
        datiere(erhoehung, heute.minusMonths(1));

        Object einzeln = lies(erika, "/api/vertraege/" + nummer(erhoehung));
        assertThat(JsonPath.<Integer>read(einzeln, "$.vertrag.dokument.nummer")).isEqualTo(nummer(vertrag));
        assertThat(JsonPath.<Double>read(einzeln, "$.vertrag.imMonat")).isEqualTo(58.0);
        assertThat(JsonPath.<List<Integer>>read(einzeln, "$.herkunft[?(@.feld == 'KOSTEN')].dokument"))
                .containsExactly(nummer(erhoehung));
        assertThat(JsonPath.<List<Integer>>read(einzeln, "$.herkunft[?(@.feld == 'FRIST')].dokument"))
                .containsExactly(nummer(vertrag));
        assertThat(JsonPath.<List<Boolean>>read(einzeln, "$.dokumente[*].haupt"))
                .containsExactly(false, true);

        assertThat(sende(
                        HttpMethod.PUT,
                        "/api/dokumente/" + nummer(erhoehung) + "/vertrag",
                        "{\"zuordnung\": \"KEINER\"}"))
                .isEqualTo(204);
        assertThat(JsonPath.<Double>read(lies(erika, "/api/vertraege/" + nummer(vertrag)), "$.vertrag.imMonat"))
                .isEqualTo(50.0);
        assertThat(status(erika, "/api/vertraege/" + nummer(erhoehung))).isEqualTo(404);
        assertThat(sende(
                        HttpMethod.PUT,
                        "/api/dokumente/" + nummer(erhoehung) + "/vertrag",
                        "{\"zuordnung\": \"MIT\", \"vertrag\": " + nummer(vertrag) + "}"))
                .isEqualTo(204);
        assertThat(JsonPath.<Integer>read(
                        lies(erika, "/api/dokumente/" + nummer(erhoehung) + "/vertrag"), "$.vertrag.dokument.nummer"))
                .isEqualTo(nummer(vertrag));
        // Sonst gehörte jedes zum anderen und keines zu einem Vertrag.
        assertThat(sende(
                        HttpMethod.PUT,
                        "/api/dokumente/" + nummer(vertrag) + "/vertrag",
                        "{\"zuordnung\": \"MIT\", \"vertrag\": " + nummer(erhoehung) + "}"))
                .isEqualTo(409);
    }

    @Test
    void eigeneAngabenErgaenzenUndEineSpaetereRechnungAendertDenPreis() {
        UUID abo = vertrag(erika, "Zeitung", "NUMMER Z1", "ENDE " + heute.minusDays(3));
        datiere(abo, heute.minusYears(1));
        String adresse = "/api/vertraege/" + nummer(abo);

        assertThat(sende(HttpMethod.PUT, adresse + "/angaben", """
                        {"name": " Meine  Zeitung ", "kosten": {"betrag": 29.9, "takt": "MONAT"}, "laufzeit": 0,
                         "frist": {"anzahl": 6, "einheit": "WOCHEN", "zeitpunkt": "QUARTALSENDE", "termine": []}}
                        """)).isEqualTo(204);
        Object einzeln = lies(erika, adresse);
        assertThat(JsonPath.<String>read(einzeln, "$.vertrag.name")).isEqualTo("Meine Zeitung");
        // Wer das Ende leer lässt, sagt damit, dass das Dokument falsch gelesen ist.
        assertThat(JsonPath.<String>read(einzeln, "$.vertrag.zustand")).isEqualTo("LAEUFT");
        assertThat(JsonPath.<List<String>>read(einzeln, "$.vertrag.fehlt")).isEmpty();
        assertThat(JsonPath.<List<Map<String, Object>>>read(einzeln, "$.herkunft[?(@.feld == 'KOSTEN')]"))
                .singleElement()
                .satisfies(herkunft -> assertThat(herkunft).doesNotContainKey("dokument"));

        UUID rechnung = dokument(erika, "Rechnung", "Rechnung", "NUMMER Z1", "KOSTEN 33.00 MONAT", "FRIST 1 TAGE");
        datiere(rechnung, heute.plusDays(1));
        einzeln = lies(erika, adresse);
        assertThat(JsonPath.<Double>read(einzeln, "$.vertrag.imMonat")).isEqualTo(33.0);
        assertThat(JsonPath.<String>read(einzeln, "$.vertrag.frist.einheit")).isEqualTo("WOCHEN");

        for (String falsch : List.of(
                "{\"kosten\": {\"betrag\": -1, \"takt\": \"MONAT\"}}",
                "{\"kosten\": {\"betrag\": 1}}",
                "{\"laufzeit\": -1}",
                "{\"beginn\": \"2026-02-01\", \"ende\": \"2026-01-01\"}",
                "{\"frist\": {\"anzahl\": 1, \"einheit\": \"MONATE\", \"zeitpunkt\": \"TERMIN\", \"termine\": []}}",
                "{\"frist\": {\"anzahl\": 1, \"einheit\": \"MONATE\", \"zeitpunkt\": \"TERMIN\","
                        + " \"termine\": [{\"monat\": 2, \"tag\": 30}]}}")) {
            assertThat(sende(HttpMethod.PUT, adresse + "/angaben", falsch))
                    .as(falsch)
                    .isEqualTo(400);
        }
    }

    @Test
    void derKuendigungstagLaesstSichAlsFristUebernehmenUndErledigen() {
        UUID dokument = vertrag(
                erika,
                "Haftpflicht",
                "KOSTEN 5.00 MONAT",
                "FRIST 3 MONATE LAUFZEITENDE",
                "BEGINN " + heute.minusMonths(2),
                "LAUFZEIT 36",
                "VERLAENGERUNG 12");
        LocalDate tag = heute.minusMonths(2).plusMonths(33).minusDays(1);
        assertThat(fristen("")).isEmpty();

        String adresse = "/api/vertraege/" + nummer(dokument) + "/frist";
        assertThat(sende(HttpMethod.PUT, adresse, "{\"alsFrist\": true}")).isEqualTo(204);
        // Auch wenn er mehr als ein Jahr entfernt ist.
        assertThat(fristen("")).containsExactly(tag.toString());

        String frist = "/api/dokumente/" + nummer(dokument) + "/fristen/" + dokument;
        assertThat(text(erika, frist + "/kalender"))
                .contains(
                        "DTSTART;VALUE=DATE:" + tag.toString().replace("-", ""),
                        "SUMMARY:Kündigung: Haftpflicht",
                        "TRIGGER:-PT327H");
        assertThat(sende(HttpMethod.PUT, frist + "/erledigt", "{\"erledigt\": true}"))
                .isEqualTo(204);
        assertThat(fristen("")).isEmpty();
        assertThat(fristen("?erledigt=true")).containsExactly(tag.toString());
        assertThat(sende(HttpMethod.PUT, frist + "/erledigt", "{\"erledigt\": false}"))
                .isEqualTo(204);

        // Steht derselbe Tag auch im Dokument, reicht er einmal.
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, 1, 90, 91, 'frist', 'Kündigung bis', 'x', ?, 'text')
                """, dokument, tag.toString());
        assertThat(fristen("")).containsExactly(tag.toString());

        UUID jederzeit = vertrag(erika, "Verein", "KOSTEN 5.00 MONAT", "FRIST 1 MONATE JEDERZEIT");
        assertThat(sende(HttpMethod.PUT, "/api/vertraege/" + nummer(jederzeit) + "/frist", "{\"alsFrist\": true}"))
                .isEqualTo(409);
    }

    @Test
    void einVertragOhneDokumentStehtInDerUebersichtUndGehoertDerGewaehltenPerson() {
        String inhalt = """
                {"angaben": {"name": "Fitnessstudio", "kosten": {"betrag": 60, "takt": "QUARTAL"}}, "besitzer": "%s"}
                """.formatted(max);
        assertThat(sende(HttpMethod.POST, "/api/vertraege", inhalt)).isEqualTo(200);

        Object liste = lies(erika, "/api/vertraege?besitzer=" + max);
        assertThat(JsonPath.<List<String>>read(liste, "$.laufend[*].name")).containsExactly("Fitnessstudio");
        assertThat(JsonPath.<Double>read(liste, "$.laufend[0].imMonat")).isEqualTo(20.0);
        assertThat(JsonPath.<List<String>>read(liste, "$.laufend[0].fehlt")).containsExactly("FRIST");
        assertThat(sende(HttpMethod.POST, "/api/vertraege", "{\"angaben\": {}}"))
                .isEqualTo(400);
    }

    @Test
    void ohneVertragUndSeitLangemOhneRechnungLaeuftWohlNichtsMehr() {
        UUID alt = dokument(erika, "Alte Rechnung", "Rechnung", "NUMMER R1", "KOSTEN 10.00 MONAT");
        datiere(alt, heute.minusMonths(19));
        UUID neu = dokument(erika, "Neue Rechnung", "Rechnung", "NUMMER R2", "KOSTEN 10.00 MONAT");
        datiere(neu, heute.minusMonths(17));

        Object liste = lies(erika, "/api/vertraege");
        assertThat(JsonPath.<List<String>>read(liste, "$.laufend[*].name")).containsExactly("Neue Rechnung");
        assertThat(JsonPath.<List<String>>read(liste, "$.beendet[*].zustand")).containsExactly("VERMUTLICH_BEENDET");
    }

    @Test
    void jedeAenderungLaesstSichZuruecknehmen() {
        UUID dokument = vertrag(erika, "Handy", "KOSTEN 10.00 MONAT", "FRIST 1 MONATE JAHRESENDE");
        String adresse = "/api/vertraege/" + nummer(dokument);
        assertThat(sende(HttpMethod.PUT, adresse + "/angaben", "{\"kosten\": {\"betrag\": 12.5, \"takt\": \"MONAT\"}}"))
                .isEqualTo(204);
        assertThat(sende(HttpMethod.PUT, adresse + "/frist", "{\"alsFrist\": true}"))
                .isEqualTo(204);

        for (int i = 0; i < 2; i++) {
            List<String> eintrag = JsonPath.read(
                    lies(erika, "/api/verlauf?dokument=" + nummer(dokument)),
                    "$.eintraege[?(@.ruecknahme == 'MOEGLICH')].id");
            assertThat(sende(
                            HttpMethod.POST,
                            "/api/dokumente/" + nummer(dokument) + "/verlauf/" + eintrag.getLast() + "/ruecknahme",
                            "{}"))
                    .isEqualTo(204);
        }
        Object einzeln = lies(erika, adresse);
        assertThat(JsonPath.<Double>read(einzeln, "$.vertrag.imMonat")).isEqualTo(10.0);
        assertThat(JsonPath.<Boolean>read(einzeln, "$.vertrag.alsFrist")).isFalse();
    }

    private List<String> fristen(String filter) {
        return JsonPath.read(lies(erika, "/api/fristen" + filter), "$.fristen[*].tag");
    }

    private int sende(HttpMethod methode, String adresse, String inhalt) {
        return mockMvc.method(methode)
                .uri(adresse)
                .contentType(MediaType.APPLICATION_JSON)
                .content(inhalt)
                .with(angemeldet(erika, Rolle.NUTZER))
                .with(csrf())
                .exchange()
                .getResponse()
                .getStatus();
    }

    private Object lies(UUID wer, String adresse) {
        return JsonPath.parse(text(wer, adresse)).json();
    }

    private String text(UUID wer, String adresse) {
        return new String(
                mockMvc.get()
                        .uri(adresse)
                        .header("Host", "nas.fritz.box:8080")
                        .with(angemeldet(wer, Rolle.NUTZER))
                        .exchange()
                        .getResponse()
                        .getContentAsByteArray(),
                StandardCharsets.UTF_8);
    }

    private int status(UUID wer, String adresse) {
        return mockMvc.get()
                .uri(adresse)
                .with(angemeldet(wer, Rolle.NUTZER))
                .exchange()
                .getResponse()
                .getStatus();
    }

    private int nummer(UUID dokument) {
        return Math.toIntExact(daten.nummer(dokument));
    }

    private UUID vertrag(@Nullable UUID besitzer, String titel, String... angaben) {
        return dokument(besitzer, titel, "Vertrag", angaben);
    }

    /** @param besitzer {@code null} für ein gemeinsames */
    private UUID dokument(@Nullable UUID besitzer, String titel, String art, String... angaben) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        angelegt.add(dokument);
        if (besitzer == null) {
            aendere("update dokument set gemeinsam = true where id = ?", dokument);
        } else {
            aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, besitzer);
        }
        aendere(
                "update dokument set titel = ?, dokumenttyp_id = (select id from dokumenttyp where name = ?) where id = ?",
                titel,
                art,
                dokument);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'struktur')", dokument);
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                select ?, 1, nr, nr + 1, 'vertrag', 'x', wert, 'text'
                  from unnest(cast(? as text[])) with ordinality angabe (wert, nr)
                """, dokument, angaben);
        return dokument;
    }

    private void datiere(UUID dokument, LocalDate tag) {
        aendere("update dokument set datum = ? where id = ?", tag, dokument);
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
