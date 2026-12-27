package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Liest und füllt die Felder eines Word-Dokuments oder einer Word-Vorlage: Inhaltssteuerelemente und die älteren
 * Formularfelder. Geändert wird nur der Haupttext, alle anderen Teile der Datei bleiben Byte für Byte gleich.
 */
final class WordFormular {

    private static final String HAUPTTEXT = "word/document.xml";

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    /** Kästchen gibt es erst seit Word 2010. */
    private static final String W14 = "http://schemas.microsoft.com/office/word/2010/wordml";

    private static final String KREUZ = "2612";
    private static final String LEER = "2610";

    private static final String XML_LEERZEICHEN = "http://www.w3.org/XML/1998/namespace";

    /** Solche Steuerelemente umschließen etwas, das jemand anders ausfüllt oder Word selbst. */
    private static final Set<String> KEIN_FELD = Set.of(
            "picture",
            "docPartObj",
            "docPartList",
            "group",
            "bibliography",
            "citation",
            "equation",
            "repeatingSection",
            "repeatingSectionItem");

    /** In dieser Reihenfolge verlangt Word die Angaben zur Schrift. Davor kommt die Markierung. */
    private static final Set<String> NACH_MARKIERUNG = Set.of(
            "u",
            "effect",
            "bdr",
            "shd",
            "fitText",
            "vertAlign",
            "rtl",
            "cs",
            "em",
            "lang",
            "eastAsianLayout",
            "specVanish",
            "oMath");

    /** Fragt nur danach, etwas einzugeben, und sagt nicht, was. */
    private static final Pattern NICHTSSAGEND = Pattern.compile(
            "(?iu)(text ?\\d*|feld ?\\d*|kontrollkästchen ?\\d*|check ?\\d*|dropdown ?\\d*|[\\W_\\d]*)");

    private static final Pattern NUR_LINIE = Pattern.compile("[\\s\\p{Z}_.…]*");

    private static final int ABSATZ_ALS_BESCHRIFTUNG = 120;

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /**
     * @param steuerelement fehlt bei den älteren Formularfeldern
     * @param angaben bei denen die Einstellungen
     * @param texte bei denen die Läufe mit dem Inhalt
     */
    private record Stelle(
            Formularfeld feld,
            @Nullable Element steuerelement,
            @Nullable Element angaben,
            List<Element> texte) {}

    private WordFormular() {}

    /** {@code null}, wenn die Datei keine Felder hat. */
    static @Nullable Formularinhalt lies(Path datei) throws IOException {
        Document haupttext = haupttext(datei);
        if (haupttext == null) {
            return null;
        }
        Leser leser = new Leser();
        leser.lies(haupttext.getDocumentElement());
        List<Formularfeld> felder = leser.stellen.stream().map(Stelle::feld).toList();
        return felder.isEmpty()
                ? null
                : new Formularinhalt(
                        false,
                        felder.size() > Formularinhalt.FELDER_HOECHSTENS,
                        List.copyOf(felder.subList(0, Math.min(felder.size(), Formularinhalt.FELDER_HOECHSTENS))),
                        leser.text.substring(0, Math.min(leser.text.length(), Formularinhalt.TEXT_HOECHSTENS)));
    }

    /**
     * Schreibt eine gefüllte Kopie. Die Felder bleiben Felder.
     *
     * @return {@code null}, wenn es keinen Haupttext gibt
     */
    static byte @Nullable [] fuelle(Path datei, Collection<Feldeintrag> eintraege) throws IOException {
        Document haupttext = haupttext(datei);
        if (haupttext == null) {
            return null;
        }
        Leser leser = new Leser();
        leser.lies(haupttext.getDocumentElement());
        for (Feldeintrag eintrag : eintraege) {
            Stelle stelle = leser.stellen.get(eintrag.nr() - 1);
            Element steuerelement = stelle.steuerelement();
            Element angaben = stelle.angaben();
            if (steuerelement != null) {
                if (stelle.feld().art() == Feldart.ANKREUZEN) {
                    kreuzeAn(steuerelement, eintrag);
                } else {
                    fuelleSteuerelement(steuerelement, eintrag);
                }
            } else if (stelle.feld().art() == Feldart.TEXT) {
                fuelleFormularfeld(stelle.texte(), eintrag);
            } else if (angaben != null) {
                entscheide(angaben, stelle.feld().art(), eintrag);
            }
        }
        var fertig = new ByteArrayOutputStream();
        try (ZipInputStream alt = new ZipInputStream(Files.newInputStream(datei));
                ZipOutputStream neu = new ZipOutputStream(fertig)) {
            for (ZipEntry teil = alt.getNextEntry(); teil != null; teil = alt.getNextEntry()) {
                neu.putNextEntry(new ZipEntry(teil.getName()));
                if (teil.getName().equals(HAUPTTEXT)) {
                    schreibe(haupttext, neu);
                } else {
                    alt.transferTo(neu);
                }
                neu.closeEntry();
            }
        }
        return fertig.toByteArray();
    }

