package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import com.sun.net.httpserver.HttpServer;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Angabe;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import io.github.damaurer.wuehlmaus.texte.Lesung.Ergebnis;
import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Woher die Beispielrechnungen stammen, steht in {@code resources/erechnung/HERKUNFT.txt}. */
class ERechnungLeserTest {

    private static final String BEISPIELE = "WUEHLMAUS_TEST_ERECHNUNGEN";

    /** Sagen nur etwas über die Form der Daten oder stehen in Worten da. */
    private static final String OHNE_AUSSAGE = ".*(?:Code|Indicator)|CustomizationID|ProfileID|UBLVersionID"
            + "|ContextParameter/ID|TaxScheme/ID|TaxCategory/ID|HeaderExchangedDocument/Name|PaymentMeans/ID|SpecifiedTradeSettlementPaymentMeans/Information"
            // Woraus sich ein Zu- oder Abschlag errechnet hat, der selbst dasteht
            + "|AllowanceCharge/(?:BaseAmount|BasisAmount|Percent)|.*TotalAmount|AllowanceChargeBasisAmount"
            // Die Nummer reicht, um das andere Schriftstück zu finden.
            + "|ReferencedDocument/IssueDateTime|GrossPriceProductTradePrice/.*"
            + "|Price/AllowanceCharge/.*"
            // Hier steht laut Vorgabe immer „Project reference“.
            + "|SpecifiedProcuringProject/Name";

    private static final Dateileser LESER = new Dateileser();

    @TempDir
    private Path ordner;

