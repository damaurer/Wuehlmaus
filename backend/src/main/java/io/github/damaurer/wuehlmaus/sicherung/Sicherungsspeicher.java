package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wie die Sicherungen am Ziel liegen. Je Schlüssel gibt es einen Ordner:
 *
 * <pre>
 * 3f0c…/dateien/a7/a7c1…                  Inhalt einer Datei, jeder nur einmal
 * 3f0c…/staende/20261224T023000Z.datenbank    was pg_dump geschrieben hat
 * 3f0c…/staende/20261224T023000Z.verzeichnis  welche Dateien dazugehören. Entsteht zuletzt, ohne es zählt nichts
 * </pre>
 *
 * <p>Alles ist verschlüsselt, zu sehen sind nur Zeitpunkte, Größen und Anzahl. Eine Datei bekommt ihren Namen erst,
 * wenn sie vollständig geschrieben ist.
 */
final class Sicherungsspeicher {

    /**
     * @param dateien was in der Ablage liegt, mit dem Pfad, den die gesicherte Datenbank nennt
     * @param fehlende Pfade, zu denen es keinen Inhalt mehr gab
     * @param zeilen wie viele jede Tabelle hatte, zum Prüfen nach dem Zurückspielen. Fehlt in älteren Sicherungen
     */
    record Verzeichnis(
            int fassung,
            Instant zeit,
            UUID kennung,
            List<Datei> dateien,
            List<String> fehlende,
            @Nullable Map<String, Long> zeilen) {}

    record Datei(String pfad, String sha256) {}

    /** Schreibt den Klartext. */
    @FunctionalInterface
    interface Inhalt {
        void schreibe(OutputStream ziel) throws IOException, InterruptedException;
    }

    private record Stand(String gruppe, Instant zeit) {}

    static final int FASSUNG = 1;

    private static final DateTimeFormatter ZEIT =
            DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmssX").withZone(ZoneOffset.UTC);
    private static final Pattern GRUPPE = Pattern.compile("[0-9a-f]{16}");
    private static final Pattern VERZEICHNIS = Pattern.compile("([0-9]{8}T[0-9]{6}Z)\\.verzeichnis");
    private static final Pattern ZUM_STAND = Pattern.compile("([0-9]{8}T[0-9]{6}Z)\\.(verzeichnis|datenbank)");
    private static final Pattern INHALT = Pattern.compile("[0-9a-f]{64}");
    private static final String TEIL = ".teil";
    private static final String ZWECK_INHALT = "inhalt";

    private final Path wurzel;
    private final Chiffre chiffre;
    private final JsonMapper json;
    private final Path dateien;
    private final Path staende;

    Sicherungsspeicher(Path wurzel, Chiffre chiffre, JsonMapper json) {
        this.wurzel = wurzel;
        this.chiffre = chiffre;
        this.json = json;
        this.dateien = wurzel.resolve(chiffre.gruppe()).resolve("dateien");
        this.staende = wurzel.resolve(chiffre.gruppe()).resolve("staende");
    }

    /** Genauer als eine Sekunde ist der Name eines Standes nicht. */
    static Instant alsZeit(Instant zeit) {
        return zeit.truncatedTo(ChronoUnit.SECONDS);
    }

    /** Die Namen aller schon gesicherten Inhalte. Je Ordner nur eine Abfrage, auch bei vielen Dateien. */
    Set<String> vorhandene() throws IOException {
        Set<String> namen = new HashSet<>();
        for (Path ordner : liste(dateien)) {
            for (Path datei : liste(ordner)) {
                String name = datei.getFileName().toString();
                if (INHALT.matcher(name).matches()) {
                    namen.add(name);
                }
            }
        }
        return namen;
    }

    String name(Pruefsumme inhalt) {
        return chiffre.verschleiere(inhalt.sha256());
    }

    /** @return was wirklich gelesen wurde, danach richtet sich auch der Name */
    Pruefsumme schreibeInhalt(InputStream quelle) throws IOException, InterruptedException {
        Path teil = dateien.resolve(UUID.randomUUID() + TEIL);
        try {
            Pruefsumme[] summe = new Pruefsumme[1];
            schreibe(teil, ZWECK_INHALT, ziel -> summe[0] = Pruefsumme.uebertrage(quelle, ziel));
            String name = name(summe[0]);
            benenneUm(teil, inhaltspfad(name));
            return summe[0];
        } finally {
            Files.deleteIfExists(teil);
        }
    }

