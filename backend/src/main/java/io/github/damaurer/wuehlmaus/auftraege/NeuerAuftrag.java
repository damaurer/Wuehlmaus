package io.github.damaurer.wuehlmaus.auftraege;

import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Was {@link Auftraege#stelleEin} braucht. Ohne weitere Angaben startet der Auftrag, sobald er an der
 * Reihe ist.
 *
 * @param angaben am besten nur Kennungen, die Inhalte liest der Auftrag selbst
 * @param vorrang kleinere Zahlen kommen zuerst
 * @param fruehestens vorher startet der Auftrag nicht
 * @param einmalig Kennzeichen gegen doppelte Ausführung, etwa Art und Prüfsumme einer Datei
 */
public record NeuerAuftrag(
        String art,
        Map<String, String> angaben,
        int vorrang,
        @Nullable Instant fruehestens,
        @Nullable String einmalig) {

    public static final int NORMALER_VORRANG = 100;

    public static NeuerAuftrag fuer(String art) {
        return new NeuerAuftrag(art, Map.of(), NORMALER_VORRANG, null, null);
    }

    public NeuerAuftrag mitAngaben(Map<String, String> neu) {
        return new NeuerAuftrag(art, Map.copyOf(neu), vorrang, fruehestens, einmalig);
    }

    public NeuerAuftrag mitVorrang(int neu) {
        return new NeuerAuftrag(art, angaben, neu, fruehestens, einmalig);
    }

    public NeuerAuftrag fruehestensAm(Instant neu) {
        return new NeuerAuftrag(art, angaben, vorrang, neu, einmalig);
    }

    public NeuerAuftrag nurEinmal(String kennzeichen) {
        return new NeuerAuftrag(art, angaben, vorrang, fruehestens, kennzeichen);
    }
}
