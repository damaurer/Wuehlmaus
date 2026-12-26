package io.github.damaurer.wuehlmaus.steuern;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Woran die App einen Beleg für die Steuererklärung erkennt. Feste Regeln, kein LLM: Ein Dokument kann so höchstens sich
 * selbst vorschlagen. Ob ein Beleg steuerlich zählt, sagen sie nicht.
 */
final class Belegregeln {

    /**
     * @param art zum Beispiel Rechnung
     * @param text der Anfang des Dokuments
     */
    record Merkmale(
            @Nullable String art,
            @Nullable String absender,
            @Nullable String kategorie,
            String titel,
            String text) {}

    /** @param sicher kommt von selbst in die Mappe, sonst ist es nur ein Vorschlag */
    record Urteil(Steuerthema thema, boolean sicher) {}

    /**
     * @param arten leer für alle
     * @param imText sonst zählt nur der Kopf des Dokuments, denn weiter unten steht oft auch Werbung
     * @param teile zählen auch mitten im Wort
     */
    private record Regel(Urteil urteil, Set<String> arten, boolean imText, Wortanfang anfang, List<String> teile) {

        boolean trifftZu(String text) {
            return anfang.stehtIn(text) || teile.stream().anyMatch(text::contains);
        }
    }

    /** So weit reichen Anschrift und Überschrift. */
    private static final int KOPF = 700;

    private static final Set<String> KEINE_BELEGE =
            Set.of("Bescheid", "Vertrag", "Lohnabrechnung", "Kontoauszug", "Mahnung");

    private static final Set<String> RECHNUNG = Set.of("Rechnung");
    private static final Set<String> KAUF = Set.of("Rechnung", "Quittung");
    private static final Set<String> NACHWEIS = Set.of("Rechnung", "Bescheinigung");

    private static final List<Regel> REGELN = List.of(
            kopf(
                    Steuerthema.EINKOMMEN,
                    true,
                    Set.of(),
                    "lohnsteuerbescheinigung|rentenbezugsmitteilung"
                            + "|leistungsbezug[^\\n]{0,40}finanzamt|progressionsvorbehalt"),
            kopf(
                    Steuerthema.SPENDEN,
                    true,
                    Set.of(),
                    "spendenbescheinigung|spendenquittung|spendenbestätigung|zuwendungsbe(?:stätigung|scheinigung)"
                            + "|bestätigung über (?:geld|sach)?zuwendung"),
            kopf(Steuerthema.KAPITAL, true, Set.of(), "(?:jahres)?steuerbescheinigung|erträgnisaufstellung"),
            kopf(
                    Steuerthema.KINDER,
                    true,
                    NACHWEIS,
                    "kinderbetreuung|kindertages(?:stätte|pflege)|kindergarten|kita|tagesmutter|schulgeld|hortgebühr"),
            kopf(
                    Steuerthema.HANDWERKER,
                    true,
                    RECHNUNG,
                    "handwerker|maler(?:betrieb|meister|arbeiten)?(?!\\p{L})|schornsteinfeger|kaminkehrer|installateur"
                            + "|sanitär|heizungs(?:bau|wartung|installation|technik|service)|thermenwartung|dachdecker"
                            + "|klempner|fliesenleger|tischlerei|schreinerei|gärtnerei|gartenbau|gartenpflege"
                            + "|haushaltsnah|haushaltshilfe|gebäudereinigung|fensterreinigung|winterdienst"
                            + "|hausmeisterdienst"),
            // Darin steckt nur ein Teil, der zählen kann.
            kopf(Steuerthema.HANDWERKER, false, RECHNUNG, "(?:betriebs|neben)kostenabrechnung|hausgeldabrechnung"),
            kopf(
                    Steuerthema.VERSICHERUNGEN,
                    true,
                    NACHWEIS,
                    "beitragsbescheinigung|(?:haftpflicht|kraftfahrt|kfz-?|kranken"
                            + "|pflege|unfall|berufsunfähigkeits|risikolebens|zahnzusatz)versicherung"),
            kopf(Steuerthema.VERSICHERUNGEN, false, NACHWEIS, "versicherung", "versicherung"),
            kopf(
                    Steuerthema.SONSTIGES,
                    true,
                    NACHWEIS,
                    "steuerberat(?:er|erin|ung|ungskosten)|lohnsteuerhilfe(?:verein)?"),
            kopf(Steuerthema.ARBEIT, true, NACHWEIS, "gewerkschaft|berufsverband"),
            text(
                    Steuerthema.ARBEIT,
                    KAUF,
                    "notebook|laptop|computer|monitor|bildschirm|drucker|druckerpapier|tastatur|webcam|headset"
                            + "|schreibtisch(?:lampe|stuhl)?|bürostuhl|bürobedarf|aktenvernichter|fachbuch|fachliteratur"
                            + "|fortbildung|weiterbildung|seminargebühr|arbeitskleidung|arbeitsschuhe"),
            kopf(
                    Steuerthema.GESUNDHEIT,
                    false,
                    KAUF,
                    "(?:zahn)?arztpraxis|zahnarzt|zahnärztin|(?:gemeinschafts)?praxis|privatliquidation|liquidation"
                            + "|physiotherapie|krankenhaus|augenoptik|hörgeräte",
                    "apotheke",
                    "klinik"));

    /** Damit bittet der Absender selbst, es für die Steuer aufzuheben. */
    private static final Wortanfang FUER_DIE_STEUER = new Wortanfang(
            "für (?:ihre|die|deine) (?:einkommen)?steuererklärung" + "|vorlage (?:beim|bei ihrem) finanzamt");

