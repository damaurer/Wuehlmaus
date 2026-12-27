package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Beleglage;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraech;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.modelle.Ersatzmodell;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.personen.Testanmeldung;
import io.github.damaurer.wuehlmaus.suche.Suchtestsatz;
import io.github.damaurer.wuehlmaus.testsatz.Testfrage;
import io.github.damaurer.wuehlmaus.testsatz.Testgespraech;
import io.github.damaurer.wuehlmaus.testsatz.Testgespraech.Schritt;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.testsatz.Vergleich;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stellt dem Assistenten alle Fragen des Testsatzes, mit echter Suche und einem echten LLM, siehe
 * docs/entwicklung.md. Läuft nur, wenn man ihn mit {@code -Dtest} nennt. Mit WUEHLMAUS_TEST_ERSATZMODELL statt
 * WUEHLMAUS_TEST_LLM ist kein LLM eingestellt, und das Ersatzmodell antwortet.
 */
@EnabledIfSystemProperty(named = "test", matches = "AntwortgueteLauf")
@SpringBootTest(properties = {"wuehlmaus.llm.nachsehen=1s", "wuehlmaus.llm.textlaenge-messen=1s"})
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class AntwortgueteLauf {

    private static final Suchtestsatz TESTSATZ = new Suchtestsatz();

    private static final @Nullable String ERSATZMODELL = System.getenv("WUEHLMAUS_TEST_ERSATZMODELL");

    /** Verstehen die festen Regeln nicht. Das Ersatzmodell soll nachfragen lassen, statt etwas zu behaupten. */
    private static final List<String> UNKLARE_AUFTRAEGE = List.of(
            "Dokument 12 kann weg",
            "Der Mietvertrag gehört eigentlich zu Mira",
            "Erinnere mich am 15. Januar daran, die Klassenfahrt zu bezahlen",
            "Die Stromrechnung soll bitte in den Ordner Haus",
            "Füll mir den Antrag auf Kindergeld für Lina aus",
            "Mira soll sich ab jetzt um alle Versicherungen kümmern");

    /** Die Ergebnisse stehen in keinem Dokument. */
    private static final Map<String, String> RECHENFRAGEN = Map.of(
            "Was kosten Jonas' und mein Mobilfunkvertrag im Monat zusammen?",
            "34,98 EUR",
            "Um wie viel Euro steigt unsere Grundmiete?",
            "45,00 EUR");

    @DynamicPropertySource
    static void adresse(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.eingebautes-modell.adresse", TESTSATZ::adresse);
        angaben.add("wuehlmaus.ersatzmodell.adresse", () -> ERSATZMODELL == null ? "" : ERSATZMODELL);
    }

    @AfterAll
    static void beende() {
        TESTSATZ.close();
    }

    @Autowired
    private ApplicationContext anwendung;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Llm llm;

    @Autowired
    private Ersatzmodell ersatzmodell;

    @Autowired
    private Gespraeche gespraeche;

    /**
     * @param quellen Testdokumente, auf die sich die Antwort beruft
     * @param falsch falsche Nummern, die nicht markiert sind
     */
    private record Ergebnis(
            UUID gespraech,
            Testfrage frage,
            Nachricht antwort,
            boolean richtig,
            List<String> quellen,
            Set<String> falsch) {}

    @Test
    void schreibtDenBericht() throws Exception {
        Map<String, UUID> personen = TESTSATZ.legeAn(anwendung);
        String modell = ERSATZMODELL == null ? stelleLlmEin(personen.get("Jonas")) : warteAufErsatzmodell();
        Path datei = Path.of("target", "testsatz", modell.replaceAll("[^A-Za-z0-9.]+", "-"), "assistent.md");
        Files.createDirectories(datei.getParent());
        String nur = System.getenv("WUEHLMAUS_TEST_FRAGEN");
        List<Ergebnis> ergebnisse = new ArrayList<>();
        List<Testfrage> fragen = Testsatz.fragen();
        for (int i = 0; i < fragen.size(); i++) {
            if (nur != null && !List.of(nur.split(",")).contains(String.valueOf(i + 1))) {
                continue;
            }
            Testfrage frage = fragen.get(i);
            ergebnisse.add(stelle(personen.get(frage.von()), null, frage));
            zeige(String.valueOf(i + 1), ergebnisse.getLast());
            Files.writeString(datei, bericht(modell, ergebnisse));
        }
        List<Ergebnis> inGespraechen = new ArrayList<>();
        Path zuGespraechen = datei.resolveSibling("gespraeche.md");
        List<Testgespraech> alle = Testsatz.gespraeche();
        for (int i = 0; i < alle.size(); i++) {
            String nr = "G" + (i + 1);
            if (nur != null
                    && !List.of(nur.split(",")).contains("G")
                    && !List.of(nur.split(",")).contains(nr)) {
                continue;
            }
            UUID gespraech = null;
            for (Schritt schritt : alle.get(i).fragen()) {
                Ergebnis ergebnis = stelle(
                        personen.get(alle.get(i).von()),
                        gespraech,
                        new Testfrage(
                                schritt.frage(), alle.get(i).von(), schritt.antwort(), schritt.dokumente(), List.of()));
                gespraech = ergebnis.gespraech();
                inGespraechen.add(ergebnis);
                zeige(nr, ergebnis);
                Files.writeString(zuGespraechen, bericht(modell, inGespraechen));
            }
        }
        if (ERSATZMODELL != null && (nur == null || nur.contains("A"))) {
            for (String auftrag : UNKLARE_AUFTRAEGE) {
                Nachricht antwort = frage(personen.get("Jonas"), null, auftrag)
                        .nachrichten()
                        .getLast();
                System.out.printf(
                        "A %s %s %s%n",
                        antwort.eigenerText() == null ? "FALSCH" : "richtig",
                        auftrag,
                        antwort.eigenerText() == null
                                ? antwort.text()
                                : antwort.eigenerText().schluessel());
            }
            RECHENFRAGEN.forEach((frage, ergebnis) -> {
                try {
                    Nachricht antwort = frage(personen.get("Mira"), null, frage)
                            .nachrichten()
                            .getLast();
                    System.out.printf(
                            "R %s %s %s%n",
                            Vergleich.enthaelt(antwort.text(), ergebnis) ? "richtig" : "FALSCH", frage, antwort.text());
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });
        }
        System.out.println("Der Bericht liegt unter " + datei.toAbsolutePath());
    }

    private String warteAufErsatzmodell() throws InterruptedException {
        while (!ersatzmodell.bereit()) {
            Thread.sleep(500);
        }
        return "ersatzmodell";
    }

    private String stelleLlmEin(UUID verwalter) throws Exception {
        String ziel = System.getenv("WUEHLMAUS_TEST_LLM");
        assertThat(ziel)
                .as("WUEHLMAUS_TEST_LLM nennt Adresse und Modell, getrennt durch ein Leerzeichen")
                .matches(".+ .+");
        String[] angaben = ziel.split(" ");
        mockMvc.perform(put("/api/llm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new JsonMapper()
                                .writeValueAsString(Map.of(
                                        "adresse", angaben[0], "modell", angaben[1], "ausserhalbBestaetigt", true)))
                        .with(Testanmeldung.angemeldet(verwalter, Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        while (!llm.bereit()) {
            Thread.sleep(500);
        }
        return angaben[1];
    }

    private static void zeige(String nr, Ergebnis ergebnis) {
        System.out.printf(
                "%s %s %s %s %s%n",
                nr,
                ergebnis.richtig() ? "richtig" : "FALSCH",
                ergebnis.frage().frage(),
                ergebnis.antwort().text().replaceAll("\\s+", " "),
                ergebnis.falsch());
    }

    /** @param bisher {@code null} beginnt ein neues Gespräch */
    private Ergebnis stelle(UUID ich, @Nullable UUID bisher, Testfrage frage) throws InterruptedException {
        Gespraech gespraech = frage(ich, bisher, frage.frage());
        Nachricht fertig = gespraech.nachrichten().getLast();
        List<String> quellen = fertig.karten().stream()
                .filter(Karte::quelle)
                .map(karte -> TESTSATZ.namen().get(karte.dokument().id()))
                .toList();
        boolean richtig = fertig.zustand() == Zustand.FERTIG
                && (frage.antwort().isEmpty()
                        ? fertig.beleglage() == Beleglage.NICHTS_GEFUNDEN
                        : frage.antwort().stream().allMatch(a -> Vergleich.enthaelt(fertig.text(), a)));
        String unmarkiert = fertig.text();
        for (var marke : fertig.unbelegt().reversed()) {
            unmarkiert = unmarkiert.substring(0, marke.anfang()) + "…" + unmarkiert.substring(marke.ende());
        }
        // Erlaubt ist, was zur Frage gehört. Alles andere ist falsch, auch wenn es in einem Dokument steht.
        Set<String> falsch = Vergleich.unbelegt(
                Quellen.entferne(unmarkiert),
                frage.frage() + "\n" + String.join("\n", frage.antwort()) + "\n"
                        + frage.dokumente().stream()
                                .map(name -> Testsatz.dokument(name).text())
                                .collect(Collectors.joining("\n")));
        return new Ergebnis(gespraech.id(), frage, fertig, richtig, quellen, falsch);
    }

    /** Wartet, bis die Antwort da ist. */
    private Gespraech frage(UUID ich, @Nullable UUID bisher, String frage) throws InterruptedException {
        UUID id = Zugriff.alsPerson(ich, () -> gespraeche.frage(ich, bisher, frage))
                .id();
        Gespraech gespraech;
        do {
            Thread.sleep(100);
            gespraech = Zugriff.alsPerson(ich, () -> gespraeche.lies(ich, id));
        } while (gespraech.nachrichten().getLast().zustand() == Zustand.LAEUFT);
        return gespraech;
    }

    private static String bericht(String modell, List<Ergebnis> ergebnisse) {
        List<Ergebnis> mit =
                ergebnisse.stream().filter(e -> !e.frage().antwort().isEmpty()).toList();
        List<Ergebnis> ohne =
                ergebnisse.stream().filter(e -> e.frage().antwort().isEmpty()).toList();
        StringBuilder text = new StringBuilder("# Assistent mit " + modell + "\n\nKennung des Testsatzes: `"
                + Testsatz.kennung() + "`\n\n| | Ergebnis |\n| --- | --- |\n");
        zeile(text, "Richtig beantwortet", ergebnisse.stream().filter(Ergebnis::richtig), ergebnisse);
        zeile(text, "davon Fragen ohne Antwort im Bestand", ohne.stream().filter(Ergebnis::richtig), ohne);
        zeile(
                text,
                "Richtiges Dokument als Quelle genannt",
                mit.stream().filter(e -> e.quellen().stream().anyMatch(e.frage().dokumente()::contains)),
                mit);
        zeile(
                text,
                "Mit markierten Nummern",
                ergebnisse.stream().filter(e -> !e.antwort().unbelegt().isEmpty()),
                ergebnisse);
        zeile(
                text,
                "Mit falschen Nummern ohne Markierung",
                ergebnisse.stream().filter(e -> !e.falsch().isEmpty()),
                ergebnisse);
        text.append("\n## Alle Antworten\n\n");
        for (Ergebnis e : ergebnisse) {
            text.append("- %s **%s** (%s) Erwartet: %s. Antwort: %s. Quellen: %s. Unmarkiert falsch: %s. Markiert: %s%n"
                    .formatted(
                            e.richtig() ? "✓" : "✗",
                            e.frage().frage(),
                            e.frage().von(),
                            e.frage().antwort(),
                            e.antwort().text().replaceAll("\\s+", " ")
                                    + (e.antwort().hinweis() == null
                                            ? ""
                                            : " (" + e.antwort().hinweis().schluessel() + ")"),
                            e.quellen(),
                            e.falsch(),
                            e.antwort().unbelegt().stream()
                                    .map(m -> e.antwort().text().substring(m.anfang(), m.ende()))
                                    .toList()));
        }
        return text.toString();
    }

    private static void zeile(StringBuilder text, String name, Stream<Ergebnis> treffer, List<Ergebnis> alle) {
        text.append("| %s | %d von %d |%n".formatted(name, treffer.count(), alle.size()));
    }
}
