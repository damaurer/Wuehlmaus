package io.github.damaurer.wuehlmaus.suche;

import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testfrage;
import io.github.damaurer.wuehlmaus.testsatz.Testgespraech;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Vektoren des echten eingebauten Modells zu allen Texten und Fragen des Testsatzes. So misst sich die
 * Suche in jedem Lauf, ohne das Modell zu laden. {@link TestvektorenSchreiben} zeichnet sie auf.
 *
 * <p>Je Text stehen in der Datei 8 Byte seiner Prüfsumme und 1.024 Werte zu je einem Byte.
 */
final class Testvektoren {

    static final String DATEI = "testsatz/vektoren.bin";

    private static final int WERTE = 1024;
    private static final int PRUEFSUMME = 8;

    private final Map<Long, double[]> vektoren = new HashMap<>();

    static Testvektoren lade() {
        Testvektoren geladen = new Testvektoren();
        try (InputStream datei = Testvektoren.class.getResourceAsStream("/" + DATEI)) {
            ByteBuffer inhalt = ByteBuffer.wrap(datei.readAllBytes());
            while (inhalt.hasRemaining()) {
                long schluessel = inhalt.getLong();
                double[] werte = new double[WERTE];
                for (int i = 0; i < WERTE; i++) {
                    werte[i] = inhalt.get();
                }
                geladen.vektoren.put(schluessel, werte);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return geladen;
    }

    Optional<double[]> zu(String text) {
        return Optional.ofNullable(vektoren.get(schluessel(text)));
    }

    /** Alles, wofür die Messung der Suche einen Vektor braucht. */
    static List<String> texte() {
        Stream<String> abschnitte = Testsatz.dokumente().stream()
                .map(Testdokument::seiten)
                .flatMap(List::stream)
                .map(Zerlegung::zerlege)
                .flatMap(List::stream);
        Stream<String> fragen = Testsatz.fragen().stream().map(Testfrage::frage);
        Stream<String> gespraeche = Testsatz.gespraeche().stream()
                .flatMap(gespraech -> gespraech.fragen().stream())
                .map(Testgespraech.Schritt::gesucht)
                // Nach Namen sucht der Assistent nicht mit.
                .map(text -> text.replaceAll("( von| bei)? ?(Miras?|Jonas'?)", ""));
        return Stream.of(abschnitte, fragen, nummern().stream(), gespraeche)
                .flatMap(Function.identity())
                .distinct()
                .toList();
    }

    /** Kundennummern, Aktenzeichen und Ähnliches, so wie sie in den Dokumenten stehen. */
    static List<String> nummern() {
        return Testsatz.dokumente().stream()
                .flatMap(dokument -> dokument.fakten().entrySet().stream())
                .filter(fakt -> fakt.getKey().matches(".*(nummer|zeichen|IBAN).*"))
                .map(Map.Entry::getValue)
                .distinct()
                .sorted()
                .toList();
    }

    static byte[] zeile(String text, float[] vektor) {
        double groesster = 0;
        for (float wert : vektor) {
            groesster = Math.max(groesster, Math.abs(wert));
        }
        ByteBuffer zeile = ByteBuffer.allocate(PRUEFSUMME + WERTE).putLong(schluessel(text));
        for (float wert : vektor) {
            zeile.put((byte) Math.round(wert / groesster * Byte.MAX_VALUE));
        }
        return zeile.array();
    }

    /** Das Backend formt Texte um, bevor es sie dem Modell gibt. */
    private static long schluessel(String text) {
        try {
            byte[] umgeformt = Normalizer.normalize(text, Normalizer.Form.NFKC).getBytes(StandardCharsets.UTF_8);
            return ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(umgeformt))
                    .getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
