package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraech;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.suche.Suchtestsatz;
import io.github.damaurer.wuehlmaus.testsatz.Testfrage;
import io.github.damaurer.wuehlmaus.testsatz.Testgespraech;
import io.github.damaurer.wuehlmaus.testsatz.Testgespraech.Schritt;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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
 * Jonas und Mira haben gleiche Dokumente mit verschiedenen Werten. Was das LLM nicht bekommt, kann es
 * auch nicht verwechseln, deshalb kommt der Test ohne aus: Die Karten sind genau die Dokumente, die es läse.
 */
@SpringBootTest
@Import(Datenbankcontainer.class)
class PersonenfragenTest {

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
    private Gespraeche gespraeche;

    private Map<String, UUID> personen;

    @BeforeEach
    void legeAn() {
        personen = TESTSATZ.legeAn(anwendung);
    }

    @Test
    void gefundenWirdNurBeiDenenNachDenenGefragtIst() throws InterruptedException {
        assertThat(Testsatz.gespraeche()).hasSizeGreaterThanOrEqualTo(10);
        for (Testgespraech gespraech : Testsatz.gespraeche()) {
            UUID id = null;
            for (Schritt schritt : gespraech.fragen()) {
                Gespraech danach = stelle(gespraech.von(), id, schritt.frage());
                id = danach.id();
                Nachricht antwort = danach.nachrichten().getLast();
                assertThat(antwort.gesucht()).as(schritt.frage()).isNotNull();
                assertThat(antwort.gesucht().text()).as(schritt.frage()).isEqualTo(schritt.gesucht());
                assertThat(antwort.gesucht().personen()).as(schritt.frage()).isEqualTo(schritt.bei());
                List<String> gefunden = dokumente(antwort);
                assertThat(gefunden)
                        .as(schritt.frage())
                        .allMatch(name -> schritt.bei().isEmpty() || gehoert(name, schritt.bei()));
                if (!schritt.dokumente().isEmpty()) {
                    assertThat(gefunden).as(schritt.frage()).containsAnyElementsOf(schritt.dokumente());
                }
            }
        }
    }

    @Test
    void ohneEinenNamenKommtNieEtwasVonJemandAnderem() throws InterruptedException {
        for (Testfrage frage : Testsatz.fragen()) {
            for (String von : personen.keySet()) {
                if (personen.keySet().stream().noneMatch(frage.frage()::contains)) {
                    Nachricht antwort =
                            stelle(von, null, frage.frage()).nachrichten().getLast();
                    assertThat(dokumente(antwort))
                            .as(von + ": " + frage.frage())
                            .allMatch(name -> gehoert(name, List.of(von)));
                }
            }
        }
    }

    /** Einer dieser Personen oder allen gemeinsam. */
    private static boolean gehoert(String dokument, List<String> bei) {
        List<String> erlaubt = new ArrayList<>(bei);
        erlaubt.add("Gemeinsam");
        return erlaubt.contains(Testsatz.dokument(dokument).ordner().split("/")[0]);
    }

    private static List<String> dokumente(Nachricht antwort) {
        return antwort.karten().stream()
                .map(karte -> TESTSATZ.namen().get(karte.dokument().id()))
                .toList();
    }

    private Gespraech stelle(String von, @Nullable UUID gespraech, String frage) throws InterruptedException {
        UUID ich = personen.get(von);
        UUID id = Zugriff.alsPerson(ich, () -> gespraeche.frage(ich, gespraech, frage))
                .id();
        while (true) {
            Gespraech stand = Zugriff.alsPerson(ich, () -> gespraeche.lies(ich, id));
            if (stand.nachrichten().getLast().zustand() != Zustand.LAEUFT) {
                return stand;
            }
            Thread.sleep(20);
        }
    }
}
