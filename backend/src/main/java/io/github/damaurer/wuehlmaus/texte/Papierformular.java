package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Stelle;
import io.github.damaurer.wuehlmaus.texte.Umfeld.Teil;
import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.util.Matrix;
import org.jspecify.annotations.Nullable;

/**
 * Formulare, deren Datei keine Felder kennt: Scans, Fotos und PDF, die zum Ausdrucken gedacht sind. Die Kopie ist immer
 * ein PDF, in dem der Text auf der Seite steht.
 */
final class Papierformular {

    /** Nur wo so etwas steht, lohnt sich die Suche. Danach schaut auch die Datenbank, siehe {@link Formulardateien} und V62. */
    static final String MERKMAL = "antrag|formular|fragebogen|vordruck|ausfüllen|auszufüllen|ausgefüllt|anmeldung"
            + "|abmeldung|ummeldung|unterschrift|einverständnis|zurücksenden|erklärung|mandat|vollmacht";

    /** Weiter hinten in langen Scans kommen keine Formulare mehr. */
    static final int SEITEN_HOECHSTENS = 20;

    /** Mit weniger Feldern ist es eher eine Rechnung mit Unterschriftszeile. */
    private static final int FELDER_MINDESTENS = 3;

    /** So oft muss es in der Schrift nach einem Formular aussehen, wenn keine Linien zu finden sind. */
    private static final Pattern SICHER = Pattern.compile(
            "(?iu)\\b(antrag|formular|fragebogen|vordruck)|\\b(bitte|vollständig).{0,60}(ausfüllen|ausgefüllt)|anmeldung");

    /** So weit auseinander gehören Wörter nicht mehr zusammen, in Zehntausendsteln der Seite. */
    private static final int ABSTAND = 250;

    private static final int WOERTER_HOECHSTENS = 6;

    /** Was in Formularen oft ohne Doppelpunkt steht. */
    private static final Pattern GAENGIG = Pattern.compile("(?iu)(familien|nach|vor|geburts)?name(,? ?(und )?vorname)?"
            + "|vorname(,? ?(und )?(nach)?name)?|anschrift|adresse|stra(ß|ss)e(,? ?(und )?(haus-?)?(nr\\.?|nummer))?"
            + "|plz(,? ?(und )?(wohn)?ort)?|(wohn)?ort|geburts(datum|tag|ort)|geboren am|telefon(nummer)?|e-?mail"
            + "|iban|bic|kontoinhaber(/?in)?|steuer(nummer|-?id)|kundennummer|versicherten(nummer|-?nr\\.?)"
            + "|unterschrift|ort, ?datum");

    /** Ab so vielen Feldern ohne Beschriftung ist zu viel offen, eines von so vielen. */
    private static final int OHNE_BESCHRIFTUNG = 3;

    private static final float SCHRIFT_GROSS = 11;
    private static final float SCHRIFT_KLEIN = 6;

    /** Höhe eines großen Buchstabens und die Unterlänge, in Teilen der Schriftgröße */
    private static final float VERSALHOEHE = 0.72f;

    private static final float UNTERLAENGE = 0.22f;

    private static final float ZEILENHOEHE = 1.25f;

    private static final float RAND = 2;

    private static final float KREUZ_DICKE = 1.2f;

    /** Dunkelblau wie ein Kugelschreiber */
    private static final float[] STIFT = {0.05f, 0.1f, 0.45f};

    private static final float GANZ = 10_000;

    private Papierformular() {}

    /** @return {@code null}, wenn es nicht nach einem Formular aussieht */
    static @Nullable Formularinhalt lies(Path datei, boolean pdf, List<Formularblatt> blaetter) throws IOException {
        List<Formularfeld> felder = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        boolean unsicher = false;
        for (Formularblatt blatt : blaetter) {
            Graubild bild = (pdf ? Seitenbild.ausPdf(datei, blatt.nr()) : Seitenbild.ausBild(datei, blatt.nr()))
                    .gedreht(blatt.drehung() / 90);
            Feldsuche.Ergebnis seite = Feldsuche.suche(bild, blatt.woerter(), blatt.nr(), felder.size() + 1);
            felder.addAll(seite.felder());
            text.append(seite.text());
            unsicher |= !seite.felder().isEmpty() && (blatt.unsicher() || seite.schief());
        }
        if (beschriftete(felder) < FELDER_MINDESTENS) {
            felder.clear();
            text.setLength(0);
            blaetter.forEach(blatt -> nurBeschriftungen(blatt, felder, text));
            unsicher = true;
            if (beschriftete(felder) < FELDER_MINDESTENS
                    || !SICHER.matcher(text).find()) {
                return null;
            }
        }
        long ohne =
                felder.stream().filter(feld -> feld.beschriftung().isEmpty()).count();
        int alle = felder.size();
        List<Formularfeld> erste = felder.subList(0, Math.min(alle, Formularinhalt.FELDER_HOECHSTENS));
        return new Formularinhalt(
                pdf && gesperrt(datei),
                alle > erste.size(),
                true,
                unsicher || ohne * OHNE_BESCHRIFTUNG > alle,
                List.copyOf(erste),
                text.substring(0, Math.min(text.length(), Formularinhalt.TEXT_HOECHSTENS)));
    }

