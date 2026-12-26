package io.github.damaurer.wuehlmaus.zahlungen;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Womit eine Rechnung zu bezahlen ist.
 *
 * @param konto fehlt, solange keine gültige IBAN feststeht
 * @param abbuchung im Dokument ist von einer Lastschrift die Rede
 * @param bestaetigt fehlt, solange niemand die Angaben mit dem Dokument verglichen hat
 * @param frist die nächste offene zum Bezahlen. Ist alles bezahlt, die letzte, und nennt das Dokument keinen Tag, fehlt sie
 * @param code fehlt, wenn vorher jemand die Angaben bestätigen muss oder wenn es keinen geben kann
 */
public record Zahlung(
        Dokument dokument,
        Feld empfaenger,
        Feld iban,
        Feld betrag,
        Feld zweck,
        @Nullable Kontovergleich konto,
        boolean abbuchung,
        @Nullable Hindernis hindernis,
        @Nullable Zahlungspruefung bestaetigt,
        @Nullable Frist frist,
        @Nullable GiroCode code) {

    /** Warum es zu diesem Dokument keinen Code gibt, egal was jemand bestätigt. */
    public enum Hindernis {
        GUTSCHRIFT,
        /** Das Dokument nennt einen offenen Betrag von null Euro */
        SCHON_BEZAHLT,
        /** Für Konten in diesem Land brauchte der Code eine BIC */
        LAND
    }

    /** Warum jemand eine Angabe erst vergleichen muss. */
    public enum Frage {
        FEHLT,
        /** Im Dokument stehen mehrere, die passen */
        MEHRERE,
        /** Das Dokument nennt mehrere Tage zum Bezahlen, etwa für Raten */
        RATEN,
        /** Von einem Bild abgelesen */
        ABGELESEN,
        /** Die Prüfziffer der IBAN ist falsch */
        PRUEFZIFFER,
        /** Es steht nicht fest, wem das Konto gehört */
        UNGEKLAERT,
        /** Frühere Dokumente dieses Absenders nennen ein anderes Konto */
        NEUES_KONTO,
        /** Die Daten der E-Rechnung und ihre sichtbaren Seiten sagen Verschiedenes */
        WIDERSPRUCH,
        /** Nicht in Euro */
        WAEHRUNG,
        /** So steht es nicht wörtlich im Dokument */
        NICHT_IM_TEXT
    }

    /** @param anfang Zeichen im Text der Seite, bis {@code ende} */
    public record Wertstelle(int seite, int anfang, int ende) {}

    /**
     * @param wert bei der IBAN ohne Leerzeichen, beim Betrag zum Beispiel {@code 1234.50}. Leer, wenn er fehlt
     * @param stelle fehlt, wenn der Wert so nicht im Dokument steht
     * @param frage fehlt, wenn der Wert feststeht oder ihn jemand bestätigt hat
     * @param weitere was im Dokument auch noch dafür infrage kommt
     */
    public record Feld(
            String wert,
            @Nullable Wertstelle stelle,
            @Nullable Frage frage,
            List<String> weitere) {

        static final Feld FEHLT = new Feld("", null, Frage.FEHLT, List.of());

        Feld mitFrage(Frage neu) {
            return new Feld(wert, stelle, neu, weitere);
        }
    }

    /** @param person fehlt, wenn es das Konto in der Wühlmaus nicht mehr gibt */
    public record Zahlungspruefung(@Nullable String person, LocalDate am) {}

    /** Ob dieses Dokument selbst sagt, was zu überweisen ist, ohne dass vorher jemand vergleichen muss. */
    boolean stehtFest() {
        return !abbuchung
                && empfaenger.frage() == null
                && iban.frage() == null
                && betrag.frage() == null
                && zweck.frage() == null;
    }
}
