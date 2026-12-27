package io.github.damaurer.wuehlmaus.testsatz;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.yaml.snakeyaml.Yaml;

/**
 * Die gemeinsamen Testdokumente und der feste Fragensatz. Im Repository stehen nur die Texte, die
 * Dateien entstehen daraus bei Bedarf und immer gleich.
 */
public final class Testsatz {

    private static final Path ORDNER = ordner();
    private static final Map<String, Testdokument> DOKUMENTE = liesDokumente();
    private static final List<Testfrage> FRAGEN = liesFragen();
    private static final List<Testgespraech> GESPRAECHE = liesGespraeche();

    private Testsatz() {}

    public static List<Testdokument> dokumente() {
        return List.copyOf(DOKUMENTE.values());
    }

    public static Testdokument dokument(String name) {
        Testdokument dokument = DOKUMENTE.get(name);
        if (dokument == null) {
            throw new IllegalArgumentException("Kein Testdokument heißt " + name);
        }
        return dokument;
    }

    public static List<Testfrage> fragen() {
        return FRAGEN;
    }

    public static List<Testgespraech> gespraeche() {
        return GESPRAECHE;
    }

    /** Erzeugt die Datei zu einem Dokument, je nach Wiedergabe als PDF oder JPEG. */
    public static Path schreibe(Testdokument dokument, Path ordner) throws IOException {
        byte[] pdf = Schriftsatz.setze(dokument);
        byte[] inhalt = dokument.wiedergabe() == Testdokument.Wiedergabe.TEXT
                ? pdf
                : bilde(dokument.name(), dokument.wiedergabe(), pdf);
        return Files.write(Files.createDirectories(ordner).resolve(dokument.dateiname()), inhalt);
    }

    /**
     * Macht aus irgendeinem PDF einen Scan oder ein Foto.
     *
     * @param name bestimmt den Zufall, derselbe ergibt immer dasselbe Bild
     */
    public static byte[] bilde(String name, Testdokument.Wiedergabe wiedergabe, byte[] pdf) throws IOException {
        return Abbild.erzeuge(name, wiedergabe, pdf);
    }

    /** Ändert sich mit jedem Dokument und jeder Frage. Nur Läufe mit gleicher Kennung sind vergleichbar. */
    public static String kennung() {
        try {
            MessageDigest summe = MessageDigest.getInstance("SHA-256");
            for (Testdokument dokument : DOKUMENTE.values()) {
                summe.update(dokument.name().getBytes());
                summe.update(Files.readAllBytes(pfad(dokument.name())));
            }
            summe.update(Files.readAllBytes(ORDNER.resolve("fragen.yaml")));
            return HexFormat.of().formatHex(summe.digest(), 0, 6);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static Path ressource(String name) {
        return ORDNER.resolve(name);
    }

    private static Path pfad(String dokument) {
        return ORDNER.resolve("dokumente").resolve(dokument + ".txt");
    }

    private static Path ordner() {
        try {
            return Path.of(Testsatz.class.getResource("/testsatz").toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Testdokument> liesDokumente() {
        try (Stream<Path> dateien = Files.list(ORDNER.resolve("dokumente"))) {
            return dateien.map(datei -> datei.getFileName().toString().replaceFirst("\\.txt$", ""))
                    .sorted()
                    .collect(Collectors.toMap(
                            Function.identity(),
                            name -> Testdokument.lies(name, liesDatei(pfad(name))),
                            (a, b) -> a,
                            LinkedHashMap::new));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Testfrage> liesFragen() {
        List<Map<String, Object>> eintraege = new Yaml().load(liesDatei(ORDNER.resolve("fragen.yaml")));
        return eintraege.stream()
                .map(eintrag -> new Testfrage(
                        (String) eintrag.get("frage"),
                        (String) eintrag.get("von"),
                        liste(eintrag, "antwort"),
                        liste(eintrag, "dokumente"),
                        liste(eintrag, "vorlage")))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private static List<Testgespraech> liesGespraeche() {
        List<Map<String, Object>> eintraege = new Yaml().load(liesDatei(ORDNER.resolve("gespraeche.yaml")));
        return eintraege.stream()
                .map(eintrag -> new Testgespraech(
                        (String) eintrag.get("von"),
                        ((List<Map<String, Object>>) eintrag.get("fragen"))
                                .stream()
                                        .map(frage -> new Testgespraech.Schritt(
                                                (String) frage.get("frage"),
                                                (String) frage.getOrDefault("gesucht", frage.get("frage")),
                                                "alle".equals(frage.get("bei")) ? List.of() : liste(frage, "bei"),
                                                liste(frage, "antwort"),
                                                liste(frage, "dokumente")))
                                        .toList()))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private static List<String> liste(Map<String, Object> eintrag, String angabe) {
        return List.copyOf((List<String>) eintrag.getOrDefault(angabe, List.of()));
    }

    private static String liesDatei(Path datei) {
        try {
            return Files.readString(datei);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
