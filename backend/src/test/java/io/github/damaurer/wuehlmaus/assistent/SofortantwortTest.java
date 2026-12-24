package io.github.damaurer.wuehlmaus.assistent;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Aktionen;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Faktantwort;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraech;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Faktangabe;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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

/** Von der Frage bis zum Wert. Ein LLM ist nicht eingestellt, auch kein eingebautes Modell für die Suche. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class SofortantwortTest {

    private static final String FRAGE = "Wie lautet meine Steuernummer?";
    private static final String IBAN = "DE89 3704 0044 0532 0130 00";
    private static final String VERLESENE_IBAN = "DE89 3704 0044 0532 0130 01";

    @Autowired
    private Gespraeche gespraeche;

    @Autowired
    private Aktionen aktionen;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        // Aus anderen Tests derselben Datenbank darf hier niemand gleich heißen.
        aendere("update person set name = 'Niemand'");
        aendere("update fakt set fremd = true");
        erika = daten.person("Erika Muster");
        max = daten.person("Max Muster");
    }

    @Test
    void dieAntwortStehtOhneLlmInWenigerAlsEinerSekundeDa() {
        // Ein großer Haushalt: 20.000 Dokumente, jedes mit einer Nummer von jemand anderem und einer eigenen.
        aendere("""
                with neu as (
                  insert into dokument (ordner_id, titel, datum)
                    select ?, 'Rechnung ' || i, date '2000-01-01' + i % 9000
                    from generate_series(1, 20000) i returning id),
                besitz as (insert into dokument_besitzer select id, ? from neu),
                text as (insert into seite (dokument_id, nr, text, gewinnung) select id, 1, 'x', 'textebene' from neu)
                select 1
                """, daten.ordner(null), erika);
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung, fremd)
                select dokument_id, 1, 0, 1, 'steuernummer', nummer, nummer, 'text', nummer <> '19821508154'
                  from (select dokument_id, lpad((row_number() over ())::text, 11, '1') as fremde
                          from dokument_besitzer where person_id = ?) b,
                       unnest(array[fremde, '19821508154']) nummer
                """, erika);
        frage(erika, null, FRAGE); // Beim ersten Mal lädt die Anwendung noch Klassen.

        long anfang = System.nanoTime();
        Nachricht antwort = frage(erika, null, FRAGE).nachrichten().getLast();
        Duration dauer = Duration.ofNanos(System.nanoTime() - anfang);
        assertThat(werte(antwort)).containsExactly("19821508154");
        assertThat(dauer).isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void einAlterErstHeuteEingelesenerBriefVerdraengtKeinenNeuerenWert() {
        UUID neu = steuernummer(erika, "198/215/08154", "2025-05-06");
        steuernummer(erika, "198/215/00001", "2019-03-01");
        steuernummer(erika, "198/215/00002", null);

        Nachricht antwort = frage(erika, null, FRAGE).nachrichten().getLast();
        assertThat(antwort.zustand()).isEqualTo(Zustand.FERTIG);
        assertThat(antwort.hinweis()).isNull();
        assertThat(werte(antwort)).containsExactly("198/215/08154");
        assertThat(weitere(antwort)).containsExactly("198/215/00001", "198/215/00002");
        assertThat(antwort.karten())
                .extracting(k -> k.dokument().id(), Karte::quelle)
                .containsExactly(org.assertj.core.api.Assertions.tuple(neu, true));
        assertThat(Deutsch.von(antwort.eigenerText())).isEqualTo("Das ist die neueste Angabe. Es gibt noch 2 weitere.");
        Faktangabe angabe = antwort.fakten().getFirst().angabe();
        assertThat(angabe.giltAb()).isEqualTo(LocalDate.of(2025, 5, 6));
        assertThat(angabe.personen()).containsExactly("Erika Muster");
        assertThat("Steuernummer: 198/215/08154".substring(angabe.anfang(), angabe.ende()))
                .isEqualTo(angabe.wert());
    }

    @Test
    void wasNichtMehrOderNochNichtGiltStehtHinten() {
        steuernummer(erika, "198/215/00001", "2020-01-01");
        UUID abgelaufen = steuernummer(erika, "198/215/00002", "2024-01-01");
        aendere("update fakt set gueltig_bis = current_date - 1 where dokument_id = ?", abgelaufen);
        UUID kuenftig = steuernummer(erika, "198/215/00003", "2024-02-01");
        aendere("update fakt set gueltig_ab = current_date + 20 where dokument_id = ?", kuenftig);
        Nachricht antwort = frage(erika, null, FRAGE).nachrichten().getLast();
        assertThat(werte(antwort)).containsExactly("198/215/00001");
        assertThat(weitere(antwort)).containsExactlyInAnyOrder("198/215/00002", "198/215/00003");
    }

    @Test
    void aeltereWerteGibtEsAufNachfrage() {
        steuernummer(erika, "198/215/08154", "2025-05-06");
        steuernummer(erika, "198/215/00001", "2019-03-01");
        UUID gespraech = frage(erika, null, FRAGE).id();
        Nachricht aeltere =
                frage(erika, gespraech, "Und die älteren?").nachrichten().getLast();
        assertThat(werte(aeltere)).containsExactly("198/215/00001");
        assertThat(weitere(aeltere)).containsExactly("198/215/08154");
        assertThat(werte(frage(erika, null, "Wie lautete meine alte Steuernummer?")
                        .nachrichten()
                        .getLast()))
                .containsExactly("198/215/00001");
    }

    @Test
    void nachWemGefragtIstEntscheidet() {
        steuernummer(erika, "198/215/08154", "2024-05-06");
        steuernummer(max, "198/215/40732", "2025-05-06");
        UUID gespraech = frage(erika, null, "Wie lautet Max' Steuernummer?").id();
        assertThat(werte(gespraeche(erika, gespraech).nachrichten().getLast())).containsExactly("198/215/40732");
        Nachricht meine = frage(erika, gespraech, "Und meine?").nachrichten().getLast();
        assertThat(werte(meine)).containsExactly("198/215/08154");
        assertThat(meine.gesucht().text()).isEqualTo("Wie lautet Steuernummer?");
        assertThat(werte(frage(erika, null, "Wie lauten die Steuernummern von allen?")
                        .nachrichten()
                        .getLast()))
                .containsExactly("198/215/40732", "198/215/08154");
    }

    @Test
    void fremdeUndUngeklaerteNummernNenntSieNicht() {
        UUID fremd = steuernummer(erika, "198/215/08154", "2024-05-06");
        aendere("update fakt set fremd = true where dokument_id = ?", fremd);
        UUID offen = steuernummer(erika, "198/215/08155", "2024-05-06");
        aendere("update fakt set fremd = null where dokument_id = ?", offen);
        UUID id = fakt("steuer_id", null, "Steuer-ID: ", "04 271 635 847", "text", null, "2024-05-06");
        aendere("update dokument set gemeinsam = true where id = ?", id);
        assertThat(ohneFakten(FRAGE)).isTrue();
        // Eine gemeinsame Steuer-Identifikationsnummer gibt es nicht.
        assertThat(ohneFakten("Wie lautet meine Steuer-ID?")).isTrue();
    }

    @Test
    void kundennummernGibtEsJeAbsender() {
        fakt(
                "nummer",
                "Kunden-Nr.",
                "Kunden-Nr. ",
                "5500123987",
                "text",
                erika,
                "2024-05-06",
                "Stadtwerke Musterhausen");
        fakt("nummer", "Kundennummer", "Kundennummer ", "4711-A", "text", erika, "2023-05-06", "Funkloch Mobil");
        fakt("nummer", "Kundennummer", "Kundennummer ", "4000-A", "text", erika, "2020-05-06", "Funkloch Mobil");
        Nachricht alle = frage(erika, null, "Wie lauten meine Kundennummern?")
                .nachrichten()
                .getLast();
        assertThat(werte(alle)).containsExactly("5500123987", "4711-A");
        assertThat(weitere(alle)).containsExactly("4000-A");
        assertThat(werte(frage(erika, null, "Wie lautet meine Kundennummer bei den Stadtwerken?")
                        .nachrichten()
                        .getLast()))
                .containsExactly("5500123987");
        assertThat(ohneFakten("Wie lautet meine Kundennummer bei der Gärtnerei?"))
                .isTrue();
    }

    @Test
    void eineVerleseneIbanVerdraengtKeineRichtige() {
        fakt("iban", null, "IBAN: ", IBAN, "pruefziffer", erika, "2020-05-06");
        fakt("iban", null, "IBAN: ", VERLESENE_IBAN, "offen", erika, "2025-05-06");
        Nachricht antwort =
                frage(erika, null, "Wie lautet meine IBAN?").nachrichten().getLast();
        assertThat(werte(antwort)).containsExactly(IBAN);
        assertThat(weitere(antwort)).containsExactly(VERLESENE_IBAN);
    }

    @Test
    void eineBestaetigungGiltAuchInFrueherenAntwortenUndNachNeuemLesen() throws Exception {
        UUID dokument =
                fakt("steuernummer", null, "Steuernummer: ", "198/215/08154", "offen", erika, "2025-05-06", null);
        aendere("update seite set gewinnung = 'texterkennung' where dokument_id = ?", dokument);
        Gespraech gespraech = frage(erika, null, FRAGE);
        Faktangabe angabe =
                gespraech.nachrichten().getLast().fakten().getFirst().angabe();
        assertThat(angabe.pruefung()).isEqualTo(Pruefstand.OFFEN);
        assertThat(angabe.vomBild()).isTrue();

        pruefe(angabe, "198/215/08154", erika, 204);
        assertThat(angabe(gespraech).pruefung()).isEqualTo(Pruefstand.MENSCH);

        liesNeu(dokument, "Steuernummer: 198/215/08154", "198/215/08154", 14);
        assertThat(angabe(gespraech).pruefung()).isEqualTo(Pruefstand.MENSCH);
        assertThat(angabe(gespraech).id()).isNotEqualTo(angabe.id());
        // Die alte Id gibt es nicht mehr.
        pruefe(angabe, "198/215/08154", erika, 404);
        assertThat(protokoll()).containsExactly("angabe_geprueft");
    }

    @Test
    void eineBerichtigungErsetztDenWertUndGiltAuchWennErSpaeterRichtigGelesenWird() throws Exception {
        UUID dokument = fakt("iban", null, "IBAN: ", VERLESENE_IBAN, "offen", erika, "2025-05-06");
        Gespraech gespraech = frage(erika, null, "Wie lautet meine IBAN?");
        assertThat(Deutsch.ausFehler(pruefe(angabe(gespraech), VERLESENE_IBAN, erika, 400)))
                .contains("Prüfziffer");
        pruefe(angabe(gespraech), " ", erika, 400);
        pruefe(angabe(gespraech), IBAN, erika, 204);
        assertThat(angabe(gespraech).wert()).isEqualTo(IBAN);
        assertThat(angabe(gespraech).pruefung()).isEqualTo(Pruefstand.MENSCH);

        // Eine bessere Texterkennung liest sie gleich richtig.
        aendere("delete from fakt where dokument_id = ?", dokument);
        faktIn(dokument, "iban", null, 6, IBAN, "pruefziffer");
        assertThat(werte(frage(erika, null, "Wie lautet meine IBAN?")
                        .nachrichten()
                        .getLast()))
                .containsExactly(IBAN);
        assertThat(angaben(dokument, erika))
                .singleElement()
                .satisfies(a -> assertThat(a.pruefung()).isEqualTo(Pruefstand.MENSCH));
    }

    @Test
    void wasInDieserArtNichtGehtLehntSieAb() throws Exception {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'texterkennung')",
                dokument,
                "x".repeat(99));
        Map.of(
                        "steuernummer",
                        "12",
                        "betrag",
                        "viel",
                        "frist",
                        "bald",
                        "steuer_id",
                        "04 271 635 848",
                        "sonstiges",
                        "???")
                .forEach((art, wert) -> {
                    aendere("delete from fakt where dokument_id = ?", dokument);
                    faktIn(dokument, art, null, 0, "x", "offen");
                    pruefe(angaben(dokument, erika).getFirst(), wert, erika, 400);
                });
        Map.of(
                        "steuernummer",
                        "198/215/08154",
                        "betrag",
                        "1.234,50 EUR",
                        "frist",
                        "April 2028",
                        "steuer_id",
                        "04 271 635 847")
                .forEach((art, wert) -> {
                    aendere("delete from fakt where dokument_id = ?", dokument);
                    faktIn(dokument, art, null, 0, "x", "offen");
                    pruefe(angaben(dokument, erika).getFirst(), wert, erika, 204);
                    assertThat(angaben(dokument, erika).getFirst().wert()).isEqualTo(wert);
                });
    }

    @Test
    void imChatGehtBestaetigenUndBerichtigenUeberEineKarte() {
        fakt("steuernummer", null, "Steuernummer: ", "198/215/08154", "offen", erika, "2025-05-06");
        Gespraech gespraech = frage(erika, null, FRAGE);
        Nachricht antwort = frage(erika, gespraech.id(), "Berichtige die Steuernummer in 198/215/08155")
                .nachrichten()
                .getLast();
        assertThat(antwort.aktion()).isNotNull();
        assertThat(angabe(gespraech).wert()).isEqualTo("198/215/08154");
        Zugriff.alsPerson(erika, () -> {
            aktionen.fuehreAus(erika, antwort.aktion().id(), antwort.aktion().pruefwert());
            return null;
        });
        assertThat(angabe(gespraech).wert()).isEqualTo("198/215/08155");
        assertThat(angabe(gespraech).pruefung()).isEqualTo(Pruefstand.MENSCH);
        Zugriff.alsPerson(erika, () -> {
            aktionen.nimmZurueck(erika, antwort.aktion().id());
            return null;
        });
        assertThat(angabe(gespraech).wert()).isEqualTo("198/215/08154");
        assertThat(angabe(gespraech).pruefung()).isEqualTo(Pruefstand.OFFEN);

        Gespraech neues = frage(erika, null, FRAGE);
        assertThat(frage(erika, neues.id(), "Die Nummer stimmt so")
                        .nachrichten()
                        .getLast()
                        .aktion())
                .isNotNull();
        assertThat(frage(erika, null, "Bestätige die Steuernummer")
                        .nachrichten()
                        .getLast()
                        .aktion())
                .isNull();
    }

    @Test
    void gesperrteDokumenteVerratenNichts() throws Exception {
        UUID dokument = steuernummer(erika, "198/215/08154", "2025-05-06");
        steuernummer(erika, "198/215/00001", "2019-03-01");
        Gespraech vorher = frage(max, null, "Wie lautet Erikas Steuernummer?");
        assertThat(werte(vorher.nachrichten().getLast())).containsExactly("198/215/08154");
        Faktangabe angabe = angabe(vorher, max);

        daten.beschraenkeDokument(dokument, erika);
        Nachricht verschwunden = gespraeche(max, vorher.id()).nachrichten().getLast();
        assertThat(verschwunden.fakten()).isEmpty();
        assertThat(verschwunden.karten()).isEmpty();
        assertThat(verschwunden.eigenerText()).isNull();
        Nachricht neu = frage(max, null, "Wie lautet Erikas Steuernummer?")
                .nachrichten()
                .getLast();
        assertThat(werte(neu)).containsExactly("198/215/00001");
        assertThat(weitere(neu)).isEmpty();
        pruefe(angabe, "198/215/08154", max, 404);
        assertThat(werte(frage(erika, null, FRAGE).nachrichten().getLast())).containsExactly("198/215/08154");
    }

    private boolean ohneFakten(String frage) {
        Nachricht antwort = frage(erika, null, frage).nachrichten().getLast();
        assertThat(antwort.zustand()).as("Ohne LLM gibt es sonst keine Antwort").isEqualTo(Zustand.GESCHEITERT);
        return antwort.fakten().isEmpty();
    }

    private Faktangabe angabe(Gespraech gespraech) {
        return angabe(gespraech, erika);
    }

    private Faktangabe angabe(Gespraech gespraech, UUID person) {
        return gespraeche(person, gespraech.id())
                .nachrichten()
                .get(1)
                .fakten()
                .getFirst()
                .angabe();
    }

    private static List<String> werte(Nachricht antwort) {
        return werte(antwort, false);
    }

    private static List<String> weitere(Nachricht antwort) {
        return werte(antwort, true);
    }

    private static List<String> werte(Nachricht antwort, boolean weitere) {
        return antwort.fakten().stream()
                .filter(fakt -> fakt.weiterer() == weitere)
                .map(Faktantwort::angabe)
                .map(Faktangabe::wert)
                .toList();
    }

    private Gespraech frage(UUID person, @Nullable UUID gespraech, String text) {
        UUID id = Zugriff.alsPerson(person, () -> gespraeche.frage(person, gespraech, text))
                .id();
        while (true) {
            Gespraech stand = gespraeche(person, id);
            if (stand.nachrichten().getLast().zustand() != Zustand.LAEUFT) {
                return stand;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private Gespraech gespraeche(UUID person, UUID id) {
        return Zugriff.alsPerson(person, () -> gespraeche.lies(person, id));
    }

    private UUID steuernummer(UUID besitzer, String nummer, @Nullable String datum) {
        return fakt("steuernummer", null, "Steuernummer: ", nummer, "text", besitzer, datum);
    }

    private UUID fakt(
            String art,
            @Nullable String bezeichnung,
            String davor,
            String wert,
            String pruefung,
            @Nullable UUID besitzer,
            @Nullable String datum) {
        return fakt(art, bezeichnung, davor, wert, pruefung, besitzer, datum, null);
    }

    private UUID fakt(
            String art,
            @Nullable String bezeichnung,
            String davor,
            String wert,
            String pruefung,
            @Nullable UUID besitzer,
            @Nullable String datum,
            @Nullable String absender) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        aendere("update dokument set datum = ?::date where id = ?", datum, dokument);
        if (besitzer != null) {
            aendere("insert into dokument_besitzer values (?, ?)", dokument, besitzer);
        }
        if (absender != null) {
            aendere("insert into absender (name) values (?) on conflict do nothing", absender);
            aendere(
                    "update dokument set absender_id = (select id from absender where name = ?) where id = ?",
                    absender,
                    dokument);
        }
        aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'textebene')",
                dokument,
                davor + wert);
        faktIn(dokument, art, bezeichnung, davor.length(), wert, pruefung);
        return dokument;
    }

    private void faktIn(
            UUID dokument, String art, @Nullable String bezeichnung, int anfang, String wert, String pruefung) {
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung, fremd)
                values (?, 1, ?, ?, ?, ?, ?, upper(regexp_replace(?, '[^[:alnum:]]', '', 'g')), ?, false)
                """, dokument, anfang, anfang + wert.length(), art, bezeichnung, wert, wert, pruefung);
    }

    /** Wie nach neuem Lesen: Mit der Seite verschwinden ihre Fakten und entstehen danach neu. */
    private void liesNeu(UUID dokument, String text, String wert, int anfang) {
        aendere("delete from seite where dokument_id = ?", dokument);
        aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'texterkennung')",
                dokument,
                text);
        faktIn(dokument, "steuernummer", null, anfang, wert, "offen");
    }

    private void aendere(String befehl, @Nullable Object... werte) {
        Zugriff.alsDienst(() -> {
            if (befehl.startsWith("with")) {
                return jdbc.sql(befehl).params(werte).query(Integer.class).single();
            }
            return jdbc.sql(befehl).params(werte).update();
        });
    }

    private List<String> protokoll() {
        return Zugriff.alsPerson(
                erika,
                () -> jdbc.sql("select art from protokoll order by id")
                        .query(String.class)
                        .list());
    }

    private List<Faktangabe> angaben(UUID dokument, UUID person) {
        return List.of(json.readValue(
                sende(get("/api/dokumente/" + daten.nummer(dokument) + "/fakten"), person, 200), Faktangabe[].class));
    }

    private String pruefe(Faktangabe angabe, String wert, UUID person, int status) {
        return sende(
                put("/api/dokumente/" + angabe.dokument() + "/fakten/" + angabe.id() + "/pruefung")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("wert", wert)))
                        .with(csrf()),
                person,
                status);
    }

    private String sende(MockHttpServletRequestBuilder anfrage, UUID person, int status) {
        try {
            MockHttpServletResponse antwort = mockMvc.perform(anfrage.with(angemeldet(person, Person.Rolle.NUTZER)))
                    .andReturn()
                    .getResponse();
            assertThat(antwort.getStatus()).isEqualTo(status);
            return antwort.getContentAsString(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