    /** „Lohnsteuerbescheinigung für 2024“ kommt erst im Jahr darauf. */
    private static final Pattern JAHR = Pattern.compile(
            "bescheinigung (?:(?:für|über) )?(?:das |den )?(?:(?:kalender|steuer)?jahr )?(20\\d\\d)(?!\\d)"
                    + "|beitragsrechnung[^\\n\\d]{0,60}(20\\d\\d)(?!\\d)");

    /** Zwischen Beschriftung und Betrag. „Summe netto“ ist nicht die Summe. */
    private static final String DAZWISCHEN = "(?:(?!netto|steuer|mwst|ohne|rabatt|monat)[^\\d\\n]){0,40}";

    private static final String BETRAG = "(\\d{1,3}(?:\\.\\d{3}){1,2}|\\d{1,7}),(\\d{2})(?!\\d)";

    private static final String GESAMT =
            "gesamtbetrag|rechnungsbetrag|gesamtsumme|rechnungssumme|endbetrag|endsumme" + "|bruttobetrag";
    private static final String SUMME = "gesamt|summe|zahlbetrag|zu zahlen(?:der betrag)?|betrag";

    private Belegregeln() {}

    /** Leer, wenn es kein Beleg für die Steuer zu sein scheint. */
    static Optional<Urteil> urteile(Merkmale merkmale) {
        if (merkmale.art() != null && KEINE_BELEGE.contains(merkmale.art())) {
            return Optional.empty();
        }
        String kopf = kopf(merkmale);
        String text = merkmale.text().toLowerCase(Locale.GERMAN);
        for (Regel regel : REGELN) {
            if ((regel.arten().isEmpty()
                            || merkmale.art() != null && regel.arten().contains(merkmale.art()))
                    && regel.trifftZu(regel.imText() ? text : kopf)) {
                return Optional.of(regel.urteil());
            }
        }
        return FUER_DIE_STEUER.stehtIn(text)
                        || "Steuern".equals(merkmale.kategorie()) && "Bescheinigung".equals(merkmale.art())
                ? Optional.of(new Urteil(Steuerthema.SONSTIGES, true))
                : Optional.empty();
    }

    /** Für welches Jahr es laut Überschrift ist. */
    static Optional<Integer> jahr(Merkmale merkmale) {
        Matcher treffer = JAHR.matcher(kopf(merkmale));
        return treffer.find()
                ? Optional.of(Integer.valueOf(treffer.group(1) == null ? treffer.group(2) : treffer.group(1)))
                : Optional.empty();
    }

    /** Wie der Betrag heißt, der bei diesem Thema zählt, das Genaueste zuerst. */
    static List<Pattern> bezeichnungen(Steuerthema thema) {
        return ausdruecke(thema).map(Belegregeln::wort).toList();
    }

    /** Der Betrag aus dem Text. Leer, wenn dort keiner so heißt oder mehrere verschiedene. */
    static Optional<BigDecimal> betrag(Steuerthema thema, String text) {
        for (String ausdruck : ausdruecke(thema).toList()) {
            Set<BigDecimal> werte = wort("(?:" + ausdruck + ")" + DAZWISCHEN + BETRAG)
                    .matcher(text)
                    .results()
                    .map(treffer -> new BigDecimal(treffer.group(1).replace(".", "") + "." + treffer.group(2)))
                    .collect(Collectors.toSet());
            if (!werte.isEmpty()) {
                return werte.size() == 1 ? Optional.of(werte.iterator().next()) : Optional.empty();
            }
        }
        return Optional.empty();
    }

    private static Stream<String> ausdruecke(Steuerthema thema) {
        List<String> eigene = new ArrayList<>();
        switch (thema) {
            case EINKOMMEN -> eigene.add("bruttoarbeitslohn");
            case KAPITAL -> eigene.add("(?:höhe der )?kapitalerträge");
            case SPENDEN -> eigene.add("(?:geld|sach)?(?:spende|zuwendung)");
            case VERSICHERUNGEN -> eigene.add("jahresbeitrag|beitrag für das jahr");
            default -> {}
        }
        // Lohn und Kapitalerträge haben keinen Gesamtbetrag. Was so heißt, wäre etwas anderes.
        return thema == Steuerthema.EINKOMMEN || thema == Steuerthema.KAPITAL
                ? eigene.stream()
                : Stream.concat(eigene.stream(), Stream.of(GESAMT, SUMME));
    }

    private static String kopf(Merkmale merkmale) {
        return Stream.of(
                        merkmale.absender(),
                        merkmale.titel(),
                        merkmale.text()
                                .substring(0, Math.min(KOPF, merkmale.text().length())))
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"))
                .toLowerCase(Locale.GERMAN);
    }

    private static Regel kopf(Steuerthema thema, boolean sicher, Set<String> arten, String ausdruck, String... teile) {
        return new Regel(new Urteil(thema, sicher), arten, false, new Wortanfang(ausdruck), List.of(teile));
    }

    private static Regel text(Steuerthema thema, Set<String> arten, String ausdruck) {
        return new Regel(
                new Urteil(thema, false),
                arten,
                true,
                new Wortanfang("(?:" + ausdruck + ")(?:e|en|er|s)?(?!\\p{L})"),
                List.of());
    }

    private static Pattern wort(String ausdruck) {
        return Pattern.compile("(?<!\\p{L})(?:" + ausdruck + ")", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