    void schreibeDatenbank(Instant zeit, Inhalt inhalt) throws IOException, InterruptedException {
        schreibeZumStand(zeit, ".datenbank", inhalt);
    }

    /** Damit ist die Sicherung vollständig. */
    void schliesseAb(Verzeichnis verzeichnis) throws IOException, InterruptedException {
        schreibeZumStand(verzeichnis.zeit(), ".verzeichnis", ziel -> ziel.write(json.writeValueAsBytes(verzeichnis)));
    }

    InputStream liesDatenbank(Instant zeit) throws IOException {
        String name = ZEIT.format(zeit) + ".datenbank";
        return chiffre.entschluessele(Files.newInputStream(staende.resolve(name)), name);
    }

    Verzeichnis liesVerzeichnis(Instant zeit) throws IOException {
        String name = ZEIT.format(zeit) + ".verzeichnis";
        try (InputStream inhalt = chiffre.entschluessele(Files.newInputStream(staende.resolve(name)), name)) {
            return json.readValue(inhalt.readAllBytes(), Verzeichnis.class);
        } catch (JacksonException e) {
            throw new IOException("Das Verzeichnis einer Sicherung ist unverständlich", e);
        }
    }

    InputStream liesInhalt(Pruefsumme inhalt) throws IOException {
        return chiffre.entschluessele(Files.newInputStream(inhaltspfad(name(inhalt))), ZWECK_INHALT);
    }

    /** Alle vollständigen Sicherungen, auch die mit früheren Schlüsseln. */
    List<Instant> zeiten() throws IOException {
        return staende().stream().map(Stand::zeit).toList();
    }

    /** Wie {@link #zeiten()}, aber nur die mit diesem Schlüssel. */
    List<Instant> lesbareZeiten() throws IOException {
        return staende().stream()
                .filter(stand -> stand.gruppe().equals(chiffre.gruppe()))
                .map(Stand::zeit)
                .toList();
    }

    /**
     * Löscht Sicherungen, die nicht bleiben sollen, und was danach keine mehr braucht. Fasst nur an, was nach den
     * eigenen Namen aussieht.
     *
     * @throws IOException wenn sich ein Verzeichnis nicht lesen lässt. Von den Inhalten ist dann nichts gelöscht, denn
     *     es könnte sie brauchen
     */
    void raeumeAuf(Set<Instant> bleiben) throws IOException {
        Set<String> gruppen = new HashSet<>();
        for (Stand stand : staende()) {
            if (bleiben.contains(stand.zeit())) {
                gruppen.add(stand.gruppe());
            } else {
                Files.delete(datei(stand, ".verzeichnis"));
            }
        }
        for (Path gruppe : liste(wurzel)) {
            String name = gruppe.getFileName().toString();
            if (!GRUPPE.matcher(name).matches()) {
                continue;
            }
            if (name.equals(chiffre.gruppe()) || gruppen.contains(name)) {
                loescheUnvollstaendige(gruppe.resolve("staende"));
            } else {
                // Aus der Zeit eines früheren Schlüssels, und keine Sicherung braucht es mehr.
                loescheUnvollstaendige(gruppe.resolve("staende"));
                loescheInhalte(gruppe.resolve("dateien"), Set.of());
                loescheWennLeer(gruppe.resolve("staende"));
                loescheWennLeer(gruppe);
            }
        }
        Set<String> gebraucht = new HashSet<>();
        for (Stand stand : staende()) {
            if (stand.gruppe().equals(chiffre.gruppe())) {
                for (Datei datei : liesVerzeichnis(stand.zeit()).dateien()) {
                    gebraucht.add(chiffre.verschleiere(datei.sha256()));
                }
            }
        }
        loescheInhalte(dateien, gebraucht);
    }

    private void schreibeZumStand(Instant zeit, String art, Inhalt inhalt) throws IOException, InterruptedException {
        String name = ZEIT.format(zeit) + art;
        Path teil = staende.resolve(name + TEIL);
        try {
            schreibe(teil, name, inhalt);
            benenneUm(teil, staende.resolve(name));
        } finally {
            Files.deleteIfExists(teil);
        }
    }

