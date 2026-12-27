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
                    + "|\\binvoice\\b|\\breceipt\\b|\\b(?:order|booking|payment) confirmation\\b",
            GENAU);

    /** Damit wirbt auch, wer etwas verkaufen will. */
    private static final Pattern MEHRDEUTIG_IM_BETREFF =
            Pattern.compile("gutschrift|erstattung|fahrkarte|\\btickets?\\b", GENAU);

    /** „Bestell-Nr. 4711“ steht im Katalog bei jedem Artikel. */
    private static final Pattern BESTELLNUMMER =
            Pattern.compile("\\bbestell[- ]?(?:nummer|nr\\.?)[\\s:#]{0,5}(?=[\\w/.-]{0,30}\\d)([\\w/.-]{3,})", GENAU);

    /** „Rechnungsnr.: 4711“, mit mindestens einer Ziffer. */
    private static final Pattern NUMMER = Pattern.compile(
            "\\b(?:rechnungs?|bestell|auftrags|buchungs|beleg|transaktions|quittungs|vertrags|invoice|order|booking)"
                    + "[- ]?(?:nummer|nr\\.?|no\\.?|number|code|id)[\\s:#]{0,5}(?=[\\w/.-]{0,30}\\d)[\\w/.-]{3,}",
            GENAU);

    private static final Pattern BETRAG = Pattern.compile(
            "\\d[.,]\\d{2}[  ]?(?:€|eur\\b|chf\\b|usd\\b|\\$|£)|(?:€|\\beur|\\bchf|\\busd|\\$|£)[  ]?\\d{1,3}(?:[.,]?\\d{3})*[.,]\\d{2}",
            GENAU);

    /** „Rechnungsbetrag: 49,90 €“. So nennt niemand den Preis eines Angebots. */
    private static final Pattern ENDBETRAG = Pattern.compile(
            "\\b(?:rechnungs|gesamt|zahl|end|abbuchungs)betrag\\b[^\\d\\n]{0,40}\\d{1,3}(?:[.,]?\\d{3})*[.,]\\d{2}\\b",
            GENAU);

    private Belegerkennung() {}

    static boolean istBeleg(@Nullable String betreff, String text) {
        boolean nummer = NUMMER.matcher(text).find();
        boolean betrag = BETRAG.matcher(text).find();
        return nummer && betrag
                || ENDBETRAG.matcher(text).find()
                || betreff != null
                        && (IM_BETREFF.matcher(betreff).find()
                                || MEHRDEUTIG_IM_BETREFF.matcher(betreff).find())
                        && (nummer || betrag);
    }

    /**
     * Strenger, für Nachrichten, die Werbung sein könnten. Dort stehen auch Preise und Artikelnummern.
     *
     * @param werbebetreff ob schon der Betreff wirbt
     */
    static boolean istSicherBeleg(@Nullable String betreff, String text, boolean werbebetreff) {
        if (!istBeleg(betreff, text)) {
            return false;
        }
        if (betreff != null && IM_BETREFF.matcher(betreff).find()) {
            return true;
        }
        long bestellnummern = BESTELLNUMMER
                .matcher(text)
                .results()
                .map(fund -> fund.group(1))
                .distinct()
                .count();
        return bestellnummern <= 1 && (!werbebetreff || NUMMER.matcher(text).find());
    }
}
