package io.github.damaurer.wuehlmaus.zugaenge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@Import(Datenbankcontainer.class)
@ExtendWith(OutputCaptureExtension.class)
class ZugaengeTest {

    private static final String PASSWORT = "ganz geheimes Passwört";

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PostgreSQLContainer datenbank;

    @Autowired
    private JsonMapper json;

    @TempDir
    private Path ordner;

    private Path datei;
    private String ersterSchluessel;

    @BeforeEach
    void legeSchluesselAn() throws IOException {
        Zugriff.alsDienst(() -> jdbc.sql("delete from zugang").update());
        datei = ordner.resolve("hauptschluessel");
        ersterSchluessel = "1:" + neuerSchluessel();
        Files.writeString(datei, ersterSchluessel + "\n");
    }

    @Test
    void speichertErsetztUndLoescht() {
        Zugaenge zugaenge = starte();
        UUID id = speichere(zugaenge, PASSWORT);
        assertThat(lies(zugaenge, id)).isEqualTo(PASSWORT);

        ersetze(zugaenge, id, "neu");
        assertThat(lies(zugaenge, id)).isEqualTo("neu");

        Zugriff.alsDienst(() -> {
            zugaenge.loesche(id);
            return null;
        });
        assertThatThrownBy(() -> lies(zugaenge, id)).isInstanceOf(NichtGefunden.class);
        assertThatThrownBy(() -> ersetze(zugaenge, id, "neu")).isInstanceOf(NichtGefunden.class);
    }

    @Test
    void einDatenbankabzugVerraetWederGeheimnisNochSchluessel() throws Exception {
        speichere(starte(), PASSWORT);

        String abzug = datenbank
                .execInContainer("pg_dump", "--username=wuehlmaus", "--inserts", "wuehlmaus")
                .getStdout();

        byte[] schluessel = Base64.getDecoder().decode(ersterSchluessel.substring(2));
        assertThat(abzug)
                .contains("INSERT INTO public.zugang")
                .doesNotContain(PASSWORT, ersterSchluessel.substring(2))
                .doesNotContain(HexFormat.of().formatHex(PASSWORT.getBytes(StandardCharsets.UTF_8)))
                .doesNotContain(HexFormat.of().formatHex(schluessel));
    }

    @Test
    void gleicheGeheimnisseSehenVerschiedenAusUndLassenSichNichtVertauschen() {
        Zugaenge zugaenge = starte();
        UUID erstes = speichere(zugaenge, PASSWORT);
        UUID zweites = speichere(zugaenge, PASSWORT);
        assertThat(anzahl("select count(distinct geheimnis) from zugang")).isEqualTo(2);

        Zugriff.alsDienst(() -> jdbc.sql("""
                        update zugang ziel set geheimnis = quelle.geheimnis, nonce = quelle.nonce
                          from zugang quelle where ziel.id = ? and quelle.id = ?
                        """).params(zweites, erstes).update());

        assertThatThrownBy(() -> lies(zugaenge, zweites)).isInstanceOf(IllegalStateException.class);
        assertThat(lies(zugaenge, erstes)).isEqualTo(PASSWORT);
    }

