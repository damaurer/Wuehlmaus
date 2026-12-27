package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.texte.Kontoexport;
import io.github.damaurer.wuehlmaus.texte.Kontoexport.Spalte;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/**
 * Eine Zeile eines Exports. Was fehlt, ist leer.
 *
 * @param konto eigene IBAN
 * @param betrag Ausgaben sind negativ
 * @param name wer das Geld bekommen oder geschickt hat
 * @param iban dessen Konto
 */
record Umsatz(
        String konto,
        LocalDate tag,
        BigDecimal betrag,
        String waehrung,
        String name,
        String iban,
        String zweck,
        String referenz) {

    Umsatz {
        betrag = betrag.setScale(2, RoundingMode.HALF_UP);
    }

    /** @param zeile aus einem Export nach CAMT */
    static Umsatz ausCamt(List<String> zeile) {
        return new Umsatz(
                Kontoexport.wert(zeile, Spalte.KONTO),
                LocalDate.parse(Kontoexport.wert(zeile, Spalte.TAG)),
                new BigDecimal(Kontoexport.wert(zeile, Spalte.BETRAG)),
                Kontoexport.wert(zeile, Spalte.WAEHRUNG),
                Kontoexport.wert(zeile, Spalte.NAME),
                Kontoexport.wert(zeile, Spalte.IBAN),
                Kontoexport.wert(zeile, Spalte.ZWECK),
                Kontoexport.wert(zeile, Spalte.REFERENZ));
    }
}
