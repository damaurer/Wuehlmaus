package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.damaurer.wuehlmaus.testsatz.Testdokument.Wiedergabe;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Stelle;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Formulare, deren Datei keine Felder kennt. Zeigt auch, ob die Texterkennung und die Suche nach Linien zusammenpassen. */
@ExtendWith(MitProgrammen.class)
class PapierformularTest {

    private static final Pattern MERKMAL = Pattern.compile("(?iu)" + Papierformular.MERKMAL);

    @TempDir
    private Path ordner;

    private final Formularleser leser = new Formularleser();

    /** Umrandete Felder, einzelne Kästchen für die IBAN, Kästchen zum Ankreuzen, Unterschriftszeile */
    @ParameterizedTest
    @EnumSource
    void findetUmrandeteFelder(Wiedergabe wiedergabe) throws Exception {
        Formularinhalt inhalt = lies(datei(wiedergabe, Testpapier.kaesten()));
        assertThat(inhalt.ohneFelder()).isTrue();
        assertThat(inhalt.gesperrt()).isFalse();
        assertThat(inhalt.felder())
                .extracting(Formularfeld::art)
                .containsExactly(
                        Feldart.TEXT,
                        Feldart.TEXT,
                        Feldart.TEXT,
                        Feldart.TEXT,
                        Feldart.TEXT,
                        Feldart.TEXT,
                        Feldart.TEXT,
                        Feldart.TEXT,
                        Feldart.TEXT,
                        Feldart.ANKREUZEN,
                        Feldart.ANKREUZEN,
                        Feldart.TEXT,
                        Feldart.TEXT,
                        Feldart.UNTERSCHRIFT);
        assertThat(inhalt.felder().get(8).laenge()).isEqualTo(22);
        assertThat(inhalt.felder().get(11).mehrzeilig()).isTrue();
        if (wiedergabe == Wiedergabe.TEXT || wiedergabe == Wiedergabe.SCAN) {
            assertThat(inhalt.unsicher()).isFalse();
            assertThat(inhalt.felder())
                    .extracting(Formularfeld::beschriftung)
                    .containsExactly(
                            "Familienname",
                            "Vorname",
                            "Straße, Hausnummer",
                            "PLZ",
                            "Wohnort",
                            "Geburtsdatum",
                            "Telefon (tagsüber)",
                            "E-Mail",
                            "IBAN",
                            "Ich beziehe bereits Leistungen.",
                            "Ich habe weitere Anträge gestellt.",
                            "Begründung",
                            "Ort, Datum",
                            "Unterschrift der antragstellenden Person");
        }
    }

    /** Linien neben der Beschriftung, auch gepunktete und mehrere untereinander */
    @ParameterizedTest
    @EnumSource
    void findetLinien(Wiedergabe wiedergabe) throws Exception {
        Formularinhalt inhalt = lies(datei(wiedergabe, Testpapier.linien()));
        assertThat(inhalt.felder())
                .filteredOn(feld -> !feld.beschriftung().startsWith("E-Mail"))
                .hasSize(11);
        if (wiedergabe != Wiedergabe.SCAN_SCHLECHT) {
            // Dort ist die gepunktete Linie so blass, dass sie je nach Rechner fehlt. Dafür gibt es eigenen Text.
            assertThat(inhalt.felder()).hasSize(12);
        }
        assertThat(inhalt.felder())
                .filteredOn(Formularfeld::mehrzeilig)
                .singleElement()
                .satisfies(feld -> assertThat(feld.beschriftung()).isEqualTo("Bemerkungen:"));
        assertThat(inhalt.felder().getLast().art()).isEqualTo(Feldart.UNTERSCHRIFT);
        assertThat(inhalt.felder())
                .extracting(Formularfeld::beschriftung)
                .contains("Name:", "Geburtsdatum:", "Straße, Nr.:", "PLZ, Ort:", "Telefon:", "IBAN:");
        assertThat(inhalt.text()).contains("[Feld 1: Name:]");
    }

