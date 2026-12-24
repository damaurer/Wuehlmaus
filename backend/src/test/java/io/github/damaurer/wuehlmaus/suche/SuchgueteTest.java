package io.github.damaurer.wuehlmaus.suche;

import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.suche.Suche.Filter;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testfrage;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Misst die Suche am Testsatz, mit aufgezeichneten Vektoren des echten Modells. Bewertet ist das
 * Ergebnis in docs/messungen/suche.md.
 */
@SpringBootTest
@Import(Datenbankcontainer.class)
class SuchgueteTest {

    private static final ModellAttrappe MODELL = starte();
    private static final Testvektoren VEKTOREN = Testvektoren.lade();

    @DynamicPropertySource
    static void adresse(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.eingebautes-modell.adresse", MODELL::adresse);
    }

    @AfterAll
    static void beende() {
        MODELL.close();
    }

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private EingebautesModell eingebautesModell;

    @Autowired
    private Abschnitte abschnitte;

    @Autowired
    private Suche suche;

    private final Map<String, UUID> personen = new HashMap<>();
    private Map<UUID, String> namen;

    @BeforeEach
    void legeAn() {
        assertThat(Testvektoren.texte())
                .as("Texte haben sich geändert, die Testvektoren sind neu aufzuzeichnen (docs/entwicklung.md)")
                .allSatisfy(text -> assertThat(VEKTOREN.zu(text)).isPresent());
        MODELL.aufgezeichnet = VEKTOREN::zu;
        assertThat(eingebautesModell.pruefe()).isTrue();

        Zugriff.alsDienst(() -> jdbc.sql("delete from dokument").update());
        Testdokumente daten = new Testdokumente(jdbc);
        for (String name : List.of("Jonas", "Mira")) {
            personen.put(name, daten.person(name));
        }
        UUID ordner = daten.ordner(null);
        namen = Testsatz.dokumente().stream().collect(toMap(dokument -> lies(dokument, ordner, daten), d -> d.name()));
    }

    /**
     * Sechs der fünfzig Fragen beantwortet absichtlich kein Dokument, gemessen wird an den übrigen. Wie
     * im Alltag sucht jede Person in ihren Dokumenten, außer sie nennt eine andere beim Namen.
     */
    @Test
    void zuFastJederFrageIstDasRichtigeDokumentUnterDenErstenFuenf() {
        List<Testfrage> fragen = Testsatz.fragen().stream()
                .filter(frage -> !frage.dokumente().isEmpty())
                .toList();
        List<String> verfehlt = new ArrayList<>();
        int ersteStelle = 0;
        for (Testfrage frage : fragen) {
            boolean nenntAndere = personen.keySet().stream()
                    .anyMatch(name -> !name.equals(frage.von()) && frage.frage().contains(name));
            List<String> gefunden = suche(frage.von(), frage.frage(), !nenntAndere);
            if (frage.dokumente().contains(gefunden.getFirst())) {
                ersteStelle++;
            }
            if (gefunden.stream().limit(5).noneMatch(frage.dokumente()::contains)) {
                verfehlt.add(frage.frage());
            }
        }
        System.out.printf("Von %d Fragen an erster Stelle: %d, verfehlt: %s%n", fragen.size(), ersteStelle, verfehlt);
        assertThat(fragen).hasSize(44);
        assertThat(verfehlt).hasSizeLessThanOrEqualTo(2);
        assertThat(ersteStelle).isGreaterThanOrEqualTo(36);
    }

    /** Vektoren sagen über Nummern fast nichts. Hier muss der Wortlaut den Ausschlag geben. */
    @Test
    void werEineNummerEingibtFindetIhrDokumentAnErsterStelle() {
        assertThat(Testvektoren.nummern()).hasSizeGreaterThan(40).allSatisfy(nummer -> {
            String erstes = suche("Jonas", nummer, false).getFirst();
            assertThat(Testsatz.dokument(erstes).text()).contains(nummer);
        });
    }

    /** Der Assistent zeigt drei Karten. Was kaum passt, fällt dabei weg, das Richtige soll bleiben. */
    @Test
    void unterDreiPassendenIstFastImmerDasRichtigeDokument() {
        List<String> verfehlt = new ArrayList<>();
        long laengste = 0;
        for (Testfrage frage : Testsatz.fragen()) {
            UUID ich = personen.get(frage.von());
            boolean nenntAndere = personen.keySet().stream()
                    .anyMatch(name -> !name.equals(frage.von()) && frage.frage().contains(name));
            Filter filter = new Filter(nenntAndere ? null : ich, null, null, null);
            long beginn = System.nanoTime();
            List<String> gefunden = Zugriff.alsPerson(ich, () -> suche.passende(ich, frage.frage(), filter, 3)).stream()
                    .map(treffer -> namen.get(treffer.dokument().id()))
                    .toList();
            laengste = Math.max(laengste, System.nanoTime() - beginn);
            if (!frage.dokumente().isEmpty() && gefunden.stream().noneMatch(frage.dokumente()::contains)) {
                verfehlt.add(frage.frage());
            }
        }
        System.out.printf("Unter drei Karten verfehlt: %s, längste Suche %d ms%n", verfehlt, laengste / 1_000_000);
        assertThat(verfehlt).hasSizeLessThanOrEqualTo(4);
        assertThat(Duration.ofNanos(laengste)).isLessThan(Duration.ofSeconds(1));
    }

    private List<String> suche(String person, String frage, boolean nurEigene) {
        UUID ich = personen.get(person);
        Filter filter = new Filter(nurEigene ? ich : null, null, null, null);
        return Zugriff.alsPerson(ich, () -> suche.suche(ich, frage, filter)).treffer().stream()
                .map(treffer -> namen.get(treffer.dokument().id()))
                .toList();
    }

    private UUID lies(Testdokument dokument, UUID ordner, Testdokumente daten) {
        UUID id = daten.dokument(ordner, null);
        String besitzer = dokument.ordner().split("/")[0];
        Zugriff.alsDienst(() -> {
            if (personen.containsKey(besitzer)) {
                jdbc.sql("insert into dokument_besitzer values (?, ?)")
                        .params(id, personen.get(besitzer))
                        .update();
            } else {
                jdbc.sql("update dokument set gemeinsam = true where id = ?")
                        .param(id)
                        .update();
            }
            for (int i = 0; i < dokument.seiten().size(); i++) {
                jdbc.sql("insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, 'struktur')")
                        .params(id, i + 1, dokument.seiten().get(i))
                        .update();
            }
            abschnitte.bilde(id, 0);
            abschnitteVon(id)
                    .forEach(abschnitt ->
                            abschnitte.speichere(abschnitt.id(), eingebautesModell.berechne(abschnitt.text())));
            return true;
        });
        return id;
    }

    private List<Abschnitte.Abschnitt> abschnitteVon(UUID dokument) {
        return jdbc.sql("select id, text from abschnitt where dokument_id = ?")
                .param(dokument)
                .query(Abschnitte.Abschnitt.class)
                .list();
    }

    private static ModellAttrappe starte() {
        try {
            return new ModellAttrappe();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
