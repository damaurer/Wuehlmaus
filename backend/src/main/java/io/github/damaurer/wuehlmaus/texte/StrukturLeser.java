package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.tika.config.EmbeddedLimits;
import org.apache.tika.exception.TikaException;
import org.apache.tika.extractor.EmbeddedDocumentExtractor;
import org.apache.tika.extractor.ParsingEmbeddedDocumentExtractor;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Message;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.Property;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.Parser;
import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Liest alles außer PDF mit Apache Tika: Office-Formate, E-Mails, Webseiten und reinen Text.
 *
 * <p>Jede Folie und jedes Tabellenblatt ist eine Seite. Word kennt keine festen Seiten, solche Texte
 * stehen ganz auf der ersten. Jeder Anhang mit Text beginnt am Ende auf einer neuen, mit seinem Namen
 * in der ersten Zeile.
 */
final class StrukturLeser {

    private static final Set<String> SEITENANFANG = Set.of("page", "sheet", "slide-content");
    private static final int TIEFE_HOECHSTENS = 3;
    private static final int ANHAENGE_HOECHSTENS = 200;

    private StrukturLeser() {}

    static void lies(TikaInputStream datei, Metadata angaben, Parser parser, Textsammler sammler)
            throws IOException, SAXException, TikaException {
        Blaetter blaetter = new Blaetter();
        ParseContext umgebung = new ParseContext();
        umgebung.set(Parser.class, parser);
        umgebung.set(EmbeddedLimits.class, new EmbeddedLimits(TIEFE_HOECHSTENS, false, ANHAENGE_HOECHSTENS, false));
        umgebung.set(EmbeddedDocumentExtractor.class, new Anhaenge(blaetter, sammler));
        try {
            parser.parse(datei, blaetter, angaben, umgebung);
        } catch (SAXException | TikaException | RuntimeException e) {
            if (!blaetter.voll) {
                throw e;
            }
        }
        if (blaetter.voll) {
            sammler.vermerkeUnvollstaendig();
        }
        List<String> texte = blaetter.fertige();
        texte.set(0, kopf(angaben) + texte.getFirst());
        try {
            for (String text : texte) {
                sammler.nimm(text, Gewinnung.STRUKTUR);
            }
        } catch (Textsammler.GrenzeErreicht e) {
            // Was bis hierher gelesen ist, bleibt.
        }
    }

    /** Betreff und Beteiligte einer E-Mail stehen nicht in ihrem Text. */
    private static String kopf(Metadata angaben) {
        if (angaben.get(Message.MESSAGE_FROM) == null && angaben.get(Message.MESSAGE_TO) == null) {
            return "";
        }
        return Stream.of(
                        zeile("Betreff", angaben, TikaCoreProperties.SUBJECT),
                        zeile("Von", angaben, Message.MESSAGE_FROM),
                        zeile("An", angaben, Message.MESSAGE_TO),
                        zeile("Kopie", angaben, Message.MESSAGE_CC),
                        zeile("Datum", angaben, TikaCoreProperties.CREATED))
                .collect(Collectors.joining("", "", "\n"));
    }

    private static String zeile(String name, Metadata angaben, Property angabe) {
        String wert = String.join(", ", angaben.getValues(angabe));
        return wert.isBlank() ? "" : name + ": " + wert + "\n";
    }

    /** Teilt den Text in Seiten. Während ein Anhang gelesen wird, sammelt er in dessen eigenen Seiten. */
    private static final class Blaetter extends DefaultHandler {

        private final Deque<List<StringBuilder>> offene = new ArrayDeque<>();
        private final List<StringBuilder> anhaenge = new ArrayList<>();
        private int zeichen;
        private boolean voll;

        Blaetter() {
            offene.push(neueSeiten());
        }

        private static List<StringBuilder> neueSeiten() {
            List<StringBuilder> seiten = new ArrayList<>();
            seiten.add(new StringBuilder());
            return seiten;
        }

        void beginneAnhang() {
            offene.push(neueSeiten());
        }

        void beendeAnhang(String name) {
            List<StringBuilder> seiten = offene.pop();
            seiten.removeIf(seite -> seite.toString().isBlank());
            if (!seiten.isEmpty()) {
                seiten.getFirst().insert(0, "Anhang: " + name + "\n\n");
                anhaenge.addAll(seiten);
            }
        }

        /** Mindestens eine Seite, auch wenn sie leer ist. */
        List<String> fertige() {
            List<String> texte = new ArrayList<>();
            Stream.concat(offene.getLast().stream(), anhaenge.stream())
                    .map(StringBuilder::toString)
                    .forEach(texte::add);
            return texte;
        }

        @Override
        public void startElement(String raum, String name, String ganzerName, Attributes angaben) {
            String klasse = angaben.getValue("class");
            if (klasse != null && SEITENANFANG.contains(klasse)) {
                List<StringBuilder> seiten = offene.peek();
                if (!seiten.getLast().toString().isBlank()) {
                    seiten.add(new StringBuilder());
                }
            }
        }

        @Override
        public void characters(char[] text, int ab, int laenge) throws SAXException {
            zeichen += laenge;
            if (zeichen > Textsammler.ZEICHEN_HOECHSTENS) {
                voll = true;
                throw new SAXException("Zu viel Text");
            }
            offene.peek().getLast().append(text, ab, laenge);
        }

        @Override
        public void ignorableWhitespace(char[] text, int ab, int laenge) throws SAXException {
            characters(text, ab, laenge);
        }
    }

    private static final class Anhaenge extends ParsingEmbeddedDocumentExtractor {

        private final Blaetter blaetter;
        private final Textsammler sammler;

        Anhaenge(Blaetter blaetter, Textsammler sammler) {
            this.blaetter = blaetter;
            this.sammler = sammler;
        }

        @Override
        public boolean shouldParseEmbedded(Metadata angaben, ParseContext umgebung) {
            boolean lesen = super.shouldParseEmbedded(angaben, umgebung);
            if (!lesen) {
                sammler.vermerkeUnvollstaendig();
            }
            return lesen;
        }

        @Override
        public void parseEmbedded(
                TikaInputStream inhalt, ContentHandler ziel, Metadata angaben, ParseContext umgebung, boolean html)
                throws SAXException, IOException {
            String name = angaben.get(TikaCoreProperties.RESOURCE_NAME_KEY);
            if (name == null) {
                // So kommt bei E-Mails auch der eigentliche Text.
                super.parseEmbedded(inhalt, ziel, angaben, umgebung, html);
                return;
            }
            blaetter.beginneAnhang();
            try {
                super.parseEmbedded(inhalt, ziel, angaben, umgebung, html);
            } finally {
                blaetter.beendeAnhang(name);
            }
        }

        /** Ein Anhang, der sich nicht lesen lässt, hält das Übrige nicht auf. */
        @Override
        protected void recordException(Exception fehler, ParseContext umgebung) {
            sammler.vermerkeUnvollstaendig();
            super.recordException(fehler, umgebung);
        }
    }
}