    private void schreibe(Path teil, String zweck, Inhalt inhalt) throws IOException, InterruptedException {
        Files.createDirectories(teil.getParent());
        try (FileChannel kanal = FileChannel.open(
                teil, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            Chiffre.Schreiber ziel = chiffre.verschluessele(Channels.newOutputStream(kanal), zweck);
            inhalt.schreibe(ziel);
            ziel.vollende();
            kanal.force(true);
        }
    }

    private static void benenneUm(Path teil, Path ziel) throws IOException {
        Files.createDirectories(ziel.getParent());
        Files.move(teil, ziel, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        try (FileChannel ordner = FileChannel.open(ziel.getParent(), StandardOpenOption.READ)) {
            ordner.force(true); // Damit der Name einen Stromausfall übersteht.
        } catch (ClosedByInterruptException e) {
            throw e;
        } catch (IOException e) {
            // Nicht jedes Dateisystem kann das.
        }
    }

    private Path inhaltspfad(String name) {
        return dateien.resolve(name.substring(0, 2)).resolve(name);
    }

    private Path datei(Stand stand, String art) {
        return wurzel.resolve(stand.gruppe()).resolve("staende").resolve(ZEIT.format(stand.zeit()) + art);
    }

    private List<Stand> staende() throws IOException {
        List<Stand> gefunden = new ArrayList<>();
        for (Path gruppe : liste(wurzel)) {
            String name = gruppe.getFileName().toString();
            if (GRUPPE.matcher(name).matches()) {
                for (Path datei : liste(gruppe.resolve("staende"))) {
                    zeit(VERZEICHNIS, datei).ifPresent(zeit -> gefunden.add(new Stand(name, zeit)));
                }
            }
        }
        return gefunden;
    }

    private static Optional<Instant> zeit(Pattern muster, Path datei) {
        Matcher name = muster.matcher(datei.getFileName().toString());
        return name.matches() ? Optional.of(ZEIT.parse(name.group(1), Instant::from)) : Optional.empty();
    }

    /** Reste abgebrochener Sicherungen. Währenddessen läuft keine andere. */
    private static void loescheUnvollstaendige(Path staende) throws IOException {
        for (Path datei : liste(staende)) {
            String name = datei.getFileName().toString();
            String ohneTeil = name.endsWith(TEIL) ? name.substring(0, name.length() - TEIL.length()) : name;
            Matcher zumStand = ZUM_STAND.matcher(ohneTeil);
            if (zumStand.matches()
                    && (name.endsWith(TEIL)
                            || !Files.exists(datei.resolveSibling(zumStand.group(1) + ".verzeichnis")))) {
                Files.delete(datei);
            }
        }
    }

    private static void loescheInhalte(Path dateien, Set<String> ausser) throws IOException {
        for (Path eintrag : liste(dateien)) {
            if (eintrag.getFileName().toString().endsWith(TEIL)) {
                Files.delete(eintrag);
                continue;
            }
            for (Path datei : liste(eintrag)) {
                String name = datei.getFileName().toString();
                if (INHALT.matcher(name).matches() && !ausser.contains(name)) {
                    Files.delete(datei);
                }
            }
            loescheWennLeer(eintrag);
        }
        loescheWennLeer(dateien);
    }

    private static void loescheWennLeer(Path ordner) throws IOException {
        if (Files.isDirectory(ordner, LinkOption.NOFOLLOW_LINKS)
                && liste(ordner).isEmpty()) {
            Files.delete(ordner);
        }
    }

    /** Leer, wenn es den Ordner nicht gibt. */
    private static List<Path> liste(Path ordner) throws IOException {
        if (Files.isSymbolicLink(ordner)) {
            return List.of();
        }
        try (DirectoryStream<Path> inhalt = Files.newDirectoryStream(ordner)) {
            List<Path> kinder = new ArrayList<>();
            inhalt.forEach(kinder::add);
            return kinder;
        } catch (NoSuchFileException | NotDirectoryException e) {
            return List.of();
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
    }
}
