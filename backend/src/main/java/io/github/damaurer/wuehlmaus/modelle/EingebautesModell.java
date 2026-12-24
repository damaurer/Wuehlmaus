package io.github.damaurer.wuehlmaus.modelle;

import java.net.Proxy;
import java.net.URI;
import java.text.Normalizer;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Das Modell im Container „Eingebautes Modell“. Es macht aus Text Vektoren, die bei ähnlicher
 * Bedeutung ähnlich sind. So hängt der Suchindex nicht davon ab, welches LLM eingestellt ist.
 *
 * <p>Der Container hängt mit dem Backend in einem eigenen Netz ohne Internet. Deshalb geht der Weg
 * dorthin nicht über den Ausgang.
 */
@Component
public class EingebautesModell {

    /** So viele Werte hat ein Vektor. Ein Modell mit einer anderen Anzahl braucht eine neue Spalte. */
    public static final int WERTE = 1024;

    /**
     * Höchstens ein Token je Zeichen, also passt das sicher in die 2.048 Token, die der Container auf
     * einmal liest (siehe deploy/compose.yaml).
     */
    static final int ZEICHEN_HOECHSTENS = 2000;

    private static final Logger LOG = LoggerFactory.getLogger(EingebautesModell.class);

    /** @param modell damit sind die Werte berechnet. Vergleichen lassen sich nur Vektoren desselben Modells. */
    public record Vektor(String modell, float[] werte) {}

    /** Für diesen Text kam kein Vektor. Ob es am Text oder am Modell liegt, sagt {@link #pruefe()}. */
    public static final class Gescheitert extends RuntimeException {

        private Gescheitert(String grund, @Nullable Throwable ursache) {
            super(grund, ursache);
        }
    }

    private final @Nullable Verbindung verbindung;

    private volatile @Nullable String name;
    private volatile boolean geprueft;

    EingebautesModell(@Value("${wuehlmaus.eingebautes-modell.adresse}") String adresse) {
        verbindung = adresse.isBlank() ? null : new Verbindung(URI.create(adresse), "eingebaut", "", Proxy.NO_PROXY);
    }

    /** Beim Entwickeln und in Tests fehlt es meistens. */
    public boolean eingestellt() {
        return verbindung != null;
    }

    /** Der Name des Modells nach der letzten Prüfung. Leer, solange es nicht bereit ist. */
    public Optional<String> name() {
        return Optional.ofNullable(name);
    }

    /** Warum sich der Suchindex gerade nicht ergänzen lässt. Antwortet sofort. */
    public Optional<String> hinweis() {
        return geprueft && name == null
                ? Optional.of(
                        "Das eingebaute Modell für die Suche nach Bedeutung ist noch nicht bereit. Nach dem ersten"
                                + " Start lädt es die Wühlmaus einmal aus dem Internet, rund 630 MB. Alles andere läuft weiter,"
                                + " und was in der Zwischenzeit dazukommt, holt sie nach.")
                : Optional.empty();
    }

    /** Fragt das Modell und wartet auf die Antwort. Bereit ist es erst, wenn es wirklich rechnet. */
    public boolean pruefe() {
        if (verbindung == null) {
            return false;
        }
        String neu = null;
        try {
            List<String> modelle = verbindung.modelle();
            if (modelle.size() == 1) {
                rechne("Probe", verbindung::vektor);
                neu = modelle.getFirst();
            }
        } catch (RuntimeException e) {
            LOG.debug("Das eingebaute Modell antwortet nicht", e);
        }
        if (neu == null && Thread.currentThread().isInterrupted()) {
            return false; // Sagt nichts über das Modell. Es bleibt bei dem, was bekannt ist.
        }
        if (neu == null && (name != null || !geprueft)) {
            LOG.warn("Das eingebaute Modell ist nicht bereit");
        } else if (neu != null && !neu.equals(name)) {
            LOG.info("Das eingebaute Modell {} ist bereit", neu);
        }
        name = neu;
        geprueft = true;
        return neu != null;
    }

    /** Wartet auf die Antwort. Von sehr langem Text zählt nur der Anfang. */
    public Vektor berechne(String text) {
        String bekannt = name;
        if (bekannt == null) {
            throw new Gescheitert("Das eingebaute Modell ist nicht bereit", null);
        }
        return new Vektor(bekannt, rechne(text, verbindung::vektor));
    }

    /** Für eine Frage, auf deren Antwort jemand wartet. Leer, wenn das Modell nicht in wenigen Sekunden rechnet. */
    public Optional<Vektor> berechneFrage(String frage) {
        String bekannt = name;
        if (bekannt == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(new Vektor(bekannt, rechne(frage, verbindung::vektorSchnell)));
        } catch (Gescheitert e) {
            LOG.warn("Das eingebaute Modell hat eine Frage nicht rechtzeitig verarbeitet", e);
            return Optional.empty();
        }
    }

    private static float[] rechne(String text, Function<String, float[]> modell) {
        float[] werte;
        try {
            werte = modell.apply(kuerze(text));
        } catch (RuntimeException e) {
            throw new Gescheitert("Das eingebaute Modell hat keinen Vektor geliefert", e);
        }
        if (werte.length != WERTE) {
            throw new Gescheitert("Das eingebaute Modell liefert " + werte.length + " Werte", null);
        }
        return werte;
    }

    /** Das Modell formt Zeichen zuerst selbst so um, und aus einem können dabei viele werden. */
    private static String kuerze(String text) {
        String umgeformt = Normalizer.normalize(text, Normalizer.Form.NFKC);
        if (umgeformt.length() <= ZEICHEN_HOECHSTENS) {
            return umgeformt;
        }
        int ende = ZEICHEN_HOECHSTENS;
        return umgeformt.substring(0, Character.isHighSurrogate(umgeformt.charAt(ende - 1)) ? ende - 1 : ende);
    }
}
