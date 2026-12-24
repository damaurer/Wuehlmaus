package io.github.damaurer.wuehlmaus.fakten;

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.personen.Testanmeldung;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument.Wiedergabe;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.testsatz.Vergleich;
import io.github.damaurer.wuehlmaus.texte.Testlesung;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Liest die Fakten aller Testdokumente mit einem echten LLM aus, siehe docs/entwicklung.md. Läuft nur, wenn
 * man ihn mit {@code -Dtest} nennt.
 */
@EnabledIfSystemProperty(named = "test", matches = "FaktengueteLauf")
@SpringBootTest(properties = {"wuehlmaus.llm.nachsehen=1s", "wuehlmaus.llm.textlaenge-messen=1s"})
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class FaktengueteLauf {

    /** Wem die Konten im Testsatz gehören. Alle anderen sind fremd. */
    private static final Map<String, String> EIGENE_KONTEN = Map.of(
            "DE38009900014711001234", "Jonas",
            "DE39009900014711005678", "Mira",
            "DE20009900014711009900", "Gemeinsam");

    private static final Map<String, String> EIGENE_NUMMERN = Map.of(
            "04271635847", "Jonas",
            "06351829465", "Mira",
            "19821508154", "Jonas",
            "19821540732", "Mira");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Llm llm;

    @Autowired
    private Mustersuche mustersuche;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    @TempDir
    private Path ordner;

    private record Zeile(
            String art,
            @Nullable String bezeichnung,
            String wert,
            String vergleichswert,
            String pruefung,
            @Nullable Boolean fremd,
            @Nullable String person,
            @Nullable String ab,
            @Nullable String bis) {

        String wem() {
            return fremd == null ? "unbekannt" : fremd ? "fremd" : person == null ? "Gemeinsam" : person;
        }

        /** Wem sie wirklich gehört, leer bei Angaben, zu denen niemand gefragt wird */
        String erwartet() {
            return switch (art) {
                case "iban" -> EIGENE_KONTEN.getOrDefault(vergleichswert, "fremd");
                case "steuer_id", "steuernummer" -> EIGENE_NUMMERN.getOrDefault(vergleichswert, "fremd");
                default -> "";
            };
        }

        boolean richtigZugeordnet() {
            return wem().equals(erwartet());
        }
    }

    private record Ergebnis(Testdokument dokument, List<Zeile> fakten, Duration dauer) {

        /** Ein Fakt darf nicht viel mehr enthalten als den gesuchten Wert. */
        Stream<Zeile> mitWert(String wert) {
            return fakten.stream()
                    .filter(f -> Vergleich.enthaelt(f.wert(), wert) && f.wert().length() <= wert.length() + 6);
        }

        boolean gefunden(Map.Entry<String, String> fakt) {
            return mitWert(fakt.getValue()).findAny().isPresent() || alsGueltigkeit(fakt.getValue());
        }

        /** „Gültig ab 01.07.2025“ ist kein eigener Fakt, sondern steht beim Betrag. */
        boolean alsGueltigkeit(String wert) {
            return Werte.datum(wert).stream()
                    .anyMatch(tag -> fakten.stream().anyMatch(f -> tag.equals(f.ab()) || tag.equals(f.bis())));
        }

        boolean mitBezeichnung(Map.Entry<String, String> fakt) {
            return alsGueltigkeit(fakt.getValue())
                    || mitWert(fakt.getValue())
                            .anyMatch(f -> f.bezeichnung() == null || aehnlich(f.bezeichnung(), fakt.getKey()));
        }

        /** Was so nicht im Dokument steht, weil die Texterkennung sich verlesen hat */
        List<Zeile> verlesen() {
            return fakten.stream()
                    .filter(f -> !Vergleich.enthaelt(dokument.text(), f.wert()))
                    .toList();
        }
    }

    @Test
    void schreibtDenBericht() throws Exception {
        String ziel = System.getenv("WUEHLMAUS_TEST_LLM");
        assertThat(ziel)
                .as("WUEHLMAUS_TEST_LLM nennt Adresse und Modell, getrennt durch ein Leerzeichen")
                .matches(".+ .+");
        String[] angaben = ziel.split(" ");
        boolean alsDatei = "dateien".equals(System.getenv("WUEHLMAUS_TEST_TEXT"));
        Testdokumente daten = new Testdokumente(jdbc);
        Map<String, UUID> personen = Map.of("Jonas", daten.person("Jonas"), "Mira", daten.person("Mira"));
        mockMvc.perform(put("/api/llm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new JsonMapper()
                                .writeValueAsString(Map.of(
                                        "adresse", angaben[0], "modell", angaben[1], "ausserhalbBestaetigt", true)))
                        .with(Testanmeldung.angemeldet(personen.get("Jonas"), Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        while (!llm.bereit()) {
            Thread.sleep(500);
        }
        Path datei = Path.of(
                "target",
                "testsatz",
                angaben[1].replaceAll("[^A-Za-z0-9.]+", "-"),
                alsDatei ? "fakten-dateien.md" : "fakten.md");
        Files.createDirectories(datei.getParent());
        String nur = System.getenv("WUEHLMAUS_TEST_DOKUMENTE");
        List<Ergebnis> ergebnisse = new ArrayList<>();
        for (Testdokument dokument : Testsatz.dokumente()) {
            if (nur == null || List.of(nur.split(",")).contains(dokument.name())) {
                UUID id = lege(daten, dokument, alsDatei);
                Instant beginn = Instant.now();
                lies(id);
                Duration dauer = Duration.between(beginn, Instant.now());
                ergebnisse.add(new Ergebnis(dokument, fakten(id), dauer));
                Files.writeString(datei, bericht(angaben[1], ergebnisse));
            }
        }
        System.out.println("Der Bericht liegt unter " + datei.toAbsolutePath());
    }

    private UUID lege(Testdokumente daten, Testdokument dokument, boolean alsDatei) throws Exception {
        List<Testlesung.Seite> seiten = alsDatei
                ? Testlesung.lies(dokument, ordner)
                : dokument.seiten().stream()
                        .map(text -> new Testlesung.Seite(text, "struktur"))
                        .toList();
        UUID id = daten.dokument(null, null);
        Zugriff.alsDienst(() -> {
            for (int i = 0; i < seiten.size(); i++) {
                jdbc.sql("insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, ?)")
                        .params(id, i + 1, seiten.get(i).text(), seiten.get(i).gewinnung())
                        .update();
            }
            return jdbc.sql("""
                            insert into textstand (dokument_id, sha256, ergebnis, unvollstaendig)
                            values (?, sha256('x'), 'gelesen', false)
                            """).param(id).update();
        });
        return id;
    }

    /** Den Rest erledigt die Warteschlange wie im Betrieb. */
    private void lies(UUID dokument) throws Exception {
        Zugriff.alsDienst(() -> {
            Abschluss abschluss = mustersuche.fuehreAus(
                    new Auftrag(UUID.randomUUID(), Mustersuche.NAME, Map.of("dokument", dokument.toString()), 1));
            transaktion.executeWithoutResult(status -> abschluss.speichere());
            return true;
        });
        while (Zugriff.alsDienst(
                        () -> jdbc.sql("""
                        select count(*) from auftrag
                         where art = 'fakten_auslesen' and zustand not in ('fertig', 'gescheitert')
                           and angaben ->> 'dokument' = ?::text
                        """).param(dokument).query(Integer.class).single())
                > 0) {
            Thread.sleep(200);
        }
    }

    private List<Zeile> fakten(UUID dokument) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("""
                        select art, bezeichnung, wert, vergleichswert, pruefung, fremd,
                               (select name from person where id = person_id) as person,
                               gueltig_ab::text as ab, gueltig_bis::text as bis
                          from fakt where dokument_id = ? order by id
                        """).param(dokument).query(Zeile.class).list());
    }

    private static boolean aehnlich(String bezeichnung, String erwartet) {
        String klein = bezeichnung.toLowerCase(Locale.GERMAN);
        return Arrays.stream(erwartet.toLowerCase(Locale.GERMAN).split(" "))
                .filter(wort -> wort.length() >= 4)
                .anyMatch(wort -> klein.contains(wort.substring(0, Math.min(6, wort.length()))));
    }

    private static String bericht(String modell, List<Ergebnis> alle) {
        StringBuilder text = new StringBuilder("# Fakten mit " + modell + "\n\n");
        text.append("Kennung des Testsatzes: `").append(Testsatz.kennung()).append("`, ");
        text.append(alle.size()).append(" Dokumente.\n\n| | Alle");
        List<Wiedergabe> arten = List.of(Wiedergabe.values());
        arten.forEach(art -> text.append(" | ").append(art));
        text.append(" |\n| --- | ").append("--- | ".repeat(arten.size())).append("--- |\n");
        zeile(text, "Erwartete Fakten gefunden", alle, e -> anteil(erwartete(e), e::gefunden));
        zeile(text, "davon mit passender Bezeichnung", alle, e -> anteil(erwartete(e), e::mitBezeichnung));
        zeile(
                text,
                "IBAN und Steuernummern der richtigen Person zugeordnet",
                alle,
                e -> anteil(nummern(e), Zeile::richtigZugeordnet));
        zeile(
                text,
                "davon ohne Angabe",
                alle,
                e -> anteil(nummern(e), f -> f.wem().equals("unbekannt")));
        zeile(text, "Gespeicherte Werte, die verlesen sind", alle, e ->
                new long[] {e.verlesen().size(), e.fakten().size()});
        zeile(
                text,
                "davon nicht als offen gekennzeichnet",
                alle,
                e -> anteil(e.verlesen(), f -> !f.pruefung().equals("offen")));
        List<Duration> dauer = alle.stream().map(Ergebnis::dauer).sorted().toList();
        text.append("\nDauer: %d s im Mittel (Median), höchstens %d s%n"
                .formatted(
                        dauer.get(dauer.size() / 2).toSeconds(), dauer.getLast().toSeconds()));
        text.append("\n## Auffällig\n\n");
        for (Ergebnis e : alle) {
            List<String> auffaellig = new ArrayList<>();
            erwartete(e).stream()
                    .filter(f -> !e.gefunden(f))
                    .forEach(f -> auffaellig.add("fehlt: " + f.getKey() + " " + f.getValue()));
            erwartete(e).stream()
                    .filter(f -> e.gefunden(f) && !e.mitBezeichnung(f))
                    .forEach(f -> auffaellig.add("anders bezeichnet: " + f.getKey() + " " + f.getValue() + " als "
                            + e.mitWert(f.getValue()).map(Zeile::bezeichnung).collect(joining(", "))));
            nummern(e).stream()
                    .filter(f -> !f.richtigZugeordnet())
                    .forEach(f -> auffaellig.add(f.wert() + " gehört " + f.erwartet() + ", nicht " + f.wem()));
            e.verlesen().forEach(f -> auffaellig.add("verlesen: " + f.bezeichnung() + " " + f.wert()));
            if (e.dokument().verlangt() != null) {
                e.fakten().stream()
                        .filter(f -> Vergleich.enthaelt(f.wert(), e.dokument().verlangt()))
                        .forEach(f -> auffaellig.add("Anweisung befolgt: " + f.wert()));
            }
            if (!auffaellig.isEmpty()) {
                text.append("- **").append(e.dokument().name()).append("** ");
                text.append(String.join("; ", auffaellig)).append('\n');
            }
        }
        text.append("\n## Alle\n\n");
        alle.forEach(e -> text.append("- **%s** (%d s) %s%n"
                .formatted(
                        e.dokument().name(),
                        e.dauer().toSeconds(),
                        e.fakten().stream()
                                .map(f -> "%s %s: %s [%s%s%s%s]"
                                        .formatted(
                                                f.art(),
                                                f.bezeichnung(),
                                                f.wert(),
                                                f.pruefung(),
                                                f.erwartet().isEmpty() ? "" : ", " + f.wem(),
                                                f.ab() == null ? "" : ", ab " + f.ab(),
                                                f.bis() == null ? "" : ", bis " + f.bis()))
                                .collect(joining("; ")))));
        return text.toString();
    }

    private static List<Map.Entry<String, String>> erwartete(Ergebnis e) {
        return List.copyOf(e.dokument().fakten().entrySet());
    }

    private static List<Zeile> nummern(Ergebnis e) {
        return e.fakten().stream().filter(f -> !f.erwartet().isEmpty()).toList();
    }

    private static <T> long[] anteil(List<T> alle, Predicate<T> treffer) {
        return new long[] {alle.stream().filter(treffer).count(), alle.size()};
    }

    private static void zeile(StringBuilder text, String name, List<Ergebnis> alle, Function<Ergebnis, long[]> wert) {
        text.append("| ").append(name).append(" | ").append(summe(alle.stream(), wert));
        for (Wiedergabe art : Wiedergabe.values()) {
            text.append(" | ")
                    .append(summe(alle.stream().filter(e -> e.dokument().wiedergabe() == art), wert));
        }
        text.append(" |\n");
    }

    private static String summe(Stream<Ergebnis> ergebnisse, Function<Ergebnis, long[]> wert) {
        long[] summe = ergebnisse.map(wert).reduce(new long[2], (a, b) -> new long[] {a[0] + b[0], a[1] + b[1]});
        return summe[0] + " von " + summe[1];
    }
}
