package io.github.damaurer.wuehlmaus.einlesen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.personen.Konten;
import java.lang.ref.WeakReference;
import java.nio.file.AccessDeniedException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Eine Durchsicht für sich, gegen eine nachgestellte Quelle. Die Funde bleiben liegen. */
@SpringBootTest(properties = "wuehlmaus.bestand.ruhe=1d")
@Import(Datenbankcontainer.class)
class DurchsichtTest {

    @Autowired
    private Quellenverzeichnis verzeichnis;

    @Autowired
    private Funde funde;

    @Autowired
    private Dokumentaufnahme aufnahme;

    @Autowired
    private Auftraege auftraege;

    @Autowired
    private JdbcClient jdbc;

    private final Dateiquelle quelle = mock();

    @BeforeEach
    void leere() {
        Zugriff.alsDienst(() -> jdbc.sql("delete from fund").update()
                + jdbc.sql("delete from auftrag where art = 'datei_aufnehmen'").update());
    }

    /** Zählt, wie viele der aufgelisteten Dateien noch jemand festhält. */
    @Test
    void derArbeitsspeicherWaechstNichtMitDerZahlDerDateien() throws Exception {
        int gesamt = 20_000;
        List<WeakReference<Eintrag>> aufgelistet = new ArrayList<>();
        List<Long> festgehalten = new ArrayList<>();
        when(quelle.listeAuf(Ablagepfad.WURZEL))
                .thenAnswer(aufruf -> IntStream.range(0, gesamt).mapToObj(i -> {
                    if (i % 4_000 == 3_999) {
                        System.gc();
                        festgehalten.add(aufgelistet.stream()
                                .filter(verweis -> verweis.get() != null)
                                .count());
                    }
                    Eintrag datei = datei("datei-" + i + ".pdf");
                    aufgelistet.add(new WeakReference<>(datei));
                    return datei;
                }));

        sieDurch();

        assertThat(anzahlFunde()).isEqualTo(gesamt);
        assertThat(festgehalten)
                .hasSize(5)
                .allSatisfy(anzahl -> assertThat(anzahl).isLessThanOrEqualTo(600));
    }

    @Test
    void zweimalDurchsehenStelltNichtsDoppeltEin() throws Exception {
        when(quelle.listeAuf(Ablagepfad.WURZEL)).thenAnswer(aufruf -> Stream.of(datei("a.pdf"), datei("b.pdf")));

        sieDurch();
        sieDurch();

        assertThat(anzahlFunde()).isEqualTo(2);
        assertThat(Zugriff.alsDienst(() -> jdbc.sql("select count(*) from auftrag where art = 'datei_aufnehmen'")
                        .query(Long.class)
                        .single()))
                .isEqualTo(2);
    }

    @Test
    void einUnlesbarerOrdnerHaeltDieUebrigenNichtAuf() throws Exception {
        Ablagepfad gesperrt = new Ablagepfad("gesperrt");
        when(quelle.listeAuf(Ablagepfad.WURZEL))
                .thenAnswer(aufruf -> Stream.of(new Eintrag.Ordner(gesperrt), datei("danach.pdf")));
        when(quelle.listeAuf(gesperrt)).thenThrow(new AccessDeniedException("gesperrt"));

        Durchsicht durchsicht = sieDurch();

        assertThat(anzahlFunde()).isEqualTo(1);
        assertThat(durchsicht.nichtLesbar()).isEqualTo(1);
    }

    private Durchsicht sieDurch() throws Exception {
        Bestandsordner bestand = mock();
        when(bestand.quelle()).thenReturn(Optional.of(quelle));
        Konten konten = mock();
        when(konten.ersterVerwalter()).thenReturn(Optional.of(UUID.randomUUID()));
        Durchsicht durchsicht = new Durchsicht(bestand, funde, aufnahme, auftraege, konten, verzeichnis);
        Zugriff.alsDienst(
                () -> durchsicht.fuehreAus(new Auftrag(UUID.randomUUID(), Durchsicht.NAME, Map.of("ordner", ""), 1)));
        return durchsicht;
    }

    private static Eintrag.Datei datei(String name) {
        return new Eintrag.Datei(new Ablagepfad(name), 1, Instant.EPOCH);
    }

    private long anzahlFunde() {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select count(*) from fund").query(Long.class).single());
    }
}
