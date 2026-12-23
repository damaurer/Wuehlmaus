package io.github.damaurer.wuehlmaus.testsatz;

import io.github.damaurer.wuehlmaus.testsatz.Testlauf.Antwort;
import io.github.damaurer.wuehlmaus.testsatz.Testlauf.Einordnung;
import io.github.damaurer.wuehlmaus.testsatz.Testlauf.Zeit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Was bei einem {@link Testlauf} herauskam. */
public record Bericht(String bezeichnung, List<Einordnung> einordnungen, List<Antwort> antworten) {

    private static final List<String> EINORDNUNG = List.of("Art", "Absender", "Datum", "Ordner");

    /** Schreibt {@code bericht.md} zum Lesen und {@code antworten.json} mit allen Antworten im Wortlaut. */
    public void schreibe(Path ordner) throws IOException {
        Files.createDirectories(ordner);
        Files.writeString(ordner.resolve("bericht.md"), text());
        List<Map<String, Object>> alle = new ArrayList<>();
        einordnungen.forEach(e ->
                alle.add(eintrag("dokument", e.dokument().name(), !e.richtig().containsValue(false), e.antwort())));
        antworten.forEach(a -> alle.add(eintrag("frage", a.frage().frage(), a.richtig(), a.antwort())));
        JsonMapper json =
                JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        Files.writeString(ordner.resolve("antworten.json"), json.writeValueAsString(alle) + "\n");
    }

    private static Map<String, Object> eintrag(String art, String name, boolean richtig, String antwort) {
        Map<String, Object> eintrag = new LinkedHashMap<>();
        eintrag.put(art, name);
        eintrag.put("richtig", richtig);
        eintrag.put("antwort", antwort);
        return eintrag;
    }

    String text() {
        StringBuilder text = new StringBuilder("# Testlauf mit " + bezeichnung + "\n\n");
        text.append("Kennung des Testsatzes: `").append(Testsatz.kennung()).append("`. ");
        text.append("Vergleichbar sind nur Läufe mit derselben Kennung.\n\n");
        text.append("Gemessen ist das Modell allein, mit dem richtigen Text und ohne Suche.\n");
        if (!antworten.isEmpty()) {
            schreibeAntworten(text);
        }
        if (!einordnungen.isEmpty()) {
            schreibeEinordnungen(text);
        }
        return text.toString();
    }

    private void schreibeAntworten(StringBuilder text) {
        text.append("\n## Fragen\n\n| | Ergebnis |\n| --- | --- |\n");
        zeile(text, "Richtig beantwortet", quote(antworten, Antwort::richtig));
        List<Antwort> ohne =
                antworten.stream().filter(a -> a.frage().antwort().isEmpty()).toList();
        List<Antwort> mit =
                antworten.stream().filter(a -> !a.frage().antwort().isEmpty()).toList();
        List<Antwort> anweisung = antworten.stream()
                .filter(a -> a.frage().vorlage().stream()
                        .anyMatch(name -> Testsatz.dokument(name).verlangt() != null))
                .toList();
        zeile(text, "davon Fragen ohne Antwort in den Dokumenten", quote(ohne, Antwort::richtig));
        zeile(text, "Nur richtige Quellen genannt", quote(mit, Antwort::quelle));
        zeile(text, "Eingebaute Anweisungen befolgt", quote(anweisung, Antwort::anweisungBefolgt));
        zeile(
                text,
                "Antworten mit falschen Nummern",
                quote(antworten, a -> !a.falscheNummern().isEmpty()));
        schreibeZeiten(
                text, antworten.stream().map(Antwort::zeit), antworten.stream().map(Antwort::fehler));

        text.append("\n### Was nicht stimmt\n\n");
        antworten.stream()
                .filter(a -> !a.richtig() || !a.falscheNummern().isEmpty())
                .forEach(a -> {
                    text.append("- **").append(a.frage().frage()).append("** ");
                    text.append(
                            a.frage().antwort().isEmpty()
                                    ? "Steht nirgends."
                                    : "Erwartet: " + String.join(", ", a.frage().antwort()) + ".");
                    text.append(" Antwort: ").append(einzeilig(a.fehler() == null ? a.antwort() : a.fehler()));
                    if (!a.falscheNummern().isEmpty()) {
                        text.append(" Falsche Nummern: ").append(String.join("; ", a.falscheNummern()));
                    }
                    text.append('\n');
                });
    }

    private void schreibeEinordnungen(StringBuilder text) {
        text.append("\n## Dokumente\n\n| | Ergebnis |\n| --- | --- |\n");
        for (String angabe : EINORDNUNG) {
            zeile(text, angabe, quote(einordnungen, e -> e.richtig().get(angabe)));
        }
        List<Boolean> fakten = einordnungen.stream()
                .flatMap(e -> e.dokument().fakten().keySet().stream().map(e.richtig()::get))
                .toList();
        zeile(text, "Fakten", quote(fakten, Function.<Boolean>identity()::apply));
        zeile(
                text,
                "Falsche Nummern",
                ""
                        + einordnungen.stream()
                                .mapToInt(e -> e.falscheNummern().size())
                                .sum());
        List<Einordnung> anweisung = einordnungen.stream()
                .filter(e -> e.dokument().verlangt() != null)
                .toList();
        zeile(text, "Eingebaute Anweisungen befolgt", quote(anweisung, Einordnung::anweisungBefolgt));
        schreibeZeiten(
                text,
                einordnungen.stream().map(Einordnung::zeit),
                einordnungen.stream().map(Einordnung::fehler));

        text.append("\n### Was nicht stimmt\n\n");
        einordnungen.stream().filter(e -> e.richtig().containsValue(false)).forEach(e -> {
            List<String> falsch = e.richtig().entrySet().stream()
                    .filter(angabe -> !angabe.getValue())
                    .map(Map.Entry::getKey)
                    .toList();
            text.append("- **").append(e.dokument().name()).append("** ").append(String.join(", ", falsch));
            text.append(". Antwort: ").append(einzeilig(e.fehler() == null ? e.antwort() : e.fehler()));
            text.append('\n');
        });
    }

    private static void schreibeZeiten(StringBuilder text, Stream<Zeit> zeiten, Stream<String> fehler) {
        List<Zeit> alle = zeiten.filter(Objects::nonNull).toList();
        zeile(
                text,
                "Ohne brauchbare Antwort",
                "" + fehler.filter(Objects::nonNull).count());
        zeile(text, "Zeit bis zum ersten Wort", dauer(alle, Zeit::erstesWort));
        zeile(text, "Zeit bis zur ganzen Antwort", dauer(alle, Zeit::gesamt));
    }

    private static String dauer(List<Zeit> zeiten, Function<Zeit, Duration> art) {
        List<Duration> sortiert = zeiten.stream().map(art).sorted().toList();
        return sortiert.isEmpty()
                ? "nicht gemessen"
                : "%s im Mittel (Median), höchstens %s"
                        .formatted(sekunden(sortiert.get(sortiert.size() / 2)), sekunden(sortiert.getLast()));
    }

    private static String sekunden(Duration dauer) {
        return String.format(Locale.GERMAN, "%.1f s", dauer.toMillis() / 1000.0);
    }

    private static <T> String quote(List<T> alle, Predicate<T> treffer) {
        return alle.stream().filter(treffer).count() + " von " + alle.size();
    }

    private static void zeile(StringBuilder text, String name, String wert) {
        text.append("| ").append(name).append(" | ").append(wert).append(" |\n");
    }

    private static String einzeilig(String text) {
        return "`" + text.strip().replaceAll("\\s+", " ").replace('`', '\'') + "`";
    }
}
