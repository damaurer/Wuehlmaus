package io.github.damaurer.wuehlmaus.sicherung;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.sicherung.Sicherungsziel.Zustand;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class SicherungszielTest {

    private static final Duration GEDULD = Duration.ofSeconds(10);
    private static final Optional<UUID> KENNUNG = Optional.of(UUID.randomUUID());

    @TempDir
    private Path ordner;

    @Test
    void erkenntObEsDasRichtigeIst() throws Exception {
        assertThat(new Sicherungsziel("", ordner).pruefe(KENNUNG, GEDULD).zustand())
                .isEqualTo(Zustand.KEINES);
        Path wurzel = ordner.resolve("ziel");
        Sicherungsziel ziel = new Sicherungsziel(wurzel.toString(), ordner);
        assertThat(zustand(ziel, KENNUNG)).isEqualTo(Zustand.NICHT_DA);

        Files.createDirectory(wurzel);
        assertThat(zustand(ziel, Optional.empty())).isEqualTo(Zustand.NEU);
        // Eine nicht eingehängte Freigabe sieht genauso aus.
        assertThat(zustand(ziel, KENNUNG)).isEqualTo(Zustand.KENNZEICHEN_FEHLT);
        assertThat(ziel.richteEin(KENNUNG.get(), GEDULD).zustand()).isEqualTo(Zustand.BEREIT);
        assertThat(zustand(ziel, KENNUNG)).isEqualTo(Zustand.BEREIT);

        UUID andere = UUID.randomUUID();
        assertThat(zustand(ziel, Optional.empty())).isEqualTo(Zustand.FREMD);
        assertThat(ziel.richteEin(andere, GEDULD).zustand()).isEqualTo(Zustand.FREMD);
        assertThat(zustand(ziel, KENNUNG)).isEqualTo(Zustand.BEREIT);

        Files.createFile(wurzel.resolve(".wuehlmaus-ablage"));
        assertThat(zustand(ziel, KENNUNG)).isEqualTo(Zustand.IST_DIE_ABLAGE);
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void einZielOhneAntwortHaeltNichtsAuf() throws Exception {
        // Wer aus einer leeren Pipe liest, wartet, bis jemand hineinschreibt.
        Path kennzeichen = ordner.resolve(Sicherungsziel.KENNZEICHEN);
        assertThat(new ProcessBuilder("mkfifo", kennzeichen.toString()).start().waitFor())
                .isZero();
        Sicherungsziel ziel = new Sicherungsziel(ordner.toString(), ordner);
        assertThat(ziel.pruefe(KENNUNG, Duration.ofMillis(200)).zustand()).isEqualTo(Zustand.ANTWORTET_NICHT);
        // Solange noch jemand wartet, kommt kein zweiter dazu.
        assertThat(ziel.pruefe(KENNUNG, Duration.ofDays(1)).zustand()).isEqualTo(Zustand.ANTWORTET_NICHT);
        Files.writeString(kennzeichen, KENNUNG.get().toString());
    }

    private static Zustand zustand(Sicherungsziel ziel, Optional<UUID> kennung) {
        return ziel.pruefe(kennung, GEDULD).zustand();
    }
}
