package io.github.damaurer.wuehlmaus.modelle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import java.net.URI;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LlmAdresseTest {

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
}
