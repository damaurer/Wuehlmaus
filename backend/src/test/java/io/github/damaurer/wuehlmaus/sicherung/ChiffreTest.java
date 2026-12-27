package io.github.damaurer.wuehlmaus.sicherung;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ChiffreTest {

    private static final int ANFANG = 8 + 32;
    private static final int STUECK = 64 * 1024;

    private final Chiffre chiffre = mitSchluessel(1);

    @ParameterizedTest
    @ValueSource(ints = {0, 1, STUECK - 1, STUECK, STUECK + 1, 3 * STUECK, 200_000})
    void gibtJedeLaengeUnveraendertZurueck(int laenge) throws IOException {
        byte[] klartext = zufaellig(laenge);
        byte[] geheim = verschluessele(klartext, "a");
        assertThat(entschluessele(chiffre, geheim, "a")).isEqualTo(klartext);
        assertThat(entschluessele(mitSchluessel(1), geheim, "a")).isEqualTo(klartext);
    }

    @Test
    void ohneDenSchluesselIstNichtsLesbar() throws IOException {
        byte[] geheim = verschluessele("Steuernummer ".repeat(20).getBytes(StandardCharsets.UTF_8), "a");
        assertThat(new String(geheim, StandardCharsets.ISO_8859_1)).doesNotContain("Steuer");
        assertThatIOException().isThrownBy(() -> entschluessele(mitSchluessel(2), geheim, "a"));
        // Gleiches sieht jedes Mal anders aus.
        assertThat(verschluessele(new byte[100], "a")).isNotEqualTo(verschluessele(new byte[100], "a"));
        assertThat(chiffre.verschleiere("ab")).isNotEqualTo(mitSchluessel(2).verschleiere("ab"));
        assertThat(chiffre.gruppe()).isNotEqualTo(mitSchluessel(2).gruppe());
    }

    @Test
    void bemerktJedeVeraenderung() throws IOException {
        byte[] geheim = verschluessele(zufaellig(3 * STUECK), "a");
        for (int stelle : new int[] {0, 10, ANFANG, ANFANG + STUECK + 20, geheim.length - 1}) {
            byte[] anders = geheim.clone();
            anders[stelle] ^= 1;
            assertThatIOException().isThrownBy(() -> entschluessele(chiffre, anders, "a"));
        }
        // Abgeschnitten, auch genau zwischen zwei Stücken
        for (int laenge : new int[] {0, 20, ANFANG, ANFANG + STUECK + 16, geheim.length - 1}) {
            assertThatIOException().isThrownBy(() -> entschluessele(chiffre, Arrays.copyOf(geheim, laenge), "a"));
        }
        assertThatIOException().isThrownBy(() -> entschluessele(chiffre, geheim, "b"));
    }

    private byte[] verschluessele(byte[] klartext, String zweck) throws IOException {
        ByteArrayOutputStream ziel = new ByteArrayOutputStream();
        Chiffre.Schreiber schreiber = chiffre.verschluessele(ziel, zweck);
        schreiber.write(klartext);
        schreiber.vollende();
        return ziel.toByteArray();
    }

    private static byte[] entschluessele(Chiffre chiffre, byte[] geheim, String zweck) throws IOException {
        return chiffre.entschluessele(new ByteArrayInputStream(geheim), zweck).readAllBytes();
    }

    private static Chiffre mitSchluessel(int startwert) {
        byte[] schluessel = new byte[32];
        new Random(startwert).nextBytes(schluessel);
        return new Chiffre(new SecretKeySpec(schluessel, "Generic"));
    }

    private static byte[] zufaellig(int laenge) {
        byte[] daten = new byte[laenge];
        new Random(laenge).nextBytes(daten);
        return daten;
    }
}
