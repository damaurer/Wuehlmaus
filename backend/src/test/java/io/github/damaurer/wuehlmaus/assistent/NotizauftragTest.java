package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class NotizauftragTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    Merke dir: Der Fahrzeugbrief liegt im Tresor.             | Der Fahrzeugbrief liegt im Tresor.
                    merk dir bitte: der Code ist 4711!                        | Der Code ist 4711!
                    Hallo, bitte merke dir, dass der Brief im Tresor liegt    | Der Brief im Tresor liegt
                    Kannst du dir merken, dass Max Nüsse nicht verträgt?      | Max Nüsse nicht verträgt?
                    Merke dir der Fahrzeugbrief liegt im Tresor               | Der Fahrzeugbrief liegt im Tresor
                    Merke dir der Termin: 5. Mai                              | Der Termin: 5. Mai
                    Notiere Zählerstand Strom 48211                           | Zählerstand Strom 48211
                    Notiz: Schornsteinfeger im März                           | Schornsteinfeger im März
                    Mach mir eine Notiz: Schornsteinfeger im März             | Schornsteinfeger im März
                    Schreib auf: Milch                                        | Milch
                    Merke dir für den Urlaub: Pässe verlängern                | Für den Urlaub: Pässe verlängern
                    """)
    void derTextIstWasDiePersonGeschriebenHat(String nachricht, String text) {
        assertThat(Notizauftrag.aus(nachricht).samtFuer()).isEqualTo(text);
    }

    @Test
    void absaetzeBleibenUndFuerWenSieIstStehtDavor() {
        assertThat(Notizauftrag.aus("Merke dir für uns:\nSchlüssel\n- Keller\n- Garage"))
                .isEqualTo(new Notizauftrag("uns", "Schlüssel\n- Keller\n- Garage"));
        assertThat(Notizauftrag.aus("Merke dir für Max, dass er Nüsse nicht verträgt"))
                .isEqualTo(new Notizauftrag("Max", "Er Nüsse nicht verträgt"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Merke dir das", "Merk dir was.", "Notiere", "Notiz:", "Kannst du dir das merken?"})
    void ohneTextFragtDieAppNach(String nachricht) {
        Notizauftrag auftrag = Notizauftrag.aus(nachricht);
        assertThat(auftrag).isNotNull();
        assertThat(auftrag.text()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Was hast du dir gemerkt?",
                "Notiz 12",
                "Welche Notizen gibt es?",
                "Was steht in der Notiz zum Fahrzeugbrief?",
                "Wie merke ich mir das?",
                "Wo liegt der Fahrzeugbrief?"
            })
    void allesAndereIstKeinAuftrag(String nachricht) {
        assertThat(Notizauftrag.aus(nachricht)).isNull();
    }
}
