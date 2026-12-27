package io.github.damaurer.wuehlmaus.texte;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;

/** Für Tests aller Module: E-Rechnungen zum Einlesen. */
public final class Testrechnungen {

    /** @param seiten der Text jeder Seite, die lesbare Ansicht zuletzt */
    public record Gelesen(List<String> seiten, ERechnung rechnung) {}

    private Testrechnungen() {}

    /** Eine Datei aus {@code resources/erechnung}. */
    public static Path beispiel(String name) {
        return Path.of("src", "test", "resources", "erechnung", name);
    }

    /** Wie im Betrieb gelesen. */
    public static Gelesen lies(Path datei) {
        Lesung lesung = new Dateileser().lies(datei, datei.getFileName().toString());
        return new Gelesen(
                lesung.seiten().stream().map(Lesung.Seite::text).toList(), Objects.requireNonNull(lesung.rechnung()));
    }

    /** Die Seiten müssen schon gespeichert sein. */
    public static void speichere(ERechnungen rechnungen, UUID dokument, ERechnung rechnung) {
        rechnungen.speichere(dokument, rechnung);
    }

    /** Wie ZUGFeRD: Zu sehen sind die Zeilen, die Daten stecken als Anhang darin. */
    public static Path pdf(Path ziel, String anhang, byte[] daten, String... zeilen) throws IOException {
        try (PDDocument pdf = new PDDocument()) {
            PDPage seite = new PDPage();
            pdf.addPage(seite);
            try (var inhalt = new PDPageContentStream(pdf, seite)) {
                inhalt.beginText();
                inhalt.setFont(new PDType1Font(FontName.HELVETICA), 12);
                inhalt.setLeading(18);
                inhalt.newLineAtOffset(72, 700);
                for (String zeile : zeilen) {
                    inhalt.showText(zeile);
                    inhalt.newLine();
                }
                inhalt.endText();
            }
            PDEmbeddedFile datei = new PDEmbeddedFile(pdf, new ByteArrayInputStream(daten));
            datei.setSubtype("text/xml");
            PDComplexFileSpecification angaben = new PDComplexFileSpecification();
            angaben.setFile(anhang);
            angaben.setFileUnicode(anhang);
            angaben.setEmbeddedFile(datei);
            PDEmbeddedFilesNameTreeNode dateien = new PDEmbeddedFilesNameTreeNode();
            dateien.setNames(Map.of(anhang, angaben));
            PDDocumentNameDictionary namen = new PDDocumentNameDictionary(pdf.getDocumentCatalog());
            namen.setEmbeddedFiles(dateien);
            pdf.getDocumentCatalog().setNames(namen);
            pdf.save(ziel.toFile());
        }
        return ziel;
    }
}
