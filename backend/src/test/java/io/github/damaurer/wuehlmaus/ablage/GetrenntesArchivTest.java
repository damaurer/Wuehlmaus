package io.github.damaurer.wuehlmaus.ablage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.FileSystemUtils;

/**
 * Das offene Archiv in einem eigenen Ordner, wo es geht auf einem anderen Datenträger. {@code
 * deploy/pruefung/netzwerkfreigabe.sh} nimmt dafür eine Netzwerkfreigabe.
 */
@SpringBootTest
@Import(Datenbankcontainer.class)
class GetrenntesArchivTest {

    private static final Ablagepfad OFFEN = new Ablagepfad("Archiv/Erika/Steuern/2024/Bescheid.pdf");
    private static final Ablagepfad BESCHRAENKT = new Ablagepfad("Beschränkt/Erika/Steuern/2024/Bescheid.pdf");

    @Autowired
    private JdbcClient jdbc;

    @TempDir
    private Path wurzel;

    private Path archiv;

    @BeforeEach
    void beginne() throws IOException {
        Zugriff.alsDienst(
                () -> jdbc.sql("delete from datei where ablage_id is not null").update());
        Zugriff.alsDienst(() -> jdbc.sql("delete from ablage").update());
        String freigabe = System.getenv("WUEHLMAUS_TEST_ARCHIV");
        Path anderer = Path.of(freigabe == null ? "/dev/shm" : freigabe);
        archiv = Files.isWritable(anderer)
                ? Files.createTempDirectory(anderer, "archiv")
                : Files.createTempDirectory("archiv");
    }

    @AfterEach
    void raeumeAuf() throws IOException {
        FileSystemUtils.deleteRecursively(archiv);
    }

    @Test
    void beschraenktesVerlaesstDenOffenenOrdnerSamtNamen() throws IOException {
        Dateiablage dateiablage = pruefe(archiv);
        assertThat(hinweis(dateiablage)).isNull();
        Ablage ablage = dateiablage.ablage();
        Pruefsumme inhalt = lege(ablage, OFFEN, "Bescheid");
        assertThat(archiv.resolve("Erika/Steuern/2024/Bescheid.pdf")).hasContent("Bescheid");
        assertThat(wurzel.resolve("Archiv")).doesNotExist();
        Instant geaendert = Instant.parse("2024-05-06T07:08:09Z");
        Files.setLastModifiedTime(archiv.resolve("Erika/Steuern/2024/Bescheid.pdf"), FileTime.from(geaendert));

        ablage.verschiebe(OFFEN, BESCHRAENKT);
        assertThat(sichtbares(archiv)).isEmpty();
        assertThat(ablage.pruefsumme(BESCHRAENKT)).isEqualTo(inhalt);
        assertThat(ablage.angaben(BESCHRAENKT).geaendertAm()).isEqualTo(geaendert);

        ablage.verschiebe(BESCHRAENKT, OFFEN);
        assertThat(ablage.pruefsumme(OFFEN)).isEqualTo(inhalt);
        assertThat(sichtbares(wurzel.resolve("Beschränkt"))).isEmpty();
    }

    @Test
    void nachEinemAbbruchBleibtNichtsImOffenenOrdner() throws IOException {
        Ablage ablage = pruefe(archiv).ablage();
        Pruefsumme inhalt = lege(ablage, OFFEN, "Bescheid");
        // Die Kopie war fertig, das Original noch nicht weg.
        lege(ablage, BESCHRAENKT, "Bescheid");
        ablage.vollende(OFFEN, BESCHRAENKT, inhalt);
        assertThat(sichtbares(archiv)).isEmpty();
        assertThat(ablage.pruefsumme(BESCHRAENKT)).isEqualTo(inhalt);

        // Das Original war weg, nur seine Ordner noch nicht.
        Files.createDirectories(archiv.resolve("Erika/Steuern/2024"));
        ablage.vollende(OFFEN, BESCHRAENKT, inhalt);
        assertThat(sichtbares(archiv)).isEmpty();
    }