    /** Eine Tabelle, in der die Beschriftung links steht */
    @ParameterizedTest
    @EnumSource
    void findetTabellen(Wiedergabe wiedergabe) throws Exception {
        Formularinhalt inhalt = lies(datei(wiedergabe, Testpapier.tabelle()));
        assertThat(inhalt.felder()).hasSize(12);
        assertThat(inhalt.felder())
                .filteredOn(feld -> feld.art() == Feldart.ANKREUZEN)
                .hasSize(2);
        if (wiedergabe == Wiedergabe.SCAN_SCHLECHT) {
            return; // Dort sind einzelne Wörter verlesen.
        }
        assertThat(inhalt.felder())
                .extracting(Formularfeld::beschriftung)
                .startsWith(
                        "Name und Vorname",
                        "Anschrift",
                        "Geburtsdatum",
                        "Telefonnummer",
                        "E-Mail-Adresse",
                        "IBAN",
                        "Zählernummer",
                        "Zählerstand am Tag der Änderung");
    }

    /** „Bei unsicherer Erkennung wird die Abschreibliste angeboten“ */
    @Test
    void ohneLinienBleibenDieBeschriftungen() throws Exception {
        Formularinhalt inhalt = lies(datei(Wiedergabe.SCAN, Testpapier.ohneLinien()));
        assertThat(inhalt.unsicher()).isTrue();
        assertThat(inhalt.felder())
                .extracting(Formularfeld::beschriftung)
                .contains("Name:", "Anschrift:", "Geburtsdatum:", "Telefon:");
        assertThat(inhalt.felder()).extracting(Formularfeld::lage).containsOnlyNulls();
    }

