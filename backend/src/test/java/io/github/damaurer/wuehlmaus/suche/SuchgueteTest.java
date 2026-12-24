package io.github.damaurer.wuehlmaus.suche;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.suche.Suche.Filter;
import io.github.damaurer.wuehlmaus.testsatz.Testfrage;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Misst die Suche am Testsatz, mit aufgezeichneten Vektoren des echten Modells. Bewertet ist das
 * Ergebnis in docs/messungen/suche.md.
 */
@SpringBootTest
@Import(Datenbankcontainer.class)
class SuchgueteTest {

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
    private Suche suche;

    private Map<String, UUID> personen;
    private Map<UUID, String> namen;

    @BeforeEach
    void legeAn() {
        personen = TESTSATZ.legeAn(anwendung);
        namen = TESTSATZ.namen();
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

    /** Der Assistent liest fünf Dokumente. Was kaum passt, fällt dabei weg, das Richtige soll bleiben. */
    @Test
    void unterFuenfPassendenIstFastImmerDasRichtigeDokument() {
        List<String> verfehlt = new ArrayList<>();
        long laengste = 0;
        for (Testfrage frage : Testsatz.fragen()) {
            UUID ich = personen.get(frage.von());
            boolean nenntAndere = personen.keySet().stream()
                    .anyMatch(name -> !name.equals(frage.von()) && frage.frage().contains(name));
            Set<UUID> besitzer = nenntAndere ? Set.of() : Set.of(ich);
            long beginn = System.nanoTime();
            List<String> gefunden =
                    Zugriff.alsPerson(ich, () -> suche.passende(ich, frage.frage(), besitzer, Set.of(), 5)).stream()
                            .map(treffer -> namen.get(treffer.dokument().id()))
                            .toList();
            laengste = Math.max(laengste, System.nanoTime() - beginn);
            if (!frage.dokumente().isEmpty() && gefunden.stream().noneMatch(frage.dokumente()::contains)) {
                verfehlt.add(frage.frage());
            }
        }
        System.out.printf("Unter fünf passenden verfehlt: %s, längste Suche %d ms%n", verfehlt, laengste / 1_000_000);
        assertThat(verfehlt).hasSizeLessThanOrEqualTo(4);
        assertThat(Duration.ofNanos(laengste)).isLessThan(Duration.ofSeconds(1));
    }

    private List<String> suche(String person, String frage, boolean nurEigene) {
        UUID ich = personen.get(person);
        Filter filter = nurEigene ? Filter.bei(Set.of(ich)) : Filter.ALLES;
        return Zugriff.alsPerson(ich, () -> suche.suche(ich, frage, filter)).treffer().stream()
                .map(treffer -> namen.get(treffer.dokument().id()))
                .toList();
    }
}
