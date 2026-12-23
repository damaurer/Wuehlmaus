package io.github.damaurer.wuehlmaus.modelle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.modelle.Heimnetz.Lage;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class HeimnetzTest {

    @ParameterizedTest
    @CsvSource({
        "192.168.178.20, HEIMNETZ",
        "10.1.2.3, HEIMNETZ",
        "172.31.0.1, HEIMNETZ",
        "127.0.0.1, HEIMNETZ",
        "[fd00::1], HEIMNETZ",
        "[::ffff:192.168.1.5], HEIMNETZ",
        "172.32.0.1, AUSSERHALB",
        "8.8.8.8, AUSSERHALB",
        "0.0.0.0, AUSSERHALB",
        "[2001:db8::1], AUSSERHALB",
        "[::ffff:8.8.8.8], AUSSERHALB",
        "gibt-es-nicht.invalid, UNBEKANNT"
    })
    void erkenntPrivateAdressen(String rechner, Lage lage) {
        assertThat(Heimnetz.lage(URI.create("http://" + rechner + ":11434/v1"))).isEqualTo(lage);
    }

    @ParameterizedTest
    @CsvSource({
        "192.168.178.20:11434, http://192.168.178.20:11434/v1",
        "' http://LLM-PC:8080/ ', http://llm-pc:8080/v1",
        "http://10.0.0.5:8080/v1/, http://10.0.0.5:8080/v1",
        "http://10.0.0.5:8080/v1/chat/completions, http://10.0.0.5:8080/v1",
        "https://llm.example/api/openai, https://llm.example/api/openai",
        "http://[fd00::1]:8080, http://[fd00::1]:8080/v1"
    })
    void ergaenztAdressen(String eingabe, String adresse) {
        assertThat(LlmEinstellungen.bereinige(eingabe)).isEqualTo(URI.create(adresse));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", "ftp://10.0.0.5", "http://", "http://ich:geheim@10.0.0.5", "http://10.0.0.5/?a=b", "a b"})
    void lehntUnbrauchbaresAb(String eingabe) {
        assertThatThrownBy(() -> LlmEinstellungen.bereinige(eingabe)).isInstanceOf(Abgelehnt.class);
    }

    @Test
    void ohneBestaetigungGehtNichtsNachAussen() {
        Verbindung verbindung = new Verbindung(URI.create("http://192.0.2.1:9/v1"), "probe", "", false);

        assertThatThrownBy(verbindung::modelle)
                .satisfies(fehler -> assertThat(Stoerung.text((Throwable) fehler, verbindung.adresse()))
                        .contains("aus dem Heimnetz hinaus"));
    }
}
