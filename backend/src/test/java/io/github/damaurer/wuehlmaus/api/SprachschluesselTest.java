package io.github.damaurer.wuehlmaus.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Was die Oberfläche zeigt, steht als Schlüssel im Quelltext und als Satz in der Sprachdatei. */
class SprachschluesselTest {

    private static final Pattern TEXT = Pattern.compile("\\bText\\.von\\(\\s*(\"([^\"]*)\")?");
    private static final Pattern PLATZHALTER = Pattern.compile("\\{(\\w+)[,}]");
    private static final Pattern KOMMENTAR = Pattern.compile("/\\*.*?\\*/|(?m)(?:^|\\s)//[^\n]*", Pattern.DOTALL);
    private static final Pattern ZEICHENKETTE =
            Pattern.compile("\"\"\"(.*?)\"\"\"|\"((?:[^\"\\\\\n]|\\\\.)*)\"", Pattern.DOTALL);
    /** Endet wie ein Satz oder besteht aus mehreren Wörtern, das erste großgeschrieben. */
    private static final Pattern SATZ = Pattern.compile(
            "\\W*\\p{Lu}[\\p{L}]*[ ,].*[.!?…]\\W*|\\p{Lu}\\p{L}+(?: [\\p{L}„“]+){2,}.*", Pattern.DOTALL);
    /** Protokoll und Ausnahmen sieht nur, wer den Betrieb betreut. Beispiele sind Aufträge, die der Chat versteht. */
    private static final Pattern NICHT_IN_DER_OBERFLAECHE = Pattern.compile(
            "\\bLOG\\.|System\\.(?:out|err)|\\bthrow |Exception\\(|NichtErreichbar\\(|super\\(|BEISPIEL =|beispiele\\(\\) \\{");
    /**
     * Hier geht deutscher Text an das LLM oder ist seine Antwort, er beschreibt eine Bibliothek oder gehört zum Text
     * eines Dokuments.
     */
    private static final Set<String> BLEIBT_DEUTSCH = Set.of(
            "Antworten.java",
            "Antwortentwurf.java",
            "Ersatzantwort.java",
            "Antwortpruefung.java",
            // Briefe an andere sind immer deutsch, ebenso Steuermappe und Notfallmappe zum Weitergeben.
            "Brieftexte.java",
            "Mappendruck.java",
            "Inhaltsverzeichnis.java",
            "Steuerpaket.java",
            "Grundlagen.java",
            "CamtLeser.java",
            "CiiRechnung.java",
            "ERechnungLeser.java",
            "Feldanfrage.java",
            "Rechnungsansicht.java",
            "Rechnungsfakten.java",
            "UblRechnung.java",
            "Textlaenge.java",
            "Umwandler.java",
            "Verbindungstest.java");

    @Test
    void jederTextStehtInDerDeutschenSprachdatei() {
        Set<String> schluessel = new TreeSet<>();
        jedeQuelle((datei, quelltext) -> {
            Matcher text = TEXT.matcher(quelltext);
            while (text.find()) {
                if (!datei.equals("Text.java")) {
                    assertThat(text.group(2))
                            .as("%s: Den Schlüssel als Zeichenkette in Text.von schreiben", datei)
                            .isNotNull();
                    schluessel.add(text.group(2));
                }
            }
        });

        assertThat(schluessel).hasSizeGreaterThan(100);
        assertThat(Deutsch.SPRACHDATEI.keySet())
                .as("In frontend/src/sprachen/de.json fehlt ein Text")
                .containsAll(schluessel);
    }

    @Test
    void jederWertHatEinenPlatzhalterUndUmgekehrt() {
        jedeQuelle((datei, quelltext) -> {
            Matcher text = TEXT.matcher(quelltext);
            while (text.find()) {
                String muster = Deutsch.SPRACHDATEI.get(text.group(2));
                if (muster == null) {
                    continue;
                }
                String aufruf = bisZurKlammer(quelltext, text.end());
                PLATZHALTER
                        .matcher(muster)
                        .results()
                        .map(m -> m.group(1))
                        .forEach(name -> assertThat(aufruf)
                                .as("%s: Zu %s fehlt der Wert für {%s}", datei, text.group(2), name)
                                .contains("\"" + name + "\""));
            }
        });
    }

    @Test
    void keinFertigerSatzStehtImQuelltext() {
        jedeQuelle((datei, quelltext) -> {
            if (!BLEIBT_DEUTSCH.contains(datei)) {
                assertThat(saetze(quelltext))
                        .as("%s: Der Satz gehört in frontend/src/sprachen/de.json, hierher Text.von(…)", datei)
                        .isEmpty();
            }
        });
    }

    @Test
    void erkenntFertigeSaetze() {
        assertThat(saetze("""
                class Beispiel {
                    // "Das hier ist nur ein Kommentar."
                    String a = "Das Dokument fehlt.";
                    String b() { return "Bitte noch einmal versuchen"; }
                    void c() { LOG.info("Das Lesen ist fertig."); }
                    String d = "select 1";
                }
                """)).containsExactly("Das Dokument fehlt.", "Bitte noch einmal versuchen");
    }

    private static List<String> saetze(String quelltext) {
        return Stream.of(KOMMENTAR.matcher(quelltext).replaceAll("").split("(?<=;)\\s+|\\}\\s*\\n"))
                .filter(anweisung ->
                        !NICHT_IN_DER_OBERFLAECHE.matcher(anweisung).find())
                .flatMap(anweisung -> ZEICHENKETTE.matcher(anweisung).results())
                .map(fund -> fund.group(1) != null ? fund.group(1) : fund.group(2))
                .filter(text -> SATZ.matcher(text).matches())
                .toList();
    }

    private static String bisZurKlammer(String quelltext, int ab) {
        int tiefe = 1;
        int ende = ab;
        while (tiefe > 0) {
            char zeichen = quelltext.charAt(ende++);
            tiefe += zeichen == '(' ? 1 : zeichen == ')' ? -1 : 0;
        }
        return quelltext.substring(ab, ende);
    }

    private static void jedeQuelle(Pruefung pruefung) {
        try (Stream<Path> dateien = Files.walk(Path.of("src/main/java"))) {
            dateien.filter(datei -> datei.toString().endsWith(".java")).forEach(datei -> {
                try {
                    pruefung.pruefe(datei.getFileName().toString(), Files.readString(datei));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private interface Pruefung {
        void pruefe(String datei, String quelltext);
    }
}
