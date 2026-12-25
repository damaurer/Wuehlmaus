package io.github.damaurer.wuehlmaus.personen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class AnmeldebremseTest {

    private Instant jetzt = Instant.parse("2026-01-01T12:00:00Z");
    private final Anmeldebremse bremse = new Anmeldebremse(() -> jetzt);

    @Test
    void laesstNachFuenfVersuchenWarten() {
        versuche(5);
        assertThat(abgelehnt("erika")).contains("30 Sekunden");

        jetzt = jetzt.plusSeconds(30);
        versuche(1);
        assertThat(abgelehnt("erika")).contains("60 Sekunden");
    }

    @Test
    void wartetHoechstensFuenfMinuten() {
        for (int i = 0; i < 100; i++) {
            versuche(1);
            jetzt = jetzt.plus(Duration.ofMinutes(5));
        }
    }

    @Test
    void bremstNurDasBetroffeneKonto() {
        versuche(5);
        assertThatCode(() -> bremse.versuch("max")).doesNotThrowAnyException();
    }

    @Test
    void vergisstNachErfolgUndNachEinerStunde() {
        versuche(4);
        bremse.erfolg("erika");
        versuche(5);

        jetzt = jetzt.plus(Duration.ofMinutes(61));
        versuche(5);
        assertThat(abgelehnt("erika")).contains("30 Sekunden");
    }

    private void versuche(int anzahl) {
        for (int i = 0; i < anzahl; i++) {
            bremse.versuch("erika");
        }
    }

    private String abgelehnt(String konto) {
        return Deutsch.von(catchThrowableOfType(Abgelehnt.class, () -> bremse.versuch(konto))
                .text());
    }

    /** Wer die Uhr zuerst liest, muss nicht zuerst gezählt werden. */
    @Test
    void gleichzeitigeVersucheBremsenSichNichtVorDemFuenften() throws InterruptedException {
        var echte = new Anmeldebremse(InstantSource.system());
        try (var arbeiter = Executors.newFixedThreadPool(4)) {
            for (int runde = 0; runde < 5_000; runde++) {
                String konto = "konto-" + runde;
                List<Callable<Boolean>> versuche = Collections.nCopies(4, () -> {
                    echte.versuch(konto);
                    return true;
                });
                assertThat(arbeiter.invokeAll(versuche)).allMatch(einer -> einer.state() == Future.State.SUCCESS);
                echte.erfolg(konto);
            }
        }
    }
}
