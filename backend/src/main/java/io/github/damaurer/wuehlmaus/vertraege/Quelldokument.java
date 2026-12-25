package io.github.damaurer.wuehlmaus.vertraege;

import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Feld;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Ein Dokument, das zu einem Vertrag gehören könnte.
 *
 * @param art zum Beispiel Rechnung, fehlt, solange keine feststeht
 * @param hand was jemand dazu gesagt hat
 */
record Quelldokument(
        UUID id,
        String titel,
        @Nullable String art,
        @Nullable UUID absender,
        @Nullable LocalDate datum,
        Stand hand,
        List<Stelle> stellen) {

    enum Zuordnung {
        /** Die App entscheidet */
        AUTOMATISCH,
        /** Ein Vertrag für sich */
        EIGENER,
        /** Gehört zu keinem Vertrag */
        KEINER,
        /** Gehört zum Vertrag eines anderen Dokuments */
        MIT
    }

    /**
     * Steht so auch im Protokoll.
     *
     * @param mit nur bei {@link Zuordnung#MIT}. Fehlt auch dort, wenn es das Dokument nicht mehr gibt
     * @param am Tag, an dem jemand die Angaben gemacht hat
     * @param alsFrist der Kündigungstag soll unter den Fristen stehen
     */
    record Stand(
            Zuordnung zuordnung,
            @Nullable UUID mit,
            @Nullable Handangaben angaben,
            @Nullable LocalDate am,
            boolean alsFrist) {

        static final Stand LEER = new Stand(Zuordnung.AUTOMATISCH, null, null, null, false);
    }

    /**
     * @param ungeprueft von einem Bild abgelesen
     * @param anfang Stelle im Text der Seite, bis {@code ende}
     */
    record Stelle(Vertragsangabe angabe, boolean ungeprueft, int seite, int anfang, int ende) {}

    private static final String VERTRAG = "Vertrag";

    /** Hier steht oft auch etwas Regelmäßiges, aber kein Vertrag, den man kündigen könnte. */
    private static final Set<String> NIE =
            Set.of("Bescheid", "Lohnabrechnung", "Kontoauszug", "Bescheinigung", "Quittung");

    Optional<Stelle> stelle(Feld feld) {
        return stellen.stream().filter(stelle -> stelle.angabe().feld() == feld).findFirst();
    }

    @Nullable
    String nummer() {
        return stelle(Feld.NUMMER).map(stelle -> stelle.angabe().wert()).orElse(null);
    }

    /** Samt Absender, denn dieselbe Kundennummer vergeben viele. */
    @Nullable
    String kunde() {
        return absender == null
                ? null
                : stelle(Feld.KUNDE)
                        .map(stelle -> absender + " " + stelle.angabe().wert())
                        .orElse(null);
    }

    boolean istVertragsdokument() {
        return VERTRAG.equals(art);
    }

    /** Ob dieses Dokument allein schon zeigt, dass es einen Vertrag gibt. */
    boolean begruendetVertrag() {
        boolean regelmaessig = stelle(Feld.KOSTEN).isPresent();
        return switch (hand.zuordnung()) {
            case EIGENER -> true;
            case KEINER -> false;
            case AUTOMATISCH, MIT ->
                istVertragsdokument()
                        ? regelmaessig || !istKauf()
                        : regelmaessig
                                && !NIE.contains(art == null ? "" : art)
                                && (nummer() != null || kunde() != null);
        };
    }

    /** Ein Kaufvertrag ist mit der Übergabe erledigt. */
    private boolean istKauf() {
        return titel.toLowerCase(Locale.GERMAN).contains("kauf");
    }
}
