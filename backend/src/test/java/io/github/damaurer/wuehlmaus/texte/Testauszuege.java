package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Collectors;

/** Erfundene Kontoauszüge nach ISO 20022. */
public final class Testauszuege {

    private Testauszuege() {}

    /**
     * @param betrag Ausgaben sind negativ
     * @param name wer das Geld bekommen oder geschickt hat
     */
    public record Umsatz(String tag, String betrag, String name, String iban, String zweck) {}

    /** camt.053 in der Fassung 8, wie sie Banken seit 2025 schicken. */
    public static String camt(String konto, Umsatz... umsaetze) {
        return auszug(konto, Arrays.stream(umsaetze).map(Testauszuege::buchung).collect(Collectors.joining()));
    }

    /** Als hätte die App diese Datei gerade gelesen, samt der Frage, ob es ein Kontoexport ist. */
    public static void nimmAuf(Kontoexporte exporte, UUID dokument, String name, String inhalt) {
        try {
            Path datei = Files.writeString(Files.createTempDirectory("auszug").resolve(name), inhalt);
            Kontoexport export = new Dateileser().lies(datei, name).kontoexport();
            Zugriff.alsDienst(() -> {
                exporte.speichere(dokument, export);
                return null;
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String auszug(String konto, String buchungen) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08"><BkToCstmrStmt>
                <GrpHdr><MsgId>1</MsgId><CreDtTm>2026-11-30T06:00:00</CreDtTm></GrpHdr>
                <Stmt><Id>1</Id><Acct><Id><IBAN>%s</IBAN></Id><Ccy>EUR</Ccy></Acct>
                %s</Stmt></BkToCstmrStmt></Document>
                """.formatted(konto, buchungen);
    }

    static String buchung(Umsatz umsatz) {
        boolean ausgabe = umsatz.betrag().startsWith("-");
        String seite = ausgabe ? "Cdtr" : "Dbtr";
        return """
                <Ntry><Amt Ccy="EUR">%s</Amt><CdtDbtInd>%s</CdtDbtInd><Sts><Cd>BOOK</Cd></Sts>
                <BookgDt><Dt>%s</Dt></BookgDt><ValDt><Dt>%3$s</Dt></ValDt>
                <NtryDtls><TxDtls><Refs><EndToEndId>NOTPROVIDED</EndToEndId></Refs>
                <RltdPties><%4$s><Pty><Nm>%5$s</Nm></Pty></%4$s><%4$sAcct><Id><IBAN>%6$s</IBAN></Id></%4$sAcct></RltdPties>
                <RmtInf><Ustrd>%7$s</Ustrd></RmtInf></TxDtls></NtryDtls></Ntry>
                """.formatted(
                        umsatz.betrag().replace("-", ""),
                        ausgabe ? "DBIT" : "CRDT",
                        umsatz.tag(),
                        seite,
                        umsatz.name(),
                        umsatz.iban(),
                        umsatz.zweck());
    }
}