    private static @Nullable Document haupttext(Path datei) throws IOException {
        try (InputStream inhalt = Files.newInputStream(datei);
                ZipInputStream teile = new ZipInputStream(inhalt)) {
            for (ZipEntry teil = teile.getNextEntry(); teil != null; teil = teile.getNextEntry()) {
                if (teil.getName().equals(HAUPTTEXT)) {
                    DocumentBuilderFactory fabrik = DocumentBuilderFactory.newDefaultNSInstance();
                    fabrik.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
                    fabrik.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                    fabrik.setXIncludeAware(false);
                    return fabrik.newDocumentBuilder().parse(new ByteArrayInputStream(teile.readAllBytes()));
                }
            }
            return null;
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException(e);
        }
    }

    private static void schreibe(Document dokument, ZipOutputStream ziel) throws IOException {
        try {
            TransformerFactory fabrik = TransformerFactory.newDefaultInstance();
            fabrik.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Transformer schreiber = fabrik.newTransformer();
            schreiber.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            dokument.setXmlStandalone(true);
            var xml = new ByteArrayOutputStream();
            schreiber.transform(new DOMSource(dokument), new StreamResult(xml));
            xml.writeTo(ziel);
        } catch (TransformerException e) {
            throw new IOException(e);
        }
    }

    private static void fuelleSteuerelement(Element steuerelement, Feldeintrag eintrag) {
        Element angaben = kind(steuerelement, "sdtPr");
        Element inhalt = kind(steuerelement, "sdtContent");
        boolean platzhalter = angaben != null && kind(angaben, "showingPlcHdr") != null;
        List<Element> laeufe = alle(inhalt, "r");
        Element schrift = angaben == null ? null : kind(angaben, "rPr");
        if (schrift == null && !platzhalter && !laeufe.isEmpty()) {
            schrift = kind(laeufe.getFirst(), "rPr");
        }
        Element neu = lauf(steuerelement.getOwnerDocument(), schrift, eintrag);
        laeufe.forEach(lauf -> lauf.getParentNode().removeChild(lauf));
        List<Element> absaetze = alle(inhalt, "p");
        (absaetze.isEmpty() ? inhalt : absaetze.getFirst()).appendChild(neu);
        // Im Platzhalter stehen manchmal mehrere Absätze. Leere Zeilen blieben sonst übrig.
        absaetze.stream()
                .skip(1)
                .filter(absatz ->
                        absatz.getParentNode().isSameNode(absaetze.getFirst().getParentNode()))
                .forEach(absatz -> absatz.getParentNode().removeChild(absatz));
        if (angaben == null) {
            return;
        }
        // Mit einer Verknüpfung ersetzt Word den Inhalt beim Öffnen durch den, der woanders in der Datei steht.
        kinder(angaben)
                .filter(angabe -> Set.of("showingPlcHdr", "dataBinding").contains(angabe.getLocalName()))
                .toList()
                .forEach(angaben::removeChild);
        Element datum = kind(angaben, "date");
        if (datum != null) {
            try {
                datum.setAttributeNS(W, "w:fullDate", LocalDate.parse(eintrag.wert(), TAG) + "T00:00:00Z");
            } catch (DateTimeParseException e) {
                datum.removeAttributeNS(W, "fullDate");
            }
        }
    }

