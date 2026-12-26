package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import io.github.damaurer.wuehlmaus.texte.Textsammler.Rohwort;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceCharacteristicsDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceEntry;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDButton;
import org.apache.pdfbox.pdmodel.interactive.form.PDChoice;
import org.apache.pdfbox.pdmodel.interactive.form.PDComboBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDPushButton;
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.jspecify.annotations.Nullable;

/** Liest und füllt die Felder einer PDF-Datei. */
final class PdfFormular {

    /** Fast alle Zeichen, falls die Schrift eines Feldes eines nicht kennt. PDFBox bringt sie mit. */
    private static final String ERSATZSCHRIFT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    /** Helles Gelb, auch gedruckt gut zu lesen */
    private static final float[] UNGEPRUEFT = {1f, 0.93f, 0.6f};

    private static final int SCHLUESSELLAENGE = 256;

    /** Weiter als so viele Zehntausendstel der Seite steht keine Beschriftung von ihrem Feld entfernt. */
    private static final int DARUEBER = 280;

    /** Mit einer Beschriftung weiter links zählt darüber nur, was so nah steht. */
    private static final int DICHT_DARUEBER = 120;

    private static final int DARUNTER = 200;

    /** Steht links etwas so nah, gehört es sicher zum Feld. Sonst geht vor, was dicht darüber steht. */
    private static final int LINKS_NAH = 400;

    /** „Text1“ oder „undefined_3“ sagen nichts. Kein Teil lässt sich aus anderen zusammensetzen, sonst rechnet das ewig. */
    private static final Pattern NICHTSSAGEND = Pattern.compile(
            "(?iu)(topmostsubform|form(ular)?|seite|page|text|feld|field|box|undefined|untitled|fill|eingabe"
                    + "|kontrollkästchen|check ?box|[\\W_\\d])*+");

    private PdfFormular() {}

    private static final String AUS = "Off";

    /** Für Kästchen, denen die Datei kein Aussehen gibt */
    private static final String AN = "Yes";

    /** @param lage links, oben, rechts, unten in Zehntausendsteln der Seite, wie sie zu sehen ist */
    private record Stelle(PDTerminalField feld, int seite, int[] lage) {}

    /** Ein Kreis oder Kästchen eines Feldes, siehe {@link #waehltAus}. {@code lage} fehlt, wenn es auf einer anderen Seite steht. */
    private record Kasten(PDAnnotationWidget feld, int @Nullable [] lage) {}

    /** Ein Wort oder ein Feld auf einer Seite. */
    private record Teil(
            int[] lage, @Nullable String wort, @Nullable Stelle stelle) {

        int mitte() {
            return (lage[1] + lage[3]) / 2;
        }

        int hoehe() {
            return lage[3] - lage[1];
        }
    }

