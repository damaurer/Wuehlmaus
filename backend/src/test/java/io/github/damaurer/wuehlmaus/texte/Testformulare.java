package io.github.damaurer.wuehlmaus.texte;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceEntry;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDComboBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDListBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton;
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.jspecify.annotations.Nullable;

/** Erfundene Formulare mit Feldern, für Tests aller Module. */
public final class Testformulare {

    private static final PDFont SCHRIFT = new PDType1Font(FontName.HELVETICA);

    private Testformulare() {}

    /**
     * Ein Antrag, der alles enthält, was sich in echten findet: Beschriftungen links, darüber, darunter und nur im
     * Namen des Feldes, Angaben zu einem Kind, etwas schon Eingetragenes, Kästchen, eine Auswahl und eine Unterschrift.
     */
    public static Path pdf(Path ordner) throws IOException {
        Path datei = ordner.resolve("antrag.pdf");
        Files.write(datei, inhalt(null));
        return datei;
    }

    static byte[] inhalt(@Nullable AccessPermission erlaubt) throws IOException {
        try (PDDocument pdf = new PDDocument()) {
            PDPage blatt = new PDPage(PDRectangle.A4);
            pdf.addPage(blatt);
            PDAcroForm formular = formular(pdf);
            try (PDPageContentStream stift = new PDPageContentStream(pdf, blatt)) {
                schreibe(stift, "Stadt Musterhausen, Amt für Betreuung", 50, 790);
                schreibe(stift, "Antrag auf Betreuungszuschuss", 50, 765);
                schreibe(stift, "Bitte senden Sie den Antrag bis zum 15.02.2027 zurück.", 50, 745);
                schreibe(stift, "1. Angaben zur antragstellenden Person", 50, 715);
                schreibe(stift, "Name:", 50, 690);
                text(formular, blatt, "Text1", null, 120, 685, 160);
                schreibe(stift, "Vorname:", 300, 690);
                text(formular, blatt, "Text2", null, 360, 685, 160);
                schreibe(stift, "Straße, Hausnummer", 50, 670);
                text(formular, blatt, "Text3", null, 50, 648, 230);
                schreibe(stift, "PLZ", 300, 670);
                text(formular, blatt, "Text4", null, 300, 648, 60).setMaxLen(5);
                schreibe(stift, "Wohnort", 380, 670);
                text(formular, blatt, "Text5", null, 380, 648, 140);
                text(formular, blatt, "Text6", "Geburtsdatum der antragstellenden Person", 120, 615, 160);
                schreibe(stift, "geboren am", 50, 620);
                schreibe(stift, "Aktenzeichen:", 300, 620);
                text(formular, blatt, "aktenzeichen", null, 390, 615, 130).setValue("BZ 4711");
                schreibe(stift, "2. Angaben zum Kind", 50, 585);
                schreibe(stift, "Name, Vorname:", 50, 560);
                text(formular, blatt, "Text7", null, 140, 555, 180);
                schreibe(stift, "Geburtsdatum:", 340, 560);
                text(formular, blatt, "Text8", null, 420, 555, 100);
                schreibe(stift, "3. Bankverbindung", 50, 525);
                schreibe(stift, "IBAN:", 50, 500);
                text(formular, blatt, "Text9", null, 120, 495, 240);
                schreibe(stift, "Besuchte Einrichtung:", 50, 470);
                text(formular, blatt, "Text10", null, 170, 465, 190);
                PDCheckBox kaestchen = new PDCheckBox(formular);
                kaestchen.setPartialName("Kontrollkästchen1");
                setze(formular, blatt, kaestchen, 50, 435, 12, 12);
                schreibe(stift, "Ich beziehe bereits Leistungen.", 70, 438);
                PDComboBox auswahl = new PDComboBox(formular);
                auswahl.setPartialName("Familienstand");
                auswahl.setOptions(List.of("l", "v", "g"), List.of("ledig", "verheiratet", "geschieden"));
                setze(formular, blatt, auswahl, 340, 435, 120, 16);
                PDSignatureField unterschrift = new PDSignatureField(formular);
                unterschrift.setPartialName("Signature1");
                setze(formular, blatt, unterschrift, 300, 380, 220, 30);
                schreibe(stift, "Ort, Datum", 50, 368);
                text(formular, blatt, "Text11", null, 50, 380, 200);
                schreibe(stift, "Unterschrift", 300, 368);
            }
            if (erlaubt != null) {
                pdf.protect(new StandardProtectionPolicy("besitzer", "", erlaubt));
            }
            var fertig = new ByteArrayOutputStream();
            pdf.save(fertig);
            return fertig.toByteArray();
        }
    }