    private static void kreuzeAn(Element steuerelement, Feldeintrag eintrag) {
        Element angaben =
                Objects.requireNonNull(kind(Objects.requireNonNull(kind(steuerelement, "sdtPr")), "checkbox"));
        boolean an = !eintrag.wert().isEmpty();
        Element stand = kind(angaben, "checked");
        if (stand == null) {
            stand = angaben.getOwnerDocument().createElementNS(W14, "w14:checked");
            angaben.insertBefore(stand, angaben.getFirstChild());
        }
        stand.setAttributeNS(W14, "w14:val", an ? "1" : "0");
        Element zeichen = kind(angaben, an ? "checkedState" : "uncheckedState");
        String nummer = zeichen == null ? "" : zeichen.getAttributeNS(W14, "val");
        String text = Character.toString(
                Integer.parseInt(nummer.matches("[0-9A-Fa-f]{1,5}") ? nummer : an ? KREUZ : LEER, 16));
        String schriftart = zeichen == null ? "" : zeichen.getAttributeNS(W14, "font");
        List<Element> texte = alle(steuerelement, "t");
        if (texte.isEmpty()) {
            fuelleSteuerelement(steuerelement, new Feldeintrag(eintrag.nr(), text, false));
            texte = alle(steuerelement, "t");
        }
        texte.getFirst().setTextContent(text);
        texte.stream().skip(1).forEach(rest -> rest.setTextContent(""));
        Element schrift = kind((Element) texte.getFirst().getParentNode(), "rPr");
        Element arten = schrift == null ? null : kind(schrift, "rFonts");
        if (arten != null && !schriftart.isEmpty()) {
            for (String art : List.of("ascii", "eastAsia", "hAnsi")) {
                arten.setAttributeNS(W, "w:" + art, schriftart);
            }
        }
    }

    /** Ältere Kästchen und Listen. Was zu sehen ist, macht Word aus der Einstellung. */
    private static void entscheide(Element angaben, Feldart art, Feldeintrag eintrag) {
        boolean kaestchen = art == Feldart.ANKREUZEN;
        Element feld = kind(angaben, kaestchen ? "checkBox" : "ddList");
        if (feld == null) {
            return;
        }
        Element stand = kind(feld, kaestchen ? "checked" : "result");
        if (stand == null) {
            stand = feld.getOwnerDocument().createElementNS(W, kaestchen ? "w:checked" : "w:result");
            // Bei Kästchen steht es am Ende, bei Listen am Anfang.
            feld.insertBefore(stand, kaestchen ? null : feld.getFirstChild());
        }
        stand.setAttributeNS(
                W,
                "w:val",
                kaestchen ? eintrag.wert().isEmpty() ? "0" : "1" : Integer.toString(Math.max(0, eintrag.option())));
    }

    private static void fuelleFormularfeld(List<Element> laeufe, Feldeintrag eintrag) {
        Element erster = laeufe.getFirst();
        erster.getParentNode().insertBefore(lauf(erster.getOwnerDocument(), kind(erster, "rPr"), eintrag), erster);
        laeufe.forEach(lauf -> lauf.getParentNode().removeChild(lauf));
    }

    private static Element lauf(Document dokument, @Nullable Element schrift, Feldeintrag eintrag) {
        Element lauf = dokument.createElementNS(W, "w:r");
        Element angaben = schrift == null ? dokument.createElementNS(W, "w:rPr") : (Element) schrift.cloneNode(true);
        if (eintrag.ungeprueft()) {
            Element vorige = kind(angaben, "highlight");
            if (vorige != null) {
                angaben.removeChild(vorige);
            }
            Element farbe = dokument.createElementNS(W, "w:highlight");
            farbe.setAttributeNS(W, "w:val", "yellow");
            angaben.insertBefore(
                    farbe,
                    kinder(angaben)
                            .filter(angabe -> NACH_MARKIERUNG.contains(angabe.getLocalName()))
                            .findFirst()
                            .orElse(null));
        }
        lauf.appendChild(angaben);
        Element text = dokument.createElementNS(W, "w:t");
        text.setAttributeNS(XML_LEERZEICHEN, "xml:space", "preserve");
        text.setTextContent(eintrag.wert());
        lauf.appendChild(text);
        return lauf;
    }

    /** Geht den Text einmal durch und merkt sich, was vor jedem Feld steht. */
    private static final class Leser {

        /** Ein Formularfeld der älteren Art, solange sein Ende noch kommt. */
        private static final class Offenes {

            private final @Nullable Element angaben;
            private boolean imErgebnis;
            private final List<Element> laeufe = new ArrayList<>();
            private final StringBuilder inhalt = new StringBuilder();

            Offenes(@Nullable Element angaben) {
                this.angaben = angaben;
            }
        }

