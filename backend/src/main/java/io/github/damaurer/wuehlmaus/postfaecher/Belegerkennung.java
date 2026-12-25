package io.github.damaurer.wuehlmaus.postfaecher;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Ob eine Nachricht ohne Anhang selbst ein Beleg ist, etwa die Bestellbestätigung eines Händlers. Ohne LLM, denn was
 * keiner ist, soll die Wühlmaus gar nicht erst behalten.
 */
final class Belegerkennung {

    private static final int GENAU = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS;

    private static final Pattern IM_BETREFF = Pattern.compile(
            "rechnung(?!shof)|quittung|\\bbeleg|zahlungsbestätigung|zahlungseingang|zahlungserinnerung|mahnung"
                    + "|\\b(?:bestell|auftrags|buchungs|reservierungs|kauf|spenden|vertrags|kündigungs)bestätigung"
                    + "|bestätigung (?:deiner|ihrer|der) (?:bestellung|buchung|zahlung|spende|kündigung)"
                    + "|gutschrift|erstattung|fahrkarte|\\btickets?\\b"
                    + "|\\binvoice\\b|\\breceipt\\b|\\b(?:order|booking|payment) confirmation\\b",
            GENAU);

    /** „Rechnungsnr.: 4711“, mit mindestens einer Ziffer. */
    private static final Pattern NUMMER = Pattern.compile(
            "\\b(?:rechnungs?|bestell|auftrags|buchungs|beleg|transaktions|quittungs|vertrags|invoice|order|booking)"
                    + "[- ]?(?:nummer|nr\\.?|no\\.?|number|code|id)[\\s:#]{0,5}(?=[\\w/.-]{0,30}\\d)[\\w/.-]{3,}",
            GENAU);

    private static final Pattern BETRAG = Pattern.compile(
            "\\d[.,]\\d{2}[  ]?(?:€|eur\\b|chf\\b|usd\\b|\\$|£)|(?:€|\\beur|\\bchf|\\busd|\\$|£)[  ]?\\d{1,3}(?:[.,]?\\d{3})*[.,]\\d{2}",
            GENAU);

    private Belegerkennung() {}

    static boolean istBeleg(@Nullable String betreff, String text) {
        boolean nummer = NUMMER.matcher(text).find();
        boolean betrag = BETRAG.matcher(text).find();
        return nummer && betrag
                || betreff != null && IM_BETREFF.matcher(betreff).find() && (nummer || betrag);
    }
}
