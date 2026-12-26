package io.github.damaurer.wuehlmaus.dokumente;

/** „Stadtwerke Musterstadt“ und „Stadtwerke Musterstadt GmbH“ sind derselbe Absender. */
public final class Absendernamen {

    private Absendernamen() {}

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
