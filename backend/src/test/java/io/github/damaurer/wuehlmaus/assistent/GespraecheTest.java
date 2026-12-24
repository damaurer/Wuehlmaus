package io.github.damaurer.wuehlmaus.assistent;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Beleglage;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraech;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gesucht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Rolle;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Umfang;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmAttrappe;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "wuehlmaus.llm.nachsehen=200ms")
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class GespraecheTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Llm llm;

    @Autowired
    private Antworten antworten;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private Testdokumente daten;
    private UUID erika;
    private LlmAttrappe server;

    @BeforeEach
    void starte() throws Exception {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        server = new LlmAttrappe();
        frage(
                put("/api/llm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adresse\": \"" + server.adresse()
                                + "\", \"modell\": \"probe\", \"ausserhalbBestaetigt\": false}"),
                erika,
                Person.Rolle.VERWALTER,
                204);
        warteBis(llm::bereit);
    }

    @AfterEach
    void beende() {
        server.freigabe.release(1_000_000);
        server.close();
    }

    @Test
    void eineAntwortKommtStueckweiseUndStehtDanachImGespraech() throws Exception {
        server.teile = List.of("Guten ", "Tag 🐭,\n", "Erika.");
        server.freigabe.drainPermits();

        Gespraech neu = beginne("  Hallo,\nwer bist du?  ");
        Nachricht offen = neu.nachrichten().getLast();
        assertThat(neu.titel()).isEqualTo("Hallo, wer bist du?");
        assertThat(neu.nachrichten()).extracting(Nachricht::rolle).containsExactly(Rolle.PERSON, Rolle.WUEHLMAUS);
        assertThat(offen.zustand()).isEqualTo(Zustand.LAEUFT);

        var strom = CompletableFuture.supplyAsync(() -> strom(neu.id(), offen.id()));
        server.freigabe.release();
        warteBis(() -> antworten.zu(offen.id()).orElseThrow().text().equals("Guten "));
        Thread.sleep(200);
        server.freigabe.release(2);

        String ereignisse = strom.get(20, TimeUnit.SECONDS);
        assertThat(ereignisse)
                .contains("event: text\ndata: {\"ab\":0,\"text\":\"Guten \"}\n\n")
                .contains("\"ab\":6")
                .contains("event: ende\ndata: {")
                .contains("\"text\":\"Guten Tag 🐭,\\nErika.\",\"zustand\":\"FERTIG\"");
        assertThat(ereignisse.indexOf("event: ende")).isGreaterThan(ereignisse.lastIndexOf("event: text"));

        assertThat(lies(neu.id()).nachrichten().getLast().text()).isEqualTo("Guten Tag 🐭,\nErika.");
        // Wer erst jetzt dazukommt, bekommt sie auch.
        assertThat(strom(neu.id(), offen.id())).contains("event: ende").contains("Erika.");
    }

    @Test
    void passendeDokumenteKommenVorDemTextUndBleibenImGespraech() throws Exception {
        UUID dokument = beleg("Nistkastenrechnung", 2);
        server.teile = List.of("Sieh dort nach.");
        server.freigabe.drainPermits();
        Gespraech neu = beginne("Zeig mir die Nistkastenrechnung");
        Nachricht offen = neu.nachrichten().getLast();
        var strom = CompletableFuture.supplyAsync(() -> strom(neu.id(), offen.id()));

        // Sie stehen schon da, solange das LLM noch nichts geschrieben hat.
        warteBis(() -> liesJetzt(neu.id()).nachrichten().getLast().karten().size() == 1);
        assertThat(lies(neu.id()).nachrichten().getLast().zustand()).isEqualTo(Zustand.LAEUFT);
        server.freigabe.release();

        String ereignisse = strom.get(20, TimeUnit.SECONDS);
        assertThat(ereignisse.indexOf("event: karten"))
                .isNotNegative()
                .isEqualTo(ereignisse.lastIndexOf("event: karten"))
                .isLessThan(ereignisse.indexOf("event: text"));
        Nachricht antwort = lies(neu.id()).nachrichten().getLast();
        assertThat(antwort.karten()).singleElement().satisfies(karte -> {
            assertThat(karte.dokument().id()).isEqualTo(dokument);
            assertThat(karte.seite()).isEqualTo(2);
        });
        assertThat(neu.nachrichten().getFirst().karten()).isEmpty();

        // Wird das Dokument beschränkt, ist es auch aus dem alten Gespräch weg.
        daten.beschraenkeDokument(dokument);
        assertThat(lies(neu.id()).nachrichten().getLast().karten()).isEmpty();
        assertThat(strom(neu.id(), offen.id())).doesNotContain("Nistkastenrechnung");
    }

    @Test
    void dokumenteKommenAuchOhneLlmAberNichtZuEinemDank() throws Exception {
        beleg("Futterhausrechnung Danke", 1);
        frage(delete("/api/llm"), erika, Person.Rolle.VERWALTER, 204);
        warteBis(() -> !llm.bereit());

        Nachricht antwort = fertig(beginne("Futterhausrechnung").id());
        assertThat(antwort.zustand()).isEqualTo(Zustand.GESCHEITERT);
        assertThat(antwort.karten()).hasSize(1);

        assertThat(fertig(beginne("Vielen Dank! 😊 Danke.").id()).karten()).isEmpty();
        assertThat(fertig(beginne("Mein Passwort ist Futterhausrechnung1!").id())
                        .karten())
                .isEmpty();
    }

    @Test
    void dasLlmLiestDieTextstellenUndDieAntwortWirdDamitVerglichen() throws Exception {
        beleg("Vogeltränkenrechnung 48,50 EUR", 1);
        server.teile = List.of("Sie kostet 48,50 € ", "[1], nicht 84,50 € [7].");
        Nachricht antwort =
                fertig(beginne("Was kostet die Vogeltränkenrechnung?").id());

        assertThat(letzteFrage())
                .contains("Es schreibt Erika.")
                .contains("gehört Erika\nSeite 1:\nVogeltränkenrechnung 48,50 EUR")
                .endsWith("Was kostet die Vogeltränkenrechnung?");
        assertThat(antwort.text()).isEqualTo("Sie kostet 48,50 € [1], nicht 84,50 €.");
        assertThat(antwort.beleglage()).isEqualTo(Beleglage.BELEGT);
        assertThat(antwort.karten())
                .singleElement()
                .satisfies(karte -> assertThat(karte.quelle()).isTrue());
        assertThat(antwort.unbelegt())
                .singleElement()
                .satisfies(marke -> assertThat(antwort.text().substring(marke.anfang(), marke.ende()))
                        .isEqualTo("84,50"));
    }

    @Test
    void dasLlmErfaehrtWennEinJahrAusDerFrageNirgendsSteht() throws Exception {
        beleg("Starenkastenrechnung von 2022", 1);
        fertig(beginne("Starenkastenrechnung 2020").id());
        assertThat(letzteFrage()).contains("In keiner Textstelle steht 2020.");
        fertig(beginne("Starenkastenrechnung 2022").id());
        assertThat(letzteFrage()).doesNotContain("In keiner Textstelle");
    }

    @Test
    void wasDiePersonNichtSehenDarfBekommtAuchDasLlmNicht() throws Exception {
        UUID dokument = beleg("Igelhausrechnung 999,99 EUR", 1);
        daten.beschraenkeDokument(dokument);
        Nachricht antwort = fertig(beginne("Igelhausrechnung").id());
        assertThat(letzteFrage()).contains("keine Textstelle gefunden").doesNotContain("999,99");
        assertThat(letzteFrage()).doesNotContain("Hinweis");
        assertThat(antwort.karten()).isEmpty();
    }

    @Test
    void nachJemandAnderemGefragtAntwortetEsNurAusDessenDokumenten() throws Exception {
        UUID anna = daten.person("Anna");
        beleg("Schneckenzaun 11,11 EUR", 1);
        beleg(anna, "Schneckenzaun 22,22 EUR", 1);

        UUID gespraech = beginne("Was kostet Annas Schneckenzaun?").id();
        Nachricht antwort = fertig(gespraech);
        assertThat(letzteFrage())
                .contains("22,22 EUR")
                .contains("Gefragt ist nach Anna, nach niemandem sonst.")
                .doesNotContain("11,11");
        assertThat(antwort.gesucht())
                .isEqualTo(new Gesucht("Was kostet Annas Schneckenzaun?", Umfang.PERSONEN, List.of("Anna")));

        frage(mitText(post("/api/gespraeche/" + gespraech + "/fragen"), "Und meiner?"), erika, 200);
        assertThat(fertig(gespraech).gesucht().umfang()).isEqualTo(Umfang.EIGENE);
        assertThat(letzteFrage())
                .contains("11,11 EUR")
                .contains("knüpft an eine frühere an")
                .doesNotContain("22,22");

        // Ein Dank dazwischen ändert nicht, worum es geht.
        frage(mitText(post("/api/gespraeche/" + gespraech + "/fragen"), "Danke"), erika, 200);
        assertThat(fertig(gespraech).gesucht()).isNull();
        frage(mitText(post("/api/gespraeche/" + gespraech + "/fragen"), "Suche bei allen"), erika, 200);
        assertThat(fertig(gespraech).gesucht())
                .isEqualTo(new Gesucht("Was kostet Schneckenzaun?", Umfang.ALLE, List.of()));
        assertThat(letzteFrage()).contains("11,11 EUR").contains("22,22 EUR");
    }

    @Test
    void obEsEinBeschraenktesDokumentGibtErfaehrtNiemand() throws Exception {
        UUID anna = daten.person("Anna");
        server.teile = List.of(Antwortpruefung.NICHTS_GEFUNDEN);
        String frage = "Was kostet Annas Dachsbau?";
        String ohne = ohneKennungen(fertig(beginne(frage).id()));
        String gelesen = letzteFrage();

        daten.beschraenkeDokument(beleg(anna, "Dachsbau 33,33 EUR", 1), anna);
        assertThat(ohneKennungen(fertig(beginne(frage).id()))).isEqualTo(ohne);
        assertThat(letzteFrage()).isEqualTo(gelesen).doesNotContain("33,33");
        assertThat(ohneKennungen(
                        fertig(beginne("Suche bei allen nach dem Dachsbau").id())))
                .contains("NICHTS_GEFUNDEN")
                .contains("karten=[]");
    }

    /** Alles, was die Person zu einer Antwort bekommt, außer Id und Zeitpunkt. */
    private static String ohneKennungen(Nachricht n) {
        return n.toString()
                .replace(n.id().toString(), "")
                .replace(n.erstelltAm().toString(), "");
    }

    @Test
    void ausEinemSpaeterBeschraenktenDokumentBleibtKeineAntwortStehen() throws Exception {
        UUID dokument = beleg("Meisenknödelrechnung 77,70 EUR", 1);
        server.teile = List.of("Sie kostet 77,70 € [1].");
        UUID gespraech = beginne("Meisenknödelrechnung").id();
        UUID erste = fertig(gespraech).id();
        // Die zweite Antwort hat das Dokument nur über die erste gesehen.
        server.teile = List.of("Wie gesagt 77,70 €.");
        frage(mitText(post("/api/gespraeche/" + gespraech + "/fragen"), "Danke"), erika, 200);
        assertThat(fertig(gespraech).text()).contains("77,70");
        assertThat(server.letzteAnfrage.toString()).contains("Sie kostet 77,70 €.");

        daten.beschraenkeDokument(dokument);
        assertVerschwunden(gespraech, erste);
        // Was danach kommt, hat mit dem Dokument nichts mehr zu tun und bleibt.
        server.teile = List.of("Gern.");
        frage(mitText(post("/api/gespraeche/" + gespraech + "/fragen"), "Danke"), erika, 200);
        assertThat(fertig(gespraech).text()).isEqualTo("Gern.");
        assertThat(server.letzteAnfrage.toString()).doesNotContain("77,70");

        // Auch gelöscht taucht nichts wieder auf.
        Zugriff.alsDienst(() ->
                jdbc.sql("delete from dokument where id = ?").param(dokument).update());
        assertVerschwunden(gespraech, erste);
    }

    private void assertVerschwunden(UUID gespraech, UUID antwort) throws Exception {
        assertThat(frage(get("/api/gespraeche/" + gespraech), erika, 200)).doesNotContain("77,70");
        assertThat(strom(gespraech, antwort)).doesNotContain("77,70");
        List<Nachricht> nachrichten = lies(gespraech).nachrichten();
        assertThat(List.of(nachrichten.get(1), nachrichten.get(3))).allSatisfy(n -> {
            assertThat(n.text()).isEmpty();
            assertThat(n.karten()).isEmpty();
            assertThat(Deutsch.von(n.hinweis())).isEqualTo("Diese Antwort ist nicht mehr verfügbar.");
        });
        // Am Text vorbei an der Funktion lässt die Datenbank niemanden.
        assertThatThrownBy(() -> Zugriff.alsPerson(erika, () -> anzahl("select count(text) from nachricht")))
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> Zugriff.alsPerson(erika, () -> anzahl("select count(*) from nachricht_beleg")))
                .hasStackTraceContaining("permission denied");
    }

    /** Was das LLM als letzte Nachricht bekommen hat. */
    private String letzteFrage() {
        return server.letzteAnfrage
                .path("messages")
                .valueStream()
                .toList()
                .getLast()
                .path("content")
                .asString();
    }

    /** Ein Dokument von Erika mit diesem Wort auf der angegebenen Seite. */
    private UUID beleg(String wort, int seite) {
        return beleg(erika, wort, seite);
    }

    private UUID beleg(UUID besitzer, String wort, int seite) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        Zugriff.alsDienst(() -> {
            jdbc.sql("insert into dokument_besitzer values (?, ?)")
                    .params(dokument, besitzer)
                    .update();
            jdbc.sql("insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, 'struktur')")
                    .params(dokument, seite, wort)
                    .update();
            return jdbc.sql("insert into abschnitt (dokument_id, seite, nr, text) values (?, ?, 1, ?)")
                    .params(dokument, seite, wort)
                    .update();
        });
        return dokument;
    }

    @Test
    void ohneVerbindungZumGeraetEntstehtDieAntwortTrotzdem() throws Exception {
        server.teile = List.of("Eins ", "zwei.");
        Gespraech neu = beginne("Zähle bitte.");
        assertThat(fertig(neu.id()).text()).isEqualTo("Eins zwei.");
    }

    @Test
    void abbrechenBehaeltDenAnfangUndBeendetAuchDasLlm() throws Exception {
        server.teile = List.of("Anfang", " und", " so", " weiter", " bis", " zum", " Ende");
        server.freigabe.drainPermits();
        server.freigabe.release();
        Gespraech neu = beginne("Erzähle etwas Langes.");
        UUID antwort = neu.nachrichten().getLast().id();
        warteBis(() -> antworten.zu(antwort).orElseThrow().text().equals("Anfang"));

        // Solange sie läuft, geht keine zweite Frage.
        frage(mitText(post("/api/gespraeche/" + neu.id() + "/fragen"), "Noch da?"), erika, 409);

        frage(post("/api/gespraeche/" + neu.id() + "/antworten/" + antwort + "/abbruch"), erika, 204);
        Nachricht fertig = fertig(neu.id());
        assertThat(fertig.text()).isEqualTo("Anfang");
        assertThat(fertig.zustand()).isEqualTo(Zustand.ABGEBROCHEN);
        server.freigabe.release();
        warteBis(() -> server.getrennt.get() == 1);

        // Danach ist Abbrechen wirkungslos, und die nächste Frage geht.
        frage(post("/api/gespraeche/" + neu.id() + "/antworten/" + antwort + "/abbruch"), erika, 204);
        server.freigabe.release(10);
        frage(mitText(post("/api/gespraeche/" + neu.id() + "/fragen"), "Und weiter?"), erika, 200);
        assertThat(fertig(neu.id()).zustand()).isEqualTo(Zustand.FERTIG);
        assertThat(lies(neu.id()).nachrichten()).hasSize(4);
        // Das LLM bekommt den Verlauf mit, abwechselnd und mit der neuen Frage am Ende.
        assertThat(server.letzteAnfrage.path("messages").valueStream())
                .extracting(n -> n.path("role").asString())
                .containsExactly("system", "user", "assistant", "user");
        assertThat(server.letzteAnfrage.path("messages").path(3).path("content").asString())
                .endsWith(": Und weiter?");
    }

    @Test
    void nachEinemAbsturzGiltDieAntwortAlsAbgebrochen() throws Exception {
        Gespraech neu = beginne("Hallo?");
        UUID antwort = fertig(neu.id()).id();
        Zugriff.alsPerson(
                erika,
                () -> jdbc.sql("update nachricht set zustand = 'laeuft', text = '' where id = ?")
                        .param(antwort)
                        .update());

        assertThat(lies(neu.id()).nachrichten().getLast().zustand()).isEqualTo(Zustand.ABGEBROCHEN);
        assertThat(strom(neu.id(), antwort)).contains("event: ende").contains("ABGEBROCHEN");
        frage(mitText(post("/api/gespraeche/" + neu.id() + "/fragen"), "Noch einmal"), erika, 200);
        assertThat(fertig(neu.id()).zustand()).isEqualTo(Zustand.FERTIG);
        // Eine Frage ohne Antwort bekommt das LLM nicht mit.
        assertThat(server.letzteAnfrage.path("messages").size()).isEqualTo(2);
    }

    @Test
    void ohneLlmUndNachEinerStoerungStehtDortWarum() throws Exception {
        server.teile = List.of("Halb");
        server.reisstAb = true;
        Nachricht halb = fertig(beginne("Hallo?").id());
        assertThat(halb.zustand()).isEqualTo(Zustand.GESCHEITERT);
        assertThat(halb.text()).isEqualTo("Halb");
        assertThat(Deutsch.von(halb.hinweis())).contains("nicht vollständig");

        server.fehlerBeimAntworten = 500;
        assertThat(Deutsch.von(fertig(beginne("Hallo?").id()).hinweis())).contains("nicht geantwortet");

        frage(delete("/api/llm"), erika, Person.Rolle.VERWALTER, 204);
        warteBis(() -> !llm.bereit());
        Nachricht ohne = fertig(beginne("Hallo?").id());
        assertThat(ohne.zustand()).isEqualTo(Zustand.GESCHEITERT);
        assertThat(ohne.hinweis()).isNotNull();
    }

    @Test
    void einGespraechGehoertNurDerPersonDieEsFuehrt() throws Exception {
        Gespraech neu = beginne("Nur für mich");
        UUID antwort = fertig(neu.id()).id();
        String adresse = "/api/gespraeche/" + neu.id();
        UUID max = daten.person("Max");

        for (Person.Rolle rolle : Person.Rolle.values()) {
            assertThat(frage(get("/api/gespraeche"), max, rolle, 200)).isEqualTo("[]");
            frage(get(adresse), max, rolle, 404);
            frage(get(adresse + "/antworten/" + antwort), max, rolle, 404);
            frage(post(adresse + "/antworten/" + antwort + "/abbruch"), max, rolle, 404);
            frage(mitText(post(adresse + "/fragen"), "Darf ich?"), max, rolle, 404);
            frage(delete(adresse), max, rolle, 404);
        }
        // Auch ohne die Bedingung in den Abfragen gibt die Datenbank nichts heraus.
        for (String tabelle : List.of("gespraech", "nachricht")) {
            String abfrage = "select count(*) from " + tabelle;
            assertThat(Zugriff.alsPerson(max, () -> anzahl(abfrage))).isZero();
            assertThat(Zugriff.alsPerson(erika, () -> anzahl(abfrage))).isPositive();
        }
        assertThat(lies(neu.id()).nachrichten()).hasSize(2);
    }

    @Test
    void loeschenEntferntAllesAuchMittenInEinerAntwort() throws Exception {
        server.freigabe.drainPermits();
        Gespraech neu = beginne("Vergiss das wieder");
        UUID antwort = neu.nachrichten().getLast().id();

        frage(delete("/api/gespraeche/" + neu.id()), erika, 204);

        warteBis(() -> antworten.zu(antwort).isEmpty());
        frage(get("/api/gespraeche/" + neu.id()), erika, 404);
        assertThat(Zugriff.alsPerson(erika, () -> anzahl("select count(*) from nachricht")))
                .isZero();
    }

    @Test
    void einPasswortWirdWederGespeichertNochWeitergegeben() throws Exception {
        Gespraech neu = beginne("Mein Passwort ist Zaun7König!");
        fertig(neu.id());

        assertThat(server.letzteAnfrage.toString())
                .contains("Mein Passwort ist")
                .doesNotContain("Zaun7");
        assertThat(Zugriff.alsPerson(
                        erika,
                        () -> jdbc.sql(
                                        "select string_agg(g::text || nachrichtentext(n.id), '') from gespraech g, nachricht n")
                                .query(String.class)
                                .single()))
                .contains(Passwortfilter.ERSATZ)
                .doesNotContain("Zaun7");
    }

    @Test
    void leereUndZuLangeNachrichtenWerdenAbgelehnt() throws Exception {
        frage(mitText(post("/api/gespraeche"), " \n "), erika, 400);
        frage(mitText(post("/api/gespraeche"), "a".repeat(4001)), erika, 400);
        assertThat(frage(get("/api/gespraeche"), erika, 200)).isEqualTo("[]");
    }

    @Test
    void derTitelEndetNachEinemWort() {
        assertThat(Gespraeche.kurz("Donaudampfschiff ".repeat(10))).isEqualTo("Donaudampfschiff ".repeat(4) + "…");
        assertThat(Gespraeche.kurz("a".repeat(200))).isEqualTo("a".repeat(80) + " …");
    }

    private Gespraech beginne(String text) throws Exception {
        return json.readValue(frage(mitText(post("/api/gespraeche"), text), erika, 200), Gespraech.class);
    }

    private Gespraech lies(UUID gespraech) throws Exception {
        return json.readValue(frage(get("/api/gespraeche/" + gespraech), erika, 200), Gespraech.class);
    }

    private Gespraech liesJetzt(UUID gespraech) {
        try {
            return lies(gespraech);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Wartet, bis die letzte Antwort zu Ende ist. */
    private Nachricht fertig(UUID gespraech) throws Exception {
        long bis = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (true) {
            Nachricht letzte = lies(gespraech).nachrichten().getLast();
            if (letzte.zustand() != Zustand.LAEUFT) {
                return letzte;
            }
            assertThat(System.nanoTime()).as("Die Antwort endet nicht").isLessThan(bis);
            Thread.sleep(20);
        }
    }

    private String strom(UUID gespraech, UUID nachricht) {
        try {
            return frage(get("/api/gespraeche/" + gespraech + "/antworten/" + nachricht), erika, 200);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private MockHttpServletRequestBuilder mitText(MockHttpServletRequestBuilder anfrage, String text) {
        return anfrage.contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("text", text)));
    }

    private String frage(MockHttpServletRequestBuilder anfrage, UUID person, int status) throws Exception {
        return frage(anfrage, person, Person.Rolle.NUTZER, status);
    }

    private String frage(MockHttpServletRequestBuilder anfrage, UUID person, Person.Rolle rolle, int status)
            throws Exception {
        MockHttpServletResponse antwort = mockMvc.perform(
                        anfrage.with(angemeldet(person, rolle)).with(csrf()))
                .andReturn()
                .getResponse();
        assertThat(antwort.getStatus()).isEqualTo(status);
        return antwort.getContentAsString(StandardCharsets.UTF_8);
    }

    private long anzahl(String abfrage) {
        return jdbc.sql(abfrage).query(Long.class).single();
    }

    private static void warteBis(BooleanSupplier bedingung) throws InterruptedException {
        long bis = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!bedingung.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Es dauert zu lange").isLessThan(bis);
            Thread.sleep(20);
        }
    }
}