    private static long beschriftete(List<Formularfeld> felder) {
        return felder.stream()
                .filter(feld ->
                        feld.art() == Feldart.TEXT && !feld.beschriftung().isEmpty())
                .count();
    }

    /** Sind die Linien zu blass, sagt wenigstens die Schrift, wonach gefragt ist. Wo es hingehört, bleibt offen. */
    private static void nurBeschriftungen(Formularblatt blatt, List<Formularfeld> felder, StringBuilder text) {
        List<Teil> woerter = blatt.woerter().stream().map(Teil::aus).toList();
        for (List<Teil> zeile : Umfeld.zeilen(woerter)) {
            List<List<Teil>> stuecke = new ArrayList<>();
            for (Teil wort : zeile) {
                boolean neues = stuecke.isEmpty()
                        || wort.lage()[0] - stuecke.getLast().getLast().lage()[2] > ABSTAND
                        || stuecke.getLast().getLast().wort().endsWith(":");
                if (neues) {
                    stuecke.add(new ArrayList<>());
                }
                stuecke.getLast().add(wort);
            }
            List<String> texte = stuecke.stream().map(Umfeld::satz).toList();
            for (int i = 0; i < texte.size(); i++) {
                String stueck = texte.get(i);
                text.append(i == 0 ? "" : " ").append(stueck);
                // Steht dahinter etwas anderes, ist das Feld wohl schon ausgefüllt.
                if (istBeschriftung(stueck) && (i == texte.size() - 1 || istBeschriftung(texte.get(i + 1)))) {
                    Feldart art = Feldsuche.istUnterschrift(stueck) ? Feldart.UNTERSCHRIFT : Feldart.TEXT;
                    Formularfeld feld = new Formularfeld(
                            felder.size() + 1, blatt.nr(), art, stueck, null, null, List.of(), false, null);
                    felder.add(feld);
                    text.append(' ').append(Formularinhalt.marke(feld));
                }
            }
            text.append('\n');
        }
        text.append('\n');
    }

    private static boolean istBeschriftung(String stueck) {
        return stueck.split(" ").length <= WOERTER_HOECHSTENS
                && (stueck.endsWith(":") && stueck.length() > 2
                        || GAENGIG.matcher(stueck).matches());
    }

