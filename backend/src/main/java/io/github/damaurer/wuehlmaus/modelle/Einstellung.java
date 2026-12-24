package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.api.Text;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Das eingestellte LLM, so wie es in der Tabelle {@code einstellung} steht.
 *
 * @param zugang Id des Schlüssels in {@code Zugaenge}
 * @param ausserhalbBestaetigt der Verwalter weiß, dass Textstellen das Heimnetz verlassen
 */
record Einstellung(
        URI adresse,
        String modell,
        @Nullable UUID zugang,
        boolean ausserhalbBestaetigt,
        @Nullable Test test) {

    /**
     * Der letzte vollständige Verbindungstest.
     *
     * @param zusatzangaben der Server nimmt Angaben an, die nicht alle kennen, siehe {@link Verbindung}
     * @param textlaenge nutzbare Länge in Token, 0 wenn nicht messbar
     */
    record Test(Instant am, boolean zusatzangaben, int textlaenge, List<Schritt> schritte) {

        boolean bestanden() {
            return schritte.stream().anyMatch(s -> s.art() == Art.ANTWORT && s.ergebnis() != Ergebnis.FEHLT);
        }
    }

    record Schritt(Art art, Ergebnis ergebnis, Text text) {}

    enum Art {
        ANTWORT,
        FORMAT,
        FUNKTIONEN,
        TEXTLAENGE
    }

    enum Ergebnis {
        GUT,
        EINGESCHRAENKT,
        FEHLT
    }

    boolean gleichesLlm(Einstellung andere) {
        return mitTest(null).equals(andere.mitTest(null));
    }

    Einstellung mitTest(@Nullable Test neu) {
        return new Einstellung(adresse, modell, zugang, ausserhalbBestaetigt, neu);
    }
}