    @Test
    void personenKommenNichtAnDieTabelle() {
        Zugaenge zugaenge = starte();
        UUID id = speichere(zugaenge, PASSWORT);

        assertThatThrownBy(() -> Zugriff.alsPerson(UUID.randomUUID(), () -> zugaenge.lies(id)))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void schluesselwechselBrauchtKeineNeueEingabe(CapturedOutput ausgabe) throws IOException {
        UUID id = speichere(starte(), PASSWORT);
        String zweiterSchluessel = "2:" + neuerSchluessel();

        Files.write(datei, List.of(ersterSchluessel, zweiterSchluessel));
        assertThat(lies(starte(), id)).isEqualTo(PASSWORT);
        assertThat(anzahl("select count(*) from zugang where schluessel_version = 2"))
                .isEqualTo(1);

        Files.writeString(datei, zweiterSchluessel);
        Zugaenge ohneAlten = starte();
        assertThat(lies(ohneAlten, id)).isEqualTo(PASSWORT);
        assertThat(ohneAlten.hinweis()).isEmpty();
        assertThat(ausgabe)
                .contains("Zugangsdaten auf Hauptschlüssel 2 umgestellt: 1")
                .doesNotContain(PASSWORT, ersterSchluessel, zweiterSchluessel);
    }

    @Test
    void fehlenderSchluesselWirdErklaertUndNichtsGehtVerloren(CapturedOutput ausgabe) throws IOException {
        UUID id = speichere(starte(), PASSWORT);
        Files.delete(datei);

        Zugaenge ohne = starte();

        assertThat(ohne.hinweis())
                .hasValueSatisfying(text -> assertThat(Deutsch.von(text))
                        .startsWith("Der Hauptschlüssel fehlt.")
                        .contains("aus deiner Sicherung"));
        assertThat(ausgabe).contains("zugang.hauptschluesselFehlt");
        // Ein neuer Schlüssel machte die gespeicherten Zugangsdaten endgültig unlesbar.
        assertThat(ohne.abhilfe()).isEqualTo(Zugaenge.Abhilfe.VON_HAND);
        assertThatThrownBy(() -> lies(ohne, id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> speichere(ohne, "neu")).isInstanceOf(IllegalStateException.class);

        Files.writeString(datei, ersterSchluessel);
        assertThat(lies(starte(), id)).isEqualTo(PASSWORT);
    }

    @Test
    void ohneSchluesselUndOhneZugangsdatenHilftEinNeuer() throws IOException {
        Files.delete(datei);
        assertThat(starte().abhilfe()).isEqualTo(Zugaenge.Abhilfe.ANLEGEN);
    }

    @Test
    void falscherSchluesselWirdErkanntBisDieZugangsdatenErsetztSind() throws IOException {
        UUID id = speichere(starte(), PASSWORT);
        Files.writeString(datei, "1:" + neuerSchluessel());

        Zugaenge falscher = starte();
        assertThat(falscher.hinweis())
                .hasValueSatisfying(
                        text -> assertThat(Deutsch.von(text)).contains("nicht zum Hauptschlüssel passen: 1"));

        ersetze(falscher, id, "neu");
        assertThat(falscher.hinweis()).isEmpty();
        assertThat(lies(falscher, id)).isEqualTo("neu");
    }

    @Test
    void unbrauchbareDateiNenntDieStelleAberNichtDenInhalt() throws IOException {
        for (String zeile : List.of("1:zuKurz", ersterSchluessel, neuerSchluessel())) {
            Files.write(datei, List.of(ersterSchluessel, zeile));
            assertThat(starte().hinweis())
                    .hasValueSatisfying(text -> assertThat(Deutsch.von(text))
                            .contains("Zeile 2 ungültig")
                            .doesNotContain(zeile));
        }
        Files.writeString(datei, "\n");
        assertThat(starte().hinweis())
                .hasValueSatisfying(text -> assertThat(Deutsch.von(text)).contains("ist leer"));
        Files.delete(datei);
        Files.createDirectory(datei);
        assertThat(starte().hinweis())
                .hasValueSatisfying(text -> assertThat(Deutsch.von(text)).contains("lässt sich nicht lesen"));
    }

    @Test
    void geheimnisErscheintWederAlsTextNochAlsJson() {
        record Antwort(Geheimnis geheimnis) {}
        Antwort antwort = new Antwort(new Geheimnis(PASSWORT));

        assertThat(antwort.toString()).doesNotContain(PASSWORT);
        assertThat(json.writeValueAsString(antwort)).doesNotContain(PASSWORT);
    }

    private Zugaenge starte() {
        Zugaenge zugaenge = new Zugaenge(jdbc, datei);
        zugaenge.afterSingletonsInstantiated();
        return zugaenge;
    }

    private static UUID speichere(Zugaenge zugaenge, String wert) {
        return Zugriff.alsDienst(() -> zugaenge.speichere(new Geheimnis(wert)));
    }

    private static void ersetze(Zugaenge zugaenge, UUID id, String wert) {
        Zugriff.alsDienst(() -> {
            zugaenge.ersetze(id, new Geheimnis(wert));
            return null;
        });
    }

    private static String lies(Zugaenge zugaenge, UUID id) {
        return Zugriff.alsDienst(() -> zugaenge.lies(id)).klartext();
    }

    private long anzahl(String frage) {
        return Zugriff.alsDienst(() -> jdbc.sql(frage).query(Long.class).single());
    }

    private static String neuerSchluessel() {
        byte[] schluessel = new byte[32];
        new SecureRandom().nextBytes(schluessel);
        return Base64.getEncoder().encodeToString(schluessel);
    }
}