    @Test
    void briefeRechnungenUndVertraegeSindKeineFormulare() {
        List<String> falsche = Testsatz.dokumente().parallelStream()
                .filter(dokument -> {
                    try {
                        Path datei = Testsatz.schreibe(dokument, ordner);
                        List<Formularblatt> blaetter = blaetter(datei);
                        return MERKMAL.matcher(text(blaetter)).find()
                                && leser.lies(datei, datei.getFileName().toString(), blaetter) != null;
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                })
                .map(dokument -> dokument.name())
                .toList();
        assertThat(falsche).isEmpty();
    }

    @Test
    void schreibtAnDieRichtigeStelleAuchAufGedrehtenSeiten() throws Exception {
        Path datei = ordner.resolve("gedreht.pdf");
        try (PDDocument pdf = Loader.loadPDF(Testpapier.tabelle())) {
            pdf.getPage(0).setRotation(90);
            pdf.save(datei.toFile());
        }
        Stelle stelle = new Stelle(1, List.of(2000, 1000, 6000, 1300), Feldart.TEXT, false, 0);
        byte[] kopie = leser.fuelle(
                datei, "gedreht.pdf", List.of(0), List.of(new Feldeintrag(1, "Müller", -1, false, stelle)));
        try (PDDocument pdf = Loader.loadPDF(kopie)) {
            // Quer zu sehen, 2000 von 10000 der Breite sind also 2000 von 10000 der Höhe des Blatts.
            float[] ort = ort(pdf, "Müller");
            assertThat(ort[0]).isCloseTo(0.2f * 842, within(5f));
            assertThat(ort[1]).isBetween(0.1f * 595, 0.13f * 595);
        }
    }

    /** Aus einem Foto wird ein PDF, das Original bleibt. */
    @Test
    void schreibtAufFotos() throws Exception {
        Path datei = datei(Wiedergabe.FOTO, Testpapier.linien());
        byte[] vorher = Files.readAllBytes(datei);
        Formularinhalt inhalt = lies(datei);
        List<Feldeintrag> eintraege = List.of(
                eintrag(inhalt.felder().get(0), "Beispiel, 日本"),
                eintrag(
                        inhalt.felder().get(8),
                        "Erste Zeile\n" + "noch ein Wort ".repeat(12).strip()));
        String name = datei.getFileName().toString();
        byte[] kopie = leser.fuelle(datei, name, List.of(0), eintraege);
        try (PDDocument pdf = Loader.loadPDF(kopie)) {
            PDPage seite = pdf.getPage(0);
            assertThat(Math.max(
                            seite.getMediaBox().getWidth() / 595,
                            seite.getMediaBox().getHeight() / 842))
                    .isCloseTo(1, within(0.01f));
            assertThat(new PDFTextStripper().getText(pdf)).contains("Beispiel, ??", "Erste Zeile", "noch ein Wort");
        }
        assertThat(leser.zeige(datei, name, List.of(0), eintraege, 1, 0)).startsWith(0xFF, 0xD8);
        assertThat(datei).hasBinaryContent(vorher);
    }

    @Test
    void dasEigeneProgrammLiestUndFuelltGenauso() throws Exception {
        Path datei = datei(Wiedergabe.SCAN, Testpapier.kaesten());
        List<Formularblatt> blaetter = blaetter(datei);
        Formularinhalt inhalt = leser.lies(datei, "a.pdf", blaetter);
        var prozesse = new Leseprozesse(Duration.ofMinutes(1));
        try {
            assertThat(prozesse.liesFormular(datei, "a.pdf", blaetter)).isEqualTo(inhalt);
            byte[] kopie = prozesse.fuelleFormular(
                    datei,
                    "a.pdf",
                    List.of(0),
                    List.of(
                            eintrag(inhalt.felder().get(8), "DE02"),
                            eintrag(inhalt.felder().get(9), "x")));
            try (PDDocument pdf = Loader.loadPDF(kopie)) {
                assertThat(new PDFTextStripper().getText(pdf).replaceAll("\\s", ""))
                        .isEqualTo("DE02");
            }
        } finally {
            prozesse.destroy();
        }
    }

    private static Feldeintrag eintrag(Formularfeld feld, String wert) {
        return new Feldeintrag(
                feld.nr(),
                wert,
                -1,
                false,
                new Stelle(
                        feld.seite(),
                        feld.lage(),
                        feld.art(),
                        feld.mehrzeilig(),
                        feld.laenge() == null ? 0 : feld.laenge()));
    }

    /** Wo ein Text auf der Seite beginnt, wie sie zu sehen ist, von links oben. */
    private static float[] ort(PDDocument pdf, String gesucht) throws IOException {
        float[] ort = new float[2];
        new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<org.apache.pdfbox.text.TextPosition> stellen) {
                if (text.contains(gesucht)) {
                    ort[0] = stellen.getFirst().getX();
                    ort[1] = stellen.getFirst().getY();
                }
            }
        }.getText(pdf);
        return ort;
    }

    private Path datei(Wiedergabe wiedergabe, byte[] pdf) throws IOException {
        byte[] inhalt = wiedergabe == Wiedergabe.TEXT ? pdf : Testsatz.bilde("papier", wiedergabe, pdf);
        return Files.write(ordner.resolve(wiedergabe == Wiedergabe.FOTO ? "papier.jpg" : "papier.pdf"), inhalt);
    }

    private Formularinhalt lies(Path datei) {
        List<Formularblatt> blaetter = blaetter(datei);
        assertThat(text(blaetter)).containsPattern(MERKMAL);
        @Nullable Formularinhalt inhalt = leser.lies(datei, datei.getFileName().toString(), blaetter);
        assertThat(inhalt).isNotNull();
        return inhalt;
    }

    private static String text(List<Formularblatt> blaetter) {
        return blaetter.stream()
                .flatMap(blatt -> blatt.woerter().stream())
                .map(wort -> wort.text())
                .collect(Collectors.joining(" "));
    }

    /** Wie nach dem Einlesen in der Datenbank. */
    private static List<Formularblatt> blaetter(Path datei) {
        Dateileser dateileser = new Dateileser();
        String name = datei.getFileName().toString();
        List<Formularblatt> blaetter = new ArrayList<>();
        for (Lesung.Seite seite : dateileser.lies(datei, name).seiten()) {
            int nr = blaetter.size() + 1;
            if (seite.gewinnung() == null) {
                Erkennung erkannt = dateileser.erkenne(datei, name, nr);
                blaetter.add(Formularblatt.von(
                        nr, erkannt.drehung(), erkannt.unsicher(), erkannt.text(), erkannt.woerter()));
            } else {
                blaetter.add(Formularblatt.von(nr, 0, false, seite.text(), seite.woerter()));
            }
        }
        return blaetter;
    }
}
