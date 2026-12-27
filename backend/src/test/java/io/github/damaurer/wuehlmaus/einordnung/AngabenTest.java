package io.github.damaurer.wuehlmaus.einordnung;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AngabenTest {

    @Test
    void umDasJsonHerumDarfEtwasStehen() {
        Angaben angaben = Angaben.lies("Gerne!\n```json\n{\"kategorie\": \"Woh\\nnen\", \"jahr\": 2025}\n```")
                .orElseThrow();
        assertThat(angaben.kategorie()).isEqualTo("Woh nen");
        assertThat(angaben.jahr()).isEqualTo("2025");
        assertThat(angaben.absender()).isEmpty();
        assertThat(angaben.sicher()).isFalse();
    }

    @Test
    void anderesIstKeineAntwort() {
        assertThat(Angaben.lies("Das weiß ich nicht.")).isEmpty();
        assertThat(Angaben.lies("{\"kategorie\": ")).isEmpty();
        assertThat(Angaben.lies("{kategorie}")).isEmpty();
    }
}
