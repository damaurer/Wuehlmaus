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

    /** Größer als jeder Vorrang für neue Dokumente. */
    private static final int ABSTAND_ALTBESTAND = 1000;

    public static NeuerAuftrag fuer(String art) {
        return new NeuerAuftrag(art, Map.of(), NORMALER_VORRANG, null, null);
    }

    public NeuerAuftrag mitAngaben(Map<String, String> neu) {
        return new NeuerAuftrag(art, Map.copyOf(neu), vorrang, fruehestens, einmalig);
    }

    public NeuerAuftrag mitVorrang(int neu) {
        return new NeuerAuftrag(art, angaben, neu, fruehestens, einmalig);
    }

    /** Aus dem Altbestand kommt alles erst an die Reihe, wenn für neue Dokumente nichts zu tun ist. */
    public NeuerAuftrag fuerAltbestand(boolean altbestand) {
        return altbestand ? mitVorrang(vorrang + ABSTAND_ALTBESTAND) : this;
    }

    public NeuerAuftrag fruehestensAm(Instant neu) {
        return new NeuerAuftrag(art, angaben, vorrang, neu, einmalig);
    }

    public NeuerAuftrag nurEinmal(String kennzeichen) {
        return new NeuerAuftrag(art, angaben, vorrang, fruehestens, kennzeichen);
    }
}
