package io.github.damaurer.wuehlmaus.vertraege;

import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Feld;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Stelle;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Sucht für einen Vertrag jede Angabe dort, wo sie am ehesten stimmt: zuerst was jemand selbst angegeben hat, sonst im
 * neuesten Dokument, das etwas dazu sagt. Dabei merkt sie sich, woher es kommt.
 */
final class Angabensuche {

    /**
     * Woher eine Angabe kommt.
     *
     * @param dokument fehlt, wenn jemand sie selbst gemacht hat, ebenso {@code stelle}
     */
    record Fundort(
            Feld feld, @Nullable UUID dokument, @Nullable Stelle stelle) {

        boolean ungeprueft() {
            return stelle != null && stelle.ungeprueft();
        }
    }

    /** Das ändert sich auch von außen: Der Preis steigt, oder die Kündigung ist bestätigt. */
    private static final Set<Feld> AENDERT_SICH = Set.of(Feld.KOSTEN, Feld.ENDE);

    private final List<Quelldokument> dokumente;
    private final @Nullable LocalDate vonHandAm;
    private final List<Fundort> fundorte = new ArrayList<>();

    /**
     * @param dokumente das neueste zuerst
     * @param vonHandAm {@code null}, wenn niemand etwas angegeben hat
     */
    Angabensuche(List<Quelldokument> dokumente, @Nullable LocalDate vonHandAm) {
        this.dokumente = dokumente;
        this.vonHandAm = vonHandAm;
    }

    <T> @Nullable T finde(Feld feld, @Nullable T vonHand, Function<Vertragsangabe, T> wert) {
        // Dass ein Vertrag nicht endet, sagt auch, wer das Feld leer lässt.
        boolean steht = vonHand != null || vonHandAm != null && feld == Feld.ENDE;
        for (Quelldokument dokument : dokumente) {
            if (steht && !(AENDERT_SICH.contains(feld) && istNeuer(dokument))) {
                continue;
            }
            Stelle stelle = dokument.stelle(feld).orElse(null);
            if (stelle != null) {
                fundorte.add(new Fundort(feld, dokument.id(), stelle));
                return wert.apply(stelle.angabe());
            }
        }
        if (vonHand != null) {
            fundorte.add(new Fundort(feld, null, null));
        }
        return vonHand;
    }

    private boolean istNeuer(Quelldokument dokument) {
        return vonHandAm != null && dokument.datum() != null && dokument.datum().isAfter(vonHandAm);
    }

    List<Fundort> fundorte() {
        return fundorte;
    }
}