    @Test
    void wasSchonDaIstZiehtBeimEinstellenUm() throws IOException {
        Ablage vorher = pruefe(null).ablage();
        lege(vorher, OFFEN, "offen");
        lege(vorher, BESCHRAENKT, "beschränkt");
        merke(OFFEN);
        // Ein früherer Versuch hat eine Datei schon kopiert.
        Ablagepfad kopiert = new Ablagepfad("Archiv/Erika/kopiert.txt");
        lege(vorher, kopiert, "kopiert");
        Files.createDirectories(archiv.resolve("Erika"));
        Files.writeString(archiv.resolve("Erika/kopiert.txt"), "kopiert");

        Dateiablage getrennt = pruefe(archiv);
        assertThat(hinweis(getrennt)).isNull();
        assertThat(inhalt(getrennt.ablage(), OFFEN)).isEqualTo("offen");
        assertThat(inhalt(getrennt.ablage(), kopiert)).isEqualTo("kopiert");
        assertThat(inhalt(getrennt.ablage(), BESCHRAENKT)).isEqualTo("beschränkt");
        assertThat(sichtbares(wurzel.resolve("Archiv"))).isEmpty();
        assertThat(sichtbares(archiv)).noneMatch(pfad -> pfad.toString().contains("Beschränkt"));
        assertThat(hinweis(pruefe(archiv))).as("nach einem Neustart").isNull();
    }

    @Test
    void liegtDortEtwasAnderesBleibtBeides() throws IOException {
        lege(pruefe(null).ablage(), OFFEN, "eigenes");
        Path fremd = archiv.resolve("Erika/Steuern/2024/Bescheid.pdf");
        Files.createDirectories(fremd.getParent());
        Files.writeString(fremd, "fremd");

        Dateiablage getrennt = pruefe(archiv);
        assertThat(hinweis(getrennt)).isEqualTo("ablage.archivUmzugGescheitert");
        assertThatThrownBy(() -> getrennt.ablage().angaben(OFFEN)).isInstanceOf(AblageNichtErreichbar.class);
        assertThat(fremd).hasContent("fremd");
        assertThat(wurzel.resolve(OFFEN.wert())).hasContent("eigenes");

        Files.delete(fremd);
        getrennt.pruefe();
        assertThat(hinweis(getrennt)).isNull();
        assertThat(inhalt(getrennt.ablage(), OFFEN)).isEqualTo("eigenes");
    }

    @Test
    void einNichtEingehaengterOrdnerGiltNichtAlsLeer(@TempDir Path leer) throws IOException {
        lege(pruefe(archiv).ablage(), OFFEN, "offen");
        merke(OFFEN);

        Dateiablage ohneFreigabe = pruefe(leer);
        assertThat(hinweis(ohneFreigabe)).isEqualTo("ablage.archivLeer");
        assertThatThrownBy(() -> lege(ohneFreigabe.ablage(), new Ablagepfad("Archiv/neu.txt"), "neu"))
                .isInstanceOf(AblageNichtErreichbar.class);
        assertThat(leer).isEmptyDirectory();
        assertThat(hinweis(pruefe(leer.resolve("fehlt")))).isEqualTo("ablage.archivFehlt");

        // Ohne die Einstellung ist es genauso, bis der Inhalt wieder in der Ablage liegt.
        assertThat(hinweis(pruefe(null))).isEqualTo("ablage.archivNichtEingestellt");
        FileSystemUtils.copyRecursively(archiv, wurzel.resolve("Archiv"));
        Dateiablage wiederEine = pruefe(null);
        assertThat(hinweis(wiederEine)).isNull();
        assertThat(inhalt(wiederEine.ablage(), OFFEN)).isEqualTo("offen");
    }

