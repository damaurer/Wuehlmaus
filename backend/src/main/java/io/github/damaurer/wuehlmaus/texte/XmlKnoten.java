package io.github.damaurer.wuehlmaus.texte;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import org.jspecify.annotations.Nullable;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Ein Element einer XML-Datei mit allem darin. Namensräume zählen nur bei der Wurzel.
 *
 * <p>Die Datei kann von jedem stammen. Eine mit DOCTYPE wird abgelehnt, damit gibt es weder eigene Entitäten noch
 * Verweise nach außen. Adressen in den Daten sind nur Text, niemand ruft sie auf.
 */
final class XmlKnoten {

    private static final XmlKnoten LEER = new XmlKnoten("", Map.of());

    /** Mehr hat keine Rechnung. Schützt den Arbeitsspeicher. */
    private static final int ELEMENTE_HOECHSTENS = 500_000;

    private static final int ZEICHEN_HOECHSTENS = 2 * Textsammler.ZEICHEN_HOECHSTENS;

    /** Eingebettete Dateien in Base64 wären das Größte an einer Rechnung. */
    private static final Set<String> OHNE_INHALT = Set.of("EmbeddedDocumentBinaryObject", "AttachmentBinaryObject");

    private final String name;
    private final Map<String, String> attribute;
    private final List<XmlKnoten> kinder = new ArrayList<>();
    private final StringBuilder text = new StringBuilder();

    private XmlKnoten(String name, Map<String, String> attribute) {
        this.name = name;
        this.attribute = attribute;
    }

    /**
     * @param wurzel bekommt Namensraum und Namen der Wurzel. Lehnt sie ab, endet das Lesen gleich dort
     * @throws SAXException auch, wenn die Wurzel nicht passt
     */
    static XmlKnoten lies(InputStream inhalt, BiPredicate<String, String> wurzel) throws IOException, SAXException {
        Sammler sammler = new Sammler(wurzel);
        leser().parse(new InputSource(inhalt), sammler);
        return sammler.wurzelknoten;
    }

    /** Immer der Leser aus dem JDK, denn andere kennen manche der Verbote nicht. */
    private static SAXParser leser() throws SAXException {
        try {
            SAXParserFactory fabrik = SAXParserFactory.newDefaultNSInstance();
            fabrik.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            fabrik.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            fabrik.setFeature("http://xml.org/sax/features/external-general-entities", false);
            fabrik.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            fabrik.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            fabrik.setXIncludeAware(false);
            SAXParser leser = fabrik.newSAXParser();
            leser.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            leser.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return leser;
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("XML lässt sich nicht sicher lesen", e);
        }
    }

    String name() {
        return name;
    }

    /** Leer, wenn es fehlt. */
    String attribut(String name) {
        return attribute.getOrDefault(name, "");
    }

    /** Alle an diesem Weg, zum Beispiel {@code Party/PartyName|PartyLegalEntity}. */
    List<XmlKnoten> alle(String weg) {
        Stream<XmlKnoten> stand = Stream.of(this);
        for (String schritt : weg.split("/")) {
            Set<String> namen = Set.of(schritt.split("\\|"));
            stand = stand.flatMap(knoten -> knoten.kinder.stream()).filter(kind -> namen.contains(kind.name));
        }
        return stand.toList();
    }

    /** Der erste an diesem Weg. Fehlt er, ein leerer. */
    XmlKnoten erster(String weg) {
        return alle(weg).stream().findFirst().orElse(LEER);
    }

    /** Text des ersten an diesem Weg in einer Zeile. Fehlt er, leer. */
    String wert(String weg) {
        return erster(weg).wert();
    }

    /** Der eigene Text in einer Zeile. */
    String wert() {
        return einzeilig(text.toString());
    }

    /** Der eigene Text ohne leere Zeilen. */
    List<String> zeilen() {
        return text.toString()
                .lines()
                .map(XmlKnoten::einzeilig)
                .filter(zeile -> !zeile.isEmpty())
                .toList();
    }

    private static String einzeilig(String text) {
        return String.join(
                " ",
                Arrays.stream(Textsammler.raeumeAuf(text).split("\\s"))
                        .filter(wort -> !wort.isEmpty())
                        .toList());
    }

    private static final class Sammler extends DefaultHandler {

        private final BiPredicate<String, String> wurzel;
        private final Deque<XmlKnoten> offene = new ArrayDeque<>();
        private @Nullable XmlKnoten wurzelknoten;
        private int elemente;
        private int zeichenzahl;

        Sammler(BiPredicate<String, String> wurzel) {
            this.wurzel = wurzel;
        }

        @Override
        public void startElement(String raum, String name, String ganzerName, Attributes angaben) throws SAXException {
            if (++elemente > ELEMENTE_HOECHSTENS) {
                throw new SAXException("Zu viele Elemente");
            }
            Map<String, String> attribute = new HashMap<>();
            for (int i = 0; i < angaben.getLength(); i++) {
                attribute.put(angaben.getLocalName(i), angaben.getValue(i));
            }
            XmlKnoten knoten = new XmlKnoten(name, attribute);
            if (offene.isEmpty()) {
                if (!wurzel.test(raum, name)) {
                    throw new SAXException("Keine Rechnung");
                }
                wurzelknoten = knoten;
            } else {
                offene.peek().kinder.add(knoten);
            }
            offene.push(knoten);
        }

        @Override
        public void endElement(String raum, String name, String ganzerName) {
            offene.pop();
        }

        @Override
        public void characters(char[] zeichen, int ab, int laenge) throws SAXException {
            XmlKnoten knoten = offene.peek();
            if (!OHNE_INHALT.contains(knoten.name)) {
                zeichenzahl += laenge;
                if (zeichenzahl > ZEICHEN_HOECHSTENS) {
                    throw new SAXException("Zu viel Text");
                }
                knoten.text.append(zeichen, ab, laenge);
            }
        }

        /** Kommt nach den Verboten oben nie vor. Falls doch, gibt es dort nichts. */
        @Override
        public InputSource resolveEntity(@Nullable String oeffentlich, String adresse) throws SAXException {
            throw new SAXException("Verweis nach außen");
        }
    }
}