    private static boolean gesperrt(Path datei) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(datei.toFile(), PdfLeser.speicher())) {
            return gesperrt(pdf);
        }
    }

    private static boolean gesperrt(PDDocument pdf) {
        // Jede Änderung machte die Unterschrift ungültig.
        return !pdf.getSignatureDictionaries().isEmpty()
                || !pdf.getCurrentAccessPermission().canModify();
    }

    /**
     * Schreibt die Werte auf eine Kopie. Kästchen bekommen ein Kreuz, Einträge ohne Stelle fehlen.
     *
     * @param drehungen je Seite, siehe {@link Erkennung}
     * @return {@code null}, wenn sich die Datei nicht ändern lässt
     */
    static byte @Nullable [] fuelle(Path datei, boolean pdf, List<Integer> drehungen, Collection<Feldeintrag> eintraege)
            throws IOException {
        try (PDDocument kopie = pdf ? Loader.loadPDF(datei.toFile(), PdfLeser.speicher()) : new PDDocument()) {
            if (pdf && gesperrt(kopie)) {
                return null;
            }
            for (int nr = 1; !pdf && nr <= drehungen.size(); nr++) {
                legeBildAn(kopie, Seitenbild.kopiere(datei, nr, drehungen.get(nr - 1)));
            }
            PDFont schrift;
            try (InputStream quelle =
                    Objects.requireNonNull(PDDocument.class.getResourceAsStream(PdfFormular.ERSATZSCHRIFT))) {
                schrift = PDType0Font.load(kopie, quelle);
            }
            for (int nr = 1; nr <= kopie.getNumberOfPages(); nr++) {
                int seite = nr;
                List<Feldeintrag> darauf = eintraege.stream()
                        .filter(eintrag ->
                                eintrag.stelle() != null && eintrag.stelle().seite() == seite)
                        .filter(eintrag -> !eintrag.wert().isEmpty())
                        .filter(eintrag -> eintrag.stelle().art() != Feldart.UNTERSCHRIFT || eintrag.bild() != null)
                        .toList();
                if (!darauf.isEmpty()) {
                    int drehung = pdf && nr <= drehungen.size() ? drehungen.get(nr - 1) : 0;
                    beschreibe(kopie, kopie.getPage(nr - 1), drehung, schrift, darauf);
                }
            }
            return PdfFormular.speichere(kopie);
        }
    }

    /** Eine Seite in der Größe von A4, denn wie groß das Blatt auf einem Foto war, weiß niemand. */
    private static void legeBildAn(PDDocument kopie, byte[] jpeg) throws IOException {
        var bild = JPEGFactory.createFromByteArray(kopie, jpeg);
        boolean quer = bild.getWidth() > bild.getHeight();
        float breite = quer ? PDRectangle.A4.getHeight() : PDRectangle.A4.getWidth();
        float hoehe = quer ? PDRectangle.A4.getWidth() : PDRectangle.A4.getHeight();
        float massstab = Math.min(breite / bild.getWidth(), hoehe / bild.getHeight());
        PDRectangle blatt = new PDRectangle(bild.getWidth() * massstab, bild.getHeight() * massstab);
        PDPage seite = new PDPage(blatt);
        kopie.addPage(seite);
        try (var stift = new PDPageContentStream(kopie, seite)) {
            stift.drawImage(bild, 0, 0, blatt.getWidth(), blatt.getHeight());
        }
    }

    /** @param schrift fehlt nur, wenn die Einträge allesamt Unterschriften sind */
    static void beschreibe(
            PDDocument pdf, PDPage seite, int drehung, @Nullable PDFont schrift, List<Feldeintrag> eintraege)
            throws IOException {
        PDRectangle blatt = seite.getCropBox();
        int viertel = Math.floorMod((seite.getRotation() + drehung) / 90, 4);
        float breite = viertel % 2 == 0 ? blatt.getWidth() : blatt.getHeight();
        float hoehe = viertel % 2 == 0 ? blatt.getHeight() : blatt.getWidth();
        try (var stift = new PDPageContentStream(pdf, seite, AppendMode.APPEND, true, true)) {
            stift.transform(new Matrix(aufrecht(blatt, viertel)));
            for (Feldeintrag eintrag : eintraege) {
                Stelle stelle = Objects.requireNonNull(eintrag.stelle());
                float links = stelle.lage().get(0) * breite / GANZ;
                float rechts = stelle.lage().get(2) * breite / GANZ;
                PDRectangle feld = new PDRectangle(
                        links,
                        hoehe - stelle.lage().get(3) * hoehe / GANZ,
                        rechts - links,
                        (stelle.lage().get(3) - stelle.lage().get(1)) * hoehe / GANZ);
                if (eintrag.ungeprueft()) {
                    markiere(stift, feld);
                }
                stift.setNonStrokingColor(STIFT[0], STIFT[1], STIFT[2]);
                stift.setStrokingColor(STIFT[0], STIFT[1], STIFT[2]);
                byte[] bild = eintrag.bild();
                if (bild != null) {
                    Unterschriftsbild.zeichne(pdf, stift, feld, bild);
                } else if (stelle.art() == Feldart.ANKREUZEN) {
                    kreuzeAn(stift, feld);
                } else {
                    schreibe(stift, Objects.requireNonNull(schrift), feld, eintrag.wert(), stelle);
                }
            }
        }
    }

    /** Legt links unten auf der Seite, wie sie zu sehen ist, auf die Stelle in der Datei. */
    private static AffineTransform aufrecht(PDRectangle blatt, int viertel) {
        float b = blatt.getWidth();
        float h = blatt.getHeight();
        AffineTransform lage = AffineTransform.getTranslateInstance(blatt.getLowerLeftX(), blatt.getLowerLeftY());
        lage.concatenate(
                switch (viertel) {
                    case 1 -> new AffineTransform(0, 1, -1, 0, b, 0);
                    case 2 -> new AffineTransform(-1, 0, 0, -1, b, h);
                    case 3 -> new AffineTransform(0, -1, 1, 0, 0, h);
                    default -> new AffineTransform();
                });
        return lage;
    }

    /** Wie mit einem Textmarker, was darunter steht, bleibt lesbar. */
    private static void markiere(PDPageContentStream stift, PDRectangle feld) throws IOException {
        stift.saveGraphicsState();
        PDExtendedGraphicsState durchscheinend = new PDExtendedGraphicsState();
        durchscheinend.setBlendMode(BlendMode.MULTIPLY);
        stift.setGraphicsStateParameters(durchscheinend);
        stift.setNonStrokingColor(PdfFormular.UNGEPRUEFT[0], PdfFormular.UNGEPRUEFT[1], PdfFormular.UNGEPRUEFT[2]);
        stift.addRect(feld.getLowerLeftX(), feld.getLowerLeftY(), feld.getWidth(), feld.getHeight());
        stift.fill();
        stift.restoreGraphicsState();
    }

    private static void kreuzeAn(PDPageContentStream stift, PDRectangle feld) throws IOException {
        float rand = Math.min(feld.getWidth(), feld.getHeight()) / 5;
        float links = feld.getLowerLeftX() + rand;
        float rechts = feld.getUpperRightX() - rand;
        float unten = feld.getLowerLeftY() + rand;
        float oben = feld.getUpperRightY() - rand;
        stift.setLineWidth(KREUZ_DICKE);
        stift.moveTo(links, unten);
        stift.lineTo(rechts, oben);
        stift.moveTo(links, oben);
        stift.lineTo(rechts, unten);
        stift.stroke();
    }

    private static void schreibe(
            PDPageContentStream stift, PDFont schrift, PDRectangle feld, String wert, Stelle stelle)
            throws IOException {
        String text = darstellbar(schrift, wert);
        if (stelle.zellen() > 0) {
            float zelle = feld.getWidth() / stelle.zellen();
            float groesse = Math.min(SCHRIFT_GROSS, feld.getHeight() * 0.8f);
            int[] zeichen = text.codePoints().toArray();
            for (int i = 0; i < Math.min(zeichen.length, stelle.zellen()); i++) {
                String eines = Character.toString(zeichen[i]);
                float breite = schrift.getStringWidth(eines) / 1000 * groesse;
                zeile(
                        stift,
                        schrift,
                        groesse,
                        eines,
                        feld.getLowerLeftX() + i * zelle + (zelle - breite) / 2,
                        feld.getLowerLeftY() + (feld.getHeight() - VERSALHOEHE * groesse) / 2);
            }
            return;
        }
        float platz = feld.getWidth() - 2 * RAND;
        if (stelle.mehrzeilig()) {
            float groesse = SCHRIFT_GROSS;
            List<String> zeilen = umbrochen(schrift, groesse, text, platz);
            while (groesse > SCHRIFT_KLEIN && zeilen.size() * ZEILENHOEHE * groesse > feld.getHeight()) {
                groesse -= 0.5f;
                zeilen = umbrochen(schrift, groesse, text, platz);
            }
            float y = feld.getUpperRightY() - groesse;
            for (String zeile : zeilen) {
                zeile(stift, schrift, groesse, zeile, feld.getLowerLeftX() + RAND, y);
                y -= ZEILENHOEHE * groesse;
            }
            return;
        }
        String eine = text.replace('\n', ' ');
        float breite = schrift.getStringWidth(eine) / 1000;
        float hoechstens = Math.min(SCHRIFT_GROSS, feld.getHeight() / (VERSALHOEHE + UNTERLAENGE));
        float groesse = Math.max(Math.min(SCHRIFT_KLEIN, hoechstens), Math.min(hoechstens, platz / breite));
        float ueber = Math.max(UNTERLAENGE * groesse, (feld.getHeight() - VERSALHOEHE * groesse) / 2);
        zeile(
                stift,
                schrift,
                groesse,
                eine,
                feld.getLowerLeftX() + RAND,
                feld.getLowerLeftY() + Math.min(ueber, UNTERLAENGE * groesse + RAND));
    }

    private static void zeile(PDPageContentStream stift, PDFont schrift, float groesse, String text, float x, float y)
            throws IOException {
        stift.beginText();
        stift.setFont(schrift, groesse);
        stift.newLineAtOffset(x, y);
        stift.showText(text);
        stift.endText();
    }

    private static List<String> umbrochen(PDFont schrift, float groesse, String text, float breite) throws IOException {
        List<String> zeilen = new ArrayList<>();
        for (String absatz : text.split("\n", -1)) {
            StringBuilder zeile = new StringBuilder();
            for (String wort : absatz.split(" ")) {
                String laenger = zeile.isEmpty() ? wort : zeile + " " + wort;
                if (!zeile.isEmpty() && schrift.getStringWidth(laenger) / 1000 * groesse > breite) {
                    zeilen.add(zeile.toString());
                    zeile.setLength(0);
                    zeile.append(wort);
                } else {
                    zeile.setLength(0);
                    zeile.append(laenger);
                }
            }
            zeilen.add(zeile.toString());
        }
        return zeilen;
    }

    /** Was die Schrift nicht kennt, etwa arabische Buchstaben, wird ein Fragezeichen. Sonst käme gar keine Kopie. */
    private static String darstellbar(PDFont schrift, String text) {
        StringBuilder ergebnis = new StringBuilder();
        text.codePoints().forEach(zeichen -> {
            String eines = Character.toString(zeichen);
            try {
                if (zeichen != '\n') {
                    schrift.encode(eines);
                }
                ergebnis.append(eines);
            } catch (IOException | IllegalArgumentException e) {
                ergebnis.append('?');
            }
        });
        return ergebnis.toString();
    }
}
