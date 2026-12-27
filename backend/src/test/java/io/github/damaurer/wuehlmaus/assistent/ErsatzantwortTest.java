package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Fragedeutung.Suchauftrag;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ErsatzantwortTest {

    private static final Vorlage VORLAGE = new Vorlage(List.of(
            "[1] Abrechnung 2024, gehört allen\nSeite 1:\nAbfallgebühr | 171,60 EUR\nWasser | 318,25 EUR",
            "",
            "[3] Abrechnung 2025, gehört allen\nSeite 1:\nAbfallgebühr | 178,80 EUR\nVerbrauch | 90 kWh"));

    private static String antwort(String art, List<Object> zitate, String rechnung, List<String> werte, String text) {
        return new JsonMapper()
                .writeValueAsString(
                        Map.of("art", art, "zitate", zitate, "rechnung", rechnung, "werte", werte, "antwort", text));
    }

    private static Object zitat(int dokument, String zeile) {
        return Map.of("dokument", dokument, "zeile", zeile);
    }

    private static Ersatzantwort lies(String antwort) {
        return lies(antwort, "", Set.of());
    }

    private static Ersatzantwort lies(String antwort, String gesucht, Set<Integer> jahre) {
        return Ersatzantwort.lies(antwort, VORLAGE, new Suchauftrag(gesucht, Set.of(), jahre, false))
                .orElseThrow();
    }

    private static List<String> markiert(Ersatzantwort antwort) {
        return Antwortpruefung.pruefe(antwort.text(), antwort.belege(), antwort.gerechnet()).unbelegt().stream()
                .map(m -> antwort.text().substring(m.anfang(), m.ende()))
                .toList();
    }

    @Test
    void nurWasImZitatStehtGiltAlsBelegt() {
        Ersatzantwort richtig = lies(antwort(
                "frage", List.of(zitat(1, "Abfallgebühr 171,60 EUR")), "keine", List.of(), "Es sind 171,60 €."));
        assertThat(richtig.text()).isEqualTo("Es sind 171,60 €.\n„Abfallgebühr 171,60 EUR“ [1]");
        assertThat(markiert(richtig)).isEmpty();

        Ersatzantwort andereZeile = lies(antwort(
                "frage", List.of(zitat(1, "Abfallgebühr 171,60 EUR")), "keine", List.of(), "Es sind 318,25 €."));
        assertThat(markiert(andereZeile)).containsExactly("318,25");
    }

    @Test
    void einZitatAusEinemAnderenDokumentBekommtDessenNummer() {
        assertThat(lies(antwort(
                                "frage",
                                List.of(zitat(1, "Abfallgebühr | 178,80")),
                                "keine",
                                List.of(),
                                "178,80 EUR [1]"))
                        .text())
                .isEqualTo("178,80 EUR\n„Abfallgebühr | 178,80“ [3]");
    }

    @Test
    void ohneEchtesZitatIstNichtsGefunden() {
        for (List<Object> zitate : List.of(List.<Object>of(), List.of(zitat(1, "Kaltmiete 700 EUR")))) {
            assertThat(lies(antwort("frage", zitate, "keine", List.of(), "Es sind 700 EUR."))
                            .text())
                    .isEqualTo(Antwortpruefung.NICHTS_GEFUNDEN);
        }
        assertThat(lies(antwort("gruss", List.of(), "keine", List.of(), "Es sind 700 EUR."))
                        .text())
                .isEqualTo(Antwortpruefung.NICHTS_GEFUNDEN);
        assertThat(lies(antwort("gruss", List.of(), "keine", List.of(), "Gern geschehen."))
                        .text())
                .isEqualTo("Gern geschehen.");
    }

    @Test
    void einZitatMitVerrutschterZahlGiltNicht() {
        assertThat(lies(antwort("frage", List.of(zitat(1, "Wasser 3.182,5 EUR")), "keine", List.of(), "3.182,5 EUR"))
                        .text())
                .isEqualTo(Antwortpruefung.NICHTS_GEFUNDEN);
    }

    @Test
    void nurZitateMitEinerZahlAusDerAntwortBleiben() {
        List<Object> zitate = List.of(zitat(1, "Abfallgebühr 171,60 EUR"), zitat(1, "Wasser 318,25 EUR"));
        assertThat(lies(antwort("frage", zitate, "keine", List.of(), "Es sind 318,25 €."))
                        .text())
                .isEqualTo("Es sind 318,25 €.\n„Wasser 318,25 EUR“ [1]");
        assertThat(lies(antwort("frage", zitate, "keine", List.of(), "Es geht um Wasser."))
                        .text())
                .contains("171,60", "318,25");
    }

    @Test
    void wiederholtDasModellNurDieFrageIstNichtsGefunden() {
        assertThat(lies(antwort(
                                "frage",
                                List.of(zitat(1, "Wasser 318,25 EUR")),
                                "keine",
                                List.of(),
                                "Du fragst nach deiner Reisepassnummer."))
                        .text())
                .isEqualTo(Antwortpruefung.NICHTS_GEFUNDEN);
    }

    @Test
    void einZitatAusEinemAnderenJahrGiltNicht() {
        String antwort =
                antwort("frage", List.of(zitat(1, "Wasser 318,25 EUR")), "keine", List.of(), "Es sind 318,25 EUR.");
        assertThat(lies(antwort, "Wasser 2025", Set.of(2025)).text()).isEqualTo(Antwortpruefung.NICHTS_GEFUNDEN);
        assertThat(lies(antwort, "Wasser 2023 und 2024", Set.of(2023, 2024)).text())
                .startsWith("Es sind 318,25 EUR.");
    }

    @Test
    void kommtDasGefragteNirgendsVorStehtDasDabei() {
        String antwort =
                antwort("frage", List.of(zitat(1, "Wasser 318,25 EUR")), "keine", List.of(), "Es sind 318,25 EUR.");
        assertThat(lies(antwort, "Was kostet die Rechtsschutzversicherung?", Set.of())
                        .hinweis())
                .isEqualTo(Text.von("chat.hinweis.kommtNichtVor", "woerter", "„Rechtsschutzversicherung“"));
        assertThat(lies(antwort, "Was kosten die Abfallgebühren?", Set.of()).hinweis())
                .isNull();
    }

    @Test
    void gerechnetWirdMitDenZitiertenWerten() {
        List<Object> zitate = List.of(zitat(1, "Abfallgebühr | 171,60 EUR"), zitat(3, "Abfallgebühr | 178,80 EUR"));
        List<String> werte = List.of("171,60 EUR", "178,80 EUR");
        Ersatzantwort antwort = lies(antwort("frage", zitate, "differenz", werte, "Sie stieg um ERGEBNIS."));
        assertThat(antwort.text()).isEqualTo("""
                Sie stieg um 7,20 EUR (178,80 EUR − 171,60 EUR).
                „Abfallgebühr | 171,60 EUR“ [1]
                „Abfallgebühr | 178,80 EUR“ [3]""");
        assertThat(markiert(antwort)).isEmpty();

        // Was das Modell selbst rechnet, bleibt markiert, solange es nicht stimmt.
        Ersatzantwort selbst = lies(antwort("frage", zitate, "summe", werte, "Zusammen 349,40 EUR."));
        assertThat(selbst.text()).contains("= 350,40 EUR (171,60 EUR + 178,80 EUR)");
        assertThat(markiert(selbst)).containsExactly("349,40");

        Ersatzantwort erfunden =
                lies(antwort("frage", zitate, "summe", List.of("171,60 EUR", "9,00 EUR"), "Zusammen ERGEBNIS."));
        assertThat(erfunden.text()).startsWith("„Abfallgebühr | 171,60 EUR“ [1]");
        assertThat(erfunden.hinweis()).isEqualTo(Text.von("chat.hinweis.nichtGerechnet"));
    }

    @Test
    void nurGleicheEinheitenLassenSichVerrechnen() {
        assertThat(Rechnung.aus(Rechnung.Art.SUMME, List.of("1.000,50 €", "2 EUR", "3 Euro")))
                .isEqualTo(new Rechnung("1.005,50 EUR", "1.000,50 EUR + 2 EUR + 3 EUR"));
        assertThat(Rechnung.aus(Rechnung.Art.SUMME, List.of("90 kWh", "2 EUR"))).isNull();
        assertThat(Rechnung.aus(Rechnung.Art.DIFFERENZ, List.of("3 EUR", "2 EUR", "1 EUR")))
                .isNull();
        assertThat(Rechnung.aus(Rechnung.Art.SUMME, List.of("01.02.2025", "2"))).isNull();
        assertThat(Rechnung.aus(Rechnung.Art.KEINE, List.of("1", "2"))).isNull();
    }

    @Test
    void einenNichtErkanntenAuftragErkenntDieApp() {
        String antwort = antwort("frage", List.of(), "keine", List.of(), "Du fragst nach Dokument 12.");
        assertThat(lies(antwort, "Dokument 12 kann weg", Set.of()).auftrag()).isTrue();
        for (String frage : List.of("Kann Dokument 12 weg?", "Steuernummer Mira", "Such die Rechnung vom Zahnarzt")) {
            assertThat(lies(antwort, frage, Set.of()).text()).isEqualTo(Antwortpruefung.NICHTS_GEFUNDEN);
        }
    }

    @Test
    void dasMonatsendeStehtAlsDatumDabei() {
        assertThat(monatsende("Kontostand Ende Februar 2024 und Ende September 2025"))
                .isEqualTo("\n\nEnde Februar 2024 ist der 29.02.2024.\n\nEnde September 2025 ist der 30.09.2025.");
        assertThat(monatsende("Kontostand im September 2025")).isEmpty();
    }

    private static String monatsende(String frage) {
        return Grundlagen.monatsende(new Suchauftrag(frage, Set.of(), Set.of(), false));
    }

    @Test
    void einAuftragHatKeinenText() {
        assertThat(lies(antwort("auftrag", List.of(), "keine", List.of(), "Ist erledigt.")))
                .isEqualTo(new Ersatzantwort(true, "", Vorlage.LEER, "", null));
        assertThat(lies(antwort(
                                "auftrag",
                                List.of(zitat(1, "Wasser 318,25 EUR")),
                                "keine",
                                List.of(),
                                "Es sind 318,25 EUR."))
                        .auftrag())
                .as("Die Antwort steht im Dokument, also war es eine Frage")
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Die Antwort ist 7.", "{\"art\": \"frage\", \"zitate\": [", "null", "[]", "{}"})
    void anderesAlsDasFormatIstKeineAntwort(String antwort) {
        assertThat(Ersatzantwort.lies(antwort, VORLAGE, null)).isEmpty();
    }
}
