package io.github.damaurer.wuehlmaus.sicherung;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Datei;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Verzeichnis;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class SicherungsspeicherTest {

    private static final Instant ERSTE = Instant.parse("2026-12-01T02:30:00Z");
    private static final Instant ZWEITE = Instant.parse("2026-12-02T02:30:00Z");

    @TempDir
    private Path ziel;

    @Test
    void loeschtNurWasKeineSicherungMehrBraucht() throws Exception {
        Sicherungsspeicher speicher = speicher(1);
        Pruefsumme nurInErster = sichereInhalt(speicher, "alt");
        Pruefsumme inBeiden = sichereInhalt(speicher, "bleibt");
        sichereStand(speicher, ERSTE, nurInErster, inBeiden);
        Pruefsumme nurInZweiter = sichereInhalt(speicher, "neu");
        sichereStand(speicher, ZWEITE, inBeiden, nurInZweiter);
        Files.writeString(ziel.resolve("Fotos.txt"), "von jemand anderem");
        Files.createDirectories(ziel.resolve("Fotos/dateien"));
        assertThat(speicher.vorhandene()).hasSize(3);

        speicher.raeumeAuf(Set.of(ERSTE, ZWEITE));
        assertThat(speicher.vorhandene()).hasSize(3);

        speicher.raeumeAuf(Set.of(ZWEITE));
        assertThat(speicher.zeiten()).containsExactly(ZWEITE);
        assertThat(speicher.vorhandene())
                .containsExactlyInAnyOrder(speicher.name(inBeiden), speicher.name(nurInZweiter));
        assertThat(speicher.liesInhalt(inBeiden).readAllBytes()).asString().isEqualTo("bleibt");
        assertThat(speicher.liesDatenbank(ZWEITE).readAllBytes()).asString().isEqualTo("Datenbank " + ZWEITE);
        assertThat(dateien()).filteredOn(name -> name.endsWith(".datenbank")).hasSize(1);
        assertThat(ziel.resolve("Fotos.txt")).hasContent("von jemand anderem");
        assertThat(ziel.resolve("Fotos/dateien")).isDirectory();
    }

    @Test
    void einAbbruchLaesstNichtsHalbesZurueck() throws Exception {
        Sicherungsspeicher speicher = speicher(1);
        speicher.schreibeDatenbank(ERSTE, strom -> strom.write(1));
        // Ohne Verzeichnis zählt sie nicht und verschwindet beim nächsten Aufräumen.
        assertThat(speicher.zeiten()).isEmpty();
        assertThatIOException()
                .isThrownBy(() -> speicher.schreibeDatenbank(ZWEITE, strom -> {
                    strom.write(new byte[100_000]);
                    throw new IOException("abgebrochen");
                }));
        assertThat(dateien()).hasSize(1);
        speicher.raeumeAuf(Set.of());
        assertThat(dateien()).isEmpty();
    }

    @Test
    void nachEinemNeuenSchluesselLaufenDieAltenSicherungenAus() throws Exception {
        Sicherungsspeicher alt = speicher(1);
        sichereStand(alt, ERSTE, sichereInhalt(alt, "Inhalt"));
        Sicherungsspeicher neu = speicher(2);
        assertThat(neu.vorhandene()).isEmpty();
        sichereStand(neu, ZWEITE, sichereInhalt(neu, "Inhalt"));
        assertThat(neu.zeiten()).containsExactlyInAnyOrder(ERSTE, ZWEITE);

        neu.raeumeAuf(Set.of(ERSTE, ZWEITE));
        assertThat(alt.liesVerzeichnis(ERSTE).dateien()).hasSize(1);
        assertThat(alt.vorhandene()).hasSize(1);
        assertThatIOException().isThrownBy(() -> neu.liesVerzeichnis(ERSTE));

        neu.raeumeAuf(Set.of(ZWEITE));
        try (Stream<Path> gruppen = Files.list(ziel)) {
            assertThat(gruppen).hasSize(1);
        }
        assertThat(neu.vorhandene()).hasSize(1);
    }

    private static Pruefsumme sichereInhalt(Sicherungsspeicher speicher, String text) throws Exception {
        return speicher.schreibeInhalt(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static void sichereStand(Sicherungsspeicher speicher, Instant zeit, Pruefsumme... inhalte)
            throws Exception {
        speicher.schreibeDatenbank(zeit, strom -> strom.write(("Datenbank " + zeit).getBytes(StandardCharsets.UTF_8)));
        List<Datei> dateien = Stream.of(inhalte)
                .map(inhalt -> new Datei("Archiv/" + inhalt.sha256(), inhalt.sha256()))
                .toList();
        speicher.schliesseAb(new Verzeichnis(1, zeit, UUID.randomUUID(), dateien, List.of(), null));
    }

    private Sicherungsspeicher speicher(int schluessel) {
        byte[] bytes = new byte[32];
        bytes[0] = (byte) schluessel;
        return new Sicherungsspeicher(ziel, new Chiffre(new SecretKeySpec(bytes, "Generic")), new JsonMapper());
    }

    private List<String> dateien() throws IOException {
        try (Stream<Path> alle = Files.walk(ziel)) {
            return alle.filter(Files::isRegularFile).map(Path::toString).toList();
        }
    }
}
