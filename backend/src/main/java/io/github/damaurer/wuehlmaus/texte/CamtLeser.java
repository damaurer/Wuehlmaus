package io.github.damaurer.wuehlmaus.texte;

import static java.util.function.Predicate.not;

import io.github.damaurer.wuehlmaus.texte.Kontoexport.Art;
import io.github.damaurer.wuehlmaus.texte.Kontoexport.Spalte;
import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.xml.sax.SAXException;

/**
 * Liest Kontoauszüge nach ISO 20022: camt.053 für abgeschlossene Tage und camt.052 für den laufenden. Nur vorgemerkte
 * Umsätze zählen nicht, denn sie können sich noch ändern. Auch camt.054 bleibt draußen: Darin stehen Einzelheiten zu
 * Buchungen, die der Kontoauszug schon enthält.
 */
final class CamtLeser {

    private static final int ZWECK_HOECHSTENS = 1_000;

    /** So viele Buchungen stehen in der lesbaren Ansicht auf einer Seite. */
    private static final int JE_SEITE = 50;

    private CamtLeser() {}

    /** Leer, wenn es kein Kontoauszug ist oder er sich nicht gefahrlos lesen lässt. */
    static Optional<Kontoexport> lies(InputStream xml) throws IOException {
        try {
            XmlKnoten wurzel = XmlKnoten.lies(
                    xml, (raum, name) -> name.equals("Document") && raum.matches("urn:iso:.*:camt\\.05[23]\\..*"));
            List<List<String>> zeilen = new ArrayList<>();
            List<XmlKnoten> auszuege = wurzel.alle("BkToCstmrStmt|BkToCstmrAcctRpt/Stmt|Rpt");
            for (XmlKnoten auszug : auszuege) {
                String konto = ohneLeerzeichen(auszug.wert("Acct/Id/IBAN"));
                for (XmlKnoten buchung : auszug.alle("Ntry")) {
                    lies(konto, buchung, zeilen);
                }
            }
            return auszuege.isEmpty() ? Optional.empty() : Optional.of(new Kontoexport(Art.CAMT, "", zeilen));
        } catch (SAXException e) {
            return Optional.empty();
        }
    }

    private static void lies(String konto, XmlKnoten buchung, List<List<String>> ziel) {
        String stand = buchung.wert("Sts") + buchung.wert("Sts/Cd");
        BigDecimal betrag = betrag(buchung.erster("Amt"));
        String tag = tag(buchung.erster("BookgDt"));
        if (tag.isEmpty()) {
            tag = tag(buchung.erster("ValDt"));
        }
        if (!stand.isEmpty() && !stand.equals("BOOK") || betrag == null || tag.isEmpty()) {
            return;
        }
        boolean ausgabe = buchung.wert("CdtDbtInd").equals("DBIT");
        String waehrung = buchung.erster("Amt").attribut("Ccy");
        List<XmlKnoten> einzelne = buchung.alle("NtryDtls/TxDtls");
        List<BigDecimal> betraege = einzelne.stream()
                .map(CamtLeser::einzelbetrag)
                .filter(einer -> einer != null)
                .toList();
        // Eine Sammelüberweisung zählt als mehrere Buchungen, wenn die Bank sagt, woraus sie besteht.
        boolean aufteilen = einzelne.size() > 1
                && betraege.size() == einzelne.size()
                && betraege.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(betrag) == 0;
        if (aufteilen) {
            for (int i = 0; i < einzelne.size(); i++) {
                ziel.add(zeile(konto, tag, betraege.get(i), ausgabe, waehrung, buchung, List.of(einzelne.get(i))));
            }
        } else {
            ziel.add(zeile(konto, tag, betrag, ausgabe, waehrung, buchung, einzelne));
        }
    }

