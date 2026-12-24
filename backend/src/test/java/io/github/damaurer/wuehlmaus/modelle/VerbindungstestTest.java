package io.github.damaurer.wuehlmaus.modelle;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Art;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Ergebnis;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Schritt;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Test;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VerbindungstestTest {

    private LlmAttrappe server;

    @BeforeEach
    void starte() throws IOException {
        server = new LlmAttrappe();
    }

    @AfterEach
    void beende() {
        server.close();
    }

    @org.junit.jupiter.api.Test
    void einVollstaendigerServerBestehtAlles() {
        List<Schritt> gemeldet = new ArrayList<>();
        Test test = new Verbindungstest(verbindung(""), gemeldet::add, Duration.ofMinutes(1)).fuehreAus();

        assertThat(test.schritte())
                .isEqualTo(gemeldet)
                .extracting(Schritt::art)
                .containsExactly(Art.ANTWORT, Art.FORMAT, Art.FUNKTIONEN, Art.TEXTLAENGE);
        assertThat(test.schritte()).extracting(Schritt::ergebnis).containsOnly(Ergebnis.GUT);
        assertThat(test.textlaenge()).isEqualTo(32000);
        assertThat(test.zusatzangaben()).isTrue();
        assertThat(server.anmeldungen).as("Ohne Schlüssel keine Anmeldung").containsOnly("null");
    }

    /** Auch dann, wenn der Server nicht sagt, wie viele Token er gelesen hat. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void erkenntDassDerServerLangeTexteAbschneidet(boolean nenntToken) {
        server.kontext = 5000;
        server.schneidetAb = true;
        server.nenntToken = nenntToken;

        Test test = teste();

        Schritt laenge = schritt(test, Art.TEXTLAENGE);
        assertThat(laenge.ergebnis()).isEqualTo(Ergebnis.EINGESCHRAENKT);
        assertThat(Deutsch.von(laenge.text()))
                .contains(nenntToken ? "schneidet der Server ab" : "geht der Anfang verloren");
        assertThat(test.textlaenge()).isBetween(3500, 5000);
    }

    @org.junit.jupiter.api.Test
    void erkenntAuchEinenSehrKurzenKontext() {
        server.kontext = 500;
        server.schneidetAb = true;

        Test test = teste();

        assertThat(schritt(test, Art.TEXTLAENGE).ergebnis()).isEqualTo(Ergebnis.FEHLT);
        assertThat(Deutsch.von(schritt(test, Art.TEXTLAENGE).text()))
                .contains("schneidet schon einen Text von zwei Seiten ab");
        assertThat(test.bestanden()).isTrue();
    }

    @org.junit.jupiter.api.Test
    void unterscheidetAblehnenVonAbschneiden() {
        server.kontext = 10_000;

        Test test = teste();

        assertThat(schritt(test, Art.TEXTLAENGE).ergebnis()).isEqualTo(Ergebnis.GUT);
        assertThat(Deutsch.von(schritt(test, Art.TEXTLAENGE).text())).contains("lehnt der Server ab");
        assertThat(test.textlaenge()).isBetween(8000, 10_000);
    }

    @org.junit.jupiter.api.Test
    void einUnaufmerksamesModellVerfaelschtDieGrenzeDesServersNicht() {
        server.kontext = 5000;
        server.schneidetAb = true;
        server.unaufmerksamAb = 2000;

        assertThat(teste().textlaenge()).isBetween(4000, 5000);
    }

    @org.junit.jupiter.api.Test
    void hoertAufWennDasMessenZuLangeDauert() {
        Test test = new Verbindungstest(verbindung(""), schritt -> {}, Duration.ZERO).fuehreAus();

        assertThat(Deutsch.von(schritt(test, Art.TEXTLAENGE).text())).contains("mindestens", "zu lange");
        assertThat(test.textlaenge()).isEqualTo(Textlaenge.EMPFOHLEN);
    }

    @org.junit.jupiter.api.Test
    void sagtWasDemServerFehlt() {
        server.kenntFormat = false;
        server.kenntFunktionen = false;

        Test test = teste();

        assertThat(schritt(test, Art.ANTWORT).ergebnis()).isEqualTo(Ergebnis.GUT);
        assertThat(schritt(test, Art.FORMAT).ergebnis()).isEqualTo(Ergebnis.FEHLT);
        assertThat(schritt(test, Art.FUNKTIONEN).ergebnis()).isEqualTo(Ergebnis.FEHLT);
        assertThat(schritt(test, Art.TEXTLAENGE).ergebnis()).isEqualTo(Ergebnis.GUT);
    }

    @org.junit.jupiter.api.Test
    void kommtMitServernZurechtDieNurDasNoetigsteAnnehmen() {
        server.kenntZusatzangaben = false;

        Test test = teste();

        assertThat(test.zusatzangaben()).isFalse();
        assertThat(test.schritte()).extracting(Schritt::ergebnis).containsOnly(Ergebnis.GUT);
    }

    @org.junit.jupiter.api.Test
    void nenntBeiFalschemModellDieVorhandenen() {
        server.modell = "anderes";

        Test test = teste();

        assertThat(test.bestanden()).isFalse();
        assertThat(test.schritte())
                .singleElement()
                .satisfies(schritt ->
                        assertThat(Deutsch.von(schritt.text())).contains("kennt dieses Modell", "Er nennt: anderes."));
    }

    @org.junit.jupiter.api.Test
    void schicktDenSchluesselMit() {
        server.schluessel = "geheim";
        assertThat(teste().schritte())
                .singleElement()
                .satisfies(schritt -> assertThat(Deutsch.von(schritt.text())).contains("Schlüssel"));

        Test test = new Verbindungstest(verbindung("geheim"), schritt -> {}, Duration.ofMinutes(1)).fuehreAus();
        assertThat(test.schritte()).extracting(Schritt::ergebnis).containsOnly(Ergebnis.GUT);
    }

    @org.junit.jupiter.api.Test
    void einAusgeschalteterServerIstEinErgebnisUndKeinAbbruch() throws IOException {
        int frei;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            frei = socket.getLocalPort();
        }
        Verbindung verbindung =
                new Verbindung(URI.create("http://127.0.0.1:" + frei + "/v1"), "probe", "", Proxy.NO_PROXY);

        Test test = new Verbindungstest(verbindung, schritt -> {}, Duration.ofMinutes(1)).fuehreAus();

        assertThat(test.schritte())
                .singleElement()
                .satisfies(schritt -> assertThat(Deutsch.von(schritt.text()))
                        .contains("kein LLM erreichbar", "host.docker.internal"));
    }

    private Verbindung verbindung(String schluessel) {
        return new Verbindung(server.adresse(), "probe", schluessel, Proxy.NO_PROXY);
    }

    private Test teste() {
        return new Verbindungstest(verbindung(""), schritt -> {}, Duration.ofMinutes(1)).fuehreAus();
    }

    private static Schritt schritt(Test test, Art art) {
        return test.schritte().stream().filter(s -> s.art() == art).findFirst().orElseThrow();
    }
}