    @Test
    void liestXRechnungInUbl() {
        ERechnung rechnung = lies(beispiel("xrechnung-ubl-discount.xml")).rechnung();

        assertThat(rechnung.format()).isEqualTo("XRechnung");
        assertThat(rechnung.gutschrift()).isFalse();
        assertThat(werte(rechnung))
                .containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                        Map.entry(Feld.RECHNUNGSNUMMER, "2026-000144"),
                        Map.entry(Feld.RECHNUNGSDATUM, "2026-08-09"),
                        Map.entry(Feld.FAELLIG, "2026-09-08"),
                        Map.entry(Feld.AUSSTELLER, "Musterlieferant GmbH"),
                        Map.entry(Feld.EMPFAENGER, "Beispiel Industrie AG"),
                        Map.entry(Feld.NETTOBETRAG, "1841.60"),
                        Map.entry(Feld.UMSATZSTEUER, "337.93"),
                        Map.entry(Feld.RECHNUNGSBETRAG, "2179.53"),
                        Map.entry(Feld.ZAHLBETRAG, "1680.00"),
                        Map.entry(Feld.IBAN, "DE02120300000000202051"),
                        Map.entry(Feld.VERWENDUNGSZWECK, "2026-000144"),
                        Map.entry(Feld.STEUERNUMMER, "181/815/08155"),
                        Map.entry(Feld.UMSATZSTEUER_ID, "DE123456789"),
                        Map.entry(Feld.VERTRAGSNUMMER, "RV-2024-0088"),
                        Map.entry(Feld.BESTELLNUMMER, "BEST-2026-0771")));
    }

    /** Hier bucht der Aussteller ab, das Konto gehört also dem Empfänger. */
    @Test
    void liestXRechnungInCiiMitLastschrift() {
        Lesung lesung = lies(beispiel("xrechnung-cii-extended.xml"));

        assertThat(lesung.unvollstaendig())
                .as("Eine eingebettete Anlage ist nicht gelesen")
                .isTrue();
        assertThat(werte(lesung.rechnung()))
                .containsEntry(Feld.RECHNUNGSNUMMER, "2026-000145")
                .containsEntry(Feld.ABBUCHUNG, "2026-09-08")
                .containsEntry(Feld.IBAN_ABBUCHUNG, "DE02120300000000202051")
                .containsEntry(Feld.MANDATSREFERENZ, "MANDAT-2026-0900")
                .containsEntry(Feld.GLAEUBIGER_ID, "DE98ZZZ09999999999")
                .containsEntry(Feld.ABRECHNUNGSOBJEKT, "ANL-2026-0900")
                .containsEntry(Feld.UMSATZSTEUER, "362.75")
                .containsEntry(Feld.RECHNUNGSBETRAG, "2587.75")
                .containsEntry(Feld.ZAHLBETRAG, "2337.78")
                .doesNotContainKeys(Feld.IBAN, Feld.FAELLIG);
    }

    @Test
    void erkenntGutschriften() {
        Lesung lesung = lies(beispiel("xrechnung-ubl-credit-note.xml"));

        assertThat(lesung.rechnung().gutschrift()).isTrue();
        assertThat(text(lesung)).startsWith("Gutschrift\nRechnungsnummer: ").contains("\nGutschriftsbetrag: ");
    }

    @Test
    void zeigtXmlAlsLesbareRechnung() {
        Lesung lesung = lies(beispiel("xrechnung-ubl-discount.xml"));

        assertThat(lesung.ergebnis()).isEqualTo(Ergebnis.GELESEN);
        assertThat(lesung.mime()).isEqualTo("application/xml");
        assertThat(lesung.seiten())
                .hasSize(1)
                .extracting(Lesung.Seite::gewinnung)
                .containsOnly(Gewinnung.STRUKTUR);
        assertThat(text(lesung)).startsWith("""
                        Rechnung
                        Rechnungsnummer: 2026-000144
                        Rechnungsdatum: 09.08.2026
                        Zeitraum: 01.07.2026 bis 31.07.2026
                        Vertragsnummer: RV-2024-0088
                        """).contains("""

                        Zahlung
                        Zahlbetrag: 1.680,00 EUR
                        Zahlbar bis: 08.09.2026
                        Zahlungsart: Überweisung
                        Kontoinhaber: Musterlieferant GmbH
                        IBAN: DE02 1203 0000 0000 2020 51
                        BIC: BYLADEM1001
                        Verwendungszweck: 2026-000144
                        Zahlbar innerhalb von 30 Tagen ohne Abzug.
                        2 % Skonto bei Zahlung innerhalb von 14 Tagen

                        Aussteller
                        Name: Musterlieferant GmbH
                        Anschrift: Hauptstraße 1, 10115 Berlin
                        """, """

                        Positionen

                        1. Senior-Beratungsleistung
                        Fachliche Beratung zur Einführung der elektronischen Rechnungsstellung.
                        """, """
                        Menge: 10 Std.
                        Einzelpreis: 150,00 EUR
                        Nettobetrag: 1.500,00 EUR
                        Steuersatz: 19 %
                        """, """

                        Summen
                        Summe der Positionen: 1.869,80 EUR
                        Nachlass (3 % Mengenrabatt): 53,10 EUR
                        Zuschlag (Versandkosten): 24,90 EUR
                        Betrag ohne Umsatzsteuer: 1.841,60 EUR
                        Davon 19 % Umsatzsteuer auf 1.741,80 EUR: 330,94 EUR
                        """);
    }

    @ParameterizedTest
    @ValueSource(strings = {"factur-x.xml", "ZUGFeRD-invoice.xml", "xrechnung.xml"})
    void liestDieDatenAusEinemPdf(String anhang) throws IOException {
        Lesung lesung = lies(zugferd("Rechnung 2026-000145", anhang, "xrechnung-cii-extended.xml"));

        assertThat(lesung.seiten())
                .extracting(Lesung.Seite::gewinnung)
                .containsExactly(Gewinnung.TEXTEBENE, Gewinnung.STRUKTUR);
        assertThat(lesung.vorschau()).isNotNull();
        assertThat(lesung.rechnung().seite()).isEqualTo(2);
        assertThat(werte(lesung.rechnung())).containsEntry(Feld.ZAHLBETRAG, "2337.78");
    }

    /** ZUGFeRD 1 hat andere Namen für dieselben Elemente. */
    @Test
    void liestZugferdInVersion1() throws IOException {
        Lesung lesung = lies(xml("""
                <rsm:CrossIndustryDocument xmlns:rsm="urn:ferd:CrossIndustryDocument:invoice:1p0" xmlns:ram="ram" xmlns:udt="udt">
                  <rsm:SpecifiedExchangedDocumentContext><ram:GuidelineSpecifiedDocumentContextParameter>
                    <ram:ID>urn:ferd:CrossIndustryDocument:invoice:1p0:comfort</ram:ID>
                  </ram:GuidelineSpecifiedDocumentContextParameter></rsm:SpecifiedExchangedDocumentContext>
                  <rsm:HeaderExchangedDocument><ram:ID>4711</ram:ID><ram:TypeCode>380</ram:TypeCode>
                    <ram:IssueDateTime><udt:DateTimeString format="102">20150305</udt:DateTimeString></ram:IssueDateTime>
                  </rsm:HeaderExchangedDocument>
                  <rsm:SpecifiedSupplyChainTradeTransaction>
                    <ram:ApplicableSupplyChainTradeAgreement>
                      <ram:SellerTradeParty><ram:Name>Stadtwerke Beispielstadt</ram:Name></ram:SellerTradeParty>
                      <ram:BuyerTradeParty><ram:ID>K-17</ram:ID><ram:Name>Mira Beispiel</ram:Name></ram:BuyerTradeParty>
                    </ram:ApplicableSupplyChainTradeAgreement>
                    <ram:ApplicableSupplyChainTradeSettlement>
                      <ram:InvoiceCurrencyCode>EUR</ram:InvoiceCurrencyCode>
                      <ram:SpecifiedTradeSettlementMonetarySummation>
                        <ram:GrandTotalAmount currencyID="EUR">529.87</ram:GrandTotalAmount>
                        <ram:DuePayableAmount currencyID="EUR">529.87</ram:DuePayableAmount>
                      </ram:SpecifiedTradeSettlementMonetarySummation>
                    </ram:ApplicableSupplyChainTradeSettlement>
                    <ram:IncludedSupplyChainTradeLineItem>
                      <ram:SpecifiedSupplyChainTradeDelivery>
                        <ram:BilledQuantity unitCode="KWH">3214.5000</ram:BilledQuantity>
                      </ram:SpecifiedSupplyChainTradeDelivery>
                      <ram:SpecifiedSupplyChainTradeSettlement><ram:SpecifiedTradeSettlementMonetarySummation>
                        <ram:LineTotalAmount>445.27</ram:LineTotalAmount>
                      </ram:SpecifiedTradeSettlementMonetarySummation></ram:SpecifiedSupplyChainTradeSettlement>
                      <ram:SpecifiedTradeProduct><ram:Name>Strom</ram:Name></ram:SpecifiedTradeProduct>
                    </ram:IncludedSupplyChainTradeLineItem>
                  </rsm:SpecifiedSupplyChainTradeTransaction>
                </rsm:CrossIndustryDocument>
                """));

        assertThat(lesung.rechnung().format()).isEqualTo("ZUGFeRD");
        assertThat(werte(lesung.rechnung()))
                .containsEntry(Feld.RECHNUNGSDATUM, "2015-03-05")
                .containsEntry(Feld.AUSSTELLER, "Stadtwerke Beispielstadt")
                .containsEntry(Feld.KUNDENNUMMER, "K-17")
                .containsEntry(Feld.ZAHLBETRAG, "529.87");
        assertThat(text(lesung)).contains("\n\nStrom\nMenge: 3.214,5 kWh\nNettobetrag: 445,27 EUR");
    }

    @ParameterizedTest
    @MethodSource("beispiele")
    void jedeAngabeStehtInDerAnsichtUndAnIhrerStelle(Path datei) throws Exception {
        pruefeVollstaendig(datei);
    }

    static Stream<Path> beispiele() {
        return Stream.of("xrechnung-ubl-discount.xml", "xrechnung-cii-extended.xml", "xrechnung-ubl-credit-note.xml")
                .map(ERechnungLeserTest::beispiel);
    }

    /** Für weitere öffentliche Beispiele, die nicht hier liegen dürfen, siehe docs/entwicklung.md. */
    @Test
    @EnabledIfEnvironmentVariable(named = BEISPIELE, matches = ".+")
    void liestAuchDieBeispieleImOrdner() throws Exception {
        try (Stream<Path> dateien = Files.walk(Path.of(System.getenv(BEISPIELE)))) {
            List<Path> rechnungen = dateien.filter(datei -> datei.toString().matches(".*\\.(?:xml|pdf)"))
                    .sorted()
                    .toList();
            assertThat(rechnungen).isNotEmpty();
            assertAll(rechnungen.stream().map(rechnung -> () -> pruefeVollstaendig(rechnung)));
        }
    }

    private static void pruefeVollstaendig(Path datei) throws Exception {
        Lesung lesung = lies(datei);
        assertThat(lesung.rechnung()).as(datei.toString()).isNotNull();
        String text = lesung.seiten().get(lesung.rechnung().seite() - 1).text();
        for (Angabe angabe : lesung.rechnung().angaben()) {
            assertThat(text.substring(angabe.anfang(), angabe.ende()))
                    .as(datei.toString())
                    .isEqualTo(angabe.wert());
        }
        assertThat(werte(lesung.rechnung()))
                .as(datei.toString())
                .containsKeys(Feld.RECHNUNGSNUMMER, Feld.RECHNUNGSDATUM, Feld.AUSSTELLER, Feld.ZAHLBETRAG);

        DocumentBuilderFactory fabrik = DocumentBuilderFactory.newDefaultNSInstance();
        List<String> fehlende = new ArrayList<>();
        try (InputStream xml = daten(datei)) {
            sammleFehlende(fabrik.newDocumentBuilder().parse(xml).getDocumentElement(), text, fehlende);
        }
        assertThat(fehlende).as(datei.toString()).isEmpty();
    }

    private static InputStream daten(Path datei) throws IOException {
        if (datei.toString().endsWith(".xml")) {
            return Files.newInputStream(datei);
        }
        try (PDDocument pdf = Loader.loadPDF(datei.toFile())) {
            var anhang = pdf.getDocumentCatalog().getNames().getEmbeddedFiles();
            var namen = anhang.getNames() != null
                    ? anhang.getNames()
                    : anhang.getKids().getFirst().getNames();
            for (var eintrag : namen.entrySet()) {
                if (eintrag.getKey().endsWith(".xml")) {
                    return new ByteArrayInputStream(
                            eintrag.getValue().getEmbeddedFile().toByteArray());
                }
            }
        }
        throw new IOException("Keine Daten");
    }

    private static void sammleFehlende(Element element, String text, List<String> ziel) {
        boolean mitKindern = false;
        for (Node kind = element.getFirstChild(); kind != null; kind = kind.getNextSibling()) {
            if (kind instanceof Element unter) {
                mitKindern = true;
                sammleFehlende(unter, text, ziel);
            }
        }
        Node darueber = element.getParentNode().getParentNode();
        String weg = (darueber == null ? "" : darueber.getLocalName() + "/")
                + element.getParentNode().getLocalName() + "/" + element.getLocalName();
        if (mitKindern
                || Stream.of(weg, element.getLocalName())
                        .anyMatch(name -> name.matches("(?:.*)(?:" + OHNE_AUSSAGE + ")"))
                || element.getLocalName().endsWith("BinaryObject")) {
            return;
        }
        String ohneUmbrueche = text.replaceAll("\\s", "");
        element.getTextContent()
                .lines()
                .map(zeile -> zeile.replaceAll("\\s", "").replaceFirst("^#[A-Z]{3}#", ""))
                .filter(zeile -> !zeile.isEmpty() && !zeile.startsWith("#SKONTO#"))
                .filter(zeile -> !ohneUmbrueche.contains(wieInDerAnsicht(zeile)) && !ohneUmbrueche.contains(zeile))
                .map(zeile -> weg + " = " + zeile)
                .forEach(ziel::add);
    }

    private static String wieInDerAnsicht(String wert) {
        if (wert.matches("20\\d{2}(?:0[1-9]|1[0-2])\\d{2}|20\\d{2}-\\d{2}-\\d{2}")) {
            return LocalDate.parse(wert.replace("-", ""), DateTimeFormatter.BASIC_ISO_DATE)
                    .format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));
        }
        if (wert.matches("-?\\d+\\.\\d+")) {
            BigDecimal zahl = new BigDecimal(wert).stripTrailingZeros();
            return String.format(Locale.GERMANY, "%,." + Math.max(0, zahl.scale()) + "f", zahl);
        }
        return wert;
    }

    /** Weder eine Datei noch eine Adresse darf in die Rechnung geraten, und niemand darf merken, dass sie gelesen wird. */
    @Test
    void folgtKeinemVerweisNachAussen() throws IOException {
        AtomicInteger aufrufe = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", anfrage -> {
            aufrufe.incrementAndGet();
            anfrage.sendResponseHeaders(200, -1);
            anfrage.close();
        });
        server.start();
        try {
            String netz = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            Path geheim = Files.writeString(ordner.resolve("geheim.txt"), "Streng geheim");
            String rechnung = Files.readString(beispiel("xrechnung-ubl-discount.xml"));
            String ohneKopf = rechnung.substring(rechnung.indexOf("<ubl:Invoice"));
            List<String> koepfe = List.of(
                    "<!DOCTYPE x SYSTEM \"" + netz + "x.dtd\">",
                    "<!DOCTYPE x [<!ENTITY % p SYSTEM \"" + netz + "p.dtd\"> %p;]>",
                    "<!DOCTYPE x [<!ENTITY e SYSTEM \"" + geheim.toUri() + "\">]>",
                    "<!DOCTYPE x [<!ENTITY e SYSTEM \"" + netz + "e\">]>",
                    "<?xml-stylesheet type=\"text/xsl\" href=\"" + netz + "x.xsl\"?>");
            for (String kopf : koepfe) {
                String mitEntitaet =
                        kopf.contains("ENTITY e") ? ohneKopf.replace("Senior-Beratungsleistung", "&e;") : ohneKopf;
                String mitSchema = mitEntitaet.replaceFirst(
                        "<ubl:Invoice ",
                        "<ubl:Invoice xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:schemaLocation=\"urn:x "
                                + netz + "x.xsd\" ");
                Lesung lesung = lies(xml(kopf + mitSchema.replace("https://portal.musterlieferant.example/", netz)));
                assertThat(text(lesung)).doesNotContain("Streng geheim");
                assertThat(lesung.rechnung() != null).as(kopf).isEqualTo(!kopf.contains("DOCTYPE"));
            }
        } finally {
            server.stop(0);
        }
        assertThat(aufrufe).hasValue(0);
    }

    @Test
    void entitaetenBlaehenNichtsAuf() throws IOException {
        StringBuilder entitaeten = new StringBuilder("<!ENTITY a0 \"haha\">");
        for (int i = 1; i <= 12; i++) {
            entitaeten.append("<!ENTITY a%d \"%s\">".formatted(i, ("&a" + (i - 1) + ";").repeat(10)));
        }
        Path datei = xml("<!DOCTYPE x [" + entitaeten + "]>"
                + "<Invoice xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\"><ID>&a12;</ID></Invoice>");

        long beginn = System.nanoTime();
        Lesung lesung = lies(datei);
        assertThat(Duration.ofNanos(System.nanoTime() - beginn)).isLessThan(Duration.ofSeconds(10));
        assertThat(lesung.rechnung()).isNull();
        assertThat(text(lesung).length()).isLessThan(1_000_000);
    }

    @Test
    void anderesXmlBleibtText() throws IOException {
        Lesung lesung = lies(xml("<notiz><an>Mira</an><text>Müll rausbringen</text></notiz>"));

        assertThat(lesung.rechnung()).isNull();
        assertThat(text(lesung)).contains("Mira", "Müll rausbringen");
    }

    /** So kommt sie vom eigenen Prozess zum Backend. */
    @Test
    void kommtUnveraendertAusDemLeseprozess() throws IOException {
        ERechnung rechnung = lies(beispiel("xrechnung-ubl-discount.xml")).rechnung();
        var bytes = new ByteArrayOutputStream();
        new Lesung(Ergebnis.GELESEN, null, false, List.of(), rechnung, null, null)
                .schreibe(new DataOutputStream(bytes));

        assertThat(Lesung.lies(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())))
                        .rechnung())
                .isEqualTo(rechnung);
    }

    private Path zugferd(String sichtbar, String anhang, String daten) throws IOException {
        return Testrechnungen.pdf(
                ordner.resolve("rechnung.pdf"), anhang, Files.readAllBytes(beispiel(daten)), sichtbar);
    }

    private Path xml(String inhalt) throws IOException {
        return Files.writeString(ordner.resolve("rechnung.xml"), inhalt, StandardCharsets.UTF_8);
    }

    private static Lesung lies(Path datei) {
        return LESER.lies(datei, datei.getFileName().toString());
    }

    private static Path beispiel(String name) {
        return Testrechnungen.beispiel(name);
    }

    private static String text(Lesung lesung) {
        return lesung.seiten().stream().map(Lesung.Seite::text).collect(Collectors.joining("\n"));
    }

    private static Map<Feld, String> werte(ERechnung rechnung) {
        return rechnung.angaben().stream()
                .collect(Collectors.toMap(Angabe::feld, Angabe::vergleichswert, (erste, weitere) -> erste));
    }
}
