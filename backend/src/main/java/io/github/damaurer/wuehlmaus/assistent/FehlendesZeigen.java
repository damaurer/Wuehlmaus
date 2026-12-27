package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.erwartungen.Erwartungen;
import io.github.damaurer.wuehlmaus.erwartungen.Erwartungen.Erwartung;
import io.github.damaurer.wuehlmaus.erwartungen.Erwartungen.Zustand;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Nennt regelmäßige Dokumente, die ausgeblieben sind. */
@Component
class FehlendesZeigen implements Lesen {

    /** Die übrigen stehen auf der Seite. */
    private static final int GENANNT_HOECHSTENS = 5;

    /** Wie in den Dokumenten, neben denen er steht. */
    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private static final String ALLE = "alle";

    /** Anfang des Wortes und wie die Art in der Datenbank heißt */
    private static final Map<String, String> ARTEN = Map.of(
            "kontoausz", "Kontoauszug",
            "rechnung", "Rechnung",
            "lohnabrechnung", "Lohnabrechnung",
            "gehaltsabrechnung", "Lohnabrechnung",
            "bescheid", "Bescheid",
            "bescheinigung", "Bescheinigung");

    private static final String WAS = "(?<was>dokumente?|unterlagen|kontoausz(?:ug|üge)|rechnung(?:en)?"
            + "|lohnabrechnung(?:en)?|gehaltsabrechnung(?:en)?|bescheide?|bescheinigung(?:en)?)";
    private static final String NOCH = "(?: (?:denn|noch|mir|uns|gerade|eigentlich|irgendwelche))*";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "welche[rs]? (?:regelmäßigen? )?" + WAS + " (?:fehlt|fehlen)" + NOCH,
            "(?:fehlt|fehlen)" + NOCH + "(?: ein| eine| irgendein| irgendeine)? " + WAS,
            Auftrag.BITTE + "(?:öffne|zeige?)(?: mir| uns)?(?: bitte)? (?:(?:die|meine|unsere|alle) )?"
                    + "(?:fehlenden|regelmäßigen|erwarteten) " + WAS + "(?: an)?",
            "welche " + WAS + " kommen (?:denn )?(?:regelmäßig|immer wieder)");

    private record Luecke(Erwartung erwartung, LocalDate tag) {}

    private final Erwartungen erwartungen;

    FehlendesZeigen(Erwartungen erwartungen) {
        this.erwartungen = erwartungen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Welche Dokumente fehlen?",
                "Fehlt ein Kontoauszug?",
                "Welche Kontoauszüge fehlen noch?",
                "Zeig mir die fehlenden Rechnungen",
                "Öffne die regelmäßigen Dokumente");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        String art = MUSTER.stream()
                .map(muster -> muster.matcher(auftrag.text()))
                .filter(Matcher::matches)
                .map(treffer -> art(treffer.group("was")))
                .findFirst()
                .orElse(null);
        if (art == null) {
            return null;
        }
        List<Erwartung> alle = erwartungen.liste(auftrag.ich(), Vorfilter.FUER_MICH).stream()
                .filter(erwartung -> art.equals(ALLE) || erwartung.art().equals(art))
                .toList();
        List<Erwartung> erwartet = alle.stream()
                .filter(erwartung -> erwartung.zustand() == Zustand.ERWARTET)
                .toList();
        if (erwartet.isEmpty()) {
            long vorschlaege = alle.stream()
                    .filter(erwartung -> erwartung.zustand() == Zustand.VORSCHLAG)
                    .count();
            return auskunft(Text.von("chat.erwartung.nichts", "art", art, "vorschlaege", vorschlaege), List.of());
        }
        List<Luecke> luecken = erwartet.stream()
                .flatMap(erwartung -> erwartung.fehlt().stream().map(tag -> new Luecke(erwartung, tag)))
                .sorted(Comparator.comparing(Luecke::tag).reversed())
                .toList();
        if (luecken.isEmpty()) {
            return auskunft(Text.von("chat.erwartung.fehltNichts", "art", art), List.of());
        }
        List<Luecke> genannt = luecken.stream().limit(GENANNT_HOECHSTENS).toList();
        return auskunft(
                Text.von(
                        "chat.erwartung.liste",
                        "anzahl",
                        luecken.size(),
                        "zeilen",
                        genannt.stream().map(FehlendesZeigen::zeile).toList()),
                genannt);
    }

    private static String art(String was) {
        String klein = was.toLowerCase(Locale.GERMAN);
        return ARTEN.entrySet().stream()
                .filter(art -> klein.startsWith(art.getKey()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(ALLE);
    }

    private static Auskunft auskunft(Text text, List<Luecke> luecken) {
        return new Auskunft(
                text,
                luecken.stream()
                        .map(luecke -> luecke.erwartung().dokument())
                        .distinct()
                        .toList(),
                List.of(),
                Sprungziel.REGELMAESSIG);
    }

    private static Text zeile(Luecke luecke) {
        return Text.von(
                "chat.erwartung.zeile",
                "art",
                luecke.erwartung().art(),
                "absender",
                luecke.erwartung().absender(),
                "tag",
                TAG.format(luecke.tag()),
                "nummer",
                Long.toString(luecke.erwartung().dokument().nummer()));
    }
}
