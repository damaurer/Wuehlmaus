package io.github.damaurer.wuehlmaus.texte;

import static java.nio.charset.StandardCharsets.UTF_16LE;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.texte.Kontoexport.Art;
import io.github.damaurer.wuehlmaus.texte.Lesung.Ergebnis;
import io.github.damaurer.wuehlmaus.texte.Lesung.Seite;
import io.github.damaurer.wuehlmaus.texte.Testauszuege.Umsatz;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Alle Umsätze sind erfunden, die Spalten so, wie Banken sie nennen. */
class KontoexportTest {

    private static final String KONTO = "DE89370400440532013000";
    private static final String STADTWERKE = "DE02120300000000202051";
    private static final Umsatz ABSCHLAG = new Umsatz("2026-11-03", "-85.00", "Stadtwerke", STADTWERKE, "RE 4711");
    private static final Dateileser LESER = new Dateileser();

    @TempDir
    private Path ordner;

    @Test
    void camtSagtZuJederBuchungWannWievielUndAnWen() throws IOException {
        Lesung lesung = lies(
                "auszug.xml",
                Testauszuege.camt(
                                KONTO,
                                ABSCHLAG,
                                new Umsatz("2026-11-28", "2150.75", "Muster GmbH", STADTWERKE, "Gehalt November"))
                        .getBytes(UTF_8));

        assertThat(lesung.kontoexport().art()).isEqualTo(Art.CAMT);
        assertThat(lesung.kontoexport().zeilen())
                .containsExactly(
                        List.of(KONTO, "2026-11-03", "-85.00", "EUR", "Stadtwerke", STADTWERKE, "RE 4711", ""),
                        List.of(
                                KONTO,
                                "2026-11-28",
                                "2150.75",
                                "EUR",
                                "Muster GmbH",
                                STADTWERKE,
                                "Gehalt November",
                                ""));
        assertThat(lesung.rechnung()).isNull();
        assertThat(lesung.seiten()).singleElement().extracting(Seite::text).isEqualTo("""
                        Kontoauszug
                        Konto: %s
                        Buchungen vom 03.11.2026 bis 28.11.2026

                        03.11.2026 | -85,00 EUR | Stadtwerke | %s | RE 4711
                        28.11.2026 | 2.150,75 EUR | Muster GmbH | %2$s | Gehalt November""".formatted(KONTO, STADTWERKE));
    }

    @Test
    void vorgemerkteUmsaetzeZaehlenNicht() throws IOException {
        String vorgemerkt = Testauszuege.camt(KONTO, ABSCHLAG).replace("BOOK", "PDNG");

        Lesung lesung = lies("auszug.xml", vorgemerkt.getBytes(UTF_8));

        assertThat(lesung.kontoexport().zeilen()).isEmpty();
        assertThat(lesung.seiten())
                .singleElement()
                .extracting(Seite::text)
                .asString()
                .contains("Keine gebuchten");
    }

    /** So sah der Standard bis 2025 aus: Namen ohne Pty, Sts ohne Cd. */
    @Test
    void auchDieAlteFassungUndDerLaufendeTag() throws IOException {
        String alt = Testauszuege.camt(KONTO, ABSCHLAG)
                .replace("camt.053.001.08", "camt.052.001.02")
                .replace("BkToCstmrStmt", "BkToCstmrAcctRpt")
                .replace("Stmt>", "Rpt>")
                .replaceAll("</?Pty>|</?Cd>", "");

        assertThat(lies("auszug.xml", alt.getBytes(UTF_8)).kontoexport().zeilen())
                .singleElement()
                .isEqualTo(List.of(KONTO, "2026-11-03", "-85.00", "EUR", "Stadtwerke", STADTWERKE, "RE 4711", ""));
    }

    @Test
    void einzelheitenZuBuchungenSindKeinAuszug() throws IOException {
        String einzelheiten = Testauszuege.camt(KONTO, ABSCHLAG).replace("camt.053", "camt.054");

        assertThat(lies("auszug.xml", einzelheiten.getBytes(UTF_8)).kontoexport())
                .isNull();
    }

