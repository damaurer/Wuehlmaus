package io.github.damaurer.wuehlmaus.texte;

import static java.util.function.Predicate.not;

import io.github.damaurer.wuehlmaus.texte.ERechnung.Angabe;
import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Bezug;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.common.filespecification.PDFileSpecification;
import org.jspecify.annotations.Nullable;
import org.xml.sax.SAXException;

/** Findet Rechnungsdaten in XML- und PDF-Dateien und hängt eine lesbare Ansicht davon an die Seiten an. */
final class ERechnungLeser {

    /** Mehr Ebenen und Anhänge hat kein PDF mit einer Rechnung. */
    private static final int EBENEN_HOECHSTENS = 8;

    private static final int ANHAENGE_HOECHSTENS = 200;

    private ERechnungLeser() {}

    /** Leer, wenn es keine E-Rechnung ist oder sie sich nicht gefahrlos lesen lässt. */
    static Optional<Rechnungsinhalt> lies(InputStream xml) throws IOException {
        try {
            XmlKnoten wurzel =
                    XmlKnoten.lies(xml, (raum, name) -> UblRechnung.passt(raum, name) || CiiRechnung.passt(raum, name));
            Rechnungsinhalt inhalt =
                    wurzel.name().startsWith("CrossIndustry") ? CiiRechnung.lies(wurzel) : UblRechnung.lies(wurzel);
            return Optional.of(inhalt)
                    .filter(rechnung -> !rechnung.nummer().isEmpty()
                            || !rechnung.aussteller().name().isEmpty());
        } catch (SAXException e) {
            return Optional.empty();
        }
    }

    /** Die Rechnungsdaten stehen in einem PDF als Anhang. Wie er heißt, hängt von der Version ab. */
    static Optional<Rechnungsinhalt> lies(PDDocument pdf) {
        for (PDComplexFileSpecification anhang : anhaenge(pdf)) {
            PDEmbeddedFile datei = Stream.of(
                            anhang.getEmbeddedFileUnicode(), anhang.getEmbeddedFile(), anhang.getEmbeddedFileUnix())
                    .filter(d -> d != null)
                    .findFirst()
                    .orElse(null);
            if (datei == null || !istXml(anhang, datei)) {
                continue;
            }
            try (InputStream xml = datei.createInputStream()) {
                Optional<Rechnungsinhalt> rechnung = lies(xml);
                if (rechnung.isPresent()) {
                    return rechnung;
                }
            } catch (IOException | RuntimeException e) {
                // Ein beschädigter Anhang hält das Übrige nicht auf.
            }
        }
        return Optional.empty();
    }

    /**
     * Fügt die lesbare Ansicht als nächste Seite an.
     *
     * @return {@code null}, wenn eine Grenze erreicht war und sie deshalb fehlt
     */
    static @Nullable ERechnung haengeAn(Rechnungsinhalt inhalt, Textsammler sammler) {
        Rechnungsansicht ansicht = Rechnungsansicht.von(inhalt);
        int davor = sammler.seiten().size();
        try {
            sammler.nimm(ansicht.text(), Gewinnung.STRUKTUR);
        } catch (Textsammler.GrenzeErreicht e) {
            // Was noch gepasst hat, bleibt.
        }
        List<Lesung.Seite> seiten = sammler.seiten();
        if (seiten.size() == davor) {
            return null;
        }
        if (inhalt.anlagen().stream().anyMatch(Rechnungsinhalt.Anlage::eingebettet)) {
            sammler.vermerkeUnvollstaendig();
        }
        int laenge = seiten.getLast().text().length();
        List<Angabe> angaben = ansicht.angaben().stream()
                .filter(angabe -> angabe.ende() <= laenge)
                .toList();
        return new ERechnung(seiten.size(), inhalt.format(), inhalt.gutschrift(), angaben);
    }

    private static boolean istXml(PDComplexFileSpecification anhang, PDEmbeddedFile datei) {
        String art = datei.getSubtype();
        return Stream.of(anhang.getFileUnicode(), anhang.getFile())
                        .anyMatch(name ->
                                name != null && name.toLowerCase(Locale.ROOT).endsWith(".xml"))
                || art != null && art.toLowerCase(Locale.ROOT).endsWith("xml");
    }