    private static List<String> zeile(
            String konto,
            String tag,
            BigDecimal betrag,
            boolean ausgabe,
            String waehrung,
            XmlKnoten buchung,
            List<XmlKnoten> einzelne) {
        // Bei einer Rückbuchung stehen die Beteiligten noch so da wie bei der ursprünglichen Buchung.
        boolean anEmpfaenger = ausgabe != buchung.wert("RvslInd").equals("true");
        String seite = anEmpfaenger ? "Cdtr" : "Dbtr";
        String zweck = verbinde(
                einzelne,
                einzelner -> Stream.concat(
                        einzelner.alle("RmtInf/Ustrd").stream().map(XmlKnoten::wert),
                        Stream.of(einzelner.wert("RmtInf/Strd/CdtrRefInf/Ref"))));
        if (zweck.isEmpty()) {
            zweck = buchung.wert("AddtlNtryInf");
        }
        return List.of(
                konto,
                tag,
                (ausgabe ? betrag.negate() : betrag).toPlainString(),
                waehrung,
                verbinde(
                        einzelne,
                        einzelner -> Stream.of(
                                        einzelner.wert("RltdPties/" + seite + "/Nm"),
                                        einzelner.wert("RltdPties/" + seite + "/Pty/Nm"))
                                .filter(not(String::isEmpty))
                                .limit(1)),
                // Mehrere Konten wären keines mehr.
                einzelne.size() == 1
                        ? ohneLeerzeichen(einzelne.getFirst().wert("RltdPties/" + seite + "Acct/Id/IBAN"))
                        : "",
                zweck.substring(0, Math.min(zweck.length(), ZWECK_HOECHSTENS)),
                verbinde(
                        einzelne,
                        einzelner ->
                                Stream.of(einzelner.wert("Refs/EndToEndId")).filter(not("NOTPROVIDED"::equals))));
    }

    private static String verbinde(
            List<XmlKnoten> einzelne, java.util.function.Function<XmlKnoten, Stream<String>> werte) {
        return einzelne.stream()
                .flatMap(werte)
                .filter(not(String::isEmpty))
                .distinct()
                .collect(Collectors.joining(" "));
    }

    private static @Nullable BigDecimal einzelbetrag(XmlKnoten einzelner) {
        BigDecimal betrag = betrag(einzelner.erster("Amt"));
        return betrag == null ? betrag(einzelner.erster("AmtDtls/TxAmt/Amt")) : betrag;
    }

    private static @Nullable BigDecimal betrag(XmlKnoten knoten) {
        String wert = knoten.wert();
        return wert.matches("\\d{1,12}(\\.\\d{1,5})?") ? new BigDecimal(wert) : null;
    }

    /** Steht als Tag oder als Zeitpunkt da. */
    private static String tag(XmlKnoten knoten) {
        String wert = knoten.wert("Dt") + knoten.wert("DtTm");
        return wert.matches("\\d{4}-\\d{2}-\\d{2}.*") ? wert.substring(0, 10) : "";
    }

    static String ohneLeerzeichen(String iban) {
        return iban.replaceAll("\\s", "");
    }

    /** Statt der rohen Daten: je Buchung eine Zeile. So finden sie auch Suche und LLM. */
    static void haengeAn(Kontoexport export, Textsammler sammler) {
        List<List<String>> zeilen = export.zeilen();
        String konten = zeilen.stream()
                .map(zeile -> Kontoexport.wert(zeile, Spalte.KONTO))
                .filter(not(String::isEmpty))
                .distinct()
                .collect(Collectors.joining(", "));
        List<String> tage = zeilen.stream()
                .map(zeile -> Kontoexport.wert(zeile, Spalte.TAG))
                .sorted()
                .toList();
        String kopf = Stream.of(
                        "Kontoauszug",
                        konten.isEmpty() ? "" : "Konto: " + konten,
                        tage.isEmpty()
                                ? "Keine gebuchten Umsätze"
                                : "Buchungen vom " + Rechnungsansicht.tag(tage.getFirst()) + " bis "
                                        + Rechnungsansicht.tag(tage.getLast()))
                .filter(not(String::isEmpty))
                .collect(Collectors.joining("\n"));
        try {
            for (int ab = 0; ab == 0 || ab < zeilen.size(); ab += JE_SEITE) {
                String text = zeilen.subList(ab, Math.min(zeilen.size(), ab + JE_SEITE)).stream()
                        .map(CamtLeser::lesbar)
                        .collect(Collectors.joining("\n", ab == 0 ? kopf + "\n\n" : "", ""));
                sammler.nimm(text, Gewinnung.STRUKTUR);
            }
        } catch (Textsammler.GrenzeErreicht e) {
            // Was bis hierher gepasst hat, bleibt.
        }
    }

    private static String lesbar(List<String> zeile) {
        Predicate<String> steht = not(String::isEmpty);
        return Stream.of(
                        Rechnungsansicht.tag(Kontoexport.wert(zeile, Spalte.TAG)),
                        String.format(
                                        java.util.Locale.GERMANY,
                                        "%,.2f",
                                        new BigDecimal(Kontoexport.wert(zeile, Spalte.BETRAG)))
                                + " " + Kontoexport.wert(zeile, Spalte.WAEHRUNG),
                        Kontoexport.wert(zeile, Spalte.NAME),
                        Kontoexport.wert(zeile, Spalte.IBAN),
                        Kontoexport.wert(zeile, Spalte.ZWECK))
                .filter(steht)
                .collect(Collectors.joining(" | "));
    }
}