    @Test
    void eineSammelueberweisungZaehltEinzeln() throws IOException {
        String buchung = """
                <Ntry><Amt Ccy="EUR">30.00</Amt><CdtDbtInd>DBIT</CdtDbtInd><Sts>BOOK</Sts>
                <BookgDt><Dt>2026-11-03</Dt></BookgDt><NtryDtls>
                <TxDtls><Amt Ccy="EUR">10.00</Amt><RltdPties><Cdtr><Nm>Verein</Nm></Cdtr></RltdPties></TxDtls>
                <TxDtls><Amt Ccy="EUR">20.00</Amt><RltdPties><Cdtr><Nm>Schule</Nm></Cdtr></RltdPties></TxDtls>
                </NtryDtls></Ntry>
                """;

        assertThat(lies("auszug.xml", Testauszuege.auszug(KONTO, buchung).getBytes(UTF_8))
                        .kontoexport()
                        .zeilen())
                .extracting(zeile -> zeile.get(2) + " " + zeile.get(4))
                .containsExactly("-10.00 Verein", "-20.00 Schule");
    }

    /** Kommt eine Lastschrift zurück, steht der Empfänger noch als Empfänger da, obwohl das Geld zurückkommt. */
    @Test
    void eineRueckbuchungNenntDenselbenNamen() throws IOException {
        String zurueck = Testauszuege.camt(KONTO, ABSCHLAG)
                .replace("<CdtDbtInd>DBIT</CdtDbtInd>", "<CdtDbtInd>CRDT</CdtDbtInd><RvslInd>true</RvslInd>");

        assertThat(lies("auszug.xml", zurueck.getBytes(UTF_8)).kontoexport().zeilen())
                .singleElement()
                .satisfies(zeile -> assertThat(zeile).contains("85.00", "Stadtwerke", STADTWERKE));
    }

    @Test
    void einArchivVollerAuszuegeIstEinExport() throws IOException {
        Map<String, byte[]> dateien = new LinkedHashMap<>();
        dateien.put("tag1.xml", Testauszuege.camt(KONTO, ABSCHLAG).getBytes(UTF_8));
        dateien.put(
                "tag2.xml",
                Testauszuege.camt(KONTO, new Umsatz("2026-11-04", "-9.99", "Kino", STADTWERKE, "Karte"))
                        .getBytes(UTF_8));

        Lesung lesung = lies("umsaetze.zip", zip(dateien));
        assertThat(lesung.ergebnis()).isEqualTo(Ergebnis.GELESEN);
        assertThat(lesung.kontoexport().zeilen()).hasSize(2);

        dateien.put("foto.txt", "etwas anderes".getBytes(UTF_8));
        Lesung gemischt = lies("umsaetze.zip", zip(dateien));
        assertThat(gemischt.ergebnis()).isEqualTo(Ergebnis.UNBEKANNT);
        assertThat(gemischt.kontoexport()).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '~', textBlock = """
            windows-1252 ~ "Auftragskonto";"Buchungstag";"Valutadatum";"Buchungstext";"Verwendungszweck";"Beguenstigter/Zahlungspflichtiger";"Kontonummer/IBAN";"Betrag";"Waehrung"
            UTF-8 ~ "Buchungsdatum";"Wertstellung";"Status";"Zahlungspflichtige*r";"Zahlungsempfänger*in";"Verwendungszweck";"Umsatztyp";"IBAN";"Betrag (€)"
            windows-1252 ~ Buchung;Wertstellungsdatum;Auftraggeber/Empfänger;Buchungstext;Verwendungszweck;Saldo;Währung;Betrag;Währung
            UTF-8 ~ Bezeichnung Auftragskonto;IBAN Auftragskonto;Buchungstag;Valutadatum;Name Zahlungsbeteiligter;IBAN Zahlungsbeteiligter;Verwendungszweck;Betrag;Waehrung
            windows-1252 ~ "Buchungstag";"Wertstellung (Valuta)";"Vorgang";"Buchungstext";"Umsatz in EUR"
            UTF-8 ~ Buchungstag;Wert;Umsatzart;Begünstigter / Auftraggeber;Verwendungszweck;IBAN;Betrag;Soll;Haben;Währung
            UTF-8 ~ "Booking Date","Value Date","Partner Name","Partner Iban",Type,"Payment Reference","Amount (EUR)"
            UTF-8 ~ Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance
            """)
    void erkenntDieSpaltenVielerBanken(String zeichensatz, String kopf) throws IOException {
        String trenner = kopf.contains(";") ? ";" : ",";
        int spalten = kopf.split(trenner).length;
        String zeile = "x" + (trenner + "x").repeat(spalten - 1);

        Kontoexport export = lies(
                        "umsaetze.csv", (kopf + "\r\n" + zeile + "\r\n").getBytes(Charset.forName(zeichensatz)))
                .kontoexport();

        assertThat(export.art()).isEqualTo(Art.CSV);
        assertThat(export.zeilen())
                .hasSize(2)
                .allSatisfy(eine -> assertThat(eine).hasSize(spalten));
        assertThat(String.join(trenner, export.zeilen().getFirst())).isEqualTo(kopf.replace("\"", ""));
    }

