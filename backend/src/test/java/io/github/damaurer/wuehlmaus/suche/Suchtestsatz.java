package io.github.damaurer.wuehlmaus.suche;

import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Der Testsatz als durchsuchbarer Bestand mit den Personen Jonas und Mira, mit aufgezeichneten
 * Vektoren des echten Modells.
 */
public final class Suchtestsatz implements AutoCloseable {

    private final ModellAttrappe modell;
    private final Testvektoren vektoren = Testvektoren.lade();
    private Map<UUID, String> namen = Map.of();

    public Suchtestsatz() {
        try {
            modell = new ModellAttrappe();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Gehört in {@code wuehlmaus.eingebautes-modell.adresse}. */
    public String adresse() {
        return modell.adresse();
    }

    @Override
    public void close() {
        modell.close();
    }

    /** Ersetzt alle Dokumente. @return die Personen, nach Namen */
    public Map<String, UUID> legeAn(ApplicationContext anwendung) {
        assertThat(Testvektoren.texte())
                .as("Texte haben sich geändert, die Testvektoren sind neu aufzuzeichnen (docs/entwicklung.md)")
                .allSatisfy(text -> assertThat(vektoren.zu(text)).isPresent());
        modell.aufgezeichnet = vektoren::zu;
        EingebautesModell eingebautesModell = anwendung.getBean(EingebautesModell.class);
        assertThat(eingebautesModell.pruefe()).isTrue();

        JdbcClient jdbc = anwendung.getBean(JdbcClient.class);
        Zugriff.alsDienst(() -> jdbc.sql("delete from dokument").update());
        Testdokumente daten = new Testdokumente(jdbc);
        Map<String, UUID> personen = new HashMap<>();
        for (String name : List.of("Jonas", "Mira")) {
            personen.put(name, daten.person(name));
        }
        UUID ordner = daten.ordner(null);
        namen = Testsatz.dokumente().stream()
                .collect(toMap(
                        dokument -> lies(
                                dokument,
                                daten.dokument(ordner, null),
                                personen,
                                jdbc,
                                anwendung.getBean(Abschnitte.class),
                                eingebautesModell),
                        Testdokument::name));
        return personen;
    }

    /** Welches Testdokument hinter einem Dokument steckt. */
    public Map<UUID, String> namen() {
        return namen;
    }

    private static UUID lies(
            Testdokument dokument,
            UUID id,
            Map<String, UUID> personen,
            JdbcClient jdbc,
            Abschnitte abschnitte,
            EingebautesModell modell) {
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
            jdbc.sql("select id, text, altbestand from abschnitt where dokument_id = ?")
                    .param(id)
                    .query(Abschnitte.Abschnitt.class)
                    .list()
                    .forEach(abschnitt -> abschnitte.speichere(abschnitt.id(), modell.berechne(abschnitt.text())));
            return true;
        });
        return id;
    }
}
