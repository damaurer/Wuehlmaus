package io.github.damaurer.wuehlmaus.kontobewegungen;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Kontosumme;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Kontouebersicht;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Rechnungsbuchungen;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.texte.Kontoexporte;
import io.github.damaurer.wuehlmaus.texte.Testauszuege;
import io.github.damaurer.wuehlmaus.texte.Testauszuege.Umsatz;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class KontobewegungenTest {

    private static final String KONTO = "DE89370400440532013000";
    private static final String STADTWERKE = "DE02120300000000202051";
    private static final String CSV = "Buchungstag;Auftraggeber/Empfänger;Verwendungszweck;IBAN;Betrag;Kennung %s\n";

    @Autowired
    private Kontoexporte exporte;

    @Autowired
    private Kontobewegungen kontobewegungen;

    @Autowired
    private Buchungsimport einlesen;

    @Autowired
    private Rechnungsabgleich abgleich;

    @Autowired
    private Fristen fristen;

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;
    private UUID ordner;

    /** In jedem Test anders, damit sich Rechnungen und Buchungen verschiedener Tests nicht finden. */
    private String betrag;

    private String nummer;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
        ordner = daten.ordner(null);
        betrag = ThreadLocalRandom.current().nextInt(1_000, 900_000) + ".17";
        nummer = "R" + ThreadLocalRandom.current().nextInt(1_000_000, 9_000_000);
    }

    @AfterEach
    void raeumeAuf() {
        for (String tabelle : new String[] {"zahlungszuordnung", "buchung", "kontoexport", "fakt", "frist_erledigt"}) {
            aendere(
                    "delete from " + tabelle + " where dokument_id in (select id from dokument where ordner_id = ?)",
                    ordner);
        }
    }

    /** Das erste Kriterium von #77. */
    @Test
    void eineRechnungGiltNachDemEinlesenDesExportsAlsBezahlt() {
        UUID rechnung = rechnung(nummer);
        assertThat(offene(rechnung)).isTrue();

        UUID export = camt(new Umsatz("2026-11-20", "-" + betrag, "Stadtwerke", STADTWERKE, "Rechnung " + nummer));

        assertThat(offene(rechnung)).isFalse();
        assertThat(zu(erika, rechnung).zugeordnet()).singleElement().satisfies(buchung -> {
            assertThat(buchung.tag()).isEqualTo("2026-11-20");
            assertThat(buchung.name()).isEqualTo("Stadtwerke");
        });
        assertThat(verlauf(rechnung)).isOne();

        // Noch einmal ändert sich nichts.
        liesEin(export);
        assertThat(verlauf(rechnung)).isOne();
    }

    @Test
    void auchWennDieRechnungErstNachDemExportKommt() {
        camt(new Umsatz("2026-11-20", "-" + betrag, "Stadtwerke", STADTWERKE, "Rechnung " + nummer));

        UUID rechnung = rechnung(nummer);
        fuehreAus(abgleich, rechnung);

        assertThat(offene(rechnung)).isFalse();
    }

    /** Das zweite Kriterium von #77. */
    @Test
    void zweiGleichHoheRechnungenWerdenNichtVerwechselt() {
        UUID erste = rechnung(nummer + "1");
        UUID zweite = rechnung(nummer + "2");

        camt(new Umsatz("2026-11-20", "-" + betrag, "Stadtwerke", STADTWERKE, "Rechnung " + nummer + "2"));

        assertThat(offene(erste)).isTrue();
        assertThat(offene(zweite)).isFalse();
        assertThat(zu(erika, erste).vorschlaege()).isEmpty();
    }

    /** Ohne Rechnungsnummer weiß es niemand. Dann schlägt die App vor, statt zu raten. */
    @Test
    void unsicheresIstNurEinVorschlag() {
        UUID erste = rechnung(nummer + "1");
        UUID zweite = rechnung(nummer + "2");

        camt(new Umsatz("2026-11-20", "-" + betrag, "Stadtwerke", STADTWERKE, "Danke"));

        assertThat(offene(erste)).isTrue();
        assertThat(offene(zweite)).isTrue();
        UUID vorgang = zu(erika, erste).vorschlaege().getFirst().vorgang();
        assertThat(zu(erika, zweite).vorschlaege())
                .extracting(Kontobuchung::vorgang)
                .containsExactly(vorgang);
        assertThat(get(erika, "/api/kontobewegungen/vorschlaege?alle=true"))
                .bodyJson()
                .extractingPath("$[?(@.buchung.vorgang == '" + vorgang + "')].rechnung.nummer")
                .asArray()
                .containsExactlyInAnyOrder((int) daten.nummer(erste), (int) daten.nummer(zweite));

        // Jemand sagt, zu welcher sie gehört. Damit ist die andere vom Tisch.
        entscheide(erika, zweite, vorgang, true);
        assertThat(offene(zweite)).isFalse();
        assertThat(offene(erste)).isTrue();
        assertThat(zu(erika, erste).vorschlaege()).isEmpty();
    }

    @Test
    void werEinenVorschlagAblehntSiehtIhnNichtWieder() {
        UUID rechnung = rechnung(nummer);
        camt(new Umsatz("2026-11-20", "-" + betrag, "Stadtwerke", STADTWERKE, "Danke"));

        entscheide(erika, rechnung, zu(erika, rechnung).vorschlaege().getFirst().vorgang(), false);

        assertThat(zu(erika, rechnung).vorschlaege()).isEmpty();
        assertThat(offene(rechnung)).isTrue();
    }

    @Test
    void zurueckgenommenOrdnetDieAppNichtWiederZu() {
        UUID rechnung = rechnung(nummer);
        UUID export = camt(new Umsatz("2026-11-20", "-" + betrag, "Stadtwerke", STADTWERKE, "Rechnung " + nummer));
        UUID eintrag = Zugriff.alsDienst(() -> jdbc.sql("select id from protokoll where dokument_id = ? and art = ?")
                .params(rechnung, Zahlungszuordnungen.ZUGEORDNET)
                .query(UUID.class)
                .single());

        assertThat(mockMvc.post()
                        .uri("/api/dokumente/" + daten.nummer(rechnung) + "/verlauf/" + eintrag + "/ruecknahme")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .with(angemeldet(erika, Rolle.NUTZER))
                        .with(csrf()))
                .hasStatus2xxSuccessful();
        assertThat(offene(rechnung)).isTrue();

        liesEin(export);
        assertThat(offene(rechnung)).isTrue();
        assertThat(zu(erika, rechnung).zugeordnet()).isEmpty();
    }

    @Test
    void zuFruehZuVielOderAnJemandAnderenPasstNicht() {
        UUID rechnung = rechnung(nummer);

        camt(
                new Umsatz("2026-10-20", "-" + betrag, "Stadtwerke", STADTWERKE, "Rechnung " + nummer),
                new Umsatz("2026-11-20", "-1.00", "Stadtwerke", STADTWERKE, "Rechnung " + nummer),
                new Umsatz("2026-11-20", betrag, "Stadtwerke", STADTWERKE, "Rechnung " + nummer),
                new Umsatz("2026-11-20", "-" + betrag, "Autohaus", KONTO, "Danke"));

        assertThat(offene(rechnung)).isTrue();
        assertThat(zu(erika, rechnung).vorschlaege()).isEmpty();
    }

    /** Stimmt nur die Nummer, aber nicht das Konto, könnte es Betrug sein oder ein Dienst wie PayPal. */
    @Test
    void einFremdesKontoIstNieSicher() {
        UUID rechnung = rechnung(nummer);

        camt(new Umsatz("2026-11-20", "-" + betrag, "Inkasso", KONTO, "Rechnung " + nummer));

        assertThat(offene(rechnung)).isTrue();
        assertThat(zu(erika, rechnung).vorschlaege()).hasSize(1);
    }

    @Test
    void mahnungUndRechnungSindZusammenBezahlt() {
        UUID rechnung = rechnung(nummer);
        UUID mahnung = rechnung(nummer);

        camt(new Umsatz("2026-11-20", "-" + betrag, "Stadtwerke", STADTWERKE, "Rechnung " + nummer));

        assertThat(offene(rechnung)).isFalse();
        assertThat(offene(mahnung)).isFalse();
    }

    @Test
    void ueberlappendeExporteZaehlenJedeBuchungEinmal() {
        String name = "Verein " + nummer;
        Umsatz oktober = new Umsatz("2026-10-05", "-10.00", name, STADTWERKE, "Beitrag Oktober");
        Umsatz november = new Umsatz("2026-11-05", "-10.00", name, STADTWERKE, "Beitrag November");
        Umsatz dezember = new Umsatz("2026-12-05", "-10.00", name, STADTWERKE, "Beitrag Dezember");
        Umsatz erstattung = new Umsatz("2026-12-06", "2.50", name, STADTWERKE, "Erstattung");

        camt(oktober, november);
        camt(november, dezember, erstattung);

        Kontouebersicht uebersicht = suche(erika, name, null, null);
        assertThat(uebersicht.buchungen())
                .extracting(buchung -> buchung.tag().toString())
                .containsExactly("2026-12-06", "2026-12-05", "2026-11-05", "2026-10-05");
        assertThat(uebersicht.summen()).singleElement().satisfies(summe -> {
            assertThat(summe.ausgaben()).isEqualByComparingTo("30.00");
            assertThat(summe.anzahlAusgaben()).isEqualTo(3);
            assertThat(summe.einnahmen()).isEqualByComparingTo("2.50");
        });
        assertThat(suche(erika, name, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))
                        .summen())
                .extracting(Kontosumme::anzahlAusgaben)
                .containsExactly(1L);
    }

    @Test
    void findetNamenAuchInAndererFormUndHinterPaypal() {
        String wort = "Muster" + nummer.toLowerCase();
        camt(
                new Umsatz("2026-11-01", "-1.00", "STADTWERK " + wort.toUpperCase() + " GMBH", STADTWERKE, "x"),
                new Umsatz("2026-11-02", "-2.00", "PayPal Europe", STADTWERKE, "Ihr Einkauf bei " + wort),
                new Umsatz("2026-11-03", "-4.00", "Bäcker", STADTWERKE, "nicht " + wort));

        assertThat(suche(erika, wort, null, null).summen())
                .singleElement()
                .satisfies(summe -> assertThat(summe.ausgaben()).isEqualByComparingTo("3.00"));
        assertThat(suche(erika, "Stadtwerke " + wort, null, null).anzahl()).isOne();
    }

    /** Max sieht den gemeinsamen Export nicht, also auch keine Buchung daraus. */
    @Test
    void beschraenkteExporteBleibenVerborgen() {
        UUID rechnung = rechnung(nummer);
        UUID export = camt(new Umsatz("2026-11-20", "-" + betrag, "Stadtwerke " + nummer, STADTWERKE, "Danke"));
        daten.beschraenkeDokument(export, erika);
        UUID vorgang = zu(erika, rechnung).vorschlaege().getFirst().vorgang();

        assertThat(suche(max, nummer, null, null).buchungen()).isEmpty();
        assertThat(zu(max, rechnung).vorschlaege()).isEmpty();
        assertThat(sende(max, rechnung, vorgang, true)).hasStatus(404);

        entscheide(erika, rechnung, vorgang, true);
        assertThat(zu(max, rechnung).zugeordnet()).isEmpty();
        assertThat(zu(erika, rechnung).zugeordnet()).hasSize(1);
    }

    /** Beim ersten Mal fragt die App, welche Spalte was ist. Danach liest sie Exporte dieser Bank von selbst. */
    @Test
    void eineCsvZuordnungGiltFuerDieBank() {
        UUID rechnung = rechnung(nummer);
        String kopf = CSV.formatted(nummer);
        UUID erster = csv(kopf
                + "20.11.2026;Stadtwerke;Rechnung %s;%s;-%s;\n"
                        .formatted(nummer, STADTWERKE, betrag.replace('.', ',')));
        assertThat(get(erika, "/api/dokumente/" + daten.nummer(erster) + "/kontoexport"))
                .bodyJson()
                .extractingPath("$.lage")
                .isEqualTo("ZUORDNUNG_FEHLT");
        assertThat(offene(rechnung)).isTrue();

        String wahl = "{\"tag\":0,\"name\":1,\"zweck\":[2],\"iban\":3,\"betrag\":4}";
        assertThat(mockMvc.post()
                        .uri("/api/dokumente/" + daten.nummer(erster) + "/kontoexport/vorschau")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wahl)
                        .with(angemeldet(erika, Rolle.NUTZER))
                        .with(csrf()))
                .bodyJson()
                .extractingPath("$.umsaetze[0].name")
                .isEqualTo("Stadtwerke");
        assertThat(put(erika, "/api/dokumente/" + daten.nummer(erster) + "/kontoexport/spalten", wahl))
                .hasStatus(204);
        fuehreAus(abgleich, erster);
        assertThat(offene(rechnung)).isFalse();

        csv(kopf + "21.11.2026;Kino %s;Karte;;-9,99;\n".formatted(nummer));
        assertThat(suche(max, "Kino " + nummer, null, null).anzahl()).isOne();
    }

    @Test
    void lehntUnmoeglicheSpaltenAb() {
        UUID export = csv(CSV.formatted(nummer) + "20.11.2026;A;B;;-1,00;\n");
        String adresse = "/api/dokumente/" + daten.nummer(export) + "/kontoexport/spalten";

        assertThat(put(erika, adresse, "{\"tag\":0,\"betrag\":99}")).hasStatus(400);
        assertThat(put(erika, adresse, "{\"tag\":1,\"betrag\":2}")).hasStatus(400);
        assertThat(put(
                        erika,
                        "/api/dokumente/" + daten.nummer(rechnung(nummer)) + "/kontoexport/spalten",
                        "{\"tag\":0,\"betrag\":1}"))
                .hasStatus(404);
    }

    @Test
    void wasKeinKontoexportIstVerschwindetSamtBuchungen() {
        UUID export = camt(new Umsatz("2026-11-20", "-5.00", "Kasse " + nummer, STADTWERKE, "x"));
        String adresse = "/api/dokumente/" + daten.nummer(export) + "/kontoexport";

        assertThat(put(erika, adresse, "{\"kontoexport\":false}")).hasStatus(204);
        fuehreAus(einlesen, export);
        assertThat(suche(erika, nummer, null, null).buchungen()).isEmpty();
        assertThat(get(erika, adresse)).bodyJson().extractingPath("$.lage").isEqualTo("VERWORFEN");

        assertThat(put(erika, adresse, "{\"kontoexport\":true}")).hasStatus(204);
        fuehreAus(einlesen, export);
        assertThat(suche(erika, nummer, null, null).buchungen()).hasSize(1);
    }

    private UUID camt(Umsatz... umsaetze) {
        return nimmAuf("auszug.xml", Testauszuege.camt(KONTO, umsaetze));
    }

    private UUID csv(String inhalt) {
        return nimmAuf("umsaetze.csv", inhalt);
    }

    private UUID nimmAuf(String name, String inhalt) {
        UUID dokument = daten.dokument(ordner, erika);
        aendere("update dokument set gemeinsam = true where id = ?", dokument);
        Testauszuege.nimmAuf(exporte, dokument, name, inhalt);
        liesEin(dokument);
        return dokument;
    }

    private void liesEin(UUID export) {
        fuehreAus(einlesen, export);
        fuehreAus(abgleich, export);
    }

    private void fuehreAus(Auftragsart art, UUID dokument) {
        Auftrag auftrag = new Auftrag(UUID.randomUUID(), art.name(), Map.of("dokument", dokument.toString()), 1);
        assertThatCode(() -> Zugriff.alsDienst(() -> {
                    Auftragsart.Abschluss abschluss = art.fuehreAus(auftrag);
                    transaktion.executeWithoutResult(status -> abschluss.speichere());
                    return null;
                }))
                .doesNotThrowAnyException();
    }

    /** Über die Stadtwerke, vom 1.11.2026, zahlbar in einem Monat. */
    private UUID rechnung(String rechnungsnummer) {
        UUID dokument = daten.dokument(ordner, erika);
        aendere("""
                update dokument set datum = '2026-11-01', gemeinsam = true,
                       dokumenttyp_id = (select id from dokumenttyp where name = 'Rechnung') where id = ?
                """, dokument);
        aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'Rechnung', 'textebene')",
                dokument);
        fakt(dokument, "iban", null, STADTWERKE);
        fakt(dokument, "betrag", "Zahlbetrag", betrag);
        fakt(dokument, "frist", "Zahlbar bis", LocalDate.now().plusDays(30).toString());
        fakt(dokument, "nummer", "Rechnungsnummer", rechnungsnummer);
        return dokument;
    }

    private void fakt(UUID dokument, String art, @Nullable String bezeichnung, String wert) {
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung, fremd)
                select ?, 1, count(*), count(*) + 1, ?, ?, ?, ?, case ? when 'iban' then 'pruefziffer' else 'text' end,
                       case ? when 'iban' then true end
                  from fakt where dokument_id = ?
                """, dokument, art, bezeichnung, wert, wert, art, art, dokument);
    }

    private boolean offene(UUID rechnung) {
        return Zugriff.alsPerson(erika, () -> fristen.zahlungen(erika, daten.nummer(rechnung))).stream()
                .allMatch(frist -> frist.erledigt() == null);
    }

    private Rechnungsbuchungen zu(UUID person, UUID rechnung) {
        return Zugriff.alsPerson(person, () -> kontobewegungen.zuRechnung(person, daten.nummer(rechnung)));
    }

    private Kontouebersicht suche(UUID person, String wer, @Nullable LocalDate von, @Nullable LocalDate bis) {
        return Zugriff.alsPerson(person, () -> kontobewegungen.uebersicht(person, Vorfilter.ALLE, wer, von, bis));
    }

    private void entscheide(UUID person, UUID rechnung, UUID vorgang, boolean passt) {
        assertThat(sende(person, rechnung, vorgang, passt)).hasStatus(204);
    }

    private MvcTestResult sende(UUID person, UUID rechnung, UUID vorgang, boolean passt) {
        return put(
                person,
                "/api/dokumente/" + daten.nummer(rechnung) + "/buchungen/" + vorgang,
                "{\"passt\":" + passt + "}");
    }

    private MvcTestResult put(UUID person, String adresse, String inhalt) {
        return mockMvc.put()
                .uri(adresse)
                .contentType(MediaType.APPLICATION_JSON)
                .content(inhalt)
                .with(angemeldet(person, Rolle.NUTZER))
                .with(csrf())
                .exchange();
    }

    private MvcTestResult get(UUID person, String adresse) {
        return mockMvc.get().uri(adresse).with(angemeldet(person, Rolle.NUTZER)).exchange();
    }

    private long verlauf(UUID dokument) {
        return Zugriff.alsDienst(() -> jdbc.sql("select count(*) from protokoll where dokument_id = ?")
                .param(dokument)
                .query(Long.class)
                .single());
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