    @Test
    void liestDasKontoUndLaesstZeilenVorDerTabelleWeg() throws IOException {
        Kontoexport export = lies("umsaetze.csv", """
                "Girokonto";"DE89 3704 0044 0532 0130 00"
                "Kontostand vom 30.11.2026:";"1.234,56 €"

                "Buchungsdatum";"Zahlungsempfänger*in";"Verwendungszweck";"Betrag (€)"
                "03.11.26";"Stadtwerke; Musterstadt";"Rechnung ""4711""
                vom Oktober";"-85,00"

                "04.11.26";"Kino";"";"-9,99"
                """.getBytes(UTF_8)).kontoexport();

        assertThat(export.konto()).isEqualTo(KONTO);
        assertThat(export.kopf()).isEqualTo("buchungsdatum|zahlungsempfänger*in|verwendungszweck|betrag (€)");
        assertThat(export.zeilen())
                .containsExactly(
                        List.of("Buchungsdatum", "Zahlungsempfänger*in", "Verwendungszweck", "Betrag (€)"),
                        List.of("03.11.26", "Stadtwerke; Musterstadt", "Rechnung \"4711\" vom Oktober", "-85,00"),
                        List.of("04.11.26", "Kino", "", "-9,99"));
    }

    @Test
    void dasKontoStehtBeiManchenBankenImNamenDerDatei() throws IOException {
        byte[] inhalt = "\ufeffBuchungstag;Umsatzart;Betrag\n03.11.2026;Karte;-85,00\n".getBytes(UTF_16LE);

        Kontoexport export = lies(KONTO + "_2026.csv", inhalt).kontoexport();

        assertThat(export.konto()).isEqualTo(KONTO);
        assertThat(export.zeilen()).hasSize(2);
    }

    @Test
    void andereTabellenSindKeinExport() throws IOException {
        Lesung lesung = lies("adressen.csv", "Name;Straße;Ort\nMeyer;Weg 1;Köln\n".getBytes(UTF_8));

        assertThat(lesung.kontoexport()).isNull();
        assertThat(lesung.seiten())
                .singleElement()
                .extracting(Seite::text)
                .asString()
                .contains("Meyer");
    }

    @Test
    void kommtUnveraendertAusDemLeseprogramm() throws IOException {
        Lesung lesung = lies("auszug.xml", Testauszuege.camt(KONTO, ABSCHLAG).getBytes(UTF_8));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        lesung.schreibe(new DataOutputStream(bytes));

        Lesung danach = Lesung.lies(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));

        assertThat(danach.kontoexport()).isEqualTo(lesung.kontoexport());
    }

    private Lesung lies(String name, byte[] inhalt) throws IOException {
        return LESER.lies(Files.write(ordner.resolve(name), inhalt), name);
    }

    private static byte[] zip(Map<String, byte[]> dateien) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String name : dateien.keySet()) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(dateien.get(name));
            }
        }
        return bytes.toByteArray();
    }
}
