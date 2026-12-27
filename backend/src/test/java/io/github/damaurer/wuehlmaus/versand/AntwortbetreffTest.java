package io.github.damaurer.wuehlmaus.versand;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AntwortbetreffTest {

    @ParameterizedTest
    @CsvSource(nullValues = "-", textBlock = """
            Bescheid,                Re: Bescheid
            Re: Bescheid,            Re: Bescheid
            AW: Re: Antw: Bescheid,  Re: Bescheid
            RE[2]: Bescheid,         Re: Bescheid
            WG: Bescheid,            Re: Bescheid
            Rechnung: 4711,          Re: Rechnung: 4711
            Reisebuchung,            Re: Reisebuchung
            '',                      Re:
            -,                       Re:
            """)
    void hatEinenVorsatz(@Nullable String betreff, String antwort) {
        assertThat(Antwortbetreff.zu(betreff)).isEqualTo(antwort);
        assertThat(Antwortbetreff.gleicherVerlauf(betreff, antwort)).isTrue();
        assertThat(Antwortbetreff.gleicherVerlauf(betreff, "Etwas anderes")).isFalse();
    }

    @Test
    void passtInDieKarteUndTrenntKeineZeichen() {
        String lang = "x".repeat(Versandkarten.BETREFF_HOECHSTENS - 5) + "😀😀😀";
        String antwort = Antwortbetreff.zu(lang);
        assertThat(antwort).hasSizeLessThanOrEqualTo(Versandkarten.BETREFF_HOECHSTENS);
        assertThat(Character.isHighSurrogate(antwort.charAt(antwort.length() - 1)))
                .isFalse();
        assertThat(Antwortbetreff.gleicherVerlauf(lang, antwort)).isTrue();
    }
}