        /** Was in einer Zelle steht. Mit einem Feld darin ist es keine Beschriftung für andere. */
        private record Zelle(String text, boolean mitFeld) {}

        private final List<Stelle> stellen = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private final Deque<Offenes> offene = new ArrayDeque<>();

        private StringBuilder seitFeld = new StringBuilder();
        private String vorigerAbsatz = "";
        private @Nullable List<Zelle> zeile;
        private List<Zelle> zeileDarueber = List.of();
        private int felderVorZelle;

        void lies(Element element) {
            if (!W.equals(element.getNamespaceURI())) {
                // Dasselbe steht für ältere Programme noch einmal da.
                if (!"Fallback".equals(element.getLocalName())) {
                    kinder(element).forEach(this::lies);
                }
                return;
            }
            switch (element.getLocalName()) {
                case "t" -> schreibe(element.getTextContent());
                case "tab", "br", "cr" -> schreibe(" ");
                case "del", "moveFrom", "sdtPr", "rPr", "pPr", "instrText" -> {}
                case "p" -> liesAbsatz(element);
                case "tbl" -> liesTabelle(element);
                case "tr" -> liesZeile(element);
                case "tc" -> liesZelle(element);
                case "r" -> {
                    if (offene.peek() instanceof Offenes offenes
                            && offenes.imErgebnis
                            && kind(element, "fldChar") == null) {
                        offenes.laeufe.add(element);
                    }
                    kinder(element).forEach(this::lies);
                }
                case "fldChar" -> liesFeldzeichen(element);
                case "sdt" -> liesSteuerelement(element);
                default -> kinder(element).forEach(this::lies);
            }
        }

        private void schreibe(String neu) {
            if (offene.peek() instanceof Offenes offenes && offenes.angaben != null) {
                offenes.inhalt.append(neu);
            } else {
                text.append(neu.replace('[', '(').replace(']', ')'));
                seitFeld.append(neu);
            }
        }

        private void liesAbsatz(Element absatz) {
            if (zeile == null) {
                seitFeld = new StringBuilder();
            }
            int vorher = stellen.size();
            int anfang = text.length();
            kinder(absatz).forEach(this::lies);
            if (zeile == null) {
                if (!text.substring(anfang).isBlank()) {
                    vorigerAbsatz = stellen.size() > vorher ? "" : Formularinhalt.bereinige(text.substring(anfang));
                }
                text.append('\n');
            } else {
                text.append(' ');
                seitFeld.append(' ');
            }
        }

        private void liesTabelle(Element tabelle) {
            List<Zelle> aeussere = zeile;
            List<Zelle> aeussereDarueber = zeileDarueber;
            zeileDarueber = List.of();
            kinder(tabelle).forEach(this::lies);
            zeile = aeussere;
            zeileDarueber = aeussereDarueber;
            vorigerAbsatz = "";
        }

        private void liesZeile(Element neue) {
            zeile = new ArrayList<>();
            kinder(neue).forEach(this::lies);
            zeileDarueber = zeile;
            text.append('\n');
        }

        private void liesZelle(Element zelle) {
            seitFeld = new StringBuilder();
            List<Zelle> meine = zeile;
            int davor = felderVorZelle;
            felderVorZelle = stellen.size();
            int anfang = text.length();
            kinder(zelle).forEach(this::lies);
            if (meine != null) {
                meine.add(new Zelle(Formularinhalt.bereinige(text.substring(anfang)), stellen.size() > felderVorZelle));
            }
            felderVorZelle = davor;
            text.append("| ");
        }

        private void liesFeldzeichen(Element zeichen) {
            switch (zeichen.getAttributeNS(W, "fldCharType")) {
                case "begin" -> offene.push(new Offenes(kind(zeichen, "ffData")));
                case "separate" -> {
                    if (offene.peek() instanceof Offenes offenes) {
                        offenes.imErgebnis = true;
                    }
                }
                case "end" -> {
                    Offenes fertig = offene.poll();
                    if (fertig != null && fertig.angaben != null) {
                        nimm(fertig, fertig.angaben);
                    }
                }
                default -> {}
            }
        }

