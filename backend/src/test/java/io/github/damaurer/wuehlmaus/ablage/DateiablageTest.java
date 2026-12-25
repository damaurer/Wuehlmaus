package io.github.damaurer.wuehlmaus.ablage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(Datenbankcontainer.class)
class DateiablageTest {

    @Autowired
    private JdbcClient jdbc;

    @TempDir
    private Path ordner;

    @BeforeEach
    void vergissDieAblage() {
        Zugriff.alsDienst(
                () -> jdbc.sql("delete from datei where ablage_id is not null").update());
        Zugriff.alsDienst(() -> jdbc.sql("delete from ablage").update());
    }

    @Test
    void richtetSichEinUndErkenntSichNachDemNeustartWieder() throws IOException {
        Dateiablage erste = pruefe(ordner);
        assertThat(erste.hinweis()).isEmpty();
        erste.ablage().schreibe(new Ablagepfad("a.txt"), new ByteArrayInputStream(new byte[] {1}));

        Dateiablage zweite = pruefe(ordner);
        assertThat(zweite.hinweis()).isEmpty();
        assertThat(zweite.ablage().pruefsumme(new Ablagepfad("a.txt"))).isNotNull();
        assertThat(kennungen()).hasSize(1);
    }

    @Test
    void uebernimmtEineVorhandeneAblageNachEinerNeuinstallation() throws IOException {
        UUID kennung = UUID.randomUUID();
        OrdnerAblage.schreibeKennzeichen(ordner, kennung);

        assertThat(pruefe(ordner).hinweis()).isEmpty();

        assertThat(kennungen()).containsExactly(kennung);
    }

    @Test
    void derLeereOrdnerEinerFehlendenFreigabeWirdNichtBenutzt(@TempDir Path leer) throws IOException {
        pruefe(ordner);
        legeDokumentAn();

        Dateiablage ohneFreigabe = pruefe(leer);

        assertThat(ohneFreigabe.hinweis())
                .hasValueSatisfying(text -> assertThat(Deutsch.von(text))
                        .contains(
                                "Freigabe nicht eingehängt",
                                kennungen().getFirst().toString()));
        assertThatThrownBy(() -> ohneFreigabe.ablage().listeAuf(Ablagepfad.WURZEL))
                .isInstanceOf(AblageNichtErreichbar.class);
        assertThat(leer).isEmptyDirectory();
    }

    @Test
    void ohneDokumenteLaesstSichDerOrdnerNochWechseln(@TempDir Path anderer) throws IOException {
        pruefe(ordner);

        Dateiablage gewechselt = pruefe(anderer);

        assertThat(gewechselt.hinweis()).isEmpty();
        gewechselt.ablage().schreibe(new Ablagepfad("a.txt"), new ByteArrayInputStream(new byte[] {1}));
        assertThat(anderer.resolve("a.txt")).exists();
        assertThat(OrdnerAblage.liesKennzeichen(anderer))
                .contains(kennungen().getFirst().toString());

        // Der frühere bringt sein eigenes Kennzeichen mit.
        assertThat(pruefe(ordner).hinweis()).isEmpty();
        assertThat(kennungen()).hasSize(1);
    }

    @Test
    void faelltDieAblageWegUndKommtWiederVerschwindetDerHinweis() throws IOException {
        Dateiablage dateiablage = pruefe(ordner);
        Path anderswo = ordner.resolveSibling(ordner.getFileName() + "-weg");

        Files.move(ordner, anderswo);
        dateiablage.pruefe();
        assertThat(dateiablage.hinweis())
                .hasValueSatisfying(
                        text -> assertThat(Deutsch.von(text)).contains("fehlt", "alles andere läuft weiter"));

        Files.move(anderswo, ordner);
        dateiablage.pruefe();
        assertThat(dateiablage.hinweis()).isEmpty();
    }

    @Test
    void ohneOrdnerIstNichtsEingerichtet() {
        Dateiablage dateiablage = pruefe(ordner.resolve("fehlt"));

        assertThat(dateiablage.hinweis())
                .hasValueSatisfying(
                        text -> assertThat(Deutsch.von(text)).startsWith("Der Ordner der Dateiablage fehlt."));
        assertThatThrownBy(dateiablage::ablage).isInstanceOf(AblageNichtErreichbar.class);
        assertThat(kennungen()).isEmpty();
    }

    /** Beim Lesen aus einer Pipe ohne Gegenstelle hängt der Thread wie bei einer Freigabe ohne Server. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void haengtDieAblageAntwortetDerHinweisTrotzdem() throws Exception {
        Path pipe = ordner.resolve(OrdnerAblage.KENNZEICHEN);
        assertThat(new ProcessBuilder("mkfifo", pipe.toString()).start().waitFor())
                .isZero();
        Dateiablage dateiablage = new Dateiablage(jdbc, ordner, null, Duration.ofMillis(200));

        Thread pruefung = Thread.ofPlatform().daemon().start(dateiablage::pruefe);
        try {
            Instant ende = Instant.now().plusSeconds(20);
            while (dateiablage.hinweis().isEmpty() && Instant.now().isBefore(ende)) {
                Thread.sleep(50);
            }
            assertThat(dateiablage.hinweis())
                    .hasValueSatisfying(text -> assertThat(Deutsch.von(text)).contains("antwortet nicht"));
        } finally {
            // Erst ohne die Pipe läuft die Prüfung zu Ende, sonst hängt sie beim Schreiben des Kennzeichens erneut.
            try (OutputStream gegenstelle = Files.newOutputStream(pipe)) {
                Files.delete(pipe);
            }
            // Sie legt dabei noch eine Datei an, der Ordner darf also erst danach weg.
            assertThat(pruefung.join(Duration.ofSeconds(20))).isTrue();
        }
    }

    private Dateiablage pruefe(Path wurzel) {
        Dateiablage dateiablage = new Dateiablage(jdbc, wurzel, null, Duration.ofSeconds(10));
        dateiablage.pruefe();
        return dateiablage;
    }

    private void legeDokumentAn() {
        Zugriff.alsDienst(() -> jdbc.sql("""
                        with neu as (insert into dokument (titel) values ('Brief') returning id)
                        insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, geaendert_am, mime)
                        select neu.id, ablage.id, 'Archiv/Brief.pdf', sha256('x'), 1, now(), 'application/pdf'
                          from neu, ablage
                        """).update());
    }

    private List<UUID> kennungen() {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select id from ablage").query(UUID.class).list());
    }
}
