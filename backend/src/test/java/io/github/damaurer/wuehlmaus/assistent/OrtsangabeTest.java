package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Welchen Ordner jemand meint. Im Zweifel keinen, dann fragt die App nach. */
class OrtsangabeTest {

    private static final UUID ERIKA = UUID.randomUUID();
    private static final UUID MAX = UUID.randomUUID();
    private static final UUID HANS = UUID.randomUUID();

    /** Hans gibt es zweimal. */
    private static final Map<UUID, String> PERSONEN =
            Map.of(ERIKA, "Erika Muster", MAX, "Max", HANS, "Hans Muster", UUID.randomUUID(), "Hans Beispiel");

    private static final List<String> KATEGORIEN = List.of("Steuern", "Bank", "Auto & Mobilität", "Energie");

    @Test
    void verstehtOrdnerWieMenschenSieNennen() {
        assertThat(aus("Steuern")).isEqualTo(new Ortsangabe(false, null, "Steuern", null));
        assertThat(aus("dem Ordner „steuern“ 2024")).isEqualTo(new Ortsangabe(false, null, "Steuern", 2024));
        assertThat(aus("Erika Muster / Bank / 2023")).isEqualTo(new Ortsangabe(false, ERIKA, "Bank", 2023));
        assertThat(aus("Erikas Bank")).isEqualTo(new Ortsangabe(false, ERIKA, "Bank", null));
        assertThat(aus("Max' Steuern")).isEqualTo(new Ortsangabe(false, MAX, "Steuern", null));
        assertThat(aus("Energie von Max")).isEqualTo(new Ortsangabe(false, MAX, "Energie", null));
        assertThat(aus("mir")).isEqualTo(new Ortsangabe(false, ERIKA, null, null));
        assertThat(aus("meinen Steuern")).isEqualTo(new Ortsangabe(false, ERIKA, "Steuern", null));
        assertThat(aus("Gemeinsam / Auto & Mobilität")).isEqualTo(new Ortsangabe(true, null, "Auto & Mobilität", null));
        assertThat(aus("Strom"))
                .as("umschreibt eine Kategorie")
                .isEqualTo(new Ortsangabe(false, null, "Energie", null));
        assertThat(aus("Hans Muster")).isEqualTo(new Ortsangabe(false, HANS, null, null));
    }

    @Test
    void raetNicht() {
        for (String text : List.of(
                "",
                "dem Ordner",
                "Hans",
                "Atlantis",
                "Steuern Atlantis",
                "Steuern und Bank",
                "Max und Erika",
                "Max gemeinsam",
                "2023 2024",
                "Geld",
                "../../etc")) {
            assertThat(aus(text)).as(text).isNull();
        }
    }

    private static @Nullable Ortsangabe aus(String text) {
        return Ortsangabe.aus(text, ERIKA, PERSONEN, KATEGORIEN, wort -> switch (wort) {
            case "strom" -> List.of("Energie");
            case "geld" -> List.of("Bank", "Steuern");
            default -> List.of();
        });
    }
}
