package io.github.damaurer.wuehlmaus.notfall;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Woran die App erkennt, was Angehörige brauchen. Feste Regeln, kein LLM: Ein Dokument kann so höchstens sich selbst vorschlagen. */
final class Notfallregeln {

    /**
     * @param art zum Beispiel Vertrag
     * @param kopf der Anfang der ersten Seite
     */
    record Merkmale(
            @Nullable String art,
            @Nullable String absender,
            @Nullable String kategorie,
            String titel,
            String kopf) {}

    /** @param sicher kommt von selbst in die Mappe, sonst ist es nur ein Vorschlag */
    record Urteil(Notfallthema thema, boolean sicher) {}

    private record Regel(Notfallthema thema, String ausdruck, Pattern imTitel, Pattern alsUeberschrift) {

        Regel(Notfallthema thema, String ausdruck) {
            this(
                    thema,
                    ausdruck,
                    Pattern.compile(ausdruck),
                    // Eine kurze Zeile für sich. Mitten im Satz steht „Personalausweis“ auch in jedem zweiten Brief.
                    Pattern.compile("(?m)^[^\\n]{0,15}(?:" + ausdruck + ")[^\\n]{0,30}$"));
        }
    }

    static final String KONTOAUSZUG = "Kontoauszug";

    private static final List<Regel> REGELN = List.of(
            new Regel(
                    Notfallthema.VOLLMACHTEN,
                    "vollmacht|patientenverfügung|betreuungsverfügung|sorgerechtsverfügung|vorsorgeverfügung|testament"
                            + "|erbvertrag|letzter wille|bestattungsvorsorge|bestattungsverfügung|organspende"),
            new Regel(Notfallthema.VERSICHERUNGEN, "versicherungsschein|versicherungspolice|versicherungsausweis"),
            new Regel(
                    Notfallthema.KONTEN,
                    "depotauszug|depotvertrag|depoteröffnung|sparbuch|bausparvertrag|bausparurkunde|kontoeröffnung"
                            + "|kontovertrag"),
            new Regel(
                    Notfallthema.WICHTIGES,
                    "geburtsurkunde|heiratsurkunde|eheurkunde|sterbeurkunde|ehevertrag|scheidungsurteil"
                            + "|scheidungsbeschluss|grundbuch|grundschuld|fahrzeugbrief|fahrzeugschein"
                            + "|zulassungsbescheinigung|renteninformation|rentenauskunft|rentenbescheid"
                            + "|schwerbehindertenausweis|personalausweis|reisepass|impfpass|impfausweis"
                            + "|sozialversicherungsausweis|einbürgerungsurkunde|aufenthaltstitel"));

    /** Für die Abfrage in PostgreSQL. Sie liefert mehr, als die Regeln am Ende gelten lassen. */
    static final String VORAUSWAHL = REGELN.stream().map(Regel::ausdruck).collect(Collectors.joining("|"));

    private static final Set<String> NIE = Set.of("Rechnung", "Quittung", "Mahnung", "Lohnabrechnung", KONTOAUSZUG);

    /** Dann ist es wohl nicht das Papier selbst, sondern ein Brief darüber. */
    private static final Pattern NUR_DARUEBER = Pattern.compile(
            "widerruf|kündigung|antrag|anforderung|angebot|rechnung|muster|vorlage|entwurf|anschreiben|erinnerung");

    private Notfallregeln() {}

    /** Für alles außer Kontoauszügen und laufenden Verträgen. Leer, wenn niemand es im Notfall zu brauchen scheint. */
    static Optional<Urteil> urteile(Merkmale merkmale) {
        if (merkmale.art() != null && NIE.contains(merkmale.art())) {
            return Optional.empty();
        }
        String titel = merkmale.titel().toLowerCase(Locale.GERMAN);
        String kopf = merkmale.kopf().toLowerCase(Locale.GERMAN);
        for (Regel regel : REGELN) {
            if (regel.imTitel().matcher(titel).find()) {
                return Optional.of(
                        new Urteil(regel.thema(), !NUR_DARUEBER.matcher(titel).find()));
            }
        }
        return REGELN.stream()
                .filter(regel -> regel.alsUeberschrift().matcher(kopf).find())
                .findFirst()
                .map(regel -> new Urteil(regel.thema(), false));
    }

    /** Wohin ein laufender Vertrag gehört. */
    static Notfallthema thema(@Nullable String kategorie, String name, @Nullable String absender) {
        String text = (name + " " + (absender == null ? "" : absender)).toLowerCase(Locale.GERMAN);
        return "Versicherung".equals(kategorie) || text.contains("versicherung")
                ? Notfallthema.VERSICHERUNGEN
                : "Bank".equals(kategorie) ? Notfallthema.KONTEN : Notfallthema.VERTRAEGE;
    }
}