    /** {@code null}, wenn die Datei keine Felder hat. */
    static @Nullable Formularinhalt lies(Path datei) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(datei.toFile(), PdfLeser.speicher())) {
            PDAcroForm formular = pdf.getDocumentCatalog().getAcroForm();
            if (formular == null) {
                return null;
            }
            List<Stelle> stellen = stellen(pdf, formular);
            List<Formularfeld> felder = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            for (int seite = 1;
                    seite <= pdf.getNumberOfPages() && felder.size() < Formularinhalt.FELDER_HOECHSTENS;
                    seite++) {
                int nr = seite;
                List<Stelle> darauf =
                        stellen.stream().filter(stelle -> stelle.seite() == nr).toList();
                liesSeite(pdf, nr, darauf, stellen, felder, text);
            }
            return felder.isEmpty()
                    ? null
                    : new Formularinhalt(
                            gesperrt(pdf, formular),
                            stellen.size() > felder.size(),
                            felder,
                            text.substring(0, Math.min(text.length(), Formularinhalt.TEXT_HOECHSTENS)));
        }
    }

    /**
     * Schreibt eine gefüllte Kopie. Die Felder bleiben, wie sie sind, und lassen sich weiter ändern.
     *
     * @return {@code null}, wenn sich die Datei nicht ausfüllen lässt
     */
    static byte @Nullable [] fuelle(Path datei, Collection<Feldeintrag> eintraege) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(datei.toFile(), PdfLeser.speicher())) {
            PDAcroForm formular = pdf.getDocumentCatalog().getAcroForm();
            if (formular == null || gesperrt(pdf, formular)) {
                return null;
            }
            List<Stelle> stellen = stellen(pdf, formular);
            for (Feldeintrag eintrag : eintraege) {
                switch (stellen.get(eintrag.nr() - 1).feld()) {
                    case PDTextField feld -> trageEin(pdf, formular, feld, eintrag);
                    case PDButton feld -> kreuzeAn(pdf, feld, eintrag);
                    case PDChoice feld -> waehle(feld, eintrag.option());
                    default -> {}
                }
            }
            // Sonst zeigt Acrobat statt der Felder deren zweite, jetzt veraltete Fassung.
            formular.setXFA(null);
            // Damit erlaubt der Aussteller Zusatzfunktionen, aber nur für die unveränderte Datei.
            pdf.getDocumentCatalog().getCOSObject().removeItem(COSName.PERMS);
            if (pdf.isEncrypted()) {
                // Was der Aussteller verboten hat, bleibt es auch in der Kopie.
                var schutz = new StandardProtectionPolicy(
                        UUID.randomUUID().toString(), "", pdf.getCurrentAccessPermission());
                schutz.setEncryptionKeyLength(SCHLUESSELLAENGE);
                pdf.protect(schutz);
            }
            var fertig = new ByteArrayOutputStream();
            pdf.save(fertig);
            return fertig.toByteArray();
        }
    }

    private static boolean gesperrt(PDDocument pdf, PDAcroForm formular) {
        // Jede Änderung machte die Unterschrift ungültig.
        boolean unterschrieben = StreamSupport.stream(formular.getFieldTree().spliterator(), false)
                .anyMatch(feld -> feld instanceof PDSignatureField unterschrift && unterschrift.getSignature() != null);
        return unterschrieben || !pdf.getCurrentAccessPermission().canFillInForm();
    }

    private static void trageEin(PDDocument pdf, PDAcroForm formular, PDTextField feld, Feldeintrag eintrag)
            throws IOException {
        if (eintrag.ungeprueft()) {
            for (PDAnnotationWidget kasten : feld.getWidgets()) {
                PDAppearanceCharacteristicsDictionary aussehen = kasten.getAppearanceCharacteristics();
                if (aussehen == null) {
                    aussehen = new PDAppearanceCharacteristicsDictionary(new COSDictionary());
                }
                aussehen.setBackground(new PDColor(UNGEPRUEFT, PDDeviceRGB.INSTANCE));
                kasten.setAppearanceCharacteristics(aussehen);
                kasten.setAppearance(null);
            }
        }
        try {
            feld.setValue(eintrag.wert());
        } catch (IOException | RuntimeException e) {
            // Die Schrift fehlt, oder sie kennt nicht jedes Zeichen.
            setzeErsatzschrift(pdf, formular, feld);
            feld.setValue(eintrag.wert());
        }
    }

    /** Mehrere Kreise oder Kästchen, von denen nur eines gilt. Für PDF ist das ein einziges Feld. */
    private static boolean waehltAus(PDTerminalField feld) {
        return feld instanceof PDButton
                && feld.getWidgets().stream()
                                .map(PdfFormular::anwert)
                                .filter(wert -> !wert.isEmpty())
                                .distinct()
                                .count()
                        > 1;
    }

    /** So heißt in der Datei das Aussehen mit Kreuz. Leer, wenn es keines gibt. */
    private static String anwert(PDAnnotationWidget kasten) {
        PDAppearanceDictionary aussehen = kasten.getAppearance();
        PDAppearanceEntry normal = aussehen == null ? null : aussehen.getNormalAppearance();
        return normal == null || !normal.isSubDictionary()
                ? ""
                : normal.getSubDictionary().keySet().stream()
                        .map(COSName::getName)
                        .filter(name -> !name.equals(AUS))
                        .findFirst()
                        .orElse("");
    }

    private static void kreuzeAn(PDDocument pdf, PDButton feld, Feldeintrag eintrag) throws IOException {
        List<PDAnnotationWidget> kaesten = feld.getWidgets();
        String an = AUS;
        if (waehltAus(feld)) {
            an = eintrag.option() >= 0 && eintrag.option() < kaesten.size()
                    ? anwert(kaesten.get(eintrag.option()))
                    : AUS;
        } else if (!eintrag.wert().isEmpty()) {
            an = anwert(kaesten.getFirst());
            if (an.isEmpty()) {
                an = AN;
                for (PDAnnotationWidget kasten : kaesten) {
                    zeichneKreuz(pdf, kasten);
                }
            }
        }
        feld.getCOSObject().setName(COSName.V, an);
        for (PDAnnotationWidget kasten : kaesten) {
            kasten.setAppearanceState(anwert(kasten).equals(an) ? an : AUS);
        }
    }

    private static void zeichneKreuz(PDDocument pdf, PDAnnotationWidget kasten) throws IOException {
        PDRectangle groesse = new PDRectangle(
                kasten.getRectangle().getWidth(), kasten.getRectangle().getHeight());
        PDAppearanceStream kreuz = new PDAppearanceStream(pdf);
        kreuz.setBBox(groesse);
        kreuz.setResources(new PDResources());
        try (PDPageContentStream stift = new PDPageContentStream(pdf, kreuz)) {
            float rand = Math.min(groesse.getWidth(), groesse.getHeight()) / 6;
            stift.moveTo(rand, rand);
            stift.lineTo(groesse.getWidth() - rand, groesse.getHeight() - rand);
            stift.moveTo(rand, groesse.getHeight() - rand);
            stift.lineTo(groesse.getWidth() - rand, rand);
            stift.stroke();
        }
        PDAppearanceStream leer = new PDAppearanceStream(pdf);
        leer.setBBox(groesse);
        COSDictionary arten = new COSDictionary();
        arten.setItem(COSName.getPDFName(AN), kreuz);
        arten.setItem(COSName.getPDFName(AUS), leer);
        PDAppearanceDictionary aussehen = new PDAppearanceDictionary();
        aussehen.setNormalAppearance(new PDAppearanceEntry(arten));
        kasten.setAppearance(aussehen);
    }

    private static void waehle(PDChoice feld, int option) throws IOException {
        List<String> werte = feld.getOptionsExportValues();
        if (option < 0 || option >= werte.size()) {
            feld.setValue("");
            feld.getCOSObject().removeItem(COSName.V);
        } else if (feld instanceof PDComboBox) {
            // PDFBox zeichnet den Wert, zu sehen sein soll aber sein Text.
            feld.setValue(feld.getOptionsDisplayValues().get(option));
            feld.getCOSObject().setString(COSName.V, werte.get(option));
        } else {
            feld.setValue(werte.get(option));
        }
    }

    private static void setzeErsatzschrift(PDDocument pdf, PDAcroForm formular, PDTextField feld) throws IOException {
        PDResources schriften = formular.getDefaultResources();
        if (schriften == null) {
            schriften = new PDResources();
            formular.setDefaultResources(schriften);
        }
        String angabe;
        try (InputStream datei = Objects.requireNonNull(PDDocument.class.getResourceAsStream(ERSATZSCHRIFT))) {
            // Vollständig, damit sich im Feld auch noch etwas anderes schreiben lässt.
            angabe = "/" + schriften.add(PDType0Font.load(pdf, datei, false)).getName() + " 0 Tf 0 g";
        }
        for (PDAnnotationWidget kasten : feld.getWidgets()) {
            kasten.getCOSObject().removeItem(COSName.DA);
            kasten.setAppearance(null);
        }
        feld.setDefaultAppearance(angabe);
    }

    /** Alle Felder, die jemand ausfüllen kann, in der Reihenfolge, in der man sie liest. */
    private static List<Stelle> stellen(PDDocument pdf, PDAcroForm formular) throws IOException {
        Map<COSDictionary, Integer> seiten = new IdentityHashMap<>();
        int nr = 0;
        for (PDPage seite : pdf.getPages()) {
            nr++;
            for (PDAnnotation anmerkung : seite.getAnnotations()) {
                seiten.put(anmerkung.getCOSObject(), nr);
            }
        }
        List<Stelle> stellen = new ArrayList<>();
        for (PDField feld : formular.getFieldTree()) {
            if (feld instanceof PDTerminalField ende && ausfuellbar(ende)) {
                ende.getWidgets().stream()
                        .filter(kasten -> !kasten.isHidden() && !kasten.isNoView())
                        .filter(kasten -> seiten.containsKey(kasten.getCOSObject()) && kasten.getRectangle() != null)
                        .map(kasten -> {
                            int seite = seiten.get(kasten.getCOSObject());
                            return new Stelle(ende, seite, lage(pdf.getPage(seite - 1), kasten.getRectangle()));
                        })
                        .min(Comparator.comparingInt(Stelle::seite).thenComparingInt(stelle -> stelle.lage()[1]))
                        .ifPresent(stellen::add);
            }
        }
        List<Stelle> geordnet = new ArrayList<>();
        stellen.stream().collect(Collectors.groupingBy(Stelle::seite)).entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(seite -> zeilen(seite.getValue().stream()
                                .map(stelle -> new Teil(stelle.lage(), null, stelle))
                                .toList())
                        .forEach(zeile -> zeile.forEach(teil -> geordnet.add(teil.stelle()))));
        return geordnet;
    }

    private static boolean ausfuellbar(PDTerminalField feld) {
        return !feld.isReadOnly()
                && !(feld instanceof PDPushButton)
                && !(feld instanceof PDTextField text && (text.isPassword() || text.isFileSelect()));
    }

    /** Was ungefähr auf einer Höhe steht, von links nach rechts, die oberste Zeile zuerst. */
    private static List<List<Teil>> zeilen(List<Teil> teile) {
        List<List<Teil>> zeilen = new ArrayList<>();
        for (Teil teil :
                teile.stream().sorted(Comparator.comparingInt(Teil::mitte)).toList()) {
            Teil erster = zeilen.isEmpty() ? null : zeilen.getLast().getFirst();
            if (erster != null && teil.mitte() - erster.mitte() <= Math.min(teil.hoehe(), erster.hoehe()) / 2) {
                zeilen.getLast().add(teil);
            } else {
                zeilen.add(new ArrayList<>(List.of(teil)));
            }
        }
        zeilen.forEach(zeile -> zeile.sort(Comparator.comparingInt(teil -> teil.lage()[0])));
        return zeilen;
    }

    private static void liesSeite(
            PDDocument pdf,
            int seite,
            List<Stelle> darauf,
            List<Stelle> alle,
            List<Formularfeld> felder,
            StringBuilder text) {
        List<Teil> woerter = woerter(pdf, seite).stream()
                .map(wort -> new Teil(wort.lage(), wort.text(), null))
                .toList();
        Map<Stelle, Formularfeld> gelesen = new HashMap<>();
        for (Stelle stelle : darauf) {
            int nr = alle.indexOf(stelle) + 1;
            if (nr <= Formularinhalt.FELDER_HOECHSTENS) {
                Formularfeld feld = lies(pdf, stelle, nr, woerter, darauf);
                gelesen.put(stelle, feld);
                felder.add(feld);
            }
        }
        List<Teil> teile = new ArrayList<>(woerter);
        gelesen.keySet().forEach(stelle -> teile.add(new Teil(stelle.lage(), null, stelle)));
        for (List<Teil> zeile : zeilen(teile)) {
            text.append(zeile.stream()
                            .map(teil -> teil.wort() == null
                                    ? Formularinhalt.marke(gelesen.get(teil.stelle()))
                                    : Formularinhalt.bereinige(teil.wort()))
                            .filter(wort -> !wort.isEmpty())
                            .collect(Collectors.joining(" ")))
                    .append('\n');
        }
        text.append('\n');
    }

    private static List<Rohwort> woerter(PDDocument pdf, int seite) {
        try {
            return PdfLeser.woerter(pdf, seite);
        } catch (IOException | RuntimeException e) {
            // Dann bleiben nur die Namen der Felder.
            return List.of();
        }
    }

    private static Formularfeld lies(PDDocument pdf, Stelle stelle, int nr, List<Teil> woerter, List<Stelle> darauf) {
        PDTerminalField feld = stelle.feld();
        Feldart art = feld instanceof PDChoice || waehltAus(feld)
                ? Feldart.AUSWAHL
                : feld instanceof PDButton
                        ? Feldart.ANKREUZEN
                        : feld instanceof PDSignatureField ? Feldart.UNTERSCHRIFT : Feldart.TEXT;
        List<String> optionen = art == Feldart.AUSWAHL
                ? Formularinhalt.unterscheidbar(
                        feld instanceof PDChoice liste
                                ? liste.getOptionsDisplayValues()
                                : nebenKaesten(pdf, stelle, woerter, darauf))
                : List.of();
        String eingetragen = eingetragen(feld, art, optionen);
        int laenge = feld instanceof PDTextField text ? text.getMaxLen() : -1;
        return new Formularfeld(
                nr,
                stelle.seite(),
                art,
                beschriftung(stelle, art, woerter, darauf),
                eingetragen.isEmpty() ? null : eingetragen,
                laenge > 0 ? laenge : null,
                optionen,
                feld instanceof PDTextField mehrere && mehrere.isMultiline(),
                Arrays.stream(stelle.lage()).boxed().toList());
    }

    private static String eingetragen(PDTerminalField feld, Feldart art, List<String> optionen) {
        return switch (art) {
            case TEXT -> Formularinhalt.bereinige(feld.getValueAsString());
            case UNTERSCHRIFT -> "";
            case ANKREUZEN ->
                feld.getWidgets().stream().anyMatch(PdfFormular::angekreuzt) ? Formularinhalt.ANGEKREUZT : "";
            case AUSWAHL -> {
                int gewaehlt = -1;
                if (feld instanceof PDChoice liste) {
                    // Manche Dateien nennen hier den Text statt des Werts.
                    String wert =
                            liste.getValue().isEmpty() ? null : liste.getValue().getFirst();
                    gewaehlt = liste.getOptionsExportValues().indexOf(wert);
                    gewaehlt = gewaehlt < 0 ? liste.getOptionsDisplayValues().indexOf(wert) : gewaehlt;
                } else {
                    for (int i = 0; i < feld.getWidgets().size() && gewaehlt < 0; i++) {
                        gewaehlt = angekreuzt(feld.getWidgets().get(i)) ? i : -1;
                    }
                }
                yield gewaehlt >= 0 && gewaehlt < optionen.size() ? optionen.get(gewaehlt) : "";
            }
        };
    }

    private static boolean angekreuzt(PDAnnotationWidget kasten) {
        COSName stand = kasten.getAppearanceState();
        return stand != null && !stand.getName().equals(AUS);
    }

    /** Was rechts von jedem Kästchen steht, sonst wie es in der Datei heißt. */
    private static List<String> nebenKaesten(PDDocument pdf, Stelle stelle, List<Teil> woerter, List<Stelle> darauf) {
        PDPage seite = pdf.getPage(stelle.seite() - 1);
        List<COSDictionary> hier;
        try {
            hier = seite.getAnnotations().stream()
                    .map(PDAnnotation::getCOSObject)
                    .toList();
        } catch (IOException e) {
            hier = List.of();
        }
        List<COSDictionary> aufDerSeite = hier;
        List<Kasten> kaesten = stelle.feld().getWidgets().stream()
                .map(kasten -> new Kasten(
                        kasten,
                        kasten.getRectangle() != null
                                        && aufDerSeite.stream().anyMatch(eine -> eine == kasten.getCOSObject())
                                ? lage(seite, kasten.getRectangle())
                                : null))
                .toList();
        List<int[]> daneben = Stream.concat(
                        darauf.stream().map(Stelle::lage),
                        kaesten.stream().map(Kasten::lage).filter(Objects::nonNull))
                .toList();
        List<String> namen = new ArrayList<>();
        for (Kasten kasten : kaesten) {
            int[] lage = kasten.lage();
            String text = lage == null ? "" : rechts(lage, woerter, daneben);
            String wert = anwert(kasten.feld());
            namen.add(!text.isEmpty() ? text : NICHTSSAGEND.matcher(wert).matches() ? "" + (namen.size() + 1) : wert);
        }
        return namen;
    }

    /** Was in derselben Zeile bis zum nächsten Feld folgt. */
    private static String rechts(int[] feld, List<Teil> woerter, List<int[]> felder) {
        int bis = felder.stream()
                .filter(anderes -> anderes[0] >= feld[2] && anderes[1] < feld[3] && anderes[3] > feld[1])
                .mapToInt(anderes -> anderes[0])
                .min()
                .orElse(Integer.MAX_VALUE);
        return satz(woerter.stream()
                .filter(wort -> wort.mitte() >= feld[1] && wort.mitte() <= feld[3])
                .filter(wort -> mitteX(wort) > feld[2] && mitteX(wort) < bis)
                .toList());
    }

    private static String beschriftung(Stelle stelle, Feldart art, List<Teil> woerter, List<Stelle> darauf) {
        String hinweis = stelle.feld().getAlternateFieldName();
        if (hinweis != null && !NICHTSSAGEND.matcher(hinweis).matches()) {
            return Formularinhalt.bereinige(hinweis);
        }
        String daneben = daneben(stelle.lage(), art, woerter, darauf);
        if (!daneben.isEmpty()) {
            return daneben;
        }
        String name = stelle.feld().getPartialName();
        return name == null || NICHTSSAGEND.matcher(name).matches()
                ? ""
                : Formularinhalt.bereinige(name.replace('_', ' '));
    }

    private static String daneben(int[] feld, Feldart art, List<Teil> woerter, List<Stelle> darauf) {
        List<Teil> zeile = woerter.stream()
                .filter(wort -> wort.mitte() >= feld[1] && wort.mitte() <= feld[3])
                .toList();
        if (art == Feldart.ANKREUZEN) {
            // Was anzukreuzen ist, steht meistens rechts vom Kästchen.
            String rechts =
                    rechts(feld, woerter, darauf.stream().map(Stelle::lage).toList());
            if (!rechts.isEmpty()) {
                return rechts;
            }
        }
        Stelle voriges = darauf.stream()
                .filter(anderes -> anderes.lage()[2] <= feld[0])
                .filter(anderes -> anderes.lage()[1] < feld[3] && anderes.lage()[3] > feld[1])
                .max(Comparator.comparingInt(anderes -> anderes.lage()[2]))
                .orElse(null);
        int ab = voriges == null ? 0 : voriges.lage()[2];
        List<Teil> davor = zeile.stream()
                .filter(wort -> mitteX(wort) < feld[0] && mitteX(wort) >= ab)
                .toList();
        String links = satz(davor);
        int abstand =
                davor.stream().mapToInt(wort -> feld[0] - wort.lage()[2]).min().orElse(Integer.MAX_VALUE);
        if (!links.isEmpty() && (abstand <= LINKS_NAH || links.endsWith(":"))) {
            return links;
        }
        if (voriges != null && voriges.feld() instanceof PDButton) {
            // Das gehört zum Kästchen davor.
            links = "";
        }
        int darueber = links.isEmpty() ? DARUEBER : DICHT_DARUEBER;
        int mitte = (feld[1] + feld[3]) / 2;
        String oben = satz(naechsteZeile(woerter.stream()
                .filter(wort -> wort.lage()[2] > feld[0] && wort.lage()[0] < feld[2])
                .filter(wort -> wort.mitte() < mitte && feld[1] - wort.lage()[3] <= darueber)
                .sorted(Comparator.comparingInt(Teil::mitte).reversed())
                .toList()));
        if (!oben.isEmpty()) {
            return oben;
        }
        // Unter der Linie, wie oft bei „Ort, Datum“. Nur, wenn dort nicht das nächste Feld beginnt.
        return links.isEmpty()
                ? satz(naechsteZeile(woerter.stream()
                        .filter(wort -> wort.lage()[2] > feld[0] && wort.lage()[0] < feld[2])
                        .filter(wort -> wort.mitte() > feld[3] && wort.lage()[1] - feld[3] <= DARUNTER)
                        .sorted(Comparator.comparingInt(Teil::mitte))
                        .toList()))
                : links;
    }

    /** @param woerter die dem Feld nächsten zuerst */
    private static List<Teil> naechsteZeile(List<Teil> woerter) {
        return woerter.isEmpty()
                ? woerter
                : woerter.stream()
                        .filter(wort ->
                                Math.abs(wort.mitte() - woerter.getFirst().mitte())
                                        <= woerter.getFirst().hoehe() / 2)
                        .toList();
    }

    private static String satz(List<Teil> woerter) {
        return Formularinhalt.bereinige(woerter.stream()
                .sorted(Comparator.comparingInt(PdfFormular::mitteX))
                .map(Teil::wort)
                .collect(Collectors.joining(" ")));
    }

    private static int mitteX(Teil wort) {
        return (wort.lage()[0] + wort.lage()[2]) / 2;
    }

    private static int[] lage(PDPage seite, PDRectangle kasten) {
        PDRectangle blatt = seite.getCropBox();
        double links = (kasten.getLowerLeftX() - blatt.getLowerLeftX()) / blatt.getWidth();
        double rechts = (kasten.getUpperRightX() - blatt.getLowerLeftX()) / blatt.getWidth();
        double unten = (kasten.getLowerLeftY() - blatt.getLowerLeftY()) / blatt.getHeight();
        double oben = (kasten.getUpperRightY() - blatt.getLowerLeftY()) / blatt.getHeight();
        double[] zuSehen = switch (Math.floorMod(seite.getRotation() / 90, 4)) {
            case 1 -> new double[] {unten, links, oben, rechts};
            case 2 -> new double[] {1 - rechts, unten, 1 - links, oben};
            case 3 -> new double[] {1 - oben, 1 - rechts, 1 - unten, 1 - links};
            default -> new double[] {links, 1 - oben, rechts, 1 - unten};
        };
        int[] lage = new int[4];
        for (int i = 0; i < 4; i++) {
            lage[i] = (int) Math.round(zuSehen[i] * 10_000);
        }
        return lage;
    }
}
