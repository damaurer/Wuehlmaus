package io.github.damaurer.wuehlmaus.kaeufe;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.jayway.jsonpath.JsonPath;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Kauf;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Der Testsatz so, wie er nach dem Einordnen in der Datenbank stünde. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class KaeufeTest {

    private static final String WASCHMASCHINE = "Waschmaschine Schleuderix 8 kg";

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Kaeufe kaeufe;

    private final Map<String, UUID> dokumente = new HashMap<>();
    private Testdokumente daten;
    private UUID ordner;
    private UUID jonas;
    private UUID mira;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        // Gemeinsame Dokumente anderer Tests stünden sonst mit in der Liste.
        daten.aendere("delete from dokument");
        jonas = daten.person("Jonas");
        mira = daten.person("Mira");
        ordner = daten.ordner(null);
        for (Testdokument vorlage : Testsatz.dokumente()) {
            UUID dokument = legeAn(
                    vorlage.name(),
                    vorlage.art(),
                    vorlage.absender(),
                    vorlage.datum().toString());
            switch (vorlage.ordner().split("/")[0]) {
                case "Jonas" -> besitz(dokument, jonas);
                case "Mira" -> besitz(dokument, mira);
                default -> daten.aendere("update dokument set gemeinsam = true where id = ?", dokument);
            }
            for (int i = 0; i < vorlage.seiten().size(); i++) {
                seite(dokument, i + 1, vorlage.seiten().get(i));
            }
        }
    }

    @AfterEach
    void raeumeAuf() {
        daten.aendere("delete from dokument");
    }

    @Test
    void zeigtDieEigenenUndGemeinsamenKaeufeDieNeuestenZuerst() {
        assertThat(namen(jonas, ""))
                .containsExactly("Notebook Wühlbook 14", WASCHMASCHINE, "Trekkingrad Waldläufer, Rahmenhöhe 58");
        assertThat(namen(mira, ""))
                .containsExactly("Schreibtisch Eiche 140 x 70 cm", WASCHMASCHINE, "Kleinwagen Typ Hoppel 1.2");
        assertThat(namen(mira, "?alle=true")).hasSize(5);
        assertThat(Zugriff.alsPerson(jonas, () -> kaeufe.anzahl(jonas, Vorfilter.von(jonas))))
                .isEqualTo(3);
    }

    @Test
    void nenntDasGarantieendeNurWennEinDokumentEsHergibt() {
        assertThat(lies(jonas, "waschmaschine", "$.kauf.garantie.funde[*].bis")).isEqualTo(List.of("2027-02-16"));
        assertThat(lies(jonas, "waschmaschine", "$.kauf.garantie.funde[0].beginn"))
                .isEqualTo("KAUF");
        assertThat(lies(jonas, "waschmaschine", "$.kauf.garantie.funde[0].wortlaut"))
                .isEqualTo("Auf das Gerät geben wir drei Jahre Garantie ab Rechnungsdatum.");
        assertThat(lies(jonas, "laptop-jonas", "$.kauf.garantie.funde[*].bis")).isEqualTo(List.of("2027-04-11"));
        assertThat(lies(mira, "autokauf", "$.kauf.garantie.funde[*].art")).isEqualTo(List.of("GEWAEHRLEISTUNG"));
        assertThat(lies(mira, "autokauf", "$.kauf.garantie.funde[*].abgelaufen"))
                .isEqualTo(List.of(true));

        assertThat(lies(jonas, "fahrrad-jonas", "$.kauf.garantie"))
                .isEqualTo(Map.of("eingetragenAbgelaufen", false, "funde", List.of()));
        assertThat(lies(jonas, "fahrrad-jonas", "$.kauf.garantie.funde")).isEqualTo(List.of());

        // Ohne Tag des Kaufs bleibt es bei der Dauer.
        daten.aendere("update dokument set datum = null where id = ?", dokumente.get("waschmaschine"));
        assertThat(lies(jonas, "waschmaschine", "$.kauf.garantie.funde[*].bis")).isEqualTo(List.of());
        assertThat(lies(jonas, "waschmaschine", "$.kauf.garantie.funde[*].monate"))
                .isEqualTo(List.of(36));
    }

    @Test
    void ordnetAnleitungUndGarantiekarteZu() {
        unterlage("anleitung", "Bedienungsanleitung Waschautomat Schleuderix", "Vor dem ersten Waschen");
        unterlage("karte", "Garantiekarte", "Seriennummer: SX8-0024-77193\nGarantie: 5 Jahre ab Kaufdatum");
        unterlage("fremd", "Bedienungsanleitung Waschmaschine", "Allgemeine Hinweise. 9 Jahre Garantie.");

        assertThat(lies(jonas, "waschmaschine", "$.kauf.unterlagen[*].art"))
                .isEqualTo(List.of("ANLEITUNG", "GARANTIEKARTE"));
        assertThat(lies(jonas, "waschmaschine", "$.kauf.vorschlaege[*].dokument.titel"))
                .isEqualTo(List.of("Bedienungsanleitung Waschmaschine"));
        // Beide Angaben stehen da, die aus dem Vorschlag nicht.
        assertThat(lies(jonas, "waschmaschine", "$.kauf.garantie.funde[*].bis"))
                .isEqualTo(List.of("2027-02-16", "2029-02-16"));
        assertThat(lies(jonas, "karte", "$.gehoertZu[*].name")).isEqualTo(List.of(WASCHMASCHINE));
        assertThat(lies(jonas, "fremd", "$.gehoertZu[*].sicher")).isEqualTo(List.of(false));

        assertThat(setzeUnterlage("waschmaschine", "fremd", true)).isEqualTo(204);
        assertThat(setzeUnterlage("waschmaschine", "anleitung", false)).isEqualTo(204);
        assertThat(lies(jonas, "waschmaschine", "$.kauf.unterlagen[*].dokument.titel"))
                .isEqualTo(List.of("Bedienungsanleitung Waschmaschine", "Garantiekarte"));
        assertThat(lies(jonas, "anleitung", "$.gehoertZu")).isEqualTo(List.of());

        // Auch etwas, das die App nicht als Unterlage erkennt.
        assertThat(setzeUnterlage("waschmaschine", "rueckruf-regal", true)).isEqualTo(204);
        assertThat(lies(jonas, "waschmaschine", "$.kauf.unterlagen[*].art"))
                .isEqualTo(List.of("ANLEITUNG", "GARANTIEKARTE", "SONSTIGES"));
        assertThat(setzeUnterlage("waschmaschine", "waschmaschine", true)).isEqualTo(400);
        assertThat(setzeUnterlage("rueckruf-regal", "karte", true)).isEqualTo(409);
    }

    @Test
    void eigeneAngabenGehenVorUndLassenSichZuruecknehmen() {
        assertThat(entscheide("fahrrad-jonas", """
                {"wunsch": "AUFNEHMEN", "name": "  Mein\\nRad ", "gekauftAm": "2023-04-01", "garantieBis": "2028-04-01"}
                """)).isEqualTo(204);
        assertThat(lies(jonas, "fahrrad-jonas", "$.kauf.name")).isEqualTo("Mein Rad");
        assertThat(lies(jonas, "fahrrad-jonas", "$.kauf.gekauftAm")).isEqualTo("2023-04-01");
        assertThat(lies(jonas, "fahrrad-jonas", "$.kauf.garantie.eingetragenBis"))
                .isEqualTo("2028-04-01");

        assertThat(entscheide("laptop-jonas", "{\"wunsch\": \"AUSSCHLIESSEN\"}"))
                .isEqualTo(204);
        assertThat(lies(jonas, "laptop-jonas", "$.ausgeschlossen")).isEqualTo(true);
        // Ein Beleg, in dem die App keinen Kauf erkennt.
        assertThat(entscheide("rueckruf-regal", "{\"wunsch\": \"AUFNEHMEN\", \"name\": \"Regal\"}"))
                .isEqualTo(204);
        assertThat(namen(jonas, "?alle=true")).contains("Regal", "Mein Rad").doesNotContain("Notebook Wühlbook 14");

        assertThat(entscheide("fahrrad-jonas", "{\"wunsch\": \"OFFEN\"}")).isEqualTo(204);
        assertThat(lies(jonas, "fahrrad-jonas", "$.kauf.name")).isEqualTo("Trekkingrad Waldläufer, Rahmenhöhe 58");
    }

    @Test
    void lehntUnmoeglichesAb() {
        for (String angabe : List.of(
                "\"garantieBis\": \"1066-01-01\"",
                "\"gekauftAm\": \"2024-01-02\", \"garantieBis\": \"2024-01-01\"",
                "\"name\": \"" + "a".repeat(121) + "\"")) {
            assertThat(entscheide("laptop-jonas", "{\"wunsch\": \"AUFNEHMEN\", " + angabe + "}"))
                    .isEqualTo(400);
        }
    }

    @Test
    void wasJemandNichtSehenDarfTauchtNirgendsAuf() {
        unterlage("karte", "Garantiekarte", "Seriennummer: SX8-0024-77193\nGarantie: 5 Jahre ab Kaufdatum");
        assertThat(setzeUnterlage("waschmaschine", "karte", true)).isEqualTo(204);
        daten.beschraenkeDokument(dokumente.get("karte"), jonas);
        assertThat(lies(mira, "waschmaschine", "$.kauf.unterlagen")).isEqualTo(List.of());
        assertThat(lies(mira, "waschmaschine", "$.kauf.garantie.funde[*].bis")).isEqualTo(List.of("2027-02-16"));

        daten.beschraenkeDokument(dokumente.get("karte"), mira);
        daten.beschraenkeDokument(dokumente.get("waschmaschine"), jonas);
        assertThat(namen(mira, "?alle=true")).doesNotContain(WASCHMASCHINE);
        assertThat(rufe(mira, kauf("waschmaschine")).getStatus()).isEqualTo(404);
        assertThat(lies(mira, "karte", "$.gehoertZu")).isEqualTo(List.of());
        assertThat(suche(mira, "Waschmaschine")).isEmpty();
    }

    @Test
    void findetEinenKaufAuchUnterAnderemNamen() {
        assertThat(suche(jonas, "Waschautomat")).containsExactly(WASCHMASCHINE);
        assertThat(suche(jonas, "Laptop")).containsExactly("Notebook Wühlbook 14");
        assertThat(suche(jonas, "Rad")).containsExactly("Trekkingrad Waldläufer, Rahmenhöhe 58");
        assertThat(suche(jonas, "Kühlschrank")).isEmpty();
        assertThat(suche(jonas, " ")).isEmpty();
        // Was die App nicht kennt, steht nicht in der Liste, lässt sich aber finden.
        UUID beleg = legeAn("trampolin", "Rechnung", "Spielwaren Beispiel", "2025-03-01");
        besitz(beleg, jonas);
        seite(beleg, 1, "Trampolin Hüpfinger 199,00\nZwei Jahre Garantie");
        assertThat(namen(jonas, "")).doesNotContain("Trampolin Hüpfinger");
        assertThat(suche(jonas, "Trampolin")).containsExactly("Trampolin Hüpfinger");
    }

    /** Der Überblick zählt sie bei jedem Öffnen. */
    @Test
    void bleibtAuchBeiVielenDokumentenSchnell() {
        daten.aendere("""
                with neu as (
                  insert into dokument (titel, gemeinsam, datum, ordner_id, dokumenttyp_id)
                  select 'Rechnung ' || nr, true, date '2025-01-01' + nr % 360, ?,
                         (select id from dokumenttyp where name = 'Rechnung')
                    from generate_series(1, 5000) nr returning id)
                insert into seite (dokument_id, nr, text, gewinnung) select id, 1, ?, 'struktur' from neu
                """, ordner, Testsatz.dokument("internetanschluss").text());
        daten.aendere("analyze");
        assertTimeout(Duration.ofSeconds(3), () -> assertThat(namen(jonas, "")).hasSize(3));
    }

    private List<String> suche(UUID wer, String worum) {
        return Zugriff.alsPerson(
                wer,
                () -> kaeufe.suche(wer, Vorfilter.ALLE, worum).stream()
                        .map(Kauf::name)
                        .toList());
    }

    private void unterlage(String name, String titel, String text) {
        UUID dokument = legeAn(name, "Sonstiges", null, "2024-02-20");
        daten.aendere("update dokument set titel = ?, gemeinsam = true where id = ?", titel, dokument);
        seite(dokument, 1, text);
    }

    private UUID legeAn(String name, String art, @Nullable String absender, String datum) {
        UUID dokument = daten.dokument(ordner, null);
        dokumente.put(name, dokument);
        if (absender != null) {
            daten.aendere("insert into absender (name) values (?) on conflict do nothing", absender);
        }
        daten.aendere("insert into dokumenttyp (name) values (?) on conflict do nothing", art);
        daten.aendere("""
                update dokument set dokumenttyp_id = (select id from dokumenttyp where name = ?),
                                    absender_id = (select id from absender where name = ?),
                                    datum = cast(? as date)
                 where id = ?
                """, art, absender, datum, dokument);
        return dokument;
    }

    private void besitz(UUID dokument, UUID person) {
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, person);
    }

    private void seite(UUID dokument, int nr, String text) {
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, 'struktur')",
                dokument,
                nr,
                text);
    }

    private String kauf(String name) {
        return "/api/dokumente/" + daten.nummer(dokumente.get(name)) + "/kauf";
    }

    private int entscheide(String name, String wunsch) {
        return aendere(kauf(name), wunsch);
    }

    private int setzeUnterlage(String beleg, String unterlage, boolean passt) {
        return aendere(
                kauf(beleg) + "/unterlagen/" + daten.nummer(dokumente.get(unterlage)), "{\"passt\": " + passt + "}");
    }

    private int aendere(String adresse, String inhalt) {
        return mockMvc.method(HttpMethod.PUT)
                .uri(adresse)
                .contentType(MediaType.APPLICATION_JSON)
                .content(inhalt)
                .with(angemeldet(jonas, Rolle.NUTZER))
                .with(csrf())
                .exchange()
                .getResponse()
                .getStatus();
    }

    private List<String> namen(UUID wer, String angaben) {
        return JsonPath.read(text(wer, "/api/kaeufe" + angaben), "$[*].name");
    }

    private @Nullable Object lies(UUID wer, String name, String pfad) {
        return JsonPath.read(text(wer, kauf(name)), pfad);
    }

    private String text(UUID wer, String adresse) {
        return new String(rufe(wer, adresse).getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private MockHttpServletResponse rufe(UUID wer, String adresse) {
        return mockMvc.get()
                .uri(adresse)
                .with(angemeldet(wer, Rolle.NUTZER))
                .exchange()
                .getResponse();
    }
}
