package io.github.damaurer.wuehlmaus.ablage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Muss jede Art von Ablage bestehen. Eine neue erbt davon und liefert sich selbst, leer. */
abstract class AblageTestsatz {

    private static final Ablagepfad RECHNUNG = new Ablagepfad("Energie/2026/Rechnung.pdf");

    protected Ablage ablage;

    protected abstract Ablage leereAblage() throws Exception;

    @BeforeEach
    void beginneLeer() throws Exception {
        ablage = leereAblage();
    }

    @Test
    void eineNeueAblageIstLeer() throws IOException {
        assertThat(inhalt(Ablagepfad.WURZEL)).isEmpty();
    }

    @Test
    void gibtGenauDasGeschriebeneZurueck() throws IOException {
        byte[] gross = new byte[3_000_000];
        IntStream.range(0, gross.length).forEach(i -> gross[i] = (byte) (i * 31 >> 3));

        Pruefsumme summe = ablage.schreibe(RECHNUNG, new ByteArrayInputStream(gross));

        try (InputStream gelesen = ablage.lies(RECHNUNG)) {
            assertThat(gelesen.readAllBytes()).isEqualTo(gross);
        }
        assertThat(ablage.pruefsumme(RECHNUNG)).isEqualTo(summe);
    }

    @Test
    void diePruefsummeIstSha256() throws IOException {
        assertThat(schreibe(RECHNUNG, "abc").sha256())
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void listetNurAufWasUnmittelbarImOrdnerLiegt() throws IOException {
        schreibe(new Ablagepfad("oben.txt"), "12345");
        schreibe(RECHNUNG, "x");

        assertThat(inhalt(Ablagepfad.WURZEL))
                .hasSize(2)
                .contains(new Eintrag.Ordner(new Ablagepfad("Energie")))
                .anySatisfy(eintrag -> {
                    assertThat(eintrag).isInstanceOf(Eintrag.Datei.class);
                    Eintrag.Datei datei = (Eintrag.Datei) eintrag;
                    assertThat(datei.pfad()).isEqualTo(new Ablagepfad("oben.txt"));
                    assertThat(datei.groesse()).isEqualTo(5);
                    assertThat(datei.geaendertAm())
                            .isBetween(
                                    Instant.now().minusSeconds(600),
                                    Instant.now().plusSeconds(600));
                });
        assertThat(pfade(new Ablagepfad("Energie/2026"))).containsExactly(RECHNUNG);
    }

    @Test
    void kenntUmlauteLeerzeichenUndLangeNamen() throws IOException {
        List<Ablagepfad> pfade = Stream.of("Straße & Söhne (Kopie).pdf", "Übergabe – Nr. 5 €.txt", "x".repeat(200))
                .map(name -> new Ablagepfad("Persönlich/Müll gebühren").mit(name))
                .toList();
        for (Ablagepfad pfad : pfade) {
            schreibe(pfad, pfad.wert());
        }

        assertThat(pfade(new Ablagepfad("Persönlich/Müll gebühren"))).containsExactlyInAnyOrderElementsOf(pfade);
        for (Ablagepfad pfad : pfade) {
            assertThat(lies(pfad)).isEqualTo(pfad.wert());
        }
    }

    @Test
    void loeschtGenauDieseDateiUndVertraegtEinenZweitenVersuch() throws IOException {
        Ablagepfad daneben = new Ablagepfad("Energie/2026/Vertrag.pdf");
        schreibe(RECHNUNG, "weg damit");
        schreibe(daneben, "bleibt");

        ablage.loesche(RECHNUNG);
        ablage.loesche(RECHNUNG);
        ablage.loesche(new Ablagepfad("gibt/es/nicht.pdf"));

        assertThat(pfade(new Ablagepfad("Energie/2026"))).containsExactly(daneben);
        assertThat(lies(daneben)).isEqualTo("bleibt");
    }

    @Test
    void schreibtNieUeberEineVorhandeneDatei() throws IOException {
        schreibe(RECHNUNG, "zuerst");

        assertThatThrownBy(() -> schreibe(RECHNUNG, "danach")).isInstanceOf(FileAlreadyExistsException.class);
        assertThatThrownBy(() -> schreibe(new Ablagepfad("Energie/2026"), "statt des Ordners"))
                .isInstanceOf(FileAlreadyExistsException.class);

        assertThat(lies(RECHNUNG)).isEqualTo("zuerst");
        assertThat(inhalt(new Ablagepfad("Energie/2026"))).hasSize(1);
    }

    @Test
    void verschiebtNieUeberEineVorhandeneDatei() throws IOException {
        Ablagepfad andere = new Ablagepfad("andere.pdf");
        schreibe(RECHNUNG, "Ziel");
        schreibe(andere, "Quelle");

        assertThatThrownBy(() -> ablage.verschiebe(andere, RECHNUNG)).isInstanceOf(FileAlreadyExistsException.class);

        assertThat(lies(RECHNUNG)).isEqualTo("Ziel");
        assertThat(lies(andere)).isEqualTo("Quelle");
    }

    @Test
    void vonVielenGleichzeitigenGewinntGenauEiner() throws Exception {
        int anzahl = 8;
        for (int i = 0; i < anzahl; i++) {
            schreibe(new Ablagepfad("quelle-" + i), "verschoben " + i);
        }
        List<Callable<String>> arbeiten = new ArrayList<>();
        CyclicBarrier gleichzeitig = new CyclicBarrier(2 * anzahl);
        for (int i = 0; i < anzahl; i++) {
            Ablagepfad quelle = new Ablagepfad("quelle-" + i);
            String text = "geschrieben " + i;
            String verschoben = "verschoben " + i;
            arbeiten.add(() -> {
                gleichzeitig.await();
                schreibe(RECHNUNG, text);
                return text;
            });
            arbeiten.add(() -> {
                gleichzeitig.await();
                ablage.verschiebe(quelle, RECHNUNG);
                return verschoben;
            });
        }

        List<String> gewinner = new ArrayList<>();
        try (ExecutorService threads = Executors.newFixedThreadPool(2 * anzahl)) {
            for (Future<String> ergebnis : threads.invokeAll(arbeiten)) {
                if (ergebnis.state() == Future.State.SUCCESS) {
                    gewinner.add(ergebnis.resultNow());
                } else {
                    assertThat(ergebnis.exceptionNow()).isInstanceOf(FileAlreadyExistsException.class);
                }
            }
        }

        assertThat(gewinner).containsExactly(lies(RECHNUNG));
        long uebrig = pfade(Ablagepfad.WURZEL).stream()
                .filter(pfad -> pfad.wert().startsWith("quelle-"))
                .count();
        assertThat(uebrig).isEqualTo(gewinner.getFirst().startsWith("verschoben") ? anzahl - 1 : anzahl);
    }

    @Test
    void verschiebtInNeueOrdnerUndBenenntUm() throws IOException {
        Ablagepfad eingang = new Ablagepfad("Eingang/scan.pdf");
        Pruefsumme summe = schreibe(eingang, "Inhalt");

        ablage.verschiebe(eingang, RECHNUNG);
        assertThat(ablage.pruefsumme(RECHNUNG)).isEqualTo(summe);
        assertThat(pfade(new Ablagepfad("Eingang"))).isEmpty();

        Ablagepfad andereSchreibweise = new Ablagepfad("Energie/2026/rechnung.PDF");
        ablage.verschiebe(RECHNUNG, andereSchreibweise);
        assertThat(pfade(new Ablagepfad("Energie/2026"))).containsExactly(andereSchreibweise);
        assertThat(ablage.pruefsumme(andereSchreibweise)).isEqualTo(summe);
    }

    @Test
    void verschiebenAnDenselbenOrtAendertNichts() throws IOException {
        schreibe(RECHNUNG, "Inhalt");

        ablage.verschiebe(RECHNUNG, RECHNUNG);

        assertThat(lies(RECHNUNG)).isEqualTo("Inhalt");
    }

    /** Was ein Absturz mitten im Verschieben hinterlässt, je nachdem, was der Speicher kann. */
    @Test
    void vollendetEinAbgebrochenesVerschieben() throws IOException {
        Ablagepfad eingang = new Ablagepfad("Eingang/scan.pdf");
        Pruefsumme summe = schreibe(eingang, "Inhalt");

        ablage.vollende(eingang, RECHNUNG, summe); // noch nichts geschehen
        assertThat(pfade(new Ablagepfad("Eingang"))).isEmpty();
        ablage.vollende(eingang, RECHNUNG, summe); // schon alles geschehen
        assertThat(lies(RECHNUNG)).isEqualTo("Inhalt");

        schreibe(eingang, "Inhalt"); // die Kopie ist fertig, die Quelle noch da
        ablage.vollende(eingang, RECHNUNG, summe);
        assertThat(pfade(new Ablagepfad("Eingang"))).isEmpty();
        assertThat(lies(RECHNUNG)).isEqualTo("Inhalt");

        Ablagepfad ziel = new Ablagepfad("Energie/2026/leer.pdf");
        schreibe(ziel, ""); // nur der Name ist belegt
        ablage.vollende(RECHNUNG, ziel, summe);
        assertThat(pfade(new Ablagepfad("Energie/2026"))).containsExactly(ziel);
        assertThat(lies(ziel)).isEqualTo("Inhalt");
    }

    @Test
    void vollendetNichtsUeberEtwasAnderes() throws IOException {
        Ablagepfad eingang = new Ablagepfad("Eingang/scan.pdf");
        Pruefsumme summe = schreibe(eingang, "Inhalt");
        schreibe(RECHNUNG, "fremd");
        assertThatThrownBy(() -> ablage.vollende(eingang, RECHNUNG, summe))
                .isInstanceOf(FileAlreadyExistsException.class);
        assertThat(lies(eingang)).isEqualTo("Inhalt");
        assertThat(lies(RECHNUNG)).isEqualTo("fremd");

        // Unter dem alten Namen liegt inzwischen eine neue Datei.
        ablage.verschiebe(eingang, new Ablagepfad("neu.pdf"));
        schreibe(eingang, "die nächste");
        ablage.vollende(eingang, new Ablagepfad("neu.pdf"), summe);
        assertThat(lies(eingang)).isEqualTo("die nächste");

        Ablagepfad fehlt = new Ablagepfad("fehlt.pdf");
        assertThatThrownBy(() -> ablage.vollende(fehlt, new Ablagepfad("auch.pdf"), summe))
                .isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void legtOrdnerAnUndLaesstVorhandeneInRuhe() throws IOException {
        Ablagepfad ordner = new Ablagepfad("Eingang/Scans");
        ablage.legeOrdnerAn(ordner);
        schreibe(ordner.mit("a.txt"), "a");
        ablage.legeOrdnerAn(ordner);
        assertThat(pfade(ordner)).containsExactly(ordner.mit("a.txt"));
    }

    @Test
    void abgebrochenesSchreibenHinterlaesstNichts() {
        InputStream abbruch = new InputStream() {
            private int gelesen;

            @Override
            public int read() throws IOException {
                if (gelesen++ > 100_000) {
                    throw new IOException("Verbindung weg");
                }
                return 'x';
            }
        };

        assertThatThrownBy(() -> ablage.schreibe(RECHNUNG, abbruch)).hasMessage("Verbindung weg");

        assertThatThrownBy(() -> ablage.lies(RECHNUNG)).isInstanceOf(NoSuchFileException.class);
        assertThat(pfadeOhneFehler(new Ablagepfad("Energie/2026"))).isEmpty();
    }

    @Test
    void sagtWennEsEtwasNichtGibt() throws IOException {
        schreibe(RECHNUNG, "x");
        for (Ablagepfad fehlt : List.of(new Ablagepfad("fehlt.pdf"), new Ablagepfad("fehlt/auch.pdf"))) {
            assertThatThrownBy(() -> ablage.lies(fehlt)).isInstanceOf(NoSuchFileException.class);
            assertThatThrownBy(() -> ablage.pruefsumme(fehlt)).isInstanceOf(NoSuchFileException.class);
            assertThatThrownBy(() -> ablage.listeAuf(fehlt)).isInstanceOf(NoSuchFileException.class);
            assertThatThrownBy(() -> ablage.verschiebe(fehlt, new Ablagepfad("neu.pdf")))
                    .isInstanceOf(NoSuchFileException.class);
        }
        assertThatThrownBy(() -> ablage.lies(new Ablagepfad("Energie"))).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void eineAenderungZeigtSichBeimAuflisten() throws IOException {
        schreibe(new Ablagepfad("a.txt"), "a");
        List<Eintrag> vorher = inhalt(Ablagepfad.WURZEL);
        assertThat(inhalt(Ablagepfad.WURZEL)).containsExactlyInAnyOrderElementsOf(vorher);

        schreibe(new Ablagepfad("b.txt"), "b");

        assertThat(inhalt(Ablagepfad.WURZEL)).hasSize(2).containsAll(vorher);
    }

    protected Pruefsumme schreibe(Ablagepfad ziel, String inhalt) throws IOException {
        return ablage.schreibe(ziel, new ByteArrayInputStream(inhalt.getBytes(StandardCharsets.UTF_8)));
    }

    protected String lies(Ablagepfad datei) throws IOException {
        try (InputStream inhalt = ablage.lies(datei)) {
            return new String(inhalt.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    protected List<Eintrag> inhalt(Ablagepfad ordner) throws IOException {
        try (Stream<Eintrag> eintraege = ablage.listeAuf(ordner)) {
            return eintraege.toList();
        }
    }

    protected List<Ablagepfad> pfade(Ablagepfad ordner) throws IOException {
        return inhalt(ordner).stream().map(Eintrag::pfad).toList();
    }

    /** Ob der Ordner nach einem Abbruch schon da ist, bleibt jeder Ablage überlassen. */
    private List<Ablagepfad> pfadeOhneFehler(Ablagepfad ordner) {
        try {
            return pfade(ordner);
        } catch (IOException e) {
            return List.of();
        }
    }
}
