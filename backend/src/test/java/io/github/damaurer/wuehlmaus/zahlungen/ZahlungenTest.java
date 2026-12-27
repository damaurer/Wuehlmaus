package io.github.damaurer.wuehlmaus.zahlungen;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.texte.ERechnungen;
import io.github.damaurer.wuehlmaus.texte.Testrechnungen;
import io.github.damaurer.wuehlmaus.zahlungen.Kontovergleich.Art;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Frage;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Hindernis;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class ZahlungenTest {

    private static final String IBAN = "DE02120300000000202051";
    private static final String ANDERE = "DE89370400440532013000";
    private static final String TEXT = """
            Autohaus Beispiel GmbH
            Rechnungsnummer 47-11
            Zu zahlen 89,50 EUR bis 20.03.2031
            Konto DE02 1203 0000 0000 2020 51
            """;

    @Autowired
    private Zahlungen zahlungen;

    @Autowired
    private ERechnungen erechnungen;

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;
    private UUID ordner;
    private UUID autohaus;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
        ordner = daten.ordner(null);
        autohaus = absender("Autohaus Beispiel GmbH");
    }

    @AfterEach
    void raeumeAuf() {
        for (String tabelle : new String[] {"zahlungsangabe", "erechnung"}) {
            aendere(
                    "delete from " + tabelle + " where dokument_id in (select id from dokument where ordner_id = ?)",
                    ordner);
        }
        aendere("delete from fakt where dokument_id in (select id from dokument where ordner_id = ?)", ordner);
        aendere("update dokument set absender_id = null where ordner_id = ?", ordner);
        aendere("delete from absender where name like 'Autohaus Beispiel%'");
    }

    @Test
    void ausEinerEindeutigenRechnungWirdGleichEinCode() throws Exception {
        UUID rechnung = rechnung();
        Zahlung zahlung = zu(rechnung);
        assertThat(zahlung.konto().art()).isEqualTo(Art.ERSTES);
        assertThat(zahlung.frist().angabe().bezeichnung()).isEqualTo("Zahlbar bis");
        assertThat(GiroCodeTest.lies(zahlung.code()))
                .isEqualTo("BCD\n002\n1\nSCT\n\nAutohaus Beispiel GmbH\n" + IBAN + "\nEUR89.50\n\n\n47-11");
        for (var feld : new Zahlung.Feld[] {zahlung.empfaenger(), zahlung.zweck()}) {
            assertThat(TEXT.substring(feld.stelle().anfang(), feld.stelle().ende()))
                    .isEqualTo(feld.wert());
        }
        assertThat(zahlung.iban().stelle()).isNotNull();
        assertThat(zahlung.betrag().stelle()).isNotNull();
    }

    /** Fertig ist #76 erst, wenn ohne gültige Prüfziffer kein Code erscheint. */
    @Test
    void ohneGueltigePruefzifferGibtEsKeinen() {
        UUID rechnung = rechnung();
        aendere(
                "update fakt set vergleichswert = 'DE03120300000000202051', pruefung = 'offen' where dokument_id = ? and art = 'iban'",
                rechnung);
        Zahlung zahlung = zu(rechnung);
        assertThat(zahlung.iban().frage()).isEqualTo(Frage.PRUEFZIFFER);
        assertThat(zahlung.konto()).isNull();
        assertThat(zahlung.code()).isNull();
        assertAbgelehnt(rechnung, "A", "DE03120300000000202051", "1", null, "Die Prüfziffer stimmt nicht");
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
                    ABGELESEN,       update fakt set pruefung = 'offen' where art = 'betrag' and dokument_id = ?
                    FEHLT,           delete from fakt where art = 'betrag' and dokument_id = ?
                    WAEHRUNG,        update fakt set wert = '89.50 CHF' where art = 'betrag' and dokument_id = ?
                    """)
    void ungepruefteBetraegeMussErstJemandVergleichen(Frage frage, String befehl) throws Exception {
        UUID rechnung = rechnung();
        aendere(befehl, rechnung);
        Zahlung vorher = zu(rechnung);
        assertThat(vorher.betrag().frage()).isEqualTo(frage);
        assertThat(vorher.code()).isNull();

        bestaetige(rechnung, "Autohaus Beispiel GmbH", IBAN, "89.5", "47-11", false);
        Zahlung nachher = zu(rechnung);
        assertThat(nachher.betrag().frage()).isNull();
        assertThat(nachher.bestaetigt().person()).startsWith("Erika");
        assertThat(GiroCodeTest.lies(nachher.code())).contains("\nEUR89.50\n");
    }

    @Test
    void mehrdeutigesUndUnklaresBrauchtEinenMenschen() {
        UUID zweiKonten = rechnung();
        fakt(zweiKonten, "iban", null, ANDERE, ANDERE);
        assertThat(zu(zweiKonten).iban().frage()).isEqualTo(Frage.MEHRERE);
        assertThat(zu(zweiKonten).iban().weitere()).containsExactly(ANDERE);
        assertThat(zu(zweiKonten).code()).isNull();

        UUID raten = rechnung();
        fakt(raten, "frist", "Zahlbar bis", "20.06.2031", "2031-06-20");
        assertThat(zu(raten).betrag().frage()).isEqualTo(Frage.RATEN);

        UUID unklar = rechnung();
        aendere("update fakt set fremd = null where dokument_id = ? and art = 'iban'", unklar);
        assertThat(zu(unklar).iban().frage()).isEqualTo(Frage.UNGEKLAERT);

        UUID ohneNamen = rechnung();
        aendere("update seite set text = 'nichts' where dokument_id = ?", ohneNamen);
        assertThat(zu(ohneNamen).empfaenger().frage()).isEqualTo(Frage.NICHT_IM_TEXT);
        assertThat(zu(ohneNamen).code()).isNull();
    }

    /** Dann ist die Überweisung doppelt bezahlt. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Den Betrag buchen wir am 20.03. ab.",
                "Der Betrag wird per SEPA-Lastschrift eingezogen",
                "Wir ziehen den Betrag von Ihrem Konto ein"
            })
    void beiAbbuchungFragtSieErst(String satz) {
        UUID rechnung = rechnung();
        aendere("update seite set text = text || ? where dokument_id = ?", satz, rechnung);
        assertThat(zu(rechnung).abbuchung()).isTrue();
        assertThat(zu(rechnung).code()).isNull();
        bestaetige(rechnung, "A", IBAN, "1", "", false);
        assertThat(zu(rechnung).code()).isNotNull();
    }

    @Test
    void dasEigeneKontoIstNieDasZiel() {
        UUID rechnung = rechnung();
        aendere("update fakt set fremd = false where dokument_id = ? and art = 'iban'", rechnung);
        assertThat(zu(rechnung).iban().frage()).isEqualTo(Frage.FEHLT);
    }

    @Test
    void einKontoinhaberGehtDemAbsenderVor() {
        UUID rechnung = rechnung();
        aendere("update seite set text = text || 'Kontoinhaber: Inkasso Muster KG' where dokument_id = ?", rechnung);
        assertThat(zu(rechnung).empfaenger().wert()).isEqualTo("Inkasso Muster KG");
    }

    @Test
    void warntWennDasKontoVonFrueherenRechnungenAbweicht() {
        UUID erste = rechnung();
        UUID zweite = rechnung();
        assertThat(zu(zweite).konto().art()).isEqualTo(Art.BEKANNT);
        assertThat(zu(zweite).code()).isNotNull();

        UUID gefaelscht = mitKonto(ANDERE);
        Zahlung zahlung = zu(gefaelscht);
        assertThat(zahlung.konto().art()).isEqualTo(Art.ABWEICHEND);
        assertThat(zahlung.konto().bisher()).isEqualTo(IBAN);
        assertThat(zahlung.konto().dokument().id()).isEqualTo(zweite);
        assertThat(zahlung.iban().frage()).isEqualTo(Frage.NEUES_KONTO);
        assertThat(zahlung.code()).isNull();
        // Eine zweite Fälschung macht das Konto nicht bekannt, und die echten Rechnungen bleiben ohne Warnung.
        assertThat(zu(mitKonto(ANDERE)).konto().art()).isEqualTo(Art.ABWEICHEND);
        assertThat(zu(erste).konto().art()).isEqualTo(Art.BEKANNT);
        assertThat(zu(rechnung()).konto().art()).isEqualTo(Art.BEKANNT);
    }

    /** Sonst sähe die echte Rechnung genauso verdächtig aus wie die gefälschte. */
    @Test
    void dieErsteRechnungBleibtOhneWarnungWennSpaeterEinAnderesKontoKommt() {
        UUID erste = rechnung();
        UUID andere = mitKonto(ANDERE);
        assertThat(zu(andere).konto().art()).isEqualTo(Art.ABWEICHEND);
        assertThat(zu(erste).konto().art()).isEqualTo(Art.ERSTES);
        assertThat(zu(erste).code()).isNotNull();

        // Hat jemand beim Absender nachgefragt, ist umgekehrt das alte Konto fraglich.
        bestaetige(andere, "Autohaus", ANDERE, "89.50", "", true);
        assertThat(zu(erste).konto().art()).isEqualTo(Art.ABWEICHEND);
        assertThat(zu(erste).code()).isNull();
    }

    @Test
    void werNachgefragtHatBestaetigtDasNeueKonto() {
        rechnung();
        UUID umgezogen = mitKonto(ANDERE);
        assertThatThrownBy(() -> bestaetige(umgezogen, "Autohaus", ANDERE, "89.50", "", false))
                .isInstanceOfSatisfying(
                        Abgelehnt.class, e -> assertThat(e.text().schluessel()).isEqualTo("zahlung.fehler.neuesKonto"));
        assertThat(zu(umgezogen).bestaetigt()).isNull();

        bestaetige(umgezogen, "Autohaus", ANDERE, "89.50", "", true);
        assertThat(zu(umgezogen).code()).isNotNull();
        // Hier steht die Warnung weiter da, die nächste Rechnung ist aber in Ordnung.
        assertThat(zu(umgezogen).konto().art()).isEqualTo(Art.ABWEICHEND);
        assertThat(zu(mitKonto(ANDERE)).konto().art()).isEqualTo(Art.BEKANNT);
    }

    @Test
    void dieRechtsformMachtKeinenNeuenAbsender() {
        rechnung();
        UUID gefaelscht = mitKonto(ANDERE);
        aendere("update dokument set absender_id = ? where id = ?", absender("Autohaus Beispiel"), gefaelscht);
        assertThat(zu(gefaelscht).konto().art()).isEqualTo(Art.ABWEICHEND);
        aendere("update dokument set absender_id = ? where id = ?", absender("Autohaus Beispielstadt"), gefaelscht);
        assertThat(zu(gefaelscht).konto().art()).isEqualTo(Art.ERSTES);
        aendere("update dokument set absender_id = null where id = ?", gefaelscht);
        assertThat(zu(gefaelscht).konto().art()).isEqualTo(Art.OHNE_ABSENDER);
    }

    /** Ohne LLM steht kein Absender am Dokument. */
    @Test
    void ohneAbsenderZaehltWerDasGeldBekommt() {
        UUID erste = rechnung();
        UUID zweite = mitKonto(ANDERE);
        UUID dritte = mitKonto(ANDERE);
        aendere("update dokument set absender_id = null where id in (?, ?, ?)", erste, zweite, dritte);
        bestaetige(erste, "Autohaus Beispiel GmbH", IBAN, "1", "", false);
        for (UUID neue : new UUID[] {zweite, dritte}) {
            aendere("""
                    insert into erechnung (dokument_id, seite, format, gutschrift, angaben)
                    values (?, 1, 'XRechnung', false,
                            '[{"feld": "AUSSTELLER", "wert": "Autohaus Beispiel", "vergleichswert": "Autohaus Beispiel",
                               "anfang": 0, "ende": 17}]')
                    """, neue);
        }
        assertThat(zu(zweite).konto().bisher()).isEqualTo(IBAN);
        assertThat(zu(zweite).code()).isNull();
        bestaetige(zweite, "Autohaus Beispiel", ANDERE, "1", "", true);
        assertThat(zu(dritte).konto().art()).isEqualTo(Art.BEKANNT);
    }

    /** Sonst verriete die Warnung etwas über ein Dokument, das es für die Person nicht gibt. */
    @Test
    void verborgeneDokumenteZaehlenNicht() {
        UUID verborgen = rechnung();
        daten.beschraenkeDokument(verborgen, max);
        UUID neue = mitKonto(ANDERE);
        assertThat(zu(neue).konto().art()).isEqualTo(Art.ERSTES);
        assertThat(Zugriff.alsPerson(max, () -> zahlungen.zu(max, daten.nummer(neue)))
                        .konto()
                        .art())
                .isEqualTo(Art.ABWEICHEND);
        assertThatThrownBy(() -> zu(verborgen)).isInstanceOf(NichtGefunden.class);
        assertThatThrownBy(() -> bestaetige(verborgen, "A", IBAN, "1", "", true))
                .isInstanceOf(NichtGefunden.class);
    }

    @Test
    void ausserhalbDesEwrGibtEsKeinenAberDieAngabenStehenDa() {
        UUID rechnung = mitKonto("CH9300762011623852957");
        assertThat(zu(rechnung).hindernis()).isEqualTo(Hindernis.LAND);
        bestaetige(rechnung, "A", "CH93 0076 2011 6238 5295 7", "1", "", false);
        assertThat(zu(rechnung).code()).isNull();
        assertThat(zu(rechnung).iban().wert()).isEqualTo("CH9300762011623852957");
    }

    @Test
    void wasSchonBezahltIstBrauchtKeinen() {
        UUID rechnung = rechnung();
        aendere(
                "update fakt set wert = '0,00', vergleichswert = '0.00' where art = 'betrag' and dokument_id = ?",
                rechnung);
        assertThat(zu(rechnung).hindernis()).isEqualTo(Hindernis.SCHON_BEZAHLT);
        assertThat(zu(rechnung).code()).isNull();
    }

    @Test
    void eineERechnungSagtEsInIhrenDaten() throws Exception {
        var gelesen = Testrechnungen.lies(Testrechnungen.beispiel("xrechnung-ubl-discount.xml"));
        UUID rechnung = dokument(gelesen.seiten().getFirst());
        String konto = gelesen.rechnung()
                .erste(io.github.damaurer.wuehlmaus.texte.ERechnung.Feld.IBAN)
                .orElseThrow()
                .wert();
        fakt(rechnung, "iban", null, ANDERE, ANDERE);
        fakt(rechnung, "iban", null, konto, konto.replace(" ", ""));
        fakt(rechnung, "betrag", "Zahlbetrag", "1.680,00 EUR", "1680.00");
        fakt(rechnung, "nummer", "Rechnungsnummer", "2026-000144", "2026000144");
        fakt(rechnung, "frist", "Zahlbar bis", "08.09.2026", "2026-09-08");
        Zugriff.alsDienst(() -> {
            Testrechnungen.speichere(erechnungen, rechnung, gelesen.rechnung());
            return null;
        });
        Zahlung zahlung = zu(rechnung);
        assertThat(zahlung.iban().wert()).isEqualTo(konto.replace(" ", ""));
        assertThat(zahlung.empfaenger().wert()).isEqualTo("Musterlieferant GmbH");
        assertThat(GiroCodeTest.lies(zahlung.code())).contains("\nEUR1680.00\n");
    }

    @Test
    void prueftWasJemandEingibt() {
        UUID rechnung = rechnung();
        assertAbgelehnt(rechnung, " ", IBAN, "1", "", "Der Empfänger braucht");
        assertAbgelehnt(rechnung, "x".repeat(71), IBAN, "1", "", "Der Empfänger braucht");
        assertAbgelehnt(rechnung, "A", null, "1", "", "Die Prüfziffer");
        for (String betrag : new String[] {null, "0", "-1", "1.005", "1000000000"}) {
            assertAbgelehnt(rechnung, "A", IBAN, betrag, "", "Schreibe den Betrag");
        }
        assertAbgelehnt(rechnung, "A", IBAN, "1", "z".repeat(141), "Der Verwendungszweck");
        assertAbgelehnt(rechnung, "ü".repeat(70), IBAN, "1", "ü".repeat(140), "Empfänger und Verwendungszweck");
    }

    /** Sonst stünde nach einem Zeilenumbruch etwas in der falschen Zeile des Codes. */
    @Test
    void einZeilenumbruchVerschiebtNichts() throws Exception {
        UUID rechnung = rechnung();
        bestaetige(rechnung, "Autohaus\nDE00", IBAN, "1", "a\r\nb", false);
        assertThat(GiroCodeTest.lies(zu(rechnung).code()).split("\n"))
                .containsExactly("BCD", "002", "1", "SCT", "", "Autohaus DE00", IBAN, "EUR1.00", "", "", "a b");
    }

    @Test
    void jederDerDasDokumentSiehtDarfBestaetigen() {
        UUID rechnung = rechnung();
        assertThat(mockMvc.put()
                        .uri("/api/dokumente/" + daten.nummer(rechnung) + "/zahlung")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"empfaenger": "Autohaus", "iban": "%s", "betrag": 12.3}""".formatted(IBAN))
                        .with(angemeldet(max, Rolle.NUTZER))
                        .with(csrf()))
                .hasStatus(204);
        assertThat(mockMvc.get()
                        .uri("/api/dokumente/" + daten.nummer(rechnung) + "/zahlung")
                        .with(angemeldet(erika, Rolle.NUTZER)))
                .bodyJson()
                .extractingPath("$.betrag.wert")
                .isEqualTo("12.30");
    }

    private void assertAbgelehnt(
            UUID dokument,
            @Nullable String empfaenger,
            @Nullable String iban,
            @Nullable String betrag,
            @Nullable String zweck,
            String text) {
        assertThatThrownBy(() -> bestaetige(dokument, empfaenger, iban, betrag, zweck, true))
                .isInstanceOfSatisfying(
                        Abgelehnt.class, e -> assertThat(Deutsch.von(e.text())).startsWith(text));
    }

    private Zahlung zu(UUID dokument) {
        return Zugriff.alsPerson(erika, () -> zahlungen.zu(erika, daten.nummer(dokument)));
    }

    private void bestaetige(
            UUID dokument,
            @Nullable String empfaenger,
            @Nullable String iban,
            @Nullable String betrag,
            @Nullable String zweck,
            boolean neuesKonto) {
        Zugriff.alsPerson(erika, () -> {
            zahlungen.bestaetige(
                    erika,
                    daten.nummer(dokument),
                    empfaenger,
                    iban,
                    betrag == null ? null : new BigDecimal(betrag),
                    zweck,
                    neuesKonto);
            return null;
        });
    }

    private UUID rechnung() {
        return mitKonto(IBAN);
    }

    private UUID mitKonto(String iban) {
        UUID dokument = dokument(TEXT);
        fakt(dokument, "iban", null, iban, iban);
        fakt(dokument, "betrag", "Zahlbetrag", "89,50 EUR", "89.50");
        fakt(dokument, "frist", "Zahlbar bis", "20.03.2031", "2031-03-20");
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, 1, ?, ?, 'nummer', 'Rechnungsnummer', '47-11', '4711', 'text')
                """, dokument, TEXT.indexOf("47-11"), TEXT.indexOf("47-11") + 5);
        return dokument;
    }

    private UUID dokument(String text) {
        UUID dokument = daten.dokument(ordner, erika);
        aendere(
                "update dokument set absender_id = ?, dokumenttyp_id = (select id from dokumenttyp where name = 'Rechnung') where id = ?",
                autohaus,
                dokument);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'textebene')", dokument, text);
        return dokument;
    }

    private void fakt(UUID dokument, String art, @Nullable String bezeichnung, String wert, String vergleichswert) {
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung, fremd)
                select ?, 1, count(*), count(*) + 1, ?, ?, ?, ?, case ? when 'iban' then 'pruefziffer' else 'text' end,
                       case ? when 'iban' then true end
                  from fakt where dokument_id = ?
                """, dokument, art, bezeichnung, wert, vergleichswert, art, art, dokument);
    }

    private UUID absender(String name) {
        aendere("insert into absender (name) values (?) on conflict do nothing", name);
        return Zugriff.alsDienst(() -> jdbc.sql("select id from absender where name = ?")
                .param(name)
                .query(UUID.class)
                .single());
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
