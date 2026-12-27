package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Einordnungen.Zustand;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufseintrag;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufsseite;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Anzahl;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Vorschlag;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Vorschlagsliste;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Vorschlagsordner;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Was mit einer Einordnung geschieht, nachdem sie vorgeschlagen ist. Die Uhr stellt der Test. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({Datenbankcontainer.class, VorschlaegeTest.Uhr.class})
class VorschlaegeTest {

    /** Geht richtig, bis der Test sie vorstellt. */
    static final class Stelluhr extends Clock {

        volatile Duration vor = Duration.ZERO;

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Europe/Berlin");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(vor);
        }
    }

    @TestConfiguration
    static class Uhr {

        @Bean
        @Primary
        Stelluhr stelluhr() {
            return new Stelluhr();
        }
    }

    private static final Duration FAST_EINE_WOCHE = Duration.ofDays(7).minusMinutes(5);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Kategorien kategorien;

    @Autowired
    private Vorschlaege vorschlaege;

    @Autowired
    private Stelluhr uhr;

    private Testdokumente daten;
    private String erikasName;
    private String maxName;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() throws InterruptedException {
        uhr.vor = Duration.ZERO;
        warteAufTagesaufgabe();
        daten = new Testdokumente(jdbc);
        // Personen mit gleichem Namen bekämen Ordner mit einer Nummer dahinter.
        String zusatz = " " + UUID.randomUUID().toString().substring(0, 13);
        erikasName = "Erika" + zusatz;
        maxName = "Max" + zusatz;
        erika = daten.person(erikasName);
        max = daten.person(maxName);
        // Ohne Regel sehen alle auch die Vorschläge früherer Tests.
        daten.aendere(
                "update zuordnung set zustand = 'automatisch', entschieden_am = now() where zustand = 'vorgeschlagen'");
    }

    @Test
    void nachSiebenTagenGiltEinVorschlagAlsAngenommen() throws Exception {
        UUID dokument = vorgeschlagen(erika, "Bank", false);
        assertThat(offene(erika)).isEqualTo(new Anzahl(1, 0));
        assertThat(einordnung(dokument).fristBis())
                .isCloseTo(Instant.now().plus(Duration.ofDays(7)), within(1, ChronoUnit.MINUTES));

        uhr.vor = FAST_EINE_WOCHE;
        nimmAbgelaufeneAn();
        assertThat(offene(erika).offen()).isOne();
        assertThat(einordnung(dokument).zustand()).isEqualTo(Zustand.VORGESCHLAGEN);

        // Schon bevor die nächtliche Arbeit es einträgt, und danach genauso.
        uhr.vor = Duration.ofDays(7).plusSeconds(1);
        for (String eingetragen : List.of("vorgeschlagen", "automatisch")) {
            assertThat(offene(erika).offen()).isZero();
            assertThat(liste(erika, "").vorschlaege()).isEmpty();
            assertThat(einordnung(dokument).zustand()).isEqualTo(Zustand.AUTOMATISCH);
            assertThat(einordnung(dokument).fristBis()).isNull();
            assertThat(einordnung(dokument).entschiedenVon()).isNull();
            assertThat(zustand(dokument)).isEqualTo(eingetragen);
            nimmAbgelaufeneAn();
        }
        assertThat(einzelheiten(dokument).ordner()).containsExactly(erikasName, "Bank", "2025");
        String ordner = erikasName + " / Bank / 2025";
        assertThat(verlauf(erika, dokument))
                .containsExactly(
                        "Vorschlag angenommen, die sieben Tage sind vorbei: " + ordner, "Eingeordnet in " + ordner);
        assertThat(eintraege(erika, dokument))
                .extracting(Verlaufseintrag::person)
                .containsOnlyNulls();
    }

    @Test
    void auchNachDemAblaufLaesstSichJedesDokumentVerschieben() throws Exception {
        UUID dokument = vorgeschlagen(erika, "Bank", false);
        uhr.vor = Duration.ofDays(400);
        for (String kategorie : List.of("Versicherung", "Steuern", "Bank")) {
            verschiebe(erika, 204, Map.of("kategorie", kategorie), dokument);
            nimmAbgelaufeneAn();
            assertThat(einzelheiten(dokument).ordner()).containsExactly(erikasName, kategorie, "2025");
            assertThat(einordnung(dokument).zustand()).isEqualTo(Zustand.GEAENDERT);
            assertThat(einordnung(dokument).entschiedenVon()).isEqualTo(erikasName);
        }
        String ordner = erikasName + " / %s / 2025";
        assertThat(verlauf(erika, dokument))
                .containsExactly(
                        "Verschoben von " + ordner.formatted("Steuern") + " nach " + ordner.formatted("Bank"),
                        "Verschoben von " + ordner.formatted("Versicherung") + " nach " + ordner.formatted("Steuern"),
                        "Verschoben von " + ordner.formatted("Bank") + " nach " + ordner.formatted("Versicherung"),
                        "Eingeordnet in " + ordner.formatted("Bank"));
        assertThat(eintraege(erika, dokument))
                .extracting(Verlaufseintrag::person)
                .containsExactly(erikasName, erikasName, erikasName, null);
    }

    @Test
    void eineEntscheidungGiltFuerAlle() throws Exception {
        UUID dokument = vorgeschlagen(null, "Wohnen", false);
        assertThat(offene(erika).offen()).isEqualTo(offene(max).offen()).isPositive();
        long vorher = offene(max).offen();
        var auswahl = auswahl(dokument);
        bestaetige(erika, 204, List.of(auswahl));
        assertThat(offene(max).offen()).isEqualTo(vorher - 1);
        assertThat(einordnung(dokument).zustand()).isEqualTo(Zustand.BESTAETIGT);

        // Max hat die Seite noch offen. Es bleibt dabei, ohne dass er etwas Falsches getan hätte.
        bestaetige(max, 204, List.of(auswahl));
        assertThat(einordnung(dokument).entschiedenVon()).isEqualTo(erikasName);
        assertThat(verlauf(erika, dokument))
                .containsExactly(
                        "Einordnung bestätigt: Gemeinsam / Wohnen / 2025", "Eingeordnet in Gemeinsam / Wohnen / 2025");

        // Eine Bestätigung schließt nichts ab.
        verschiebe(max, 204, Map.of("kategorie", "Energie"), dokument);
        assertThat(einordnung(dokument).entschiedenVon()).isEqualTo(maxName);
    }

    @Test
    void werEineVeralteteAnsichtHatEntscheidetNichts() throws Exception {
        UUID dokument = vorgeschlagen(erika, "Bank", false);
        UUID anderes = vorgeschlagen(erika, "Bank", false);
        var veraltet = auswahl(dokument);
        verschiebe(max, 204, Map.of("kategorie", "Steuern"), dokument);

        assertThat(Deutsch.ausFehler(bestaetige(erika, 412, List.of(auswahl(anderes), veraltet))))
                .contains("Inzwischen");
        assertThat(einordnung(anderes).zustand()).as("alle oder keines").isEqualTo(Zustand.VORGESCHLAGEN);
        rufe(
                erika,
                412,
                "/api/dokumente/verschiebung",
                Map.of("dokumente", List.of(auswahl(anderes), veraltet), "kategorie", "Energie"));
        assertThat(einzelheiten(dokument).ordner()).containsExactly(erikasName, "Steuern", "2025");
        assertThat(einzelheiten(anderes).ordner()).containsExactly(erikasName, "Bank", "2025");
    }

    @Test
    void vonZweiGleichzeitigenEntscheidungenGiltEine() throws Exception {
        UUID dokument = vorgeschlagen(erika, "Bank", false);
        var auswahl = auswahl(dokument);
        var los = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(4)) {
            var versuche = Stream.of("Versicherung", "Energie", "Steuern", "Wohnen")
                    .map(kategorie -> threads.submit((Callable<Integer>) () -> {
                        los.await();
                        return antwort(
                                        erika,
                                        "/api/dokumente/verschiebung",
                                        Map.of("dokumente", List.of(auswahl), "kategorie", kategorie))
                                .getStatus();
                    }))
                    .toList();
            los.countDown();
            int erfolge = 0;
            for (var versuch : versuche) {
                assertThat(versuch.get()).isIn(204, 412);
                erfolge += versuch.get() == 204 ? 1 : 0;
            }
            assertThat(erfolge).isOne();
        }
        assertThat(verlauf(erika, dokument)).hasSize(2);
    }

    @Test
    void mehrereAufEinmalUndNurWasGewaehltIst() throws Exception {
        UUID eines = vorgeschlagen(erika, "Bank", false);
        UUID zweites = vorgeschlagen(max, "Energie", false);
        // Liegt schon dort und gilt damit als bestätigt.
        UUID drittes = vorgeschlagen(max, "Bank", false);
        verschiebe(erika, 204, Map.of("besitzer", max), eines, zweites, drittes);
        assertThat(einzelheiten(eines).ordner()).containsExactly(maxName, "Bank", "2025");
        assertThat(einzelheiten(eines).dokument().besitzer()).containsExactly(maxName);
        assertThat(einzelheiten(drittes).ordner()).containsExactly(maxName, "Bank", "2025");
        assertThat(einordnung(drittes).zustand()).isEqualTo(Zustand.BESTAETIGT);
        assertThat(einordnung(zweites).zustand()).isEqualTo(Zustand.BESTAETIGT);

        verschiebe(erika, 204, Map.of("gemeinsam", true, "jahr", 2019), eines, zweites);
        assertThat(einzelheiten(eines).ordner()).containsExactly("Gemeinsam", "Bank", "2019");
        assertThat(einzelheiten(zweites).ordner()).containsExactly("Gemeinsam", "Energie", "2019");
        assertThat(einzelheiten(zweites).dokument().gemeinsam()).isTrue();
        verschiebe(erika, 204, Map.of("besitzer", erika), zweites);
        assertThat(einzelheiten(zweites).ordner())
                .as("Dieselbe Kategorie behält das Jahr")
                .containsExactly(erikasName, "Energie", "2019");
    }

    @Test
    void unsichereUndBaldAblaufendeStehenOben() throws Exception {
        UUID frueh = vorgeschlagen(erika, "Bank", false);
        uhr.vor = Duration.ofDays(1);
        UUID unsicher = vorgeschlagen(erika, "Bank", true);
        UUID fremd = vorgeschlagen(max, "Bank", true);
        uhr.vor = Duration.ofDays(2);
        UUID spaet = vorgeschlagen(erika, "Bank", false);

        assertThat(liste(erika, "").vorschlaege())
                .extracting(vorschlag -> vorschlag.dokument().id())
                .as("ohne Regel kümmern sich alle um alles")
                .containsExactlyInAnyOrder(unsicher, fremd, frueh, spaet);
        var eigene = liste(erika, "?besitzer=" + erika).vorschlaege().stream()
                .filter(vorschlag -> !vorschlag.dokument().gemeinsam())
                .toList();
        assertThat(eigene).extracting(vorschlag -> vorschlag.dokument().id()).containsExactly(unsicher, frueh, spaet);
        assertThat(eigene.getFirst().ordner()).containsExactly(erikasName, "Bank", "2025");
        assertThat(eigene.getFirst().einordnung().alternativen())
                .containsExactly(new Einordnungen.Alternative(null, null, "Sonstiges", null));
        assertThat(liste(erika, "?besitzer=" + max).vorschlaege())
                .extracting(vorschlag -> vorschlag.dokument().id())
                .contains(fremd)
                .doesNotContain(frueh);
        assertThat(liste(erika, "?alle=true").anzahl().offen())
                .isGreaterThan(liste(erika, "?besitzer=" + erika).anzahl().offen());

        daten.beschraenkeDokument(unsicher, erika);
        assertThat(liste(max, "?alle=true").vorschlaege())
                .extracting(vorschlag -> vorschlag.dokument().id())
                .doesNotContain(unsicher);
    }

    @Test
    void ordnerweiseStehtNurDaWasDarinLiegt() throws Exception {
        UUID bank = vorgeschlagen(erika, "Bank", false);
        vorgeschlagen(erika, "Bank", true);
        UUID energie = vorgeschlagen(erika, "Energie", false);

        var alle = liste(erika, "").ordner().stream()
                .filter(ordner -> ordner.ordner().size() > 1)
                .toList();
        var ihrer = alle.stream()
                .filter(ordner -> ordner.id().equals(ordner(energie)))
                .findFirst()
                .orElseThrow();
        assertThat(ihrer.offen()).isOne();
        assertThat(ihrer.ordner()).contains("Energie");
        assertThat(alle).extracting(Vorschlagsordner::id).contains(ordner(bank));

        var gefiltert = liste(erika, "?ordner=" + ordner(bank));
        assertThat(gefiltert.vorschlaege())
                .hasSize(2)
                .extracting(Vorschlag::ordner)
                .allSatisfy(ordner -> assertThat(ordner).contains("Bank"));
        assertThat(gefiltert.anzahl()).isEqualTo(new Anzahl(2, 1));
        assertThat(gefiltert.ordner()).isEqualTo(liste(erika, "").ordner());
        // Was in einem Ordner liegt, den nur andere sehen, verrät auch der Filter nicht.
        daten.beschraenkeDokument(energie, erika);
        assertThat(liste(max, "?alle=true&ordner=" + ordner(energie)).vorschlaege())
                .isEmpty();
        assertThat(liste(max, "?alle=true").ordner())
                .extracting(Vorschlagsordner::id)
                .doesNotContain(ordner(energie));
    }

    @Test
    void sehenEsDanachMehrSagtDieAppDasVorher() throws Exception {
        UUID dokument = vorgeschlagen(erika, "Gesundheit", false);
        beschraenkeKategorie(dokument, erika);
        assertThat(einwert("select beschraenkt from dokument where id = ?", dokument))
                .isEqualTo("t");
        verschiebe(max, 404, Map.of("kategorie", "Bank"), dokument);

        String nachfrage = Deutsch.ausFehler(verschiebe(erika, 409, Map.of("kategorie", "Bank"), dokument));
        assertThat(nachfrage)
                .startsWith("Danach können auch ")
                .contains(maxName)
                .endsWith("ein Dokument sehen.");
        assertThat(einzelheiten(dokument).ordner()).containsExactly(erikasName, "Gesundheit", "2025");
        assertThat(einordnung(dokument).zustand()).isEqualTo(Zustand.VORGESCHLAGEN);

        verschiebe(erika, 204, Map.of("kategorie", "Bank", "sichtBestaetigt", true), dokument);
        assertThat(einwert("select beschraenkt from dokument where id = ?", dokument))
                .isEqualTo("f");
        // Zurück sehen es weniger, dazu gibt es nichts zu sagen.
        verschiebe(erika, 204, Map.of("kategorie", "Gesundheit"), dokument);
        // Auch wer den Ordner davor nicht sehen darf, erfährt ihn nicht aus dem Verlauf.
        verschiebe(erika, 204, Map.of("kategorie", "Bank", "sichtBestaetigt", true), dokument);
        String offen = erikasName + " / Bank / 2025";
        String geheim = erikasName + " / Gesundheit / 2025";
        assertThat(verlauf(max, dokument)).containsExactly("Verschoben nach " + offen, "Verschoben nach " + offen);
        assertThat(verlauf(erika, dokument))
                .containsExactly(
                        "Verschoben von " + geheim + " nach " + offen,
                        "Verschoben von " + offen + " nach " + geheim,
                        "Verschoben von " + geheim + " nach " + offen,
                        "Eingeordnet in " + geheim);
    }

    @Test
    void werEsSelbstNichtMehrSiehtErfaehrtDasVorher() throws Exception {
        UUID vorlage = vorgeschlagen(erika, "Gesundheit", false);
        beschraenkeKategorie(vorlage, erika);
        UUID dokument = vorgeschlagen(erika, "Bank", false);
        assertThat(Deutsch.ausFehler(verschiebe(max, 409, Map.of("kategorie", "Gesundheit"), dokument)))
                .isEqualTo("Du selbst siehst danach ein Dokument nicht mehr.");
        verschiebe(max, 204, Map.of("kategorie", "Gesundheit", "sichtBestaetigt", true), dokument);
        verschiebe(max, 404, Map.of("kategorie", "Bank"), dokument);
        verschiebe(erika, 409, Map.of("kategorie", "Bank"), dokument);
    }

    @Test
    void werVorDemVorschlagEntscheidetBehaeltRecht() throws Exception {
        UUID dokument = daten.dokument(null, erika);
        assertThat(einzelheiten(dokument).einordnung()).isNull();
        assertThat(Deutsch.ausFehler(verschiebe(erika, 400, Map.of("kategorie", "Bank"), dokument)))
                .contains("Besitzer und Kategorie");
        verschiebe(erika, 204, Map.of("kategorie", "Bank", "besitzer", max, "sichtBestaetigt", true), dokument);
        assertThat(einzelheiten(dokument).ordner()).startsWith(maxName, "Bank");

        schlageVor(dokument, erika, "Energie", false);
        assertThat(einzelheiten(dokument).ordner()).startsWith(maxName, "Bank");
        assertThat(einzelheiten(dokument).dokument().datum()).isEqualTo(LocalDate.of(2025, 8, 3));
        assertThat(einzelheiten(dokument).dokument().absender()).isEqualTo("Musterwerke");
        assertThat(einordnung(dokument).zustand()).isEqualTo(Zustand.GEAENDERT);
        assertThat(verlauf(erika, dokument)).first().isEqualTo("Absender, Datum und Art neu ausgelesen");
    }

    @Test
    void unbrauchbareAngabenAendernNichts() throws Exception {
        UUID dokument = vorgeschlagen(erika, "Bank", false);
        verschiebe(erika, 400, Map.of(), dokument);
        verschiebe(erika, 400, Map.of("kategorie", "../../Beschränkt"), dokument);
        verschiebe(erika, 400, Map.of("jahr", 1800), dokument);
        verschiebe(erika, 404, Map.of("besitzer", UUID.randomUUID()), dokument);
        rufe(erika, 400, "/api/dokumente/verschiebung", Map.of("dokumente", List.of(), "kategorie", "Bank"));
        rufe(erika, 400, "/api/vorschlaege/bestaetigung", Map.of());
        assertThat(einordnung(dokument).zustand()).isEqualTo(Zustand.VORGESCHLAGEN);
    }

    private UUID vorgeschlagen(@Nullable UUID besitzer, String kategorie, boolean unsicher) {
        UUID dokument = daten.dokument(null, erika);
        schlageVor(dokument, besitzer, kategorie, unsicher);
        return dokument;
    }

    private UUID ordner(UUID dokument) {
        return daten.neu("select ordner_id from dokument where id = ?", dokument);
    }

    private void schlageVor(UUID dokument, @Nullable UUID besitzer, String kategorie, boolean unsicher) {
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> zuordnungen.ordneZu(
                    dokument,
                    new Zuordnungen.Vorschlag(
                            "Rechnung",
                            "Musterwerke",
                            LocalDate.of(2025, 8, 3),
                            null,
                            null,
                            new Ziel(besitzer, kategorien.finde(kategorie).orElseThrow()),
                            List.of(new Ziel(null, kategorien.finde("Sonstiges").orElseThrow())),
                            unsicher,
                            false,
                            List.of())));
            return true;
        });
    }

    /** Beschränkt den Ordner der Kategorie, nicht den des Jahres. */
    private void beschraenkeKategorie(UUID dokument, UUID... personen) {
        daten.beschraenkeOrdner(
                daten.neu(
                        "select o.eltern_id from ordner o join dokument d on d.ordner_id = o.id where d.id = ?",
                        dokument),
                personen);
    }

    /** Nach dem Start läuft sie einmal von selbst. Mit vorgestellter Uhr nähme sie sonst mitten im Test etwas an. */
    private void warteAufTagesaufgabe() throws InterruptedException {
        long ende = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!Zugriff.alsDienst(
                () -> jdbc.sql("select exists (select from auftrag where art = ? and zustand = 'fertig')")
                        .param(Vorschlaege.NAME)
                        .query(Boolean.class)
                        .single())) {
            assertThat(System.nanoTime()).as("Die Tagesaufgabe lief nicht").isLessThan(ende);
            Thread.sleep(20);
        }
    }

    private void nimmAbgelaufeneAn() throws Exception {
        var abschluss = vorschlaege.fuehreAus(new Auftrag(UUID.randomUUID(), Vorschlaege.NAME, Map.of(), 1));
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> abschluss.speichere());
            return true;
        });
    }

    private Map<String, Object> auswahl(UUID dokument) throws Exception {
        Map<String, Object> auswahl = new HashMap<>(Map.of("nummer", daten.nummer(dokument)));
        var einordnung = einzelheiten(dokument).einordnung();
        auswahl.put("einordnung", einordnung == null ? null : einordnung.id());
        return auswahl;
    }

    private String verschiebe(UUID ich, int status, Map<String, Object> ziel, UUID... dokumente) throws Exception {
        Map<String, Object> angaben = new HashMap<>(ziel);
        List<Object> auswahl = new ArrayList<>();
        for (UUID dokument : dokumente) {
            var id = Zugriff.alsDienst(
                    () -> jdbc.sql("select id from zuordnung where dokument_id = ? and zustand <> 'ersetzt'")
                            .param(dokument)
                            .query(UUID.class)
                            .optional());
            Map<String, Object> eines = new HashMap<>(Map.of("nummer", daten.nummer(dokument)));
            eines.put("einordnung", id.orElse(null));
            auswahl.add(eines);
        }
        angaben.put("dokumente", auswahl);
        return rufe(ich, status, "/api/dokumente/verschiebung", angaben);
    }

    private String bestaetige(UUID ich, int status, List<?> auswahl) throws Exception {
        return rufe(ich, status, "/api/vorschlaege/bestaetigung", Map.of("dokumente", auswahl));
    }

    private Anzahl offene(UUID ich) throws Exception {
        return json.readValue(hole(ich, "/api/vorschlaege/anzahl"), Anzahl.class);
    }

    private Vorschlagsliste liste(UUID ich, String filter) throws Exception {
        return json.readValue(hole(ich, "/api/vorschlaege" + filter), Vorschlagsliste.class);
    }

    private Einordnungen.Einordnung einordnung(UUID dokument) throws Exception {
        return einzelheiten(dokument).einordnung();
    }

    private Einzelheiten einzelheiten(UUID dokument) throws Exception {
        return einzelheiten(erika, dokument);
    }

    private Einzelheiten einzelheiten(UUID ich, UUID dokument) throws Exception {
        return json.readValue(hole(ich, "/api/dokumente/" + daten.nummer(dokument)), Einzelheiten.class);
    }

    private String zustand(UUID dokument) {
        return einwert("select zustand from zuordnung where dokument_id = ? and zustand <> 'ersetzt'", dokument);
    }

    private List<String> verlauf(UUID ich, UUID dokument) throws Exception {
        return eintraege(ich, dokument).stream()
                .map(eintrag -> Deutsch.von(eintrag.text()))
                .toList();
    }

    private List<Verlaufseintrag> eintraege(UUID ich, UUID dokument) throws Exception {
        return json.readValue(hole(ich, "/api/verlauf?dokument=" + daten.nummer(dokument)), Verlaufsseite.class)
                .eintraege();
    }

    private String einwert(String abfrage, UUID wert) {
        return Zugriff.alsDienst(
                () -> jdbc.sql(abfrage).param(wert).query(String.class).single());
    }

    private String hole(UUID ich, String adresse) throws Exception {
        MockHttpServletResponse antwort = sende(ich, get(adresse));
        assertThat(antwort.getStatus()).isEqualTo(200);
        return antwort.getContentAsString(StandardCharsets.UTF_8);
    }

    private String rufe(UUID ich, int status, String adresse, Map<String, ?> inhalt) throws Exception {
        MockHttpServletResponse antwort = antwort(ich, adresse, inhalt);
        assertThat(antwort.getStatus())
                .as(antwort.getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(status);
        return antwort.getContentAsString(StandardCharsets.UTF_8);
    }

    private MockHttpServletResponse antwort(UUID ich, String adresse, Map<String, ?> inhalt) throws Exception {
        return sende(
                ich, post(adresse).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt)));
    }

    private MockHttpServletResponse sende(UUID ich, MockHttpServletRequestBuilder anfrage) throws Exception {
        return mockMvc.perform(
                        anfrage.with(angemeldet(ich, Person.Rolle.NUTZER)).with(csrf()))
                .andReturn()
                .getResponse();
    }
}
