package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.einordnung.Datumsangaben;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import io.github.damaurer.wuehlmaus.fakten.Fakt.Art;
import io.github.damaurer.wuehlmaus.fakten.Fakt.Zugehoerigkeit;
import io.github.damaurer.wuehlmaus.fakten.Textteil.Stueck;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Übernimmt aus der Antwort des LLM nur, was wörtlich im Text steht, und merkt sich, wo.
 *
 * @param teil den das LLM gelesen hat
 * @param nummern nach denen es gefragt war, in derselben Reihenfolge
 * @param genannte aus dem Haushalt, deren Name irgendwo im Dokument steht
 */
record Pruefung(Textteil teil, List<Fakt> nummern, Haushalt haushalt, List<Person> genannte) {

    /** @param zugehoerigkeit je Nummer, soweit das LLM etwas Brauchbares dazu gesagt hat */
    record Ergebnis(List<Fakt> fakten, Map<Fakt, Zugehoerigkeit> zugehoerigkeit) {}

    private static final int WERT_HOECHSTENS = 80;
    private static final int BEZEICHNUNG_HOECHSTENS = 60;

    private static final Pattern ZAHLEN_SIE = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:überweisen|zahlen|entrichten|begleichen)\\s+Sie\\b(?:(?!(?<!\\b\\d{1,2})[.!?]\\s|\\n\\s*\\n).){0,300}$",
            Pattern.DOTALL);

    private static final Pattern ADRESSE_IM_INTERNET = Pattern.compile("(?i)\\S@\\S|\\bwww\\.");

    private static final Pattern NAME = Pattern.compile("\\p{L}{2}");

    private static final JsonMapper JSON = new JsonMapper();

    /** Leer, wenn mit der Antwort nichts anzufangen ist. */
    Optional<Ergebnis> pruefe(String antwort) {
        int anfang = antwort.indexOf('{');
        int ende = antwort.lastIndexOf('}');
        if (anfang < 0 || ende < anfang) {
            return Optional.empty();
        }
        try {
            JsonNode werte = JSON.readTree(antwort.substring(anfang, ende + 1));
            if (!werte.path("angaben").isArray()) {
                return Optional.empty();
            }
            List<Fakt> fakten = werte.path("angaben")
                    .valueStream()
                    .flatMap(angabe -> fakt(angabe).stream())
                    .toList();
            return Optional.of(new Ergebnis(fakten, zugehoerigkeit(werte.path("nummern"))));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private Map<Fakt, Zugehoerigkeit> zugehoerigkeit(JsonNode antworten) {
        Map<Fakt, Zugehoerigkeit> ergebnis = new LinkedHashMap<>();
        for (Fakt nummer : nummern) {
            zugehoerigkeit(nummer, text(antworten, Anfrage.feld(nummer))).ifPresent(wem -> ergebnis.put(nummer, wem));
        }
        return ergebnis;
    }

    /** @param inhaber wie das LLM ihn abgeschrieben hat */
    private Optional<Zugehoerigkeit> zugehoerigkeit(Fakt nummer, String inhaber) {
        if (nummer.art() == Art.IBAN && (sollDorthinZahlen(nummer) || stehtImBriefkopf(nummer))) {
            return Optional.of(new Zugehoerigkeit(true, null));
        }
        List<Person> personen = haushalt.genannte(inhaber);
        if (!personen.isEmpty()) {
            return genannte.containsAll(personen)
                    ? Optional.of(new Zugehoerigkeit(
                            false, personen.size() == 1 ? personen.getFirst().id() : null))
                    : Optional.empty();
        }
        return istName(inhaber, nummer) ? Optional.of(new Zugehoerigkeit(true, null)) : Optional.empty();
    }

    /** „Bitte überweisen Sie … auf das Konto …“ im selben Satz. Kleine Modelle nennen dann oft den, der zahlt. */
    private boolean sollDorthinZahlen(Fakt nummer) {
        return teil.stuecke().stream()
                .filter(stueck -> stueck.seite().nr() == nummer.seite())
                .map(stueck -> stueck.seite().lesbar().substring(0, nummer.anfang()))
                .anyMatch(davor -> ZAHLEN_SIE.matcher(davor).find());
    }

    /**
     * In einer Zeile mit der Adresse im Internet, wie im Kopf oder Fuß eines Briefs. Auch dort nennen kleine
     * Modelle oft den Empfänger.
     */
    private boolean stehtImBriefkopf(Fakt nummer) {
        return teil.stuecke().stream()
                .filter(stueck -> stueck.seite().nr() == nummer.seite())
                .map(stueck -> zeile(new Stueck(stueck.seite(), nummer.anfang(), nummer.ende())))
                .anyMatch(zeile -> ADRESSE_IM_INTERNET.matcher(zeile).find()
                        && haushalt.genannte(zeile).isEmpty());
    }

    /** Was nur die Beschriftung vor der Nummer ist, etwa „Konto“, nennt niemanden. */
    private boolean istName(String inhaber, Fakt nummer) {
        String text = teil.text().replaceAll("\\s+", " ").toLowerCase(Locale.GERMAN);
        String name = inhaber.toLowerCase(Locale.GERMAN);
        String wert = nummer.wert().replaceAll("\\s+", " ").toLowerCase(Locale.GERMAN);
        return NAME.matcher(name).find()
                && !name.contains(wert)
                && text.contains(name)
                && !Pattern.compile(Pattern.quote(name) + "\\W{0,3}" + Pattern.quote(wert))
                        .matcher(text)
                        .find();
    }

    private Optional<Fakt> fakt(JsonNode angabe) {
        String wert = text(angabe, "wert");
        String bezeichnung = text(angabe, "bezeichnung").replaceFirst("\\s*:$", "");
        if (wert.isEmpty()
                || wert.length() > WERT_HOECHSTENS
                || bezeichnung.isEmpty()
                || bezeichnung.length() > BEZEICHNUNG_HOECHSTENS) {
            return Optional.empty();
        }
        // Manche Modelle ergänzen eine Währung, die im Text nicht dabeisteht.
        String ohneWaehrung = wert.replaceFirst("(?iu)\\s*(€|EUR|Euro)$", "");
        return fundstelle(genau(wert), bezeichnung)
                .or(() -> fundstelle(genau(ohneWaehrung), bezeichnung))
                .or(() -> fundstelle(Werte.andereSchreibweise(ohneWaehrung), bezeichnung))
                .flatMap(stelle -> fakt(stelle, text(angabe, "art"), bezeichnung, angabe));
    }

    private Optional<Fakt> fakt(Stueck stelle, String genannteArt, String bezeichnung, JsonNode angabe) {
        String wert = stelle.text();
        Optional<String> datum = Werte.datum(wert);
        Optional<String> betrag = Werte.betrag(wert);
        Art art;
        String vergleichswert;
        if (datum.isPresent()) {
            art = genannteArt.equals("frist") ? Art.FRIST : Art.DATUM;
            vergleichswert = datum.get();
        } else if (betrag.isPresent()) {
            art = Art.BETRAG;
            vergleichswert = betrag.get();
        } else {
            boolean nummer = genannteArt.equals("nummer") && wert.matches(".*\\d.*");
            art = nummer ? Art.NUMMER : Art.SONSTIGES;
            vergleichswert = Werte.zeichen(wert);
        }
        // Was die Muster finden, steht schon da. Was nur so aussieht, haben sie mit Grund übergangen.
        boolean doppelt = Muster.in(List.of(stelle.seite())).stream()
                .anyMatch(nummer -> nummer.anfang() < stelle.ende() && stelle.anfang() < nummer.ende());
        return vergleichswert.isEmpty() || doppelt
                ? Optional.empty()
                : Optional.of(new Fakt(
                        stelle.seite().nr(),
                        stelle.anfang(),
                        stelle.ende(),
                        art,
                        bezeichnung,
                        wert,
                        vergleichswert,
                        tag(text(angabe, "ab"), vergleichswert),
                        tag(text(angabe, "bis"), vergleichswert)));
    }

    private static String genau(String wert) {
        return Arrays.stream(wert.split("\\s+")).map(Pattern::quote).collect(Collectors.joining("\\s+"));
    }

    /** Wo der Wert steht. Kommt er öfter vor, zählt die Zeile, die am besten zur Bezeichnung passt. */
    private Optional<Stueck> fundstelle(String muster, String bezeichnung) {
        if (muster.isEmpty()) {
            return Optional.empty();
        }
        // Nicht mitten in einer längeren Nummer oder einem Wort.
        Pattern ganz = Pattern.compile("(?<![\\p{L}\\d]|\\d[.,/-])(?:" + muster + ")(?![\\p{L}\\d]|[.,/-]\\d)");
        List<Stueck> stellen = new ArrayList<>();
        for (Stueck stueck : teil.stuecke()) {
            ganz.matcher(stueck.seite().lesbar())
                    .region(stueck.anfang(), stueck.ende())
                    .useTransparentBounds(true)
                    .results()
                    .map((MatchResult treffer) -> new Stueck(stueck.seite(), treffer.start(), treffer.end()))
                    .forEach(stellen::add);
        }
        // Bei Gleichstand bleibt es bei der ersten.
        return stellen.stream()
                .min(Comparator.comparingLong((Stueck stelle) -> -gemeinsameWoerter(zeile(stelle), bezeichnung)));
    }

    private static String zeile(Stueck stelle) {
        String text = stelle.seite().lesbar();
        int ende = text.indexOf('\n', stelle.ende());
        return text.substring(text.lastIndexOf('\n', stelle.anfang()) + 1, ende < 0 ? text.length() : ende);
    }

    private static long gemeinsameWoerter(String zeile, String bezeichnung) {
        String klein = zeile.toLowerCase(Locale.GERMAN);
        return Arrays.stream(bezeichnung.toLowerCase(Locale.GERMAN).split("[^\\p{L}\\d]+"))
                .filter(wort -> wort.length() >= 3 && klein.contains(wort))
                .count();
    }

    /** Nur ein Tag, der auch im Text steht. Eine Frist gilt nicht bis zu sich selbst. */
    private @Nullable LocalDate tag(String angabe, String vergleichswert) {
        try {
            LocalDate tag = LocalDate.parse(angabe);
            return !angabe.equals(vergleichswert)
                            && Datumsangaben.in(teil.text()).contains(tag)
                    ? tag
                    : null;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Eine Zeile ohne Steuerzeichen */
    private static String text(JsonNode werte, String feld) {
        return werte.path(feld).asString("").replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
    }
}
