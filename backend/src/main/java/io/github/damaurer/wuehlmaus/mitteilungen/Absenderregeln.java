package io.github.damaurer.wuehlmaus.mitteilungen;

import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Grundart;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Ob ein Absender von einer neuen Anschrift oder Bankverbindung erfahren muss, auch ohne Vertrag. Feste Regeln, kein LLM. */
final class Absenderregeln {

    /** @param art zum Beispiel Bescheid, fehlt, solange keine feststeht */
    record Brief(@Nullable String art, @Nullable LocalDate datum) {}

    record Urteil(Grundart art, boolean sicher) {}

    /** Eine Kfz-Steuer oder Rente läuft jahrelang ohne ein neues Schreiben. */
    private static final int JAHRE_SICHER = 5;

    /** Wer so lange kein Gehalt mehr abgerechnet hat, ist wohl nicht mehr der Arbeitgeber. */
    private static final int MONATE_ARBEIT = 6;

    private static final int MONATE_KONTAKT = 24;

    private static final int BRIEFE_KONTAKT = 2;

    private static final Set<String> KEIN_KONTAKT = Set.of("Quittung");

    // „amt“ steht am Ende vieler Namen, aber nicht in „Stadtwerke“ oder „gesamt“.
    private static final Pattern BEHOERDE = Pattern.compile(
            "(?iU)\\p{L}{3,}(?<!ges)amt(?:e?s)?\\b|\\b(?:stadt|gemeinde|markt|land(?:es)?kreis|kreis|freistaat) \\p{L}"
                    + "|kreisverwaltung|verwaltungsgemeinschaft|bürgerbüro|bürgerservice|familienkasse|jobcenter"
                    + "|agentur für arbeit|arbeitsagentur|rentenversicherung|versorgungswerk|knappschaft|zulassungsstelle"
                    + "|rundfunkbeitrag|beitragsservice|elterngeldstelle|wohngeldstelle|bußgeldstelle|unterhaltsvorschuss"
                    + "|stadtkasse|gemeindekasse|zentralstelle|gericht\\b|ministerium|berufsgenossenschaft|studierendenwerk"
                    + "|studentenwerk");

    private static final Pattern VERSICHERUNG = Pattern.compile(
            "(?iU)versicherung|krankenkasse|ersatzkasse|assekuranz|\\b(?:aok|barmer|dak|tk|ikk|bkk|kkh|huk|allianz|axa|ergo"
                    + "|debeka|devk|gothaer|signal iduna|hansemerkur|r\\+v|lvm|vgh|provinzial|generali|zurich)\\b");

    private static final Pattern BANK = Pattern.compile(
            "(?iU)(?:\\b|\\p{L})(?:bank|sparkasse|bausparkasse|kreditkarten?)\\b|raiffeisen|volksbank|\\bbausparen\\b");

    private Absenderregeln() {}

    /**
     * @param name des Absenders
     * @param briefe alle, die von ihm kamen
     * @return leer, wenn er wohl nichts wissen muss, etwa nach einem einzelnen Einkauf
     */
    static Optional<Urteil> beurteile(String name, List<Brief> briefe, LocalDate heute) {
        if (BEHOERDE.matcher(name).find()) {
            return Optional.of(new Urteil(Grundart.BEHOERDE, seit(briefe, heute.minusYears(JAHRE_SICHER)) > 0));
        }
        if (VERSICHERUNG.matcher(name).find()) {
            return Optional.of(new Urteil(Grundart.VERSICHERUNG, seit(briefe, heute.minusYears(JAHRE_SICHER)) > 0));
        }
        if (BANK.matcher(name).find() || gibt(briefe, "Kontoauszug")) {
            return Optional.of(new Urteil(Grundart.BANK, seit(briefe, heute.minusYears(JAHRE_SICHER)) > 0));
        }
        if (gibt(briefe, "Lohnabrechnung")) {
            List<Brief> abrechnungen = briefe.stream()
                    .filter(brief -> "Lohnabrechnung".equals(brief.art()))
                    .toList();
            return Optional.of(
                    new Urteil(Grundart.ARBEITGEBER, seit(abrechnungen, heute.minusMonths(MONATE_ARBEIT)) > 0));
        }
        if (gibt(briefe, "Bescheid")) {
            return Optional.of(new Urteil(Grundart.BEHOERDE, seit(briefe, heute.minusYears(JAHRE_SICHER)) > 0));
        }
        List<Brief> weitere = briefe.stream()
                .filter(brief -> brief.art() == null || !KEIN_KONTAKT.contains(brief.art()))
                .filter(brief -> brief.datum() != null)
                .toList();
        return seit(weitere, heute.minusMonths(MONATE_KONTAKT)) >= BRIEFE_KONTAKT
                ? Optional.of(new Urteil(Grundart.KONTAKT, false))
                : Optional.empty();
    }

    private static boolean gibt(List<Brief> briefe, String art) {
        return briefe.stream().anyMatch(brief -> art.equals(brief.art()));
    }

    /** Steht der Tag nicht fest, zählt der Brief mit. Lieber einer zu viel als einer zu wenig. */
    private static long seit(List<Brief> briefe, LocalDate tag) {
        return briefe.stream()
                .filter(brief -> brief.datum() == null || !brief.datum().isBefore(tag))
                .count();
    }
}
