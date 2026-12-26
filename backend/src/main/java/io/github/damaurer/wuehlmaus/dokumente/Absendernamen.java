package io.github.damaurer.wuehlmaus.dokumente;

import java.util.Locale;
import java.util.regex.Pattern;

/** „Stadtwerke Musterstadt“ und „Stadtwerke Musterstadt GmbH“ sind derselbe Absender. */
public final class Absendernamen {

    private static final Pattern RECHTSFORM = Pattern.compile(
            "\\b(?:gmbh|mbh|ggmbh|ag|se|kg|kgaa|ohg|gbr|ug|haftungsbeschränkt|co|eg|ev|e\\. ?v|e\\. ?k|ek)\\b\\.?",
            Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern KEIN_BUCHSTABE = Pattern.compile("[^\\p{L}\\p{N}]");

    private Absendernamen() {}

    /** Nur Buchstaben und Ziffern, klein und ohne Rechtsform. Bleibt davon nichts übrig, der ganze Name. */
    public static String kern(String absender) {
        String klein = absender.toLowerCase(Locale.GERMAN);
        String ohne =
                KEIN_BUCHSTABE.matcher(RECHTSFORM.matcher(klein).replaceAll("")).replaceAll("");
        return ohne.isEmpty() ? klein : ohne;
    }

    /**
     * @param ausdruck ein Name in SQL
     * @return SQL, das für verschiedene Schreibweisen desselben Absenders dasselbe ergibt. Leer, wenn nichts übrig bleibt
     */
    public static String vergleichbar(String ausdruck) {
        return """
                regexp_replace(regexp_replace(lower(%s),
                  '\\m(gmbh|mbh|ggmbh|ag|se|kg|kgaa|ohg|gbr|ug|haftungsbeschränkt|co|eg|ev|e\\. ?v|e\\. ?k|ek)\\M\\.?', '', 'g'),
                  '[^[:alnum:]]', '', 'g')
                """.formatted(ausdruck);
    }
}