    @Test
    void derOrdnerDarfDieAblageNichtEnthaltenUndKeinerAnderenGehoeren(@TempDir Path oben) throws IOException {
        Files.createDirectories(oben.resolve("nas/wuehlmaus"));
        Path eigentliche = wurzel;
        wurzel = oben.resolve("nas/wuehlmaus");
        assertThat(hinweis(pruefe(oben))).isEqualTo("ablage.archivEnthaeltAblage");
        assertThat(hinweis(pruefe(wurzel))).isEqualTo("ablage.archivEnthaeltAblage");
        // Der Ordner „Archiv“ in der Ablage geht dagegen, dann ändert sich nichts.
        lege(pruefe(null).ablage(), OFFEN, "offen");
        Dateiablage derselbe = pruefe(wurzel.resolve("Archiv"));
        assertThat(hinweis(derselbe)).isNull();
        assertThat(inhalt(derselbe.ablage(), OFFEN)).isEqualTo("offen");

        wurzel = eigentliche;
        Files.writeString(archiv.resolve(OrdnerAblage.KENNZEICHEN), OrdnerAblage.archivkennzeichen(UUID.randomUUID()));
        Files.writeString(archiv.resolve("fremd.txt"), "fremd");
        assertThat(hinweis(pruefe(archiv))).isEqualTo("ablage.archivGehoertAnderer");
        Files.delete(archiv.resolve("fremd.txt"));
        assertThat(hinweis(pruefe(archiv))).isNull();
    }

    @Test
    void eineSicherungLaesstSichInZweiOrdnerZurueckspielen() throws IOException {
        UUID kennung = UUID.randomUUID();
        Ablage ablage = Ablagewiederherstellung.oeffne(wurzel, archiv, kennung);
        lege(ablage, OFFEN, "offen");
        lege(ablage, BESCHRAENKT, "beschränkt");
        assertThat(archiv.resolve("Erika/Steuern/2024/Bescheid.pdf")).hasContent("offen");
        assertThat(hinweis(pruefe(archiv))).isNull();
        assertThatThrownBy(() -> Ablagewiederherstellung.oeffne(wurzel, wurzel, kennung))
                .isInstanceOf(AblageNichtErreichbar.class);

        // Auch ohne eigenen Ordner, dann entsteht das Archiv in der Ablage neu.
        Ablage zusammen = Ablagewiederherstellung.oeffne(wurzel, null, kennung);
        lege(zusammen, OFFEN, "offen");
        assertThat(wurzel.resolve(OFFEN.wert())).hasContent("offen");
    }

    private Dateiablage pruefe(@Nullable Path eigener) {
        Dateiablage dateiablage = new Dateiablage(jdbc, wurzel, eigener, Duration.ofSeconds(10));
        dateiablage.pruefe();
        return dateiablage;
    }

    private static @Nullable String hinweis(Dateiablage dateiablage) {
        return dateiablage.hinweis().map(text -> text.schluessel()).orElse(null);
    }

    private static Pruefsumme lege(Ablage ablage, Ablagepfad pfad, String inhalt) throws IOException {
        return ablage.schreibe(pfad, new ByteArrayInputStream(inhalt.getBytes()));
    }

    private static String inhalt(Ablage ablage, Ablagepfad pfad) throws IOException {
        try (InputStream strom = ablage.lies(pfad)) {
            return new String(strom.readAllBytes());
        }
    }

    /** Alles in dem Ordner außer dem Kennzeichen, auch leere Ordner. */
    private static List<Path> sichtbares(Path ordner) throws IOException {
        if (!Files.exists(ordner)) {
            return List.of();
        }
        try (Stream<Path> alles = Files.walk(ordner)) {
            return alles.filter(pfad -> !pfad.equals(ordner)
                            && !pfad.getFileName().toString().equals(OrdnerAblage.KENNZEICHEN))
                    .toList();
        }
    }

    /** Die Datenbank kennt danach ein Dokument mit dieser Datei. */
    private void merke(Ablagepfad pfad) {
        Zugriff.alsDienst(() -> jdbc.sql("""
                        with neu as (insert into dokument (titel) values ('Bescheid') returning id)
                        insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, mime)
                        select neu.id, ablage.id, ?, sha256('x'), 1, 'application/pdf' from neu, ablage
                        """).param(pfad.wert()).update());
    }
}
