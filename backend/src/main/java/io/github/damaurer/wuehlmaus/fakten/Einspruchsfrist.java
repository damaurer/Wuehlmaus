package io.github.damaurer.wuehlmaus.fakten;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * Bis wann ein Einspruch gegen einen Steuerbescheid möglich ist. Nur fester Programmcode, nie das LLM. Wo etwas nicht
 * feststeht, endet die Frist hier früher und nie später.
 *
 * <p>Rechtsstand {@link #RECHTSSTAND}, geprüft an diesen Quellen:
 *
 * <ul>
 *   <li>§ 122 Abs. 2 Nr. 1 AO: Ein Brief im Inland gilt am vierten Tag nach der Aufgabe zur Post als bekannt gegeben.
 *       Vor 2025 war es der dritte, solche Bescheide rechnet die App nicht mehr aus.
 *   <li>§ 108 Abs. 3 AO, BFH vom 14.10.2003, IX R 68/98: Fällt dieser Tag auf einen Samstag, Sonntag oder Feiertag,
 *       zählt der nächste Werktag (https://lexetius.com/2003,2447).
 *   <li>§ 122a Abs. 4 AO: Zum Datenabruf bereitgestellte Bescheide gelten am vierten Tag nach der Bereitstellung als
 *       bekannt gegeben (https://www.gesetze-im-internet.de/ao_1977/__122a.html).
 *   <li>§ 355 Abs. 1 AO: ein Monat ab der Bekanntgabe (https://www.gesetze-im-internet.de/ao_1977/__355.html).
 *   <li>§ 108 Abs. 1 und 3 AO mit § 188 Abs. 2 und 3 BGB: Die Frist endet am selben Tag des nächsten Monats, gibt es
 *       ihn nicht, am letzten, und am Wochenende oder Feiertag erst am nächsten Werktag
 *       (https://www.gesetze-im-internet.de/ao_1977/__108.html).
 * </ul>
 *
 * <p>Für die Bekanntgabe zählen die Feiertage am Ort des Empfängers, für das Ende die am Sitz der Behörde. Die App
 * nimmt für beides dasselbe Bundesland.
 *
 * @param ende der letzte Tag
 */
record Einspruchsfrist(LocalDate bekanntgabe, LocalDate ende) {

    static final LocalDate RECHTSSTAND = LocalDate.of(2026, 12, 25);

    /** Ab hier gilt der vierte Tag, Art. 97 § 28 EGAO. */
    static final LocalDate AB = LocalDate.of(2025, 1, 1);

    private static final int TAGE_BIS_BEKANNTGABE = 4;

    /** @param aufgegeben Tag der Aufgabe zur Post. Das Bescheiddatum steht dafür */
    static Einspruchsfrist nachBrief(LocalDate aufgegeben, @Nullable Bundesland land) {
        return ab(Feiertage.werktagAb(aufgegeben.plusDays(TAGE_BIS_BEKANNTGABE), land), land);
    }

    /**
     * Ob sich auch hier die Bekanntgabe auf den nächsten Werktag verschiebt, ist nach den gelesenen Quellen nicht
     * sicher. Deshalb verschiebt die App sie nicht. Dadurch endet die Frist höchstens zu früh.
     */
    static Einspruchsfrist nachDatenabruf(LocalDate bereitgestellt, @Nullable Bundesland land) {
        return ab(bereitgestellt.plusDays(TAGE_BIS_BEKANNTGABE), land);
    }

    private static Einspruchsfrist ab(LocalDate bekanntgabe, @Nullable Bundesland land) {
        return new Einspruchsfrist(bekanntgabe, Feiertage.werktagAb(bekanntgabe.plusMonths(1), land));
    }
}
