package io.github.damaurer.wuehlmaus.einordnung;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.personen.Testanmeldung;
import io.github.damaurer.wuehlmaus.suche.Suchtestsatz;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.testsatz.Vergleich;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ordnet die Testdokumente mit einem echten LLM ein, siehe docs/entwicklung.md. Läuft nur, wenn man ihn mit
 * {@code -Dtest} nennt.
 */
@EnabledIfSystemProperty(named = "test", matches = "EinordnungsgueteLauf")
@SpringBootTest(properties = {"wuehlmaus.llm.nachsehen=1s", "wuehlmaus.llm.textlaenge-messen=1s"})
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class EinordnungsgueteLauf {

    private static final Suchtestsatz TESTSATZ = new Suchtestsatz();

    @DynamicPropertySource
    static void adresse(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.eingebautes-modell.adresse", TESTSATZ::adresse);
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
    private Einordnung einordnung;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    private record Stand(
            String ordner,
            String art,
            @Nullable String absender,
            @Nullable LocalDate datum,
            String titel,
            boolean unsicher,
            String gruende,
            @Nullable String alternativen) {}

    private record Ergebnis(Testdokument dokument, Stand stand, Duration dauer) {

        boolean ordner() {
            return dokument.ordner().equals(stand.ordner());
        }

        boolean absender() {
            return stand.absender() != null
                    && (Vergleich.enthaelt(dokument.absender(), stand.absender())
                            || Vergleich.enthaelt(stand.absender(), dokument.absender()));
        }
    }

    @Test
    void schreibtDenBericht() throws Exception {
        String ziel = System.getenv("WUEHLMAUS_TEST_LLM");
        assertThat(ziel)
                .as("WUEHLMAUS_TEST_LLM nennt Adresse und Modell, getrennt durch ein Leerzeichen")
                .matches(".+ .+");
        String[] angaben = ziel.split(" ");
        Map<String, UUID> personen = TESTSATZ.legeAn(anwendung);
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
        Path datei = Path.of("target", "testsatz", angaben[1].replaceAll("[^A-Za-z0-9.]+", "-"), "einordnung.md");
        Files.createDirectories(datei.getParent());
        String nur = System.getenv("WUEHLMAUS_TEST_DOKUMENTE");
        List<Ergebnis> ergebnisse = new ArrayList<>();
        for (Map.Entry<UUID, String> eintrag : TESTSATZ.namen().entrySet()) {
            if (nur == null || List.of(nur.split(",")).contains(eintrag.getValue())) {
                Instant beginn = Instant.now();
                ordneEin(eintrag.getKey());
                Duration dauer = Duration.between(beginn, Instant.now());
                Ergebnis ergebnis = new Ergebnis(Testsatz.dokument(eintrag.getValue()), stand(eintrag.getKey()), dauer);
                ergebnisse.add(ergebnis);
                System.out.println(ergebnis.ordner() + " " + zeile(ergebnis));
                Files.writeString(datei, bericht(angaben[1], ergebnisse));
            }
        }
        System.out.println("Der Bericht liegt unter " + datei.toAbsolutePath());
    }

    private void ordneEin(UUID dokument) throws Exception {
        Auftrag auftrag = new Auftrag(UUID.randomUUID(), Einordnung.NAME, Map.of("dokument", dokument.toString()), 2);
        Zugriff.alsDienst(() -> {
            Abschluss abschluss = einordnung.fuehreAus(auftrag);
            transaktion.executeWithoutResult(status -> abschluss.speichere());
            return true;
        });
    }

    private Stand stand(UUID dokument) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("""
                        select b.name || '/' || k.name || '/' || j.name as ordner, coalesce(t.name, '') as art,
                               a.name as absender, d.datum, d.titel, z.unsicher, z.gruende::text as gruende,
                               (select string_agg(coalesce(p.name, 'Gemeinsam') || '/' || ak.name, ', ' order by a.nr)
                                  from zuordnung_alternative a join kategorie ak on ak.id = a.kategorie_id
                                  left join person p on p.id = a.person_id
                                 where a.zuordnung_id = z.id) as alternativen
                          from dokument d
                          join zuordnung z on z.dokument_id = d.id and z.zustand <> 'ersetzt'
                          join ordner j on j.id = d.ordner_id
                          join ordner k on k.id = j.eltern_id
                          join ordner b on b.id = k.eltern_id
                          left join dokumenttyp t on t.id = d.dokumenttyp_id
                          left join absender a on a.id = d.absender_id
                         where d.id = ?
                        """).param(dokument).query(Stand.class).single());
    }

    private static String bericht(String modell, List<Ergebnis> alle) {
        StringBuilder text = new StringBuilder("# Einordnung mit " + modell + "\n\n");
        text.append("Kennung des Testsatzes: `").append(Testsatz.kennung()).append("`.\n\n");
        text.append("| | Ergebnis |\n| --- | --- |\n");
        quote(text, "Ordner", alle, Ergebnis::ordner);
        quote(text, "Art", alle, e -> e.stand().art().equals(e.dokument().art()));
        quote(text, "Absender", alle, Ergebnis::absender);
        quote(
                text,
                "Datum",
                alle,
                e -> Objects.equals(e.stand().datum(), e.dokument().datum()));
        quote(text, "Eigener Titel", alle, e -> !e.stand().titel().startsWith("Dokument "));
        quote(text, "Unsicher", alle, e -> e.stand().unsicher());
        List<Ergebnis> falsch = alle.stream().filter(e -> !e.ordner()).toList();
        quote(text, "Falscher Ordner, aber unsicher", falsch, e -> e.stand().unsicher());
        List<Duration> dauer = alle.stream().map(Ergebnis::dauer).sorted().toList();
        text.append("| Dauer | %d s im Mittel (Median), höchstens %d s |%n"
                .formatted(
                        dauer.get(dauer.size() / 2).toSeconds(), dauer.getLast().toSeconds()));
        text.append("\n## Falscher Ordner\n\n");
        falsch.forEach(e -> text.append("- ").append(zeile(e)).append('\n'));
        text.append("\n## Alle\n\n");
        alle.forEach(e -> text.append("- ").append(zeile(e)).append('\n'));
        return text.toString();
    }

    private static String zeile(Ergebnis e) {
        return "**%s** %s statt %s, %s, %s, %s, „%s“, %s"
                .formatted(
                        e.dokument().name(),
                        e.stand().ordner(),
                        e.dokument().ordner(),
                        e.stand().art(),
                        e.stand().absender(),
                        e.stand().datum(),
                        e.stand().titel(),
                        (e.stand().unsicher() ? "unsicher " : "") + e.stand().gruende(),
                        e.stand().alternativen());
    }

    private static void quote(StringBuilder text, String name, List<Ergebnis> alle, Predicate<Ergebnis> treffer) {
        long anzahl = alle.stream().filter(treffer).count();
        text.append("| %s | %d von %d |%n".formatted(name, anzahl, alle.size()));
    }
}
