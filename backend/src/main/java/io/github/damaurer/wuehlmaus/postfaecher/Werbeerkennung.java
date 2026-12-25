package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Grund;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Ob eine Nachricht übersprungen wird. Zuerst zählen die technischen Kennzeichen von Newslettern, dann der Inhalt.
 *
 * <p>Auch Rechnungen tragen oft einen Abmeldelink, und auch auf ihnen steht oft Werbung. Deshalb genügt keines allein,
 * sobald etwas auf einen Beleg oder eine andere Unterlage hinweist. Im Zweifel wird ein Anhang eingelesen.
 */
final class Werbeerkennung {

    private static final int GENAU = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS;

    private static final Pattern WERBUNG = Pattern.compile(
            "newsletter|\\bprospekt|\\bkatalog|rabatt|gutschein-?code|sonderangebot|schnäppchen|gewinnspiel"
                    + "|versandkostenfrei|\\bsale\\b|\\bdeals?\\b|black friday|cyber (?:monday|week)"
                    + "|\\d ?% (?:auf|sparen|günstiger|reduziert|off)\\b|\\bnur (?:noch )?heute\\b"
                    + "|\\bangebote? (?:der woche|des tages|des monats)|\\bunsere (?:\\p{L}+ )?angebote\\b"
                    + "|\\bjetzt [^.!?\\n]{0,40}(?:sichern|shoppen|zugreifen|sparen|entdecken)",
            GENAU);

    private static final String UNTERLAGE_WORT =
            "(?:rechnung(?!shof)|quittung|beleg|mahnung|zahlung|gutschrift|erstattung|auszug|vertr[aä]g|police"
                    + "|versicherung|bescheid|bescheinigung|bestätigung|nachweis|zeugnis|befund|kündigung|steuer"
                    + "|invoice|receipt|contract)";

    private static final Pattern UNTERLAGE = Pattern.compile(UNTERLAGE_WORT, GENAU);

    /** „Anbei erhalten Sie Ihre Rechnung“, „Die Abrechnung finden Sie im Anhang“ */
    private static final Pattern ANGEHAENGTE_UNTERLAGE = Pattern.compile(
            "(?:anbei|anhang|anlage|beigefügt|angehängt|attached)[^.!?]{0,120}" + UNTERLAGE_WORT + "|" + UNTERLAGE_WORT
                    + "[^.!?]{0,120}(?:anbei|anhang|anlage|beigefügt|angehängt|attached)",
            GENAU);

    private Werbeerkennung() {}

    /**
     * @param anhaenge Namen der Anhänge, die sich lesen lassen
     * @param ausgelassen Anzahl der anderen
     * @param newsletter ob die Nachricht technische Kennzeichen eines Newsletters trägt
     * @return leer, wenn sie eingelesen wird
     */
    static Optional<Grund> grund(
            @Nullable String betreff, String text, List<String> anhaenge, int ausgelassen, boolean newsletter) {
        boolean werbebetreff = betreff != null && WERBUNG.matcher(betreff).find();
        boolean verdaechtig = newsletter || werbebetreff;
        boolean beleg = verdaechtig
                ? Belegerkennung.istSicherBeleg(betreff, text, werbebetreff)
                : Belegerkennung.istBeleg(betreff, text);
        if (beleg) {
            return Optional.empty();
        }
        if (anhaenge.isEmpty() && ausgelassen == 0) {
            return Optional.of(newsletter ? Grund.NEWSLETTER : werbebetreff ? Grund.WERBUNG : Grund.KEIN_BELEG);
        }
        if (nenntUnterlage(betreff, text, anhaenge)) {
            return Optional.empty();
        }
        boolean werbung = werbebetreff
                || anhaenge.stream()
                        .anyMatch(name -> WERBUNG.matcher(lesbar(name)).find());
        if (newsletter && (werbung || WERBUNG.matcher(text).find())) {
            return Optional.of(Grund.NEWSLETTER);
        }
        return werbung ? Optional.of(Grund.WERBUNG) : Optional.empty();
    }

    private static boolean nenntUnterlage(@Nullable String betreff, String text, List<String> anhaenge) {
        return betreff != null && UNTERLAGE.matcher(betreff).find()
                // XML verschickt nur, wer Rechnungen stellt.
                || anhaenge.stream()
                        .anyMatch(name -> UNTERLAGE.matcher(lesbar(name)).find()
                                || name.toLowerCase(Locale.ROOT).endsWith(".xml"))
                || ANGEHAENGTE_UNTERLAGE.matcher(text).find();
    }

    /** „Unser_Katalog-2026.pdf“ besteht aus Wörtern. */
    private static String lesbar(String name) {
        return name.replaceAll("[_.-]+", " ");
    }
}
