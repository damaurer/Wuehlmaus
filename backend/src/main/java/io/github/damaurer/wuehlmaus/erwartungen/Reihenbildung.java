package io.github.damaurer.wuehlmaus.erwartungen;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import io.github.damaurer.wuehlmaus.erwartungen.Reihendokument.Nummernart;
import io.github.damaurer.wuehlmaus.erwartungen.Reihendokument.Reihe;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Welche Dokumente dieselbe Reihe bilden: gleicher Absender, gleiche Art, gleicher Besitz. Führt jemand bei derselben
 * Bank zwei Konten, trennt sie die Nummer. Sonst fiele nicht auf, wenn der Auszug des einen fehlt.
 */
final class Reihenbildung {

    private static final Pattern RECHTSFORM = Pattern.compile(
            "\\b(?:gmbh|mbh|ggmbh|ag|se|kg|kgaa|ohg|gbr|ug|haftungsbeschränkt|co|eg|ev|e\\. ?v|e\\. ?k|ek)\\b\\.?",
            Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern KEIN_BUCHSTABE = Pattern.compile("[^\\p{L}\\p{N}]");

    private record Schluessel(String absender, String art) {}

    private Reihenbildung() {}

    /** Mögliche Reihen je Absender und Art, noch ohne Besitz und Nummern. */
    static Collection<List<Reihendokument>> gleichartige(Collection<Reihendokument> dokumente) {
        return dokumente.stream()
                .collect(groupingBy(
                        dokument -> new Schluessel(name(dokument.absender()), dokument.art()),
                        LinkedHashMap::new,
                        toList()))
                .values();
    }

    /** @param gleichartige aus {@link #gleichartige}, jetzt mit Nummern */
    static List<Reihe> trenne(List<Reihendokument> gleichartige) {
        Map<String, List<Reihendokument>> jeBesitz =
                gleichartige.stream().collect(groupingBy(Reihendokument::besitz, LinkedHashMap::new, toList()));
        List<Reihendokument> offen = jeBesitz.size() == 1 ? List.of() : jeBesitz.getOrDefault("", List.of());
        return jeBesitz.values().stream()
                .filter(dokumente -> dokumente != offen)
                .flatMap(dokumente -> nachNummer(dokumente, tage(offen)))
                .toList();
    }

    /** „Stadtwerke Musterstadt“ und „Stadtwerke Musterstadt GmbH“ sind derselbe Absender. */
    private static String name(String absender) {
        String klein = absender.toLowerCase(Locale.GERMAN);
        String ohne =
                KEIN_BUCHSTABE.matcher(RECHTSFORM.matcher(klein).replaceAll("")).replaceAll("");
        return ohne.isEmpty() ? klein : ohne;
    }

    private static Stream<Reihe> nachNummer(List<Reihendokument> dokumente, List<LocalDate> unklar) {
        for (Nummernart art : Nummernart.values()) {
            Map<String, List<Reihendokument>> jeNummer = dokumente.stream()
                    .filter(dokument -> dokument.nummern().containsKey(art))
                    .sorted(Comparator.comparing(Reihendokument::tag))
                    .collect(groupingBy(dokument -> dokument.nummern().get(art), LinkedHashMap::new, toList()));
            // Eine Nummer, die nur einmal vorkommt, ist eher falsch gelesen als eine zweite Reihe.
            jeNummer.values().removeIf(gruppe -> gruppe.size() < 2);
            List<List<Reihendokument>> reihen = verbinde(jeNummer.values());
            if (reihen.size() > 1) {
                List<LocalDate> dazu = Stream.concat(
                                unklar.stream(),
                                dokumente.stream()
                                        .filter(dokument -> reihen.stream().noneMatch(r -> r.contains(dokument)))
                                        .map(Reihendokument::tag))
                        .toList();
                return reihen.stream()
                        .map(reihe ->
                                new Reihe(reihe, dazu, reihe.getLast().nummern().get(art)));
            }
        }
        return Stream.of(new Reihe(dokumente, unklar, null));
    }

    /** Kommt eine Nummer erst, nachdem eine andere aufgehört hat, geht dieselbe Reihe mit neuer Nummer weiter. */
    private static List<List<Reihendokument>> verbinde(Collection<List<Reihendokument>> gruppen) {
        List<List<Reihendokument>> reihen = new ArrayList<>();
        for (List<Reihendokument> gruppe : gruppen) {
            LocalDate beginn = gruppe.getFirst().tag();
            reihen.stream()
                    .filter(reihe -> reihe.getLast().tag().isBefore(beginn))
                    .max(Comparator.comparing(reihe -> reihe.getLast().tag()))
                    .ifPresentOrElse(reihe -> reihe.addAll(gruppe), () -> reihen.add(new ArrayList<>(gruppe)));
        }
        return reihen;
    }

    private static List<LocalDate> tage(List<Reihendokument> dokumente) {
        return dokumente.stream().map(Reihendokument::tag).toList();
    }
}
