package io.github.damaurer.wuehlmaus.assistent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Ein Ordner, wie ihn jemand nennt: „Versicherung“, „Erika / Steuern / 2024“ oder „Energie von Max“. Was nicht
 * genannt ist, bleibt leer.
 *
 * @param gemeinsam soll allen gehören
 */
record Ortsangabe(
        boolean gemeinsam,
        @Nullable UUID besitzer,
        @Nullable String kategorie,
        @Nullable Integer jahr) {

    /** Sagen allein nicht, wohin. */
    private static final Set<String> FUELLWOERTER = Set.of(
            "der",
            "die",
            "das",
            "den",
            "dem",
            "des",
            "ordner",
            "kategorie",
            "bereich",
            "jahr",
            "archiv",
            "in",
            "im",
            "für",
            "von",
            "vom",
            "bei",
            "zu",
            "zum",
            "zur",
            "nach",
            "unter",
            "und",
            "bitte");

    private static final Set<String> GEMEINSAM =
            Set.of("gemeinsam", "gemeinsame", "gemeinsamen", "gemeinsames", "alle", "allen", "uns");

    private static final Pattern MEIN = Pattern.compile("mir|mich|meine[mnrs]?|mein");

    private static final Pattern JAHR = Pattern.compile("(?:19|20)\\d{2}");

    /**
     * @param personen Id und Name
     * @param aehnliche zu einem Wort, das keine Kategorie ist, die passenden
     * @return {@code null}, wenn ein Wort übrig bleibt oder sich etwas widerspricht
     */
    static @Nullable Ortsangabe aus(
            String text,
            UUID ich,
            Map<UUID, String> personen,
            List<String> kategorien,
            Function<String, List<String>> aehnliche) {
        String rest = " " + klein(text).replaceAll("[^\\p{L}\\p{N}'’-]+", " ").strip() + " ";
        UUID besitzer = null;
        for (var name : namen(personen).entrySet()) {
            String ohne = rest.replaceAll("(?<= )" + Pattern.quote(name.getKey()) + "(?:s|['’]s?)?(?= )", "");
            if (!ohne.equals(rest)) {
                if (besitzer != null) {
                    return null;
                }
                besitzer = name.getValue();
                rest = ohne;
            }
        }
        String kategorie = null;
        for (String name :
                kategorien.stream().sorted((a, b) -> b.length() - a.length()).toList()) {
            String gesucht =
                    " " + klein(name).replaceAll("[^\\p{L}\\p{N}'’-]+", " ").strip() + " ";
            if (rest.contains(gesucht)) {
                if (kategorie != null) {
                    return null;
                }
                kategorie = name;
                rest = rest.replace(gesucht, " ");
            }
        }
        boolean gemeinsam = false;
        Integer jahr = null;
        for (String wort : rest.strip().split(" +")) {
            if (wort.isEmpty() || FUELLWOERTER.contains(wort)) {
                continue;
            }
            if (GEMEINSAM.contains(wort)) {
                gemeinsam = true;
            } else if (MEIN.matcher(wort).matches() && (besitzer == null || besitzer.equals(ich))) {
                besitzer = ich;
            } else if (JAHR.matcher(wort).matches() && jahr == null) {
                jahr = Integer.valueOf(wort);
            } else {
                List<String> passende = kategorie == null ? aehnliche.apply(wort) : List.of();
                if (passende.size() != 1) {
                    return null;
                }
                kategorie = passende.getFirst();
            }
        }
        boolean leer = !gemeinsam && besitzer == null && kategorie == null && jahr == null;
        return leer || gemeinsam && besitzer != null ? null : new Ortsangabe(gemeinsam, besitzer, kategorie, jahr);
    }

    /** Der ganze Name und der Vorname, sofern ihn nur eine Person trägt. Die längsten zuerst. */
    private static Map<String, UUID> namen(Map<UUID, String> personen) {
        Map<String, UUID> ergebnis = new HashMap<>();
        Set<String> mehrdeutig = new HashSet<>();
        personen.forEach((id, name) -> {
            for (String einer : new HashSet<>(List.of(klein(name), klein(name).split(" ")[0]))) {
                if (ergebnis.putIfAbsent(einer, id) != null) {
                    mehrdeutig.add(einer);
                }
            }
        });
        ergebnis.keySet().removeAll(mehrdeutig);
        Map<String, UUID> sortiert = new LinkedHashMap<>();
        ergebnis.entrySet().stream()
                .sorted((a, b) -> b.getKey().length() - a.getKey().length())
                .forEach(eintrag -> sortiert.put(eintrag.getKey(), eintrag.getValue()));
        return sortiert;
    }

    private static String klein(String text) {
        return text.strip().toLowerCase(Locale.GERMAN).replaceAll("\\s+", " ");
    }
}