    /** Aus dem Verzeichnis der Anhänge und den „zugehörigen Dateien“ von PDF/A-3. Manche Programme füllen nur eines. */
    private static Collection<PDComplexFileSpecification> anhaenge(PDDocument pdf) {
        Map<COSDictionary, PDComplexFileSpecification> ergebnis = new IdentityHashMap<>();
        List<PDComplexFileSpecification> reihenfolge = new ArrayList<>();
        List<PDComplexFileSpecification> gefunden = new ArrayList<>();
        try {
            if (pdf.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.getPDFName("AF"))
                    instanceof COSArray dateien) {
                for (COSBase eintrag : dateien) {
                    COSBase ziel = eintrag instanceof COSObject verweis ? verweis.getObject() : eintrag;
                    if (ziel instanceof COSDictionary
                            && PDFileSpecification.createFS(ziel) instanceof PDComplexFileSpecification datei) {
                        gefunden.add(datei);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // Dann bleibt das Verzeichnis.
        }
        try {
            PDDocumentNameDictionary namen = pdf.getDocumentCatalog().getNames();
            if (namen != null && namen.getEmbeddedFiles() != null) {
                sammle(namen.getEmbeddedFiles(), 0, gefunden);
            }
        } catch (IOException | RuntimeException e) {
            // Was bis hierher gefunden ist, bleibt.
        }
        for (PDComplexFileSpecification datei : gefunden) {
            if (ergebnis.putIfAbsent(datei.getCOSObject(), datei) == null) {
                reihenfolge.add(datei);
            }
        }
        return reihenfolge;
    }

    private static void sammle(
            PDNameTreeNode<PDComplexFileSpecification> knoten, int ebene, List<PDComplexFileSpecification> ziel)
            throws IOException {
        if (ebene > EBENEN_HOECHSTENS || ziel.size() >= ANHAENGE_HOECHSTENS) {
            return;
        }
        Map<String, PDComplexFileSpecification> namen = knoten.getNames();
        if (namen != null) {
            namen.values().stream()
                    .filter(datei -> datei != null)
                    .limit(ANHAENGE_HOECHSTENS)
                    .forEach(ziel::add);
        }
        if (knoten.getKids() != null) {
            for (PDNameTreeNode<PDComplexFileSpecification> kind : knoten.getKids()) {
                sammle(kind, ebene + 1, ziel);
            }
        }
    }

    /** @param profil Kennung der Vorgabe, nach der die Rechnung gebaut ist */
    static String format(String profil, String sprache) {
        String klein = profil.toLowerCase(Locale.ROOT);
        if (klein.contains("xrechnung")) {
            return "XRechnung";
        }
        // Das Profil EN 16931 von ZUGFeRD nennt sich selbst nicht. In dieser Sprache nutzt es sonst kaum jemand.
        boolean zugferd = klein.contains("factur-x")
                || klein.contains("zugferd")
                || klein.contains("ferd:")
                || sprache.equals("CII") && klein.equals("urn:cen.eu:en16931:2017");
        return zugferd ? "ZUGFeRD" : "E-Rechnung";
    }

    static String ort(String postleitzahl, String ort, String region, String land) {
        String zeile = verbinde(" ", postleitzahl, ort);
        return verbinde(", ", zeile, region.equals(ort) ? "" : region, land.equals("DE") ? "" : land);
    }

    private static String verbinde(String dazwischen, String... teile) {
        return Stream.of(teile).filter(not(String::isEmpty)).collect(Collectors.joining(dazwischen));
    }

    static Stream<String> nummern(String name, String... werte) {
        String zusammen = verbinde(", ", werte);
        return zusammen.isEmpty() ? Stream.empty() : Stream.of(name + ": " + zusammen);
    }

    static Bezug fruehereRechnung(String nummer, String datum) {
        return new Bezug("Frühere Rechnung", null, verbinde(" vom ", nummer, Rechnungsansicht.tag(datum)));
    }

    static String karte(String nummer, String inhaber) {
        return verbinde(", ", nummer, inhaber);
    }

    static String anlagenname(String beschreibung, String nummer, String datei) {
        return Stream.of(beschreibung, nummer, Textsammler.raeumeAuf(datei).replaceAll("\\s", " "))
                .filter(not(String::isEmpty))
                .distinct()
                .collect(Collectors.joining(", "));
    }
}
