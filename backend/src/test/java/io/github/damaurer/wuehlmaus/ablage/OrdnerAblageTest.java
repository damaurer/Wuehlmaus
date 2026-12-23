package io.github.damaurer.wuehlmaus.ablage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Der Testsatz gegen einen lokalen Ordner, dazu was nur Ablagen in einem Ordner betrifft. */
class OrdnerAblageTest extends AblageTestsatz {

    @TempDir
    protected Path wurzel;

    @Override
    protected Ablage leereAblage() throws IOException {
        UUID kennung = UUID.randomUUID();
        OrdnerAblage.schreibeKennzeichen(wurzel, kennung);
        return new OrdnerAblage(wurzel, kennung);
    }

    @Test
    void ohneKennzeichenGiltSieAlsNichtErreichbarStattAlsLeer() throws IOException {
        Ablagepfad datei = new Ablagepfad("a.txt");
        schreibe(datei, "a");
        Files.delete(wurzel.resolve(OrdnerAblage.KENNZEICHEN));

        assertThatThrownBy(() -> ablage.listeAuf(Ablagepfad.WURZEL)).isInstanceOf(AblageNichtErreichbar.class);
        assertThatThrownBy(() -> ablage.lies(datei)).isInstanceOf(AblageNichtErreichbar.class);
        assertThatThrownBy(() -> schreibe(new Ablagepfad("b.txt"), "b")).isInstanceOf(AblageNichtErreichbar.class);
        assertThatThrownBy(() -> ablage.verschiebe(datei, new Ablagepfad("b.txt")))
                .isInstanceOf(AblageNichtErreichbar.class);
        assertThat(wurzel).isDirectoryNotContaining("glob:**b.txt");
    }

    @Test
    void folgtKeinenVerknuepfungen(@TempDir Path ausserhalb) throws IOException {
        Files.writeString(ausserhalb.resolve("fremd.txt"), "fremd");
        Files.createSymbolicLink(wurzel.resolve("ordner"), ausserhalb);
        Files.createSymbolicLink(wurzel.resolve("datei.txt"), ausserhalb.resolve("fremd.txt"));

        assertThat(inhalt(Ablagepfad.WURZEL)).isEmpty();
        for (String pfad : Set.of("ordner/fremd.txt", "datei.txt")) {
            assertThatThrownBy(() -> ablage.lies(new Ablagepfad(pfad))).isInstanceOf(FileSystemException.class);
        }
        assertThatThrownBy(() -> schreibe(new Ablagepfad("ordner/neu.txt"), "neu"))
                .isInstanceOf(FileSystemException.class);
        assertThat(ausserhalb.resolve("neu.txt")).doesNotExist();
    }

    @Test
    void einAbgebrochenesVerschiebenLaesstSichWiederholen() throws IOException {
        schreibe(new Ablagepfad("alt.txt"), "Inhalt");
        // So sieht es aus, wenn der neue Name schon da ist und der alte noch nicht weg.
        Files.createLink(wurzel.resolve("neu.txt"), wurzel.resolve("alt.txt"));
        Files.createDirectory(wurzel.resolve("ordner"));
        ablage.verschiebe(new Ablagepfad("alt.txt"), new Ablagepfad("neu.txt"));
        assertThat(pfade(Ablagepfad.WURZEL))
                .containsExactlyInAnyOrder(new Ablagepfad("neu.txt"), new Ablagepfad("ordner"));

        Files.createLink(wurzel.resolve("ordner/neu.txt"), wurzel.resolve("neu.txt"));
        ablage.verschiebe(new Ablagepfad("neu.txt"), new Ablagepfad("ordner/neu.txt"));
        assertThat(pfade(Ablagepfad.WURZEL)).containsExactly(new Ablagepfad("ordner"));
        assertThat(lies(new Ablagepfad("ordner/neu.txt"))).isEqualTo("Inhalt");
    }

    @Test
    void raeumtNurAufgegebeneTeileWeg() throws IOException {
        Path alt = Files.writeString(wurzel.resolve(".wuehlmaus-alt.teil"), "halb");
        Path neu = Files.writeString(wurzel.resolve(".wuehlmaus-neu.teil"), "halb");
        Files.setLastModifiedTime(alt, FileTime.from(Instant.now().minus(Duration.ofDays(2))));

        schreibe(new Ablagepfad("a.txt"), "a");

        assertThat(alt).doesNotExist();
        assertThat(neu).exists();
        assertThat(pfade(Ablagepfad.WURZEL)).containsExactly(new Ablagepfad("a.txt"));
    }

    @Test
    void hinterlaesstKeineEigenenDateien() throws IOException {
        schreibe(new Ablagepfad("a.txt"), "a");
        ablage.verschiebe(new Ablagepfad("a.txt"), new Ablagepfad("b.txt"));

        try (Stream<Path> alles = Files.list(wurzel)) {
            assertThat(alles.map(pfad -> pfad.getFileName().toString()))
                    .containsExactlyInAnyOrder(OrdnerAblage.KENNZEICHEN, "b.txt");
        }
    }

    @Test
    void meldetWoSichEtwasAendert() throws Exception {
        schreibe(new Ablagepfad("Steuer/a.txt"), "a");
        Set<Ablagepfad> gemeldet = ConcurrentHashMap.newKeySet();

        try (Closeable beobachtung = ablage.beobachte(gemeldet::add).orElseThrow()) {
            // Bis alles angemeldet ist, dürfen Meldungen fehlen. Deshalb ändert sich hier laufend etwas.
            warteAufMeldung(gemeldet, new Ablagepfad("Steuer"));
            warteAufMeldung(gemeldet, new Ablagepfad("Steuer/neuer Ordner"));
        }
    }

    private void warteAufMeldung(Set<Ablagepfad> gemeldet, Ablagepfad ordner) throws Exception {
        Instant ende = Instant.now().plusSeconds(20);
        for (int i = 0; !gemeldet.contains(ordner); i++) {
            assertThat(Instant.now()).as("Meldung zu " + ordner).isBefore(ende);
            schreibe(ordner.mit("datei-" + i), "x");
            Thread.sleep(100);
        }
    }
}
