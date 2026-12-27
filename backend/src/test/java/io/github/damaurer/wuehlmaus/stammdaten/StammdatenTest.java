package io.github.damaurer.wuehlmaus.stammdaten;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.jayway.jsonpath.JsonPath;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle.Meldung;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class StammdatenTest {

    private static final String ALT = "Ahornweg 7, 00815 Musterhausen";
    private static final String NEU = "Birkenallee 12, 00816 Musterhausen";
    private static final String IBAN = "DE02120300000000202051";

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Clock uhr;

    @Autowired
    private NeueAngaben neuigkeit;

    @Autowired
    private Angabeneintrag eintrag;

    @Autowired
    private TransactionTemplate transaktion;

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
    }

    @Test
    void frueheresBleibtUndGiltNachDemEntfernenWieder() {
        assertThat(this.<List<Object>>lies(erika, "$.angaben[?(@.aktuell)]")).isEmpty();
        assertThat(this.<List<String>>lies(erika, "$.angaben[*].art"))
                .hasSize(Stammdatenart.values().length)
                .startsWith("ANSCHRIFT");

        assertThat(trageEin(erika, "ANSCHRIFT", "Ahornweg 7\n00815 Musterhausen", null))
                .isEqualTo(204);
        assertThat(aktuell(erika, "wert")).containsExactly(ALT);
        assertThat(this.<List<String>>lies(erika, "$.angaben[0].aktuell[?(@.gueltigAb)]"))
                .isEmpty();
        assertThat(trageEin(erika, "ANSCHRIFT", ALT, null)).isEqualTo(409);

        assertThat(trageEin(erika, "ANSCHRIFT", NEU, null)).isEqualTo(204);
        assertThat(aktuell(erika, "wert")).containsExactly(NEU);
        assertThat(aktuell(erika, "gueltigAb")).containsExactly(heute.toString());
        assertThat(aktuell(erika, "herkunft")).containsExactly("EINGABE");
        assertThat(this.<List<String>>lies(erika, "$.angaben[0].fruehere[*].wert"))
                .containsExactly(ALT);

        assertThat(trageEin(erika, "ANSCHRIFT", "Zederngasse 1, 00817 Musterhausen", heute.plusDays(3)))
                .isEqualTo(204);
        assertThat(aktuell(erika, "wert")).containsExactly(NEU);
        assertThat(this.<List<String>>lies(erika, "$.angaben[0].kuenftige[*].wert"))
                .hasSize(1);

        String id = aktuell(erika, "id").getFirst();
        assertThat(ruf(max, HttpMethod.DELETE, "/api/stammdaten/" + id, null)).isEqualTo(404);
        assertThat(ruf(erika, HttpMethod.DELETE, "/api/stammdaten/" + id, null)).isEqualTo(204);
        assertThat(aktuell(erika, "wert")).containsExactly(ALT);
    }

    /** „Stammdaten einer Person ändert nur sie selbst“ */
    @Test
    void niemandSonstSiehtOderAendertSieAuchNichtDerVerwalter() {
        trageEin(erika, "ANSCHRIFT", ALT, null);
        aendere("update person set rolle = 'verwalter' where id = ?", max);
        assertThat(this.<List<Object>>lies(max, "$.angaben[?(@.aktuell)]")).isEmpty();
        assertThat(Zugriff.<Integer, RuntimeException>alsPerson(
                        max,
                        () -> jdbc.sql("select count(*) from stammdatum")
                                .query(Integer.class)
                                .single()))
                .isZero();
        assertThatThrownBy(() ->
                        Zugriff.alsPerson(max, () -> jdbc.sql("""
                        insert into stammdatum (person_id, art, wert, vergleichswert, herkunft)
                        values (?, 'anschrift', 'x', 'X', 'eingabe')
                        """).param(erika).update()))
                .isInstanceOf(DataAccessException.class);
        assertThat(Zugriff.<Integer, RuntimeException>alsPerson(
                        max, () -> jdbc.sql("delete from stammdatum").update()))
                .isZero();
        assertThat(aktuell(erika, "wert")).containsExactly(ALT);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            GEBURTSDATUM | 14. März 1986              | 14.03.1986
            GEBURTSDATUM | 1986-03-14                 | 14.03.1986
            GEBURTSDATUM | März 1986                  |
            GEBURTSORT   | Musterhausen               | Musterhausen
            TELEFON      | +49 30 23125-110           | +49 30 23125-110
            TELEFON      | ruf mich an                |
            EMAIL        | Erika@beispiel.example     | Erika@beispiel.example
            EMAIL        | erika                      |
            IBAN         | de02 1203 0000 0000 2020 51 | DE02 1203 0000 0000 2020 51
            IBAN         | DE03 1203 0000 0000 2020 51 |
            ANSCHRIFT    | zu Hause                   |
            SOZIALVERSICHERUNGSNUMMER | 65 140386 B 012 | 65 140386 B 012
            SOZIALVERSICHERUNGSNUMMER | 4711      |
            KRANKENVERSICHERTENNUMMER | A123456789 | A123456789
            """)
    void nurWasSoAussehenKann(String art, String eingabe, @Nullable String wert) {
        assertThat(trageEin(erika, art, eingabe, null)).isEqualTo(wert == null ? 400 : 204);
        assertThat(this.<List<String>>lies(erika, "$.angaben[*].aktuell.wert"))
                .containsExactlyElementsOf(wert == null ? List.of() : List.of(wert));
    }

    @Test
    void einVorschlagWirdErstNachDerZustimmungZurAngabe() {
        UUID brief = brief(erika, "Ahornweg 7\n00815 Musterhausen", heute.minusDays(30));
        assertThat(vorschlaege("wert")).containsExactly(ALT);
        assertThat(this.<List<Object>>lies(erika, "$.vorschlaege[?(@.bisher)]")).isEmpty();
        assertThat(this.<List<Integer>>lies(erika, "$.vorschlaege[*].dokument.nummer"))
                .containsExactly((int) daten.nummer(brief));
        assertThat(aktuell(erika, "wert")).isEmpty();
        assertThat(this.<List<Object>>lies(max, "$.vorschlaege")).isEmpty();

        assertThat(entscheide("ANSCHRIFT", UUID.randomUUID().toString(), true)).isEqualTo(409);
        assertThat(entscheide("ANSCHRIFT", vorschlaege("fakt").getFirst(), true))
                .isEqualTo(204);
        assertThat(vorschlaege("wert")).isEmpty();
        assertThat(aktuell(erika, "wert")).containsExactly(ALT);
        assertThat(aktuell(erika, "herkunft")).containsExactly("DOKUMENT");
        assertThat(aktuell(erika, "gueltigAb"))
                .containsExactly(heute.minusDays(30).toString());
        assertThat(this.<List<Integer>>lies(erika, "$.angaben[*].aktuell.dokument.nummer"))
                .containsExactly((int) daten.nummer(brief));

        // Die Angabe hat die Person bestätigt. Sie bleibt, auch wenn das Dokument verschwindet.
        daten.beschraenkeDokument(brief, max);
        assertThat(this.<List<Object>>lies(erika, "$.angaben[*].aktuell.dokument"))
                .isEmpty();
        aendere("delete from dokument where id = ?", brief);
        assertThat(aktuell(erika, "wert")).containsExactly(ALT);
    }

    /** „Ein neueres Dokument mit abweichendem Wert führt zu einem Änderungsvorschlag“ */
    @Test
    void einNeueresDokumentMitAnderemWertFuehrtZuEinemVorschlag() {
        brief(erika, "Ahornweg 7\n00815 Musterhausen", heute.minusDays(30));
        entscheide("ANSCHRIFT", vorschlaege("fakt").getFirst(), true);
        assertThat(melde(Instant.EPOCH)).isEmpty();

        // Älter, gleich geschrieben anders oder noch nicht gültig: Dazu fragt die App nicht.
        brief(erika, "Fichtenweg 3\n00815 Musterhausen", heute.minusDays(60));
        brief(erika, "AHORNWEG 7\nD-00815 Musterhausen", heute.minusDays(20));
        brief(erika, "Tannenweg 3\n00815 Musterhausen", heute.plusDays(5));
        brief(max, "Eibenweg 3\n00815 Musterhausen", heute.minusDays(2));
        assertThat(vorschlaege("wert")).isEmpty();

        Instant davor = Instant.now().minusMillis(5);
        brief(erika, "Birkenallee 12\n00816 Musterhausen", heute.minusDays(10));
        assertThat(vorschlaege("wert")).containsExactly(NEU);
        assertThat(vorschlaege("bisher")).containsExactly(ALT);
        assertThat(melde(davor))
                .extracting(Meldung::text)
                .containsExactly(Text.von("neuigkeit.stammdaten.geaendert", "anzahl", 1L));
        assertThat(melde(Instant.now().plusSeconds(5))).isEmpty();

        entscheide("ANSCHRIFT", vorschlaege("fakt").getFirst(), true);
        assertThat(aktuell(erika, "wert")).containsExactly(NEU);
        assertThat(this.<List<String>>lies(erika, "$.angaben[0].fruehere[*].wert"))
                .containsExactly(ALT);
        // Manche schreiben noch an die alte.
        brief(erika, "Ahornweg 7\n00815 Musterhausen", heute.minusDays(1));
        assertThat(vorschlaege("wert")).isEmpty();
    }

    @Test
    void selbstEingetragenesZaehltAbDemTagDesEintrags() {
        trageEin(erika, "ANSCHRIFT", ALT, LocalDate.of(2015, 1, 1));
        brief(erika, "Birkenallee 12\n00816 Musterhausen", heute.minusDays(10));
        assertThat(vorschlaege("wert")).isEmpty();
        vorZwanzigTagenEingetragen();
        assertThat(vorschlaege("wert")).containsExactly(NEU);
    }

    @Test
    void abgelehntesKommtNichtWiederAberDerNaechsteWertSchon() {
        brief(erika, "Birkenallee 12\n00816 Musterhausen", heute.minusDays(10));
        entscheide("ANSCHRIFT", vorschlaege("fakt").getFirst(), false);
        brief(erika, "Birkenallee 12\n00816 Musterhausen", heute.minusDays(9));
        assertThat(vorschlaege("wert")).isEmpty();
        assertThat(aktuell(erika, "wert")).isEmpty();
        brief(erika, "Ahornweg 7\n00815 Musterhausen", heute.minusDays(30));
        assertThat(vorschlaege("wert")).containsExactly(ALT);
    }

    @Test
    void verlesenesUndFalschesIstKeineNeueAngabe() {
        trageEin(erika, "ANSCHRIFT", ALT, null);
        vorZwanzigTagenEingetragen();
        UUID scan = brief(erika, "Ahornwcg 7\n00815 Musterhausen", heute.minusDays(2));
        assertThat(vorschlaege("wert")).hasSize(1);
        aendere("update fakt set pruefung = 'offen' where dokument_id = ?", scan);
        assertThat(vorschlaege("wert")).isEmpty();

        fakt(scan, "iban", null, "DE03 1203 0000 0000 2020 51", "DE03120300000000202051", "offen");
        fakt(scan, "nummer", "Versicherungsnummer", "KFZ-7733", "KFZ7733", "text");
        assertThat(vorschlaege("wert")).isEmpty();
        fakt(scan, "iban", null, IBAN, IBAN, "pruefziffer");
        fakt(scan, "nummer", "Rentenversicherungsnummer", "65 140386 B 012", "65140386B012", "text");
        assertThat(vorschlaege("wert")).containsExactly("DE02 1203 0000 0000 2020 51", "65 140386 B 012");
    }

    @Test
    void verborgeneDokumenteFuehrenZuKeinemVorschlag() {
        UUID brief = brief(erika, "Birkenallee 12\n00816 Musterhausen", heute.minusDays(10));
        daten.beschraenkeDokument(brief, max);
        assertThat(vorschlaege("wert")).isEmpty();
        assertThat(melde(Instant.EPOCH)).isEmpty();
    }

    @Test
    void dieKarteAusDemChatGiltNurFuerDenStandDenSieZeigt() {
        trageEin(erika, "ANSCHRIFT", ALT, null);
        var karte = plane(NEU);
        fuehreAus(karte, true);
        assertThat(aktuell(erika, "wert")).containsExactly(NEU);
        assertThatThrownBy(() -> fuehreAus(karte, true)).isInstanceOf(Abgelehnt.class);

        var naechste = plane("Zederngasse 1, 00817 Musterhausen");
        fuehreAus(naechste, true);
        assertThatThrownBy(() -> fuehreAus(karte, false)).isInstanceOf(Abgelehnt.class);
        fuehreAus(naechste, false);
        fuehreAus(karte, false);
        assertThat(aktuell(erika, "wert")).containsExactly(ALT);
        assertThatThrownBy(() -> fuehreAus(karte, false)).isInstanceOf(Abgelehnt.class);
    }

    private Angabeneintrag.Angaben plane(String anschrift) {
        return (Angabeneintrag.Angaben)
                Zugriff.alsPerson(erika, () -> eintrag.plane(erika, Stammdatenart.ANSCHRIFT, anschrift, null))
                        .angaben();
    }

    private void fuehreAus(Angabeneintrag.Angaben karte, boolean hin) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            if (hin) {
                eintrag.fuehreAus(erika, karte);
            } else {
                eintrag.nimmZurueck(erika, karte);
            }
            return true;
        }));
    }

    /** Ändern darf die App einen Eintrag nie, auch der Test nicht. */
    private void vorZwanzigTagenEingetragen() {
        aendere("""
                with alt as (delete from stammdatum where person_id = ? returning *)
                insert into stammdatum (person_id, art, wert, vergleichswert, gueltig_ab, herkunft, eingetragen_am)
                select person_id, art, wert, vergleichswert, gueltig_ab, herkunft, now() - interval '20 days' from alt
                """, erika);
    }

    /** Ein Brief an diese Person mit ihrer Anschrift. */
    private UUID brief(UUID an, String anschrift, LocalDate datum) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        aendere("update dokument set datum = ? where id = ?", datum, dokument);
        aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, an);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'textebene')", dokument);
        String vergleichswert = Stammdatenart.ANSCHRIFT.vergleichswert(anschrift);
        fakt(dokument, "anschrift", null, anschrift, vergleichswert, "text");
        return dokument;
    }

    private void fakt(
            UUID dokument, String art, @Nullable String was, String wert, String vergleichswert, String pruefung) {
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung, fremd,
                                  person_id)
                select ?, 1, 0, 1, ?, ?, ?, ?, ?, false, person_id from dokument_besitzer where dokument_id = ?
                """, dokument, art, was, wert, vergleichswert, pruefung, dokument);
    }

    private List<Meldung> melde(Instant seit) {
        return Zugriff.alsPerson(erika, () -> neuigkeit.meldung(erika, seit)).stream()
                .toList();
    }

    private List<String> vorschlaege(String feld) {
        return lies(erika, "$.vorschlaege[*]." + feld);
    }

    private List<String> aktuell(UUID ich, String feld) {
        return lies(ich, "$.angaben[?(@.art == 'ANSCHRIFT')].aktuell." + feld);
    }

    private int trageEin(UUID ich, String art, String wert, @Nullable LocalDate ab) {
        return ruf(
                ich,
                HttpMethod.POST,
                "/api/stammdaten",
                ab == null
                        ? Map.of("art", art, "wert", wert)
                        : Map.of("art", art, "wert", wert, "gueltigAb", ab.toString()));
    }

    private int entscheide(String art, String fakt, boolean uebernehmen) {
        return ruf(
                erika,
                HttpMethod.POST,
                "/api/stammdaten/vorschlaege",
                Map.of("art", art, "fakt", fakt, "uebernehmen", uebernehmen));
    }

    private int ruf(UUID ich, HttpMethod methode, String adresse, @Nullable Object inhalt) {
        return mockMvc.method(methode)
                .uri(adresse)
                .with(angemeldet(ich, Rolle.NUTZER))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(inhalt == null ? "" : json.writeValueAsString(inhalt))
                .exchange()
                .getResponse()
                .getStatus();
    }

    private <T> T lies(UUID ich, String pfad) {
        var antwort = mockMvc.get()
                .uri("/api/stammdaten")
                .with(angemeldet(ich, Rolle.NUTZER))
                .exchange();
        assertThat(antwort).hasStatusOk();
        return JsonPath.read(new String(antwort.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), pfad);
    }

    private void aendere(String befehl, @Nullable Object... werte) {
        daten.aendere(befehl, werte);
    }
}
