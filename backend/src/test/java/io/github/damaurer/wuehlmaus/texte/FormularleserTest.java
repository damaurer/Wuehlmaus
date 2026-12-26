package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FormularleserTest {

    private final Formularleser leser = new Formularleser();

    @TempDir
    private Path ordner;

    @Test
    void liestDieFelderEinerPdfDateiMitDemWasDanebenSteht() throws Exception {
        Formularinhalt formular = leser.lies(Testformulare.pdf(ordner), "antrag.pdf", List.of());

        assertThat(formular.gesperrt()).isFalse();
        assertThat(formular.felder()).extracting(Formularfeld::nr).containsExactlyElementsOf(bis(15));
        assertThat(formular.felder())
                .extracting(Formularfeld::art, Formularfeld::beschriftung, Formularfeld::eingetragen)
                .containsExactly(
                        tuple(Feldart.TEXT, "Name:", null),
                        tuple(Feldart.TEXT, "Vorname:", null),
                        tuple(Feldart.TEXT, "Straße, Hausnummer", null),
                        tuple(Feldart.TEXT, "PLZ", null),
                        tuple(Feldart.TEXT, "Wohnort", null),
                        tuple(Feldart.TEXT, "Geburtsdatum der antragstellenden Person", null),
                        tuple(Feldart.TEXT, "Aktenzeichen:", "BZ 4711"),
                        tuple(Feldart.TEXT, "Name, Vorname:", null),
                        tuple(Feldart.TEXT, "Geburtsdatum:", null),
                        tuple(Feldart.TEXT, "IBAN:", null),
                        tuple(Feldart.TEXT, "Besuchte Einrichtung:", null),
                        tuple(Feldart.ANKREUZEN, "Ich beziehe bereits Leistungen.", null),
                        tuple(Feldart.AUSWAHL, "Familienstand", null),
                        tuple(Feldart.TEXT, "Ort, Datum", null),
                        tuple(Feldart.UNTERSCHRIFT, "Unterschrift", null));
        assertThat(formular.felder().get(3).laenge()).isEqualTo(5);
        assertThat(formular.text())
                .contains(
                        "1. Angaben zur antragstellenden Person\nName: [Feld 1: Name:] Vorname: [Feld 2: Vorname:]",
                        "Aktenzeichen: BZ 4711\n2. Angaben zum Kind\n",
                        "[ ] Ich beziehe bereits Leistungen. [Auswahl]");
    }

    @Test
    void liestDieFelderEinerWordVorlage() throws Exception {
        Formularinhalt formular = leser.lies(Testformulare.word(ordner), "vorlage.dotx", List.of());

        assertThat(formular.felder())
                .extracting(Formularfeld::nr, Formularfeld::art, Formularfeld::beschriftung, Formularfeld::laenge)
                .containsExactly(
                        tuple(1, Feldart.TEXT, "Name", null),
                        tuple(2, Feldart.TEXT, "Vorname", null),
                        tuple(3, Feldart.TEXT, "Anschrift", null),
                        tuple(4, Feldart.TEXT, "Geboren am:", null),
                        tuple(5, Feldart.ANKREUZEN, "Meine Angaben haben sich geändert:", null),
                        tuple(6, Feldart.TEXT, "Steuer-ID:", 11),
                        tuple(7, Feldart.TEXT, "Bemerkung", null),
                        tuple(8, Feldart.TEXT, "IBAN", null),
                        tuple(9, Feldart.AUSWAHL, "Familienstand:", null));
        assertThat(formular.felder().getLast().optionen()).containsExactly("ledig", "verheiratet");
        assertThat(formular.felder())
                .allSatisfy(feld -> assertThat(feld.eingetragen()).isNull());
        assertThat(formular.text())
                .contains("Geboren am:  [Feld 4: Geboren am:]", "[ ]")
                .doesNotContain("klicken", "Klicken");
    }

    @Test
    void gefuellteKopienBleibenBearbeitbar() throws Exception {
        Path original = Testformulare.pdf(ordner);
        byte[] vorher = Files.readAllBytes(original);
        Path pdf = fuelle(original, "a.pdf", new Feldeintrag(1, "Beispiel", false), new Feldeintrag(5, "Łódź", true));

        assertThat(original).hasBinaryContent(vorher);
        assertThat(leser.lies(pdf, "a.pdf", List.of()).felder())
                .extracting(Formularfeld::eingetragen)
                .containsExactly(
                        "Beispiel",
                        null,
                        null,
                        null,
                        "Łódź",
                        null,
                        "BZ 4711",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);
        try (PDDocument gefuellt = Loader.loadPDF(pdf.toFile())) {
            PDField name = gefuellt.getDocumentCatalog().getAcroForm().getField("Text1");
            assertThat(name.isReadOnly()).isFalse();
            assertThat(name.getWidgets().getFirst().getAppearanceCharacteristics())
                    .isNull();
            assertThat(farbe(gefuellt, "Text5")).containsExactly(1f, 0.93f, 0.6f);
            assertThat(gefuellt.getDocumentCatalog()
                            .getAcroForm()
                            .getField("Text5")
                            .getWidgets()
                            .getFirst()
                            .getNormalAppearanceStream())
                    .isNotNull();
        }

        Path word = fuelle(
                Testformulare.word(ordner),
                "a.dotx",
                new Feldeintrag(3, "Ahornweg 7, 00815 Musterhausen", false),
                new Feldeintrag(4, "14.03.1986", false),
                new Feldeintrag(6, "04271635847", true),
                new Feldeintrag(8, "DE02 1203 0000 0000 2020 51", true));
        Formularinhalt gefuellt = leser.lies(word, "a.dotx", List.of());
        assertThat(gefuellt.felder())
                .extracting(Formularfeld::eingetragen)
                .containsExactly(
                        null,
                        null,
                        "Ahornweg 7, 00815 Musterhausen",
                        "14.03.1986",
                        null,
                        "04271635847",
                        null,
                        "DE02 1203 0000 0000 2020 51",
                        null);
        String xml = xml(word);
        assertThat(xml)
                .contains("w:fullDate=\"1986-03-14T00:00:00Z\"", "<w:b/><w:highlight w:val=\"yellow\"/><w:u ")
                .doesNotContain("dataBinding");
        assertThat(xml.split("w:highlight", -1)).hasSize(3);
    }

    @Test
    void kreuztAnUndWaehltAus() throws Exception {
        Path datei = Files.write(ordner.resolve("wahl.pdf"), Testformulare.wahl());
        List<Formularfeld> felder = leser.lies(datei, "wahl.pdf", List.of()).felder();
        assertThat(felder)
                .extracting(
                        Formularfeld::art,
                        Formularfeld::beschriftung,
                        Formularfeld::optionen,
                        Formularfeld::eingetragen,
                        Formularfeld::mehrzeilig)
                .containsExactly(
                        tuple(Feldart.AUSWAHL, "Haustiere:", List.of("ja", "nein"), "ja", false),
                        tuple(Feldart.ANKREUZEN, "Ich stimme zu.", List.of(), null, false),
                        tuple(Feldart.AUSWAHL, "Anfahrt mit", List.of("Bus", "Auto"), "Bus", false),
                        tuple(Feldart.TEXT, "Begründung:", List.of(), null, true));
        // Unten links ist in einer PDF-Datei der Ursprung, hier oben links.
        assertThat(felder.get(1).lage()).containsExactly(840, 2137, 1042, 2279);

        Path kopie = fuelle(
                datei,
                "wahl.pdf",
                new Feldeintrag(1, "nein", 1, false, null),
                new Feldeintrag(2, "x", false),
                new Feldeintrag(3, "Auto", 1, false, null));
        assertThat(leser.lies(kopie, "wahl.pdf", List.of()).felder())
                .extracting(Formularfeld::eingetragen)
                .containsExactly("nein", "x", "Auto", null);

        Path geleert = fuelle(
                kopie,
                "wahl2.pdf",
                new Feldeintrag(1, "", false),
                new Feldeintrag(2, "", false),
                new Feldeintrag(3, "", false));
        assertThat(leser.lies(geleert, "wahl.pdf", List.of()).felder())
                .extracting(Formularfeld::eingetragen)
                .containsOnlyNulls();

        Path zeilen = fuelle(datei, "wahl3.pdf", new Feldeintrag(4, "Erstens\nZweitens", false));
        try (PDDocument pdf = Loader.loadPDF(zeilen.toFile())) {
            assertThat(pdf.getDocumentCatalog().getAcroForm().getField("Text1").getValueAsString())
                    .contains("Erstens", "Zweitens");
        }
    }

    @Test
    void ankreuzenGehtAuchOhneEigenesAussehenUndInWord() throws Exception {
        Path pdf = fuelle(
                Testformulare.pdf(ordner),
                "a.pdf",
                new Feldeintrag(12, "x", false),
                new Feldeintrag(13, "verheiratet", 1, false, null));
        assertThat(leser.lies(pdf, "a.pdf", List.of()).felder().subList(11, 13))
                .extracting(Formularfeld::eingetragen)
                .containsExactly("x", "verheiratet");
        try (PDDocument gefuellt = Loader.loadPDF(pdf.toFile())) {
            assertThat(gefuellt.getDocumentCatalog()
                            .getAcroForm()
                            .getField("Familienstand")
                            .getCOSObject()
                            .getString(COSName.V))
                    .isEqualTo("v");
        }

        Path word = fuelle(
                Testformulare.word(ordner),
                "a.dotx",
                new Feldeintrag(5, "x", false),
                new Feldeintrag(9, "verheiratet", 1, false, null));
        List<Formularfeld> felder = leser.lies(word, "a.dotx", List.of()).felder();
        assertThat(felder.get(4).eingetragen()).isEqualTo("x");
        assertThat(felder.get(8).eingetragen()).isEqualTo("verheiratet");
    }

    @Test
    void zeigtEineSeiteDerGefuelltenKopie() throws Exception {
        Path datei = Testformulare.pdf(ordner);
        byte[] leer = leser.zeige(datei, "a.pdf", null, List.of(), 1, 0);
        byte[] gefuellt = leser.zeige(datei, "a.pdf", null, List.of(new Feldeintrag(1, "Beispiel", false)), 1, 0);
        assertThat(ImageIO.read(new ByteArrayInputStream(gefuellt)).getHeight()).isGreaterThan(1000);
        assertThat(gefuellt).isNotEqualTo(leer);
        assertThat(leser.zeige(Testformulare.word(ordner), "a.dotx", null, List.of(), 1, 0))
                .isNull();
    }

    @Test
    void unterschriebeneUndGesperrteLassenSichNichtFuellen() throws Exception {
        AccessPermission nichts = new AccessPermission();
        nichts.setCanFillInForm(false);
        nichts.setCanModifyAnnotations(false);
        Path gesperrt = Files.write(ordner.resolve("gesperrt.pdf"), Testformulare.inhalt(nichts));
        Path unterschrieben = ordner.resolve("unterschrieben.pdf");
        try (PDDocument pdf = Loader.loadPDF(Testformulare.pdf(ordner).toFile())) {
            ((PDSignatureField) pdf.getDocumentCatalog().getAcroForm().getField("Signature1"))
                    .setValue(new PDSignature());
            pdf.save(unterschrieben.toFile());
        }
        for (Path datei : List.of(gesperrt, unterschrieben)) {
            assertThat(leser.lies(datei, "a.pdf", List.of()).gesperrt()).isTrue();
            assertThat(leser.fuelle(datei, "a.pdf", null, List.of(new Feldeintrag(1, "Beispiel", false))))
                    .isNull();
        }
    }

    @Test
    void wasVerbotenWarBleibtInDerKopieVerboten() throws Exception {
        AccessPermission nurFuellen = new AccessPermission();
        nurFuellen.setCanModify(false);
        nurFuellen.setCanExtractContent(false);
        Path datei = Files.write(ordner.resolve("geschuetzt.pdf"), Testformulare.inhalt(nurFuellen));

        try (PDDocument kopie = Loader.loadPDF(
                fuelle(datei, "a.pdf", new Feldeintrag(1, "Beispiel", false)).toFile())) {
            assertThat(kopie.isEncrypted()).isTrue();
            assertThat(kopie.getCurrentAccessPermission().canModify()).isFalse();
            assertThat(kopie.getCurrentAccessPermission().canExtractContent()).isFalse();
            assertThat(kopie.getCurrentAccessPermission().canFillInForm()).isTrue();
            assertThat(kopie.getDocumentCatalog()
                            .getAcroForm()
                            .getField("Text1")
                            .getValueAsString())
                    .isEqualTo("Beispiel");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"brief.pdf", "brief.docx", "brief.doc", "geschuetzt.pdf", "kaputt.pdf", "kaputt.docx"})
    void andereDateienSindKeineFormulare(String name) {
        assertThat(leser.lies(DateileserTest.datei(name), name, List.of())).isNull();
    }

    @Test
    void dasEigeneProgrammLiestUndFuelltGenauso() throws Exception {
        Path datei = Testformulare.pdf(ordner);
        var prozesse = new Leseprozesse(Duration.ofMinutes(1));
        try {
            assertThat(prozesse.liesFormular(datei, "a.pdf", List.of()))
                    .isEqualTo(leser.lies(datei, "a.pdf", List.of()));
            assertThat(prozesse.liesFormular(DateileserTest.datei("brief.pdf"), "brief.pdf", List.of()))
                    .isNull();
            Path kopie = Files.write(
                    ordner.resolve("kopie.pdf"),
                    prozesse.fuelleFormular(datei, "a.pdf", null, List.of(new Feldeintrag(2, "Jonas", true))));
            assertThat(leser.lies(kopie, "a.pdf", List.of()).felder().get(1).eingetragen())
                    .isEqualTo("Jonas");
            assertThat(prozesse.fuelleFormular(DateileserTest.datei("kaputt.pdf"), "kaputt.pdf", null, List.of()))
                    .isEmpty();
        } finally {
            prozesse.destroy();
        }
    }

    private Path fuelle(Path datei, String name, Feldeintrag... eintraege) throws Exception {
        return Files.write(ordner.resolve("kopie-" + name), leser.fuelle(datei, name, null, List.of(eintraege)));
    }

    private static float[] farbe(PDDocument pdf, String feld) {
        return pdf.getDocumentCatalog()
                .getAcroForm()
                .getField(feld)
                .getWidgets()
                .getFirst()
                .getAppearanceCharacteristics()
                .getBackground()
                .getComponents();
    }

    private static String xml(Path word) throws Exception {
        try (ZipFile zip = new ZipFile(word.toFile())) {
            return new String(
                    zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<Integer> bis(int nr) {
        return IntStream.rangeClosed(1, nr).boxed().toList();
    }
}
