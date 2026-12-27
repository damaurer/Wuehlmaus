package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import java.util.EnumSet;
import java.util.Set;

/** Was in einem Schreiben einzeln eingesetzt wird. Die Seite zeigt sie in dieser Reihenfolge. */
enum Brieffeld {
    NAME(Form.ZEILE),
    ANSCHRIFT(Form.ABSATZ),
    /** Name und Anschrift, wie sie auf dem Umschlag stehen */
    EMPFAENGER(Form.ABSATZ),
    DATUM(Form.TAG),
    VERTRAGSNUMMER(Form.ZEILE),
    KUNDENNUMMER(Form.ZEILE),
    RECHNUNGSNUMMER(Form.ZEILE),
    /** Zu diesem Tag soll der Vertrag enden. Leer für den nächstmöglichen */
    TERMIN(Form.TAG),
    /** Was an einer Rechnung oder Lieferung nicht stimmt */
    ANLIEGEN(Form.ABSATZ),
    NEUE_ANSCHRIFT(Form.ABSATZ),
    NEUE_IBAN(Form.IBAN),
    /** Ab wann die neuen Angaben gelten. Leer für sofort */
    GUELTIG_AB(Form.TAG),
    BETREFF(Form.ZEILE),
    TEXT(Form.ABSATZ),
    UNTERSCHRIFT(Form.JA_ODER_NEIN);

    /** Wie die Person es eingibt. */
    enum Form {
        ZEILE,
        ABSATZ,
        TAG,
        IBAN,
        JA_ODER_NEIN
    }

    private final Form form;

    Brieffeld(Form form) {
        this.form = form;
    }

    Form form() {
        return form;
    }

    static Set<Brieffeld> fuer(Schreibenart art) {
        Set<Brieffeld> felder = EnumSet.of(
                NAME, ANSCHRIFT, EMPFAENGER, DATUM, VERTRAGSNUMMER, KUNDENNUMMER, BETREFF, TEXT, UNTERSCHRIFT);
        switch (art) {
            case KUENDIGUNG -> felder.add(TERMIN);
            case REKLAMATION -> felder.addAll(Set.of(RECHNUNGSNUMMER, ANLIEGEN));
            case AENDERUNG -> felder.addAll(Set.of(NEUE_ANSCHRIFT, NEUE_IBAN, GUELTIG_AB));
        }
        return felder;
    }
}
