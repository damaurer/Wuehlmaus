package io.github.damaurer.wuehlmaus.einordnung;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HaushaltTest {

    private static final Person JONAS = new Person(UUID.randomUUID(), "Jonas Beispiel");
    private static final Person MIRA = new Person(UUID.randomUUID(), "Mira Beispiel");
    private static final Haushalt HAUSHALT = new Haushalt(List.of(JONAS, MIRA));

    @Test
    void amNachnamenAlleinIstNiemandZuErkennen() {
        assertThat(HAUSHALT.genannte("Familie Beispiel")).isEmpty();
        assertThat(HAUSHALT.genannte("Herrn Jonas Beispiel")).containsExactly(JONAS);
        assertThat(HAUSHALT.genannte("MIRAS Fahrrad")).containsExactly(MIRA);
        assertThat(HAUSHALT.genannte("Miramar, Admiral")).isEmpty();
    }

    @Test
    void einVerleserStoertNicht() {
        assertThat(HAUSHALT.genannte("Herrn Jcnas Beispiel")).containsExactly(JONAS);
        // Bei kurzen Namen wäre das zu oft ein anderes Wort.
        assertThat(HAUSHALT.genannte("Frau Mara Beispiel")).isEmpty();
    }

    @Test
    void gleicheNamenLassenSichNichtUnterscheiden() {
        Haushalt zwei = new Haushalt(List.of(JONAS, new Person(UUID.randomUUID(), "Jonas Beispiel")));
        assertThat(zwei.person("Jonas Beispiel")).isEmpty();
        assertThat(zwei.genannte("Jonas Beispiel")).isEmpty();
        assertThat(HAUSHALT.person(" jonas beispiel ")).contains(JONAS);
        assertThat(HAUSHALT.person("Max")).isEmpty();
    }

    @Test
    void eineGemeinsameAnschriftGiltAllen() {
        assertThat(HAUSHALT.gemeinsamGenannt("An\nJonas und Mira Beispiel\nAhornweg 7"))
                .isTrue();
        assertThat(HAUSHALT.gemeinsamGenannt("Herrn Jonas Beispiel\nFrau Mira Beispiel\nAhornweg 7"))
                .isTrue();
        assertThat(HAUSHALT.gemeinsamGenannt("Mieter sind Jonas Beispiel und\nMira Beispiel, wohnhaft im Ahornweg 7"))
                .isTrue();
        assertThat(HAUSHALT.gemeinsamGenannt("Herrn Jonas Beispiel\nAhornweg 7\nWir haben den Vertrag von Mira Beispiel"
                        + " zu Ihrer Person geprüft und schicken ihn zurück."))
                .isFalse();
    }
}