    /**
     * Kästchen, bei denen nur eines gilt, eines mit und eines ohne eigenes Aussehen, eine Liste und ein Feld mit mehreren
     * Zeilen. Angekreuzt ist „ja“, gewählt „Bus“.
     */
    static byte[] wahl() throws IOException {
        try (PDDocument pdf = new PDDocument()) {
            PDPage blatt = new PDPage(PDRectangle.A4);
            pdf.addPage(blatt);
            PDAcroForm formular = formular(pdf);
            try (PDPageContentStream stift = new PDPageContentStream(pdf, blatt)) {
                schreibe(stift, "Haustiere:", 50, 700);
                schreibe(stift, "ja", 170, 700);
                schreibe(stift, "nein", 270, 700);
                PDRadioButton kreise = new PDRadioButton(formular);
                kreise.setPartialName("Haustiere");
                List<PDAnnotationWidget> kaesten = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    PDAnnotationWidget kasten = new PDAnnotationWidget();
                    kasten.setRectangle(new PDRectangle(150 + 100 * i, 697, 12, 12));
                    kasten.setPage(blatt);
                    kasten.setAppearance(aussehen(pdf, "" + i));
                    kasten.setAppearanceState(i == 0 ? "0" : "Off");
                    blatt.getAnnotations().add(kasten);
                    kaesten.add(kasten);
                }
                kreise.setWidgets(kaesten);
                formular.getFields().add(kreise);
                PDCheckBox kaestchen = new PDCheckBox(formular);
                kaestchen.setPartialName("Kontrollkästchen1");
                kaestchen.getWidgets().getFirst().setAppearance(aussehen(pdf, "Ein"));
                setze(formular, blatt, kaestchen, 50, 650, 12, 12);
                schreibe(stift, "Ich stimme zu.", 70, 653);
                schreibe(stift, "Anfahrt mit", 50, 610);
                PDListBox liste = new PDListBox(formular);
                liste.setPartialName("Liste1");
                liste.setOptions(List.of("Bus", "Auto"));
                setze(formular, blatt, liste, 150, 590, 100, 36);
                liste.setValue("Bus");
                schreibe(stift, "Begründung:", 50, 540);
                text(formular, blatt, "Text1", null, 150, 535, 200).setMultiline(true);
            }
            var fertig = new ByteArrayOutputStream();
            pdf.save(fertig);
            return fertig.toByteArray();
        }
    }

    private static PDAppearanceDictionary aussehen(PDDocument pdf, String an) {
        COSDictionary arten = new COSDictionary();
        for (String art : List.of(an, "Off")) {
            PDAppearanceStream bild = new PDAppearanceStream(pdf);
            bild.setBBox(new PDRectangle(12, 12));
            arten.setItem(COSName.getPDFName(art), bild);
        }
        PDAppearanceDictionary aussehen = new PDAppearanceDictionary();
        aussehen.setNormalAppearance(new PDAppearanceEntry(arten));
        return aussehen;
    }

    /** Je Zeile eine Beschriftung und ein Feld daneben. */
    public static byte[] zeilen(String... beschriftungen) throws IOException {
        try (PDDocument pdf = new PDDocument()) {
            PDPage blatt = new PDPage(PDRectangle.A4);
            pdf.addPage(blatt);
            PDAcroForm formular = formular(pdf);
            try (PDPageContentStream stift = new PDPageContentStream(pdf, blatt)) {
                float y = 780;
                for (String beschriftung : beschriftungen) {
                    schreibe(stift, beschriftung, 50, y);
                    text(formular, blatt, "Text" + (int) y, null, 220, y - 5, 200);
                    y -= 25;
                }
            }
            var fertig = new ByteArrayOutputStream();
            pdf.save(fertig);
            return fertig.toByteArray();
        }
    }

    public static Path zeilenAls(Path ordner, String name, String... beschriftungen) throws IOException {
        return Files.write(ordner.resolve(name), zeilen(beschriftungen));
    }

    private static PDAcroForm formular(PDDocument pdf) {
        PDAcroForm formular = new PDAcroForm(pdf);
        pdf.getDocumentCatalog().setAcroForm(formular);
        PDResources schriften = new PDResources();
        schriften.put(COSName.getPDFName("Helv"), SCHRIFT);
        formular.setDefaultResources(schriften);
        formular.setDefaultAppearance("/Helv 10 Tf 0 g");
        return formular;
    }

    private static PDTextField text(
            PDAcroForm formular, PDPage blatt, String name, @Nullable String hinweis, float x, float y, float breite)
            throws IOException {
        PDTextField feld = new PDTextField(formular);
        feld.setPartialName(name);
        if (hinweis != null) {
            feld.setAlternateFieldName(hinweis);
        }
        setze(formular, blatt, feld, x, y, breite, 16);
        return feld;
    }

    private static void setze(
            PDAcroForm formular, PDPage blatt, PDTerminalField feld, float x, float y, float breite, float hoehe)
            throws IOException {
        PDAnnotationWidget kasten = feld.getWidgets().getFirst();
        kasten.setRectangle(new PDRectangle(x, y, breite, hoehe));
        kasten.setPage(blatt);
        kasten.setPrinted(true);
        blatt.getAnnotations().add(kasten);
        formular.getFields().add(feld);
    }

    private static void schreibe(PDPageContentStream stift, String text, float x, float y) throws IOException {
        stift.beginText();
        stift.setFont(SCHRIFT, 10);
        stift.newLineAtOffset(x, y);
        stift.showText(text);
        stift.endText();
    }

    /** Eine Word-Vorlage mit Steuerelementen, einer Tabelle und zwei Formularfeldern der älteren Art. */
    public static Path word(Path ordner) throws IOException {
        String tabelle = zeile(zelle("Name"), zelle("Vorname"))
                + zeile(zelle(steuerelement("", "")), zelle(steuerelement("", "")))
                + zeile(zelle("Anschrift"), zelle(steuerelement("", "")));
        String inhalt = absatz(lauf("Änderungsmitteilung"))
                + absatz(lauf("Bitte zurück an die Beispielkasse."))
                + "<w:tbl><w:tblPr/><w:tblGrid><w:gridCol/><w:gridCol/></w:tblGrid>" + tabelle + "</w:tbl>"
                + absatz(lauf("Geboren am: ")
                        + steuerelement(
                                "<w:date><w:dateFormat w:val=\"dd.MM.yyyy\"/><w:lid w:val=\"de-DE\"/></w:date>", ""))
                + absatz(lauf("Meine Angaben haben sich geändert: ")
                        + steuerelement("<w14:checkbox><w14:checked w14:val=\"0\"/></w14:checkbox>", "Kästchen"))
                + absatz(lauf("Steuer-ID: ") + formularfeld("Text1", 11))
                + absatz(lauf("Bemerkung ") + formularfeld("Text2", null))
                + "<w:sdt><w:sdtPr><w:alias w:val=\"IBAN\"/><w:showingPlcHdr/>"
                + "<w:dataBinding w:xpath=\"/a\" w:storeItemID=\"{0}\"/><w:text/></w:sdtPr><w:sdtContent>"
                + absatz(lauf("Klicken oder tippen Sie hier, um Text einzugeben.")) + "</w:sdtContent></w:sdt>"
                + absatz(lauf("Familienstand: ")
                        + steuerelement(
                                "<w:dropDownList><w:listItem w:displayText=\"ledig\" w:value=\"1\"/>"
                                        + "<w:listItem w:displayText=\"verheiratet\" w:value=\"2\"/></w:dropDownList>",
                                ""));
        Path datei = ordner.resolve("vorlage.dotx");
        try (ZipOutputStream ziel = new ZipOutputStream(Files.newOutputStream(datei))) {
            // Sonst wären zwei davon dasselbe Dokument.
            ziel.setComment(UUID.randomUUID().toString());
            lege(ziel, "[Content_Types].xml", """
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">\
                    <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>\
                    <Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" \
                    ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.template.main+xml"/>\
                    </Types>""");
            lege(ziel, "_rels/.rels", """
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">\
                    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/\
                    officeDocument" Target="word/document.xml"/></Relationships>""");
            lege(ziel, "word/document.xml", """
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" \
                    xmlns:w14="http://schemas.microsoft.com/office/word/2010/wordml" \
                    xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006" mc:Ignorable="w14">\
                    <w:body>%s<w:sectPr/></w:body></w:document>""".formatted(inhalt));
        }
        return datei;
    }

    private static void lege(ZipOutputStream ziel, String name, String xml) throws IOException {
        ziel.putNextEntry(new ZipEntry(name));
        ziel.write(("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" + xml)
                .getBytes(StandardCharsets.UTF_8));
        ziel.closeEntry();
    }

    private static String absatz(String inhalt) {
        return "<w:p>" + inhalt + "</w:p>";
    }

    private static String lauf(String text) {
        return "<w:r><w:t xml:space=\"preserve\">" + text + "</w:t></w:r>";
    }

    private static String zeile(String... zellen) {
        return "<w:tr>" + String.join("", zellen) + "</w:tr>";
    }

    private static String zelle(String inhalt) {
        return "<w:tc><w:tcPr/>" + absatz(inhalt.startsWith("<") ? inhalt : lauf(inhalt)) + "</w:tc>";
    }

    private static String steuerelement(String art, String inhalt) {
        return "<w:sdt><w:sdtPr>" + (inhalt.isEmpty() ? "<w:showingPlcHdr/>" : "")
                + (art.isEmpty() ? "<w:text/>" : art) + "</w:sdtPr><w:sdtContent>"
                + (inhalt.isEmpty()
                        ? "<w:r><w:rPr><w:rStyle w:val=\"Platzhaltertext\"/></w:rPr><w:t>Hier klicken.</w:t></w:r>"
                        : lauf(inhalt))
                + "</w:sdtContent></w:sdt>";
    }

    private static String formularfeld(String name, @Nullable Integer laenge) {
        return "<w:r><w:fldChar w:fldCharType=\"begin\"><w:ffData><w:name w:val=\"" + name
                + "\"/><w:enabled/><w:textInput>"
                + (laenge == null ? "" : "<w:maxLength w:val=\"" + laenge + "\"/>")
                + "</w:textInput></w:ffData></w:fldChar></w:r>"
                + "<w:r><w:instrText xml:space=\"preserve\"> FORMTEXT </w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>"
                + "<w:r><w:rPr><w:b/><w:u w:val=\"single\"/></w:rPr><w:t>\u2002\u2002</w:t></w:r>"
                + "<w:r><w:t>\u2002\u2002\u2002</w:t></w:r>"
                + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>";
    }
}