        private void nimm(Offenes fertig, Element angaben) {
            Element eingabe = kind(angaben, "textInput");
            Feldart art = eingabe != null
                    ? Feldart.TEXT
                    : kind(angaben, "checkBox") != null ? Feldart.ANKREUZEN : Feldart.AUSWAHL;
            Element an = kind(angaben, "enabled");
            boolean aenderbar = an == null || !Set.of("0", "false").contains(an.getAttributeNS(W, "val"));
            boolean vonWord = eingabe != null
                    && Set.of("calculated", "currentTime", "currentDate").contains(wert(eingabe, "type"));
            if (!aenderbar || vonWord || art == Feldart.TEXT && fertig.laeufe.isEmpty()) {
                text.append(fertig.inhalt);
                return;
            }
            String laenge = eingabe == null ? "" : wert(eingabe, "maxLength");
            Element liste = kind(angaben, "ddList");
            List<String> optionen = liste == null
                    ? List.of()
                    : Formularinhalt.unterscheidbar(kinder(liste)
                            .filter(kind -> "listEntry".equals(kind.getLocalName()))
                            .map(kind -> kind.getAttributeNS(W, "val"))
                            .toList());
            nimm(
                    art,
                    Stream.of("helpText", "statusText", "name").map(name -> wert(angaben, name)),
                    art == Feldart.TEXT ? fertig.inhalt.toString() : entschieden(angaben, art, optionen),
                    laenge.matches("[1-9]\\d{0,4}") ? Integer.valueOf(laenge) : null,
                    optionen,
                    null,
                    angaben,
                    fertig.laeufe);
        }

        /** Bei Listen und Kästchen nur, was jemand entschieden hat. Was die Vorlage vorgibt, zählt bei Listen nicht. */
        private static String entschieden(Element angaben, Feldart art, List<String> optionen) {
            Element kaestchen = kind(angaben, "checkBox");
            Element liste = kind(angaben, "ddList");
            if (art == Feldart.ANKREUZEN && kaestchen != null) {
                Element stand =
                        kind(kaestchen, "checked") != null ? kind(kaestchen, "checked") : kind(kaestchen, "default");
                return stand != null && ja(stand.getAttributeNS(W, "val"), true) ? Formularinhalt.ANGEKREUZT : "";
            }
            String stelle = liste == null ? "" : wert(liste, "result");
            int nr = stelle.matches("\\d{1,3}") ? Integer.parseInt(stelle) : optionen.size();
            return nr < optionen.size() ? optionen.get(nr) : "";
        }

        private static boolean ja(String wert, boolean ohneAngabe) {
            return wert.isEmpty() ? ohneAngabe : Set.of("1", "true", "on").contains(wert);
        }

        private void liesSteuerelement(Element steuerelement) {
            Element angaben = kind(steuerelement, "sdtPr");
            Element inhalt = kind(steuerelement, "sdtContent");
            if (inhalt == null) {
                return;
            }
            Set<String> arten = angaben == null
                    ? Set.of()
                    : kinder(angaben).map(Element::getLocalName).collect(Collectors.toSet());
            boolean gesperrt = angaben != null
                    && Set.of("contentLocked", "sdtContentLocked").contains(wert(angaben, "lock"));
            boolean umschliesst = !alle(inhalt, "sdt").isEmpty()
                    || !alle(inhalt, "fldChar").isEmpty()
                    || !alle(inhalt, "tbl").isEmpty()
                    || arten.stream().anyMatch(KEIN_FELD::contains);
            if (gesperrt || umschliesst) {
                kinder(inhalt).forEach(this::lies);
                return;
            }
            Feldart art = arten.contains("checkbox")
                    ? Feldart.ANKREUZEN
                    : arten.contains("dropDownList") || arten.contains("comboBox") ? Feldart.AUSWAHL : Feldart.TEXT;
            String steht =
                    alle(inhalt, "t").stream().map(Element::getTextContent).collect(Collectors.joining(" "));
            boolean mehrereAbsaetze = alle(inhalt, "p").size() > 1;
            if (art == Feldart.TEXT && mehrereAbsaetze && !arten.contains("showingPlcHdr")) {
                // Ein ganzer Abschnitt, kein Feld.
                kinder(inhalt).forEach(this::lies);
                return;
            }
            List<String> optionen = art == Feldart.AUSWAHL && angaben != null
                    ? Formularinhalt.unterscheidbar(alle(angaben, "listItem").stream()
                            .map(eine -> eine.hasAttributeNS(W, "displayText")
                                    ? eine.getAttributeNS(W, "displayText")
                                    : eine.getAttributeNS(W, "value"))
                            .toList())
                    : List.of();
            // Steuerelemente können auch ganze Absätze oder Zellen umschließen.
            boolean absatz = kind(inhalt, "p") != null && zeile == null;
            boolean zelle = kind(inhalt, "tc") != null;
            if (absatz || zelle) {
                seitFeld = new StringBuilder();
            }
            nimm(
                    art,
                    angaben == null ? Stream.empty() : Stream.of("alias", "tag").map(name -> wert(angaben, name)),
                    arten.contains("showingPlcHdr") ? "" : inhalt(art, angaben, steht, optionen),
                    null,
                    optionen,
                    steuerelement,
                    null,
                    List.of());
            if (absatz) {
                vorigerAbsatz = "";
                text.append('\n');
            } else if (zelle && zeile != null) {
                zeile.add(new Zelle("", true));
                text.append(" | ");
            }
        }

