package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.texte.Lesung.Gewinnung;
import org.junit.jupiter.api.Test;

class TextsammlerTest {

    @Test
    void raeumtAufWasDieSucheStoert() {
        assertThat(Textsammler.raeumeAuf("Mu\u0308ller")).isEqualTo("Müller");
        assertThat(Textsammler.raeumeAuf("Versiche\u00ad\nrungs\u00adschein")).isEqualTo("Versicherungsschein");
        assertThat(Textsammler.raeumeAuf("1.234,56\u00a0€")).isEqualTo("1.234,56 €");
        assertThat(Textsammler.raeumeAuf("a\u0000b\r\nc \n\n\n\nd\te")).isEqualTo("ab\nc\n\nd\te");
    }

    @Test
    void behaeltBisZurGrenzeAllesUndMerktSichDassEtwasFehlt() {
        Textsammler sammler = new Textsammler();
        String halb = "x".repeat(Textsammler.ZEICHEN_HOECHSTENS / 2 + 1);
        sammler.nimm(halb, Gewinnung.STRUKTUR);
        assertThat(sammler.unvollstaendig()).isFalse();

        assertThatThrownBy(() -> sammler.nimm(halb, Gewinnung.STRUKTUR)).isInstanceOf(Textsammler.GrenzeErreicht.class);

        assertThat(sammler.unvollstaendig()).isTrue();
        assertThat(sammler.seiten()).hasSize(2);
        assertThat(sammler.seiten().get(1).text()).hasSize(Textsammler.ZEICHEN_HOECHSTENS / 2 - 1);
    }
}
