package io.github.damaurer.wuehlmaus.mitteilungen;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.jayway.jsonpath.JsonPath;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Testvertragsangaben;
import io.github.damaurer.wuehlmaus.fakten.Testvertragsangaben.Angabe;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Grundart;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsempfaenger;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsgrund;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertragsstamm;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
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
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Der Testsatz so, wie er nach dem Einordnen in der Datenbank stünde, dazu Kontobewegungen aus dem letzten Jahr. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class MitteilungenTest {

    private static final String UMZUG =
            "{\"anschrift\": \"Ahornweg 7, 12345 Musterstadt\", \"iban\": \"%s\", \"gueltigAb\": \"%s\"}";
    private static final String IBAN = "DE02 1203 0000 0000 2020 51";

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    @Autowired
    private Mitteilungen mitteilungen;

    @Autowired
    private Vertraege vertraege;

    @Autowired
    private RequestMappingHandlerMapping requestMappingHandlerMapping;

    private final Map<String, UUID> dokumente = new HashMap<>();
    private Testdokumente daten;
    private LocalDate heute;
    private UUID ordner;
    private UUID jonas;
    private UUID mira;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        heute = LocalDate.now(uhr);
        // Gemeinsame Dokumente anderer Tests stünden sonst mit in der Liste.
        daten.aendere("delete from dokument");
        jonas = daten.person("Jonas Beispiel");
        mira = daten.person("Mira Beispiel");
        ordner = daten.ordner(null);
        for (Testdokument vorlage : Testsatz.dokumente()) {
            UUID dokument = legeAn(vorlage.art(), vorlage.absender(), vorlage.datum());
            dokumente.put(vorlage.name(), dokument);
            daten.aendere("update dokument set titel = ? where id = ?", vorlage.name(), dokument);
            switch (vorlage.ordner().split("/")[0]) {
                case "Jonas" -> besitz(dokument, jonas);
                case "Mira" -> besitz(dokument, mira);
                default -> daten.aendere("update dokument set gemeinsam = true where id = ?", dokument);
            }
            for (int i = 0; i < vorlage.seiten().size(); i++) {
                daten.aendere(
                        "insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, 'struktur')",
                        dokument,
                        i + 1,
                        vorlage.seiten().get(i));
            }
            for (Angabe angabe : Testvertragsangaben.in(vorlage.seiten())) {
                daten.aendere(
                        """
                        insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                        values (?, ?, ?, ?, 'vertrag', ?, ?, 'text') on conflict do nothing
                        """,
                        dokument,
                        angabe.seite(),
                        angabe.anfang(),
                        angabe.ende(),
                        angabe.wert(),
                        angabe.vergleichswert());
            }
        }
        zieheUm(jonas);
        zieheUm(mira);
    }

    @AfterEach
    void raeumeAuf() {
        daten.aendere("delete from dokument");
    }

    /** Das erste Kriterium von #105, erste Hälfte. */
    @Test
    void keinAktiverVertragFehlt() {
        for (UUID person : List.of(jonas, mira)) {
            List<Vertragsstamm> nichtBeendet =
                    Zugriff.alsPerson(person, () -> vertraege.nichtBeendeteMitQuellen(person, Vorfilter.von(person)));
            assertThat(nichtBeendet).hasSizeGreaterThan(8);
            List<Mitteilungsempfaenger> liste = empfaenger(person);
            assertThat(liste.stream()
                            .flatMap(einer -> einer.gruende().stream())
                            .filter(grund -> grund.art() == Grundart.VERTRAG)
                            .map(Mitteilungsgrund::dokument))
                    .containsExactlyInAnyOrderElementsOf(nichtBeendet.stream()
                            .map(stamm -> stamm.vertrag().dokument().nummer())
                            .toList());
            // Unabhängig davon, was die App für einen Vertrag hält.
            assertThat(namen(liste))
                    .contains(
                            "Stadtwerke Musterhausen GmbH",
                            "Hausverwaltung Lindenhof KG",
                            "Buschfunk Telekommunikation GmbH",
                            "Dachsbau Versicherung AG",
                            "Musikschule Tonleiter",
                            "Turnverein Musterhausen 1899 e. V.",
                            "Hamsterbank eG",
                            "Finanzamt Musterhausen",
                            "Rentenversicherung Musterland",
                            "Krankenkasse Wohlauf")
                    .doesNotHaveDuplicates()
                    .doesNotContain("Frischemarkt Grünling", "Baumarkt Nagel & Dübel", "Maulwurf-Apotheke");
        }
        assertThat(namen(empfaenger(jonas)))
                .contains("Grabowerk Maschinenbau GmbH", "IGEL Lebens- und Rentenversicherung a. G.")
                .doesNotContain("Familienkasse Musterland");
        assertThat(namen(empfaenger(mira)))
                .contains("Familienkasse Musterland", "Hauptzollamt Beispielhafen", "Buchhandlung Leseratte e. K.")
                .doesNotContain("Grabowerk Maschinenbau GmbH");
    }

    /** Das erste Kriterium von #105, zweite Hälfte: alles aus den Kontoauszügen, was sich dort wiederholt. */
    @Test
    void keineLaufendeAbbuchungFehlt() {
        UUID export = legeAn("Kontoauszug", "Hamsterbank eG", heute);
        besitz(export, jonas);
        exportiere(export);
        Map<String, String> monatlich = Map.of(
                "IGEL Lebens- und Rentenversicherung a. G.", "-58.73",
                "Buschfunk", "-14.99",
                "Hausverwaltung Lindenhof", "-1145.00",
                "Stadtwerke Musterhausen", "-216.00",
                "Hamsterfit", "-29.90",
                "Grabowerk Maschinenbau", "3172.29");
        for (int monat = 0; monat < 12; monat++) {
            LocalDate tag = heute.minusMonths(monat).minusDays(3);
            monatlich.forEach((name, betrag) -> buche(export, name, betrag, "Beitrag", tag));
            for (int tage : new int[] {2, 9, 13, 24}) {
                buche(
                        export,
                        "Frischemarkt Grünling",
                        "-" + (monat * tage + 9) + ".13",
                        "Einkauf",
                        tag.minusDays(tage));
            }
        }
        buche(export, "Turnverein Musterhausen", "-42.00", "Mitgliedsbeitrag", heute.minusMonths(9));
        buche(export, "Unbekannter Abbucher", "-19.00", "Vertrag PH 55103321", heute.minusMonths(1));
        buche(export, "Unbekannter Abbucher", "-19.00", "Vertrag PH 55103321", heute.minusMonths(2));
        buche(export, "Unbekannter Abbucher", "-19.00", "Vertrag PH 55103321", heute.minusMonths(3));

        List<Mitteilungsempfaenger> liste = empfaenger(jonas);
        assertThat(mitZahlung(liste, Grundart.ZAHLUNG))
                .contains(
                        "IGEL Lebens- und Rentenversicherung a. G.",
                        "Buschfunk Telekommunikation GmbH",
                        "Hausverwaltung Lindenhof KG",
                        "Stadtwerke Musterhausen GmbH",
                        "Turnverein Musterhausen 1899 e. V.",
                        "Hamsterfit")
                .doesNotContain("Frischemarkt Grünling");
        assertThat(mitZahlung(liste, Grundart.EINGANG)).containsExactly("Grabowerk Maschinenbau GmbH");
        // Wer laufend abbucht, muss es sicher wissen, auch wenn der Vertrag beendet aussieht.
        assertThat(liste)
                .filteredOn(einer -> einer.name().startsWith("Stadtwerke"))
                .allMatch(Mitteilungsempfaenger::sicher);
        assertThat(einer(liste, "Hamsterfit").dokument()).isNull();
        assertThat(einer(liste, "Hamsterfit").sicher()).isTrue();
        // Die Nummer der Haftpflicht verrät, zu wem er gehört. Sein Name steht trotzdem da.
        assertThat(namen(liste)).doesNotContain("Unbekannter Abbucher");
        assertThat(einer(liste, "Dachsbau Versicherung AG").gruende())
                .extracting(Mitteilungsgrund::titel)
                .contains("Unbekannter Abbucher");

        // Der Export gehört Jonas.
        assertThat(mitZahlung(empfaenger(mira), Grundart.ZAHLUNG)).isEmpty();
        assertThat(JsonPath.<Map<String, Object>>read(text(mira, "/api/mitteilungen"), "$"))
                .doesNotContainKey("konten");
        assertThat(JsonPath.<String>read(text(jonas, "/api/mitteilungen"), "$.konten.bis"))
                .isEqualTo(heute.minusDays(3).toString());

        // Gibt es später einen Vertrag, bleibt der Stand.
        assertThat(setze(jonas, einer(liste, "Hamsterfit"), "ERLEDIGT")).isEqualTo(204);
        UUID vertrag = legeAn("Vertrag", "Hamsterfit GmbH", heute);
        besitz(vertrag, jonas);
        daten.aendere("insert into vertragsdokument (dokument_id, zuordnung) values (?, 'eigener')", vertrag);
        assertThat(einer(empfaenger(jonas), "Hamsterfit GmbH").stand().name()).isEqualTo("ERLEDIGT");
    }

    /** Das zweite Kriterium von #105. */
    @Test
    void esGibtKeinenSammelversand() {
        assertThat(requestMappingHandlerMapping.getHandlerMethods().entrySet().stream()
                        .filter(eine -> eine.getValue().getBeanType() == MitteilungenController.class)
                        .flatMap(eine -> eine.getKey().getMethodsCondition().getMethods().stream()
                                .map(art -> art + " " + eine.getKey().getPatternValues())))
                .containsExactlyInAnyOrder(
                        "GET [/api/mitteilungen]",
                        "PUT [/api/mitteilungen]",
                        "DELETE [/api/mitteilungen]",
                        "PUT [/api/mitteilungen/stand]",
                        "POST [/api/mitteilungen/angaben]");
        long vorher = anzahl("select count(*) from versandkarte");
        assertThat(rufe(jonas, HttpMethod.POST, "/api/mitteilungen/angaben", null)
                        .getStatus())
                .isEqualTo(204);
        for (Mitteilungsempfaenger einer : empfaenger(jonas)) {
            setze(jonas, einer, "VERSCHICKT");
        }
        assertThat(anzahl("select count(*) from versandkarte")).isEqualTo(vorher);
    }

    @Test
    void derStandGehoertNurDerPersonUndBeginntMitNeuenWertenVonVorn() {
        Mitteilungsempfaenger finanzamt = einer(empfaenger(jonas), "Finanzamt Musterhausen");
        Mitteilungsempfaenger bank = einer(empfaenger(jonas), "Hamsterbank eG");
        long offene = Zugriff.alsPerson(jonas, () -> mitteilungen.offene(jonas));
        assertThat(setze(jonas, finanzamt, "VERSCHICKT")).isEqualTo(204);
        assertThat(setze(jonas, bank, "NICHT_NOETIG")).isEqualTo(204);
        assertThat(einer(empfaenger(jonas), "Finanzamt Musterhausen").am()).isEqualTo(heute);
        assertThat(Zugriff.alsPerson(jonas, () -> mitteilungen.offene(jonas))).isEqualTo(offene - 2);
        assertThat(JsonPath.<List<Integer>>read(
                        text(jonas, "/api/ueberblick"), "$.bereiche[?(@.art == 'UMZUG')].anzahl"))
                .containsExactly((int) offene - 2);
        assertThat(einer(empfaenger(mira), "Finanzamt Musterhausen").offen()).isTrue();

        // Dasselbe noch einmal ändert nichts, ein anderer Tag schon.
        zieheUm(jonas);
        assertThat(einer(empfaenger(jonas), "Finanzamt Musterhausen").offen()).isFalse();
        assertThat(beginne(jonas, UMZUG.formatted("", heute.plusDays(60)))).isEqualTo(204);
        assertThat(einer(empfaenger(jonas), "Finanzamt Musterhausen").offen()).isTrue();
        assertThat(einer(empfaenger(jonas), "Hamsterbank eG").stand().name()).isEqualTo("NICHT_NOETIG");

        assertThat(rufe(jonas, HttpMethod.DELETE, "/api/mitteilungen", null).getStatus())
                .isEqualTo(204);
        assertThat(empfaenger(jonas)).isEmpty();
        assertThat(setze(jonas, finanzamt, "ERLEDIGT")).isEqualTo(404);
        assertThat(rufe(jonas, HttpMethod.POST, "/api/mitteilungen/angaben", null)
                        .getStatus())
                .isEqualTo(404);
        assertThat(empfaenger(mira)).isNotEmpty();
    }

    @Test
    void uebernimmtDieNeuenWerteAbDemStichtag() {
        daten.aendere("""
                insert into stammdatum (person_id, art, wert, vergleichswert, herkunft)
                values (?, 'anschrift', 'Altweg 1, 54321 Ahausen', 'altweg154321ahausen', 'eingabe')
                """, jonas);
        assertThat(JsonPath.<List<Boolean>>read(text(jonas, "/api/mitteilungen"), "$.angaben[*].eingetragen"))
                .containsExactly(false, false);
        for (int i = 0; i < 2; i++) {
            assertThat(rufe(jonas, HttpMethod.POST, "/api/mitteilungen/angaben", null)
                            .getStatus())
                    .isEqualTo(204);
        }
        assertThat(JsonPath.<List<Boolean>>read(text(jonas, "/api/mitteilungen"), "$.angaben[*].eingetragen"))
                .containsExactly(true, true);
        String angaben = text(jonas, "/api/stammdaten");
        assertThat(JsonPath.<List<String>>read(angaben, "$.angaben[?(@.art == 'ANSCHRIFT')].aktuell.wert"))
                .containsExactly("Altweg 1, 54321 Ahausen");
        assertThat(JsonPath.<List<String>>read(angaben, "$.angaben[?(@.art == 'ANSCHRIFT')].kuenftige[*].gueltigAb"))
                .containsExactly(heute.plusDays(30).toString());
    }

    @Test
    void wasJemandNichtSehenDarfTauchtNichtAuf() {
        assertThat(namen(empfaenger(mira))).contains("Turnverein Musterhausen 1899 e. V.");
        for (Testdokument vorlage : Testsatz.dokumente()) {
            if (vorlage.absender().startsWith("Turnverein")) {
                daten.beschraenkeDokument(dokumente.get(vorlage.name()), jonas);
            }
        }
        assertThat(namen(empfaenger(mira))).doesNotContain("Turnverein Musterhausen 1899 e. V.");
        assertThat(namen(empfaenger(jonas))).contains("Turnverein Musterhausen 1899 e. V.");
    }

    @Test
    void lehntUnvollstaendigesAb() {
        for (String eingabe : List.of(
                "{\"gueltigAb\": \"2027-01-01\"}",
                "{\"anschrift\": \" \", \"iban\": \"\", \"gueltigAb\": \"2027-01-01\"}",
                "{\"anschrift\": \"Ahornweg 7\"}",
                UMZUG.formatted("DE03 1203 0000 0000 2020 51", "2027-01-01"))) {
            assertThat(beginne(jonas, eingabe)).as(eingabe).isEqualTo(400);
        }
    }

    private void zieheUm(UUID person) {
        assertThat(beginne(person, UMZUG.formatted(IBAN, heute.plusDays(30)))).isEqualTo(204);
    }

    private int beginne(UUID person, String eingabe) {
        return rufe(person, HttpMethod.PUT, "/api/mitteilungen", eingabe).getStatus();
    }

    private int setze(UUID person, Mitteilungsempfaenger empfaenger, String stand) {
        return rufe(
                        person,
                        HttpMethod.PUT,
                        "/api/mitteilungen/stand",
                        "{\"empfaenger\": \"" + empfaenger.schluessel() + "\", \"stand\": \"" + stand + "\"}")
                .getStatus();
    }

    private List<Mitteilungsempfaenger> empfaenger(UUID person) {
        return Zugriff.alsPerson(person, () -> mitteilungen.zeige(person).empfaenger());
    }

    private static List<String> namen(List<Mitteilungsempfaenger> liste) {
        return liste.stream().map(Mitteilungsempfaenger::name).toList();
    }

    private static Mitteilungsempfaenger einer(List<Mitteilungsempfaenger> liste, String name) {
        return liste.stream()
                .filter(empfaenger -> empfaenger.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> mitZahlung(List<Mitteilungsempfaenger> liste, Grundart art) {
        return namen(liste.stream()
                .filter(einer -> einer.gruende().stream().anyMatch(grund -> grund.art() == art))
                .toList());
    }

    private void exportiere(UUID dokument) {
        daten.aendere(
                "insert into kontoexport (dokument_id, art, konto, kopf, zeilen) values (?, 'csv', '', 'x', '[]')",
                dokument);
    }

    private void buche(UUID export, String name, String betrag, String zweck, LocalDate tag) {
        daten.aendere("""
                insert into buchung (dokument_id, nr, vorgang, konto, tag, betrag, waehrung, name, iban, zweck, referenz)
                select ?, count(*) + 1, gen_random_uuid(), 'DE38009900014711001234', ?, ?, 'EUR', ?, '', ?, ''
                  from buchung where dokument_id = ?
                """, export, tag, new BigDecimal(betrag), name, zweck, export);
    }

    private UUID legeAn(String art, String absender, LocalDate datum) {
        UUID dokument = daten.dokument(ordner, null);
        daten.aendere("insert into absender (name) values (?) on conflict do nothing", absender);
        daten.aendere("insert into dokumenttyp (name) values (?) on conflict do nothing", art);
        daten.aendere("""
                update dokument set dokumenttyp_id = (select id from dokumenttyp where name = ?),
                                    absender_id = (select id from absender where name = ?), datum = ?
                 where id = ?
                """, art, absender, datum, dokument);
        return dokument;
    }

    private void besitz(UUID dokument, UUID person) {
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, person);
    }

    private long anzahl(String befehl) {
        return Zugriff.alsDienst(() -> jdbc.sql(befehl).query(Long.class).single());
    }

    private String text(UUID wer, String adresse) {
        return new String(rufe(wer, HttpMethod.GET, adresse, null).getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private MockHttpServletResponse rufe(UUID wer, HttpMethod art, String adresse, @Nullable String inhalt) {
        var anfrage = mockMvc.method(art)
                .uri(adresse)
                .with(angemeldet(wer, Rolle.NUTZER))
                .with(csrf());
        if (inhalt != null) {
            anfrage.contentType(MediaType.APPLICATION_JSON).content(inhalt);
        }
        return anfrage.exchange().getResponse();
    }
}