        private static String inhalt(Feldart art, @Nullable Element angaben, String steht, List<String> optionen) {
            return switch (art) {
                case ANKREUZEN -> {
                    Element kaestchen = angaben == null ? null : kind(angaben, "checkbox");
                    Element stand = kaestchen == null ? null : kind(kaestchen, "checked");
                    yield stand != null && ja(stand.getAttributeNS(W14, "val"), true) ? Formularinhalt.ANGEKREUZT : "";
                }
                case AUSWAHL -> optionen.contains(Formularinhalt.bereinige(steht)) ? steht : "";
                default -> steht;
            };
        }

        private void nimm(
                Feldart art,
                Stream<String> namen,
                String inhalt,
                @Nullable Integer laenge,
                List<String> optionen,
                @Nullable Element steuerelement,
                @Nullable Element angaben,
                List<Element> laeufe) {
            String beschriftung = namen.filter(
                            name -> !NICHTSSAGEND.matcher(name).matches())
                    .map(name -> Formularinhalt.bereinige(name.replace('_', ' ')))
                    .findFirst()
                    .orElseGet(this::davor);
            String eingetragen = NUR_LINIE.matcher(inhalt).matches() ? null : Formularinhalt.bereinige(inhalt);
            Formularfeld feld = new Formularfeld(
                    stellen.size() + 1, 1, art, beschriftung, eingetragen, laenge, optionen, false, null);
            stellen.add(new Stelle(feld, steuerelement, angaben, laeufe));
            text.append(' ').append(Formularinhalt.marke(feld)).append(' ');
            seitFeld = new StringBuilder();
        }

        /** Was im selben Absatz davor steht, sonst links oder über der Zelle, sonst im Absatz darüber. */
        private String davor() {
            String selbe = Formularinhalt.bereinige(seitFeld.toString());
            if (selbe.codePoints().anyMatch(Character::isLetter)) {
                return selbe;
            }
            if (zeile == null) {
                return vorigerAbsatz.length() <= ABSATZ_ALS_BESCHRIFTUNG ? vorigerAbsatz : "";
            }
            int spalte = zeile.size();
            return Stream.of(
                            spalte == 0 ? null : zeile.getLast(),
                            spalte < zeileDarueber.size() ? zeileDarueber.get(spalte) : null)
                    .filter(zelle ->
                            zelle != null && !zelle.mitFeld() && !zelle.text().isEmpty())
                    .map(Zelle::text)
                    .findFirst()
                    .orElse("");
        }
    }

    private static Stream<Element> kinder(Element element) {
        List<Element> elemente = new ArrayList<>();
        for (Node kind = element.getFirstChild(); kind != null; kind = kind.getNextSibling()) {
            if (kind instanceof Element eines) {
                elemente.add(eines);
            }
        }
        return elemente.stream();
    }

    private static @Nullable Element kind(Element element, String name) {
        return kinder(element)
                .filter(kind -> name.equals(kind.getLocalName()))
                .findFirst()
                .orElse(null);
    }

    /** Alle mit diesem Namen, egal wie tief. */
    private static List<Element> alle(Element element, String name) {
        NodeList gefunden = element.getElementsByTagNameNS(W, name);
        return IntStream.range(0, gefunden.getLength())
                .mapToObj(i -> (Element) gefunden.item(i))
                .toList();
    }

    private static String wert(Element element, String name) {
        Element kind = kind(element, name);
        return kind == null ? "" : kind.getAttributeNS(W, "val");
    }
}
