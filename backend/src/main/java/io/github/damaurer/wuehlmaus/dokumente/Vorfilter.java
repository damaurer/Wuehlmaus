package io.github.damaurer.wuehlmaus.dokumente;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;

/**
 * Um welche Dokumente es in einer Liste geht. Was die Person nicht sehen darf, gehört nie dazu.
 *
 * @param besitzer nur Dokumente dieser Person samt den gemeinsamen, {@code null} für alle
 * @param verantwortlich nur Dokumente, um die sich die Person selbst kümmert, siehe {@link Verantwortliche}
 */
public record Vorfilter(@Nullable UUID besitzer, boolean verantwortlich) {

    public static final Vorfilter ALLE = new Vorfilter(null, false);

    /** Für alles, was Hinweis oder Erinnerung ist. */
    public static final Vorfilter FUER_MICH = new Vorfilter(null, true);

    /** Für Abfragen mit {@code dokument d}. Die Parameter setzt {@link #setze}. */
    static final String BEDINGUNG = Dokumente.SICHTBAR + " and " + Dokumente.GEHOERT + " and (not :verantwortlich or "
            + Verantwortliche.VERANTWORTLICH + ")";

    /** @param besitzer {@code null} für alle */
    public static Vorfilter von(@Nullable UUID besitzer) {
        return new Vorfilter(besitzer, false);
    }

    /**
     * Für Listen, die mit den eigenen Dokumenten beginnen und auch zeigen können, worum sich die Person kümmert. {@code
     * alle} geht vor {@code verantwortlich} und das vor {@code besitzer}.
     */
    public static Vorfilter von(UUID ich, boolean alle, boolean verantwortlich, @Nullable UUID besitzer) {
        return alle ? ALLE : verantwortlich ? FUER_MICH : von(besitzer == null ? ich : besitzer);
    }

    /** Ohne Angabe das, worum sich die Person kümmert. {@code alle} geht vor {@code besitzer}. */
    static Vorfilter fuerHinweise(boolean alle, @Nullable UUID besitzer) {
        return alle ? ALLE : besitzer == null ? FUER_MICH : von(besitzer);
    }

    StatementSpec setze(StatementSpec abfrage, UUID ich) {
        return abfrage.param("ich", ich).param("besitzer", besitzer).param("verantwortlich", verantwortlich);
    }
}
