package io.github.damaurer.wuehlmaus.betrieb;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;

class FehlerOhneMeldungTest {

    @Test
    void laesstAlleMeldungenAusUndBehaeltArtUndFundstelle() {
        String text = protokolliert("irgendwo");

        assertThat(text)
                .contains("IllegalStateException", "IllegalArgumentException", "ArithmeticException")
                .contains("FehlerOhneMeldungTest.java")
                .doesNotContain("geheim");
    }

    @Test
    void behaeltDieMeldungWennDerStartScheitert() {
        assertThat(protokolliert(SpringApplication.class.getName())).contains("geheim");
    }

    private static String protokolliert(String quelle) {
        Exception fehler = new IllegalStateException("geheim 1", new IllegalArgumentException("geheim 2"));
        fehler.addSuppressed(new ArithmeticException("geheim 3"));
        Logger logger = new LoggerContext().getLogger(quelle);
        FehlerOhneMeldung umwandlung = new FehlerOhneMeldung();
        umwandlung.start();
        return umwandlung.convert(new LoggingEvent("", logger, Level.ERROR, "Fehler", fehler, null));
    }
}
