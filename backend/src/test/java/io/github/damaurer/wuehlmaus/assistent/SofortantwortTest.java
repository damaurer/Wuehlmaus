package io.github.damaurer.wuehlmaus.assistent;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Aktionen;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
    private static final String IBAN_FRAGE = "Wie lautet meine IBAN?";
    private static final String VERMIETER = "DE02 1203 0000 0000 2020 51";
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
        aendere("update fakt set fremd = true, person_id = null");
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
        assertThat(Deutsch.von(antwort.eigenerText()))
                .isEqualTo("Das ist die neueste Angabe. Es gibt noch 2 weitere. In deinen Dokumenten steht auch"
                        + " „198/215/00002“. Prüfe, was stimmt.");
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

    /** Dieselbe Regel wie in Formularen, siehe AktuelleAngabenTest. */
    @Test
    void eigeneAngabenZaehlenMitAberNurBeiFragenNachDenEigenen() {
        steuernummer(erika, "198/215/00001", "2020-01-01");
        eigene("steuernummer", "473/902/88776", null);
        Nachricht antwort = frage(erika, null, FRAGE).nachrichten().getLast();
        assertThat(werte(antwort)).isEmpty();
        assertThat(weitere(antwort)).containsExactly("198/215/00001");
        assertThat(Deutsch.von(antwort.eigenerText()))
                .isEqualTo("Steuernummer: 473/902/88776. So hast du es unter „Meine Angaben“ eingetragen.");
        // Max erfährt davon nichts.
        assertThat(werte(frage(max, null, "Wie lautet Erikas Steuernummer?")
                        .nachrichten()
                        .getLast()))
                .containsExactly("198/215/00001");

        // Steht sie auch in einem Dokument, erscheint sie wie gewohnt mit ihrer Stelle.
        steuernummer(erika, "473/902/88776", "2021-01-01");
        antwort = frage(erika, null, FRAGE).nachrichten().getLast();
        assertThat(werte(antwort)).containsExactly("473/902/88776");
        assertThat(Deutsch.von(antwort.eigenerText())).startsWith("So steht es unter „Meine Angaben“ und auch");
        assertThat(weitere(antwort)).containsExactly("198/215/00001");
    }

    @Test
    void wasLautDerPersonNichtStimmtNenntSieNicht() {
        UUID dokument = steuernummer(erika, "198/215/00001", "2020-01-01");
        aendere("""
                insert into stammdatum_abgelehnt (person_id, art, vergleichswert, dokument_id)
                values (?, 'steuernummer', '19821500001', ?)
                """, erika, dokument);
        Nachricht antwort = frage(erika, null, FRAGE).nachrichten().getLast();
        assertThat(antwort.fakten()).isEmpty();
        assertThat(Deutsch.von(antwort.eigenerText())).contains("du hast angegeben, dass sie nicht stimmt");
    }

    @Test
    void einAbgelaufenerAusweisStehtNurImSatz() {
        eigene("ausweisnummer", "L01X00T47", "2020-02-01");
        Nachricht antwort = frage(erika, null, "Wie lautet meine Ausweisnummer?")
                .nachrichten()
                .getLast();
        assertThat(antwort.fakten()).isEmpty();
        assertThat(Deutsch.von(antwort.eigenerText())).startsWith("„L01X00T47“ ist am 01.02.2020 abgelaufen.");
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

    @Test
    void nachDemUmhaengenGiltDerNaechsteWertUndFruehereAntwortenSagenEs() {
        UUID miete = fakt("iban", null, "IBAN: ", VERMIETER, "pruefziffer", erika, "2025-05-06");
        fakt("iban", null, "IBAN: ", IBAN, "pruefziffer", erika, "2020-05-06");
        Gespraech gespraech = frage(erika, null, IBAN_FRAGE);
        assertThat(werte(gespraech.nachrichten().getLast())).containsExactly(VERMIETER);

        haengeUm(angabe(gespraech), Map.of("wem", "NIEMAND"), erika, 204);
        Faktantwort frueher = gespraeche(erika, gespraech.id())
                .nachrichten()
                .getLast()
                .fakten()
                .getFirst();
        assertThat(frueher.andererPerson()).isTrue();
        assertThat(frueher.angabe().fremd()).isTrue();
        assertThat(frueher.angabe().zugeordnet()).isTrue();
        // Wer umhängt, bestätigt damit nicht die Ziffern.
        assertThat(frueher.angabe().pruefung()).isEqualTo(Pruefstand.PRUEFZIFFER);
        Nachricht neu = frage(erika, null, IBAN_FRAGE).nachrichten().getLast();
        assertThat(werte(neu)).containsExactly(IBAN);
        assertThat(weitere(neu)).isEmpty();
        assertThat(neu.fakten().getFirst().andererPerson()).isFalse();
        assertThat(protokoll()).containsExactly("nummer_zugeordnet");

        haengeUm(angaben(miete, erika).getFirst(), Map.of("wem", "AUTOMATISCH"), erika, 204);
        assertThat(werte(frage(erika, null, IBAN_FRAGE).nachrichten().getLast()))
                .containsExactly(VERMIETER);
        assertThat(gespraeche(erika, gespraech.id())
                        .nachrichten()
                        .getLast()
                        .fakten()
                        .getFirst()
                        .andererPerson())
                .isFalse();
    }

    @Test
    void istKeineAndereBekanntSagtSieDasStattZuSuchen() {
        UUID miete = fakt("iban", null, "IBAN: ", VERMIETER, "pruefziffer", erika, "2025-05-06");
        haengeUm(angaben(miete, erika).getFirst(), Map.of("wem", "NIEMAND"), erika, 204);
        Gespraech gespraech = frage(erika, null, IBAN_FRAGE);
        Nachricht antwort = gespraech.nachrichten().getLast();
        assertThat(antwort.zustand()).isEqualTo(Zustand.FERTIG);
        assertThat(antwort.fakten()).isEmpty();
        assertThat(antwort.karten()).isEmpty();
        assertThat(Deutsch.von(antwort.eigenerText())).startsWith("Dazu kenne ich keine Nummer.");
        // Max hat mit diesem Dokument nichts zu tun. Für ihn bleibt es bei der Suche.
        assertThat(frage(max, null, IBAN_FRAGE).nachrichten().getLast().zustand())
                .isEqualTo(Zustand.GESCHEITERT);

        // Der Text verrät etwas über das Dokument und verschwindet mit ihm.
        daten.beschraenkeDokument(miete, max);
        assertThat(gespraeche(erika, gespraech.id()).nachrichten().getLast().eigenerText())
                .isNull();
        assertThat(frage(erika, null, IBAN_FRAGE).nachrichten().getLast().zustand())
                .isEqualTo(Zustand.GESCHEITERT);
    }

    @Test
    void auchMehrereDieBesitzerUndUngeklaerteNummernGehen() {
        UUID konto = fakt("iban", null, "IBAN: ", IBAN, "pruefziffer", erika, "2025-05-06");
        aendere("update fakt set fremd = null where dokument_id = ?", konto);
        haengeUm(
                angaben(konto, erika).getFirst(), Map.of("wem", "PERSONEN", "personen", List.of(max, erika)), max, 204);
        assertThat(werte(frage(erika, null, IBAN_FRAGE).nachrichten().getLast()))
                .containsExactly(IBAN);
        assertThat(werte(frage(max, null, IBAN_FRAGE).nachrichten().getLast())).containsExactly(IBAN);

        haengeUm(angaben(konto, erika).getFirst(), Map.of("wem", "BESITZER"), max, 204);
        assertThat(angaben(konto, erika).getFirst().personen()).containsExactly("Erika Muster");
        haengeUm(angaben(konto, erika).getFirst(), Map.of("wem", "AUTOMATISCH"), max, 204);
        assertThat(angaben(konto, erika).getFirst().fremd()).isNull();

        Faktangabe angabe = angaben(konto, erika).getFirst();
        haengeUm(angabe, Map.of(), erika, 400);
        haengeUm(angabe, Map.of("wem", "PERSONEN"), erika, 400);
        haengeUm(angabe, Map.of("wem", "PERSONEN", "personen", List.of(UUID.randomUUID())), erika, 400);
        UUID betrag = fakt("betrag", null, "Summe ", "10,00 EUR", "text", erika, "2025-05-06");
        haengeUm(angaben(betrag, erika).getFirst(), Map.of("wem", "NIEMAND"), erika, 400);
    }

    @Test
    void dieZuordnungUeberstehtNeuesLesenUndEineBerichtigung() {
        UUID dokument = fakt("steuernummer", null, "Steuernummer: ", "198/215/08164", "offen", erika, "2025-05-06");
        haengeUm(angaben(dokument, erika).getFirst(), Map.of("wem", "PERSONEN", "personen", List.of(max)), erika, 204);
        pruefe(angaben(dokument, erika).getFirst(), "198/215/08154", erika, 204);
        assertThat(angaben(dokument, erika).getFirst().personen()).containsExactly("Max Muster");

        liesNeu(dokument, "Steuernummer: 198/215/08164", "198/215/08164", 14);
        assertThat(angaben(dokument, erika).getFirst().personen()).containsExactly("Max Muster");
        // Eine bessere Texterkennung liest sie gleich richtig.
        liesNeu(dokument, "Steuernummer: 198/215/08154", "198/215/08154", 14);
        Faktangabe besser = angaben(dokument, erika).getFirst();
        assertThat(besser.personen()).containsExactly("Max Muster");
        haengeUm(besser, Map.of("wem", "AUTOMATISCH"), erika, 204);
        assertThat(angaben(dokument, erika).getFirst().personen()).containsExactly("Erika Muster");
    }

    @Test
    void umhaengenZeigtNiemandemEinDokument() {
        UUID geheim = steuernummer(erika, "198/215/08154", "2025-05-06");
        UUID offen = steuernummer(erika, "198/215/08154", "2024-05-06");
        daten.beschraenkeDokument(geheim, erika);
        Faktangabe angabe = angaben(geheim, erika).getFirst();
        haengeUm(angabe, Map.of("wem", "PERSONEN", "personen", List.of(max)), erika, 204);

        String abfrage = "select count(*) from dokument_sichtbar where dokument_id = ? and person_id = ?";
        assertThat(Zugriff.alsDienst(() -> jdbc.sql(abfrage)
                        .params(geheim, max)
                        .query(Integer.class)
                        .single()))
                .isZero();
        assertThat(frage(max, null, FRAGE).nachrichten().getLast().fakten()).isEmpty();
        haengeUm(angabe, Map.of("wem", "NIEMAND"), max, 404);
        gleiche(angabe, max, 404);
        // Auch die Zahl der weiteren Dokumente zählt nur, was man sieht.
        haengeUm(angabe, Map.of("wem", "AUTOMATISCH"), erika, 204);
        assertThat(gleiche(angabe, erika, 200)).contains("\"anzahl\":1");
        assertThat(gleiche(angaben(offen, max).getFirst(), max, 200)).contains("\"anzahl\":0");
        haengeUm(angaben(offen, max).getFirst(), Map.of("wem", "NIEMAND", "auchGleiche", true), max, 204);
        assertThat(angaben(geheim, erika).getFirst().zugeordnet()).isFalse();
    }

    @Test
    void anderswoAendertSichDieselbeNummerNurAufWunsch() {
        UUID eines = steuernummer(erika, "198/215/08154", "2025-05-06");
        UUID zweites = steuernummer(erika, "198 215 08154", "2024-05-06");
        UUID beiMax = steuernummer(max, "198/215/08154", "2024-05-06");
        Map<String, Object> zuMax = Map.of("wem", "PERSONEN", "personen", List.of(max));
        haengeUm(angaben(eines, erika).getFirst(), zuMax, erika, 204);
        assertThat(angaben(zweites, erika).getFirst().zugeordnet()).isFalse();
        haengeUm(angaben(eines, erika).getFirst(), Map.of("wem", "AUTOMATISCH"), erika, 204);

        haengeUm(
                angaben(eines, erika).getFirst(),
                Map.of("wem", "PERSONEN", "personen", List.of(max), "auchGleiche", true),
                erika,
                204);
        assertThat(angaben(zweites, erika).getFirst().personen()).containsExactly("Max Muster");
        assertThat(angaben(beiMax, erika).getFirst().zugeordnet()).isFalse();
    }

    @Test
    void imChatGehtUmhaengenUeberEineKarteUndZurueck() {
        UUID miete = fakt("iban", null, "IBAN: ", VERMIETER, "pruefziffer", erika, "2025-05-06");
        UUID nochmal = fakt("iban", null, "IBAN: ", VERMIETER, "pruefziffer", erika, "2024-05-06");
        UUID gespraech = frage(erika, null, IBAN_FRAGE).id();
        // Sagt die Person nicht, wem sie gehört, fragt die App nach. Die Antwort darauf bezieht sich noch darauf.
        Nachricht rueckfrage = frage(erika, gespraech, "Das ist nicht meine IBAN!")
                .nachrichten()
                .getLast();
        assertThat(rueckfrage.aktion()).isNull();
        assertThat(Deutsch.von(rueckfrage.eigenerText())).contains("Wem gehört die Nummer?", "Max Muster");
        Nachricht antwort = frage(erika, gespraech, "Das ist nicht meine IBAN, die gehört dem Vermieter")
                .nachrichten()
                .getLast();
        assertThat(karte(antwort)).isEqualTo("IBAN " + VERMIETER + ": Erika Muster → Niemandem von uns");
        assertThat(Deutsch.von(antwort.aktion().vorschau().hinweis()))
                .contains("noch in einem weiteren Dokument", "dem Vermieter, überall“");
        assertThat(angaben(miete, erika).getFirst().zugeordnet()).isFalse();
        fuehreAus(antwort);
        assertThat(angaben(miete, erika).getFirst().fremd()).isTrue();
        assertThat(angaben(nochmal, erika).getFirst().fremd()).isFalse();
        nimmZurueck(antwort);
        assertThat(angaben(miete, erika).getFirst().zugeordnet()).isFalse();

        Nachricht ueberall =
                frage(erika, gespraech, "Die gehört Max, überall").nachrichten().getLast();
        assertThat(ueberall.aktion().dokumente()).isEqualTo(2);
        assertThat(ueberall.aktion().vorschau().hinweis()).isNull();
        // Hat inzwischen jemand anders entschieden, gilt die Karte nicht mehr.
        haengeUm(angaben(nochmal, erika).getFirst(), Map.of("wem", "NIEMAND"), max, 204);
        assertThatThrownBy(() -> fuehreAus(ueberall)).isInstanceOf(Abgelehnt.class);
        assertThat(angaben(miete, erika).getFirst().zugeordnet()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Das ist nicht meine IBAN, sondern die von Max       | Max Muster
            Nein, das ist nicht meine IBAN, die gehört Max.     | Max Muster
            Die IBAN gehört nicht mir, sondern Max Muster       | Max Muster
            Die Nummer gehört Max und mir                       | Erika Muster, Max Muster
            Das ist Max' IBAN                                   | Max Muster
            Das ist die IBAN von Max                            | Max Muster
            Sie gehört Max                                      | Max Muster
            Ordne die IBAN bitte Max zu                         | Max Muster
            Die IBAN gehört der Firma Nagel                     | Niemandem von uns
            Die IBAN gehört niemandem von uns                   | Niemandem von uns
            Die IBAN gehört jemand anderem                      | Niemandem von uns
            Die IBAN gehört den Besitzern des Dokuments         | Den Besitzern des Dokuments
            Die IBAN gehört nicht mir                           | ?
            Die IBAN gehört meiner Frau                         | ?
            Die IBAN gehört Maxi                                | ?
            Die IBAN gehört Max und dem Vermieter               | ?
            Die IBAN gehört Erika                               | !
            Das ist nicht meine Steuernummer, die gehört Max    | ??
            """)
    void werGemeintIstStehtAufDerKarte(String nachricht, String wem) {
        fakt("iban", null, "IBAN: ", VERMIETER, "pruefziffer", erika, "2025-05-06");
        UUID gespraech = frage(erika, null, IBAN_FRAGE).id();
        Nachricht antwort = frage(erika, gespraech, nachricht).nachrichten().getLast();
        switch (wem) {
            case "?" -> assertThat(Deutsch.von(antwort.eigenerText())).startsWith("Wem gehört die Nummer?");
            case "??" -> assertThat(Deutsch.von(antwort.eigenerText())).contains("welche Nummer du meinst");
            case "!" -> assertThat(Deutsch.von(antwort.eigenerText())).contains("Dort steht die Nummer schon.");
            default -> assertThat(karte(antwort)).endsWith("→ " + wem);
        }
    }

    @Test
    void auchEineFruehereAntwortDesLlmSagtWennDieNummerAnderenGehoert() {
        UUID miete = fakt("iban", null, "IBAN: ", VERMIETER, "pruefziffer", erika, "2025-05-06");
        UUID gespraech = Zugriff.alsPerson(erika, () -> {
            UUID neu = jdbc.sql("insert into gespraech (person_id, titel) values (?, 'x') returning id")
                    .param(erika)
                    .query(UUID.class)
                    .single();
            jdbc.sql("insert into nachricht (gespraech_id, rolle, text, zustand) values (?, 'person', 'x', 'fertig')")
                    .param(neu)
                    .update();
            UUID antwort = jdbc.sql("""
                            insert into nachricht (gespraech_id, rolle, text, zustand, gesucht, gesucht_bei)
                            values (?, 'wuehlmaus', ?, 'fertig', 'x', array[?]) returning id
                            """)
                    .params(neu, "Deine IBAN ist " + VERMIETER.replace(" ", "") + " [1].", erika)
                    .query(UUID.class)
                    .single();
            jdbc.sql("insert into nachricht_dokument (nachricht_id, nr, dokument_id, seite) values (?, 1, ?, 1)")
                    .params(antwort, miete)
                    .update();
            return neu;
        });
        assertThat(gespraeche(erika, gespraech).nachrichten().getLast().umgehaengte())
                .isEmpty();
        haengeUm(angaben(miete, erika).getFirst(), Map.of("wem", "PERSONEN", "personen", List.of(max)), erika, 204);
        assertThat(gespraeche(erika, gespraech).nachrichten().getLast().umgehaengte())
                .singleElement()
                .satisfies(a -> assertThat(a.personen()).containsExactly("Max Muster"));
    }

    private static String karte(Nachricht antwort) {
        assertThat(antwort.aktion()).as(antwort.toString()).isNotNull();
        var aenderung = antwort.aktion().vorschau().aenderungen().getFirst();
        return Deutsch.von(aenderung.was()) + ": " + Deutsch.von(aenderung.vorher()) + " → "
                + Deutsch.von(aenderung.nachher());
    }

    private void fuehreAus(Nachricht antwort) {
        Zugriff.alsPerson(erika, () -> {
            aktionen.fuehreAus(erika, antwort.aktion().id(), antwort.aktion().pruefwert());
            return null;
        });
    }

    private void nimmZurueck(Nachricht antwort) {
        Zugriff.alsPerson(erika, () -> {
            aktionen.nimmZurueck(erika, antwort.aktion().id());
            return null;
        });
    }

    private void haengeUm(Faktangabe angabe, Map<String, Object> wahl, UUID person, int status) {
        sende(
                put("/api/dokumente/" + angabe.dokument() + "/fakten/" + angabe.id() + "/inhaber")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(wahl))
                        .with(csrf()),
                person,
                status);
    }

    private String gleiche(Faktangabe angabe, UUID person, int status) {
        return sende(
                get("/api/dokumente/" + angabe.dokument() + "/fakten/" + angabe.id() + "/gleiche"), person, status);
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

    private void eigene(String art, String wert, @Nullable String bis) {
        aendere("""
                insert into stammdatum (person_id, art, wert, vergleichswert, gueltig_bis, herkunft)
                values (?, ?, ?, replace(?, '/', ''), ?::date, 'eingabe')
                """, erika, art, wert, wert, bis);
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
                () -> jdbc.sql("select art from protokoll where person_id = ? order by id")
                        .param(erika)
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
