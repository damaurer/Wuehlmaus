package io.github.damaurer.wuehlmaus.fakten;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.jayway.jsonpath.JsonPath;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristenliste;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Rechenweg;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Zweifel;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle.Meldung;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Welche Fristen anstehen und wer sie sieht, auch im Überblick. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class FristenTest {

    @Autowired
    private Fristen fristen;

    @Autowired
    private EndendeFristen endende;

    @Autowired
    private NeueFristen neue;

    @Autowired
    private FaelligeFristen faellige;

    @Autowired
    private Fristerledigung erledigung;

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PostgreSQLContainer datenbank;

    @Autowired
    private Clock uhr;

    private final List<UUID> angelegt = new ArrayList<>();
    private Testdokumente daten;
    private LocalDate heute;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        heute = LocalDate.now(uhr);
        erika = daten.person("Erika");
        max = daten.person("Max");
    }

    /** Sonst erinnert die App auch die Personen anderer Tests daran. */
    @AfterEach
    void raeumeAuf() {
        aendere("delete from fakt where dokument_id = any (?)", (Object) angelegt.toArray(UUID[]::new));
        aendere("delete from einstellung where schluessel = 'bundesland'");
        aendere("delete from verantwortung where person_id = any (?)", (Object) new UUID[] {erika, max});
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
                    Kündigung möglich bis,       true,  KUENDIGUNG
                    Sonderkündigungsrecht bis,   false, KUENDIGUNG
                    Zahlbar bis,                 false, ZAHLUNG
                    Zahlungsfrist,               false, ZAHLUNG
                    Fällig am,                   false, ZAHLUNG
                    Frist,                       true,  ZAHLUNG
                    ,                            true,  ZAHLUNG
                    Frist,                       false, SONSTIGE
                    ,                            false, SONSTIGE
                    Anzahl der Stunden bis,      false, SONSTIGE
                    Widerrufsfrist,              true,  SONSTIGE
                    Angebot gültig bis,          true,  SONSTIGE
                    Einspruch bis,               false, SONSTIGE
                    """)
    void erkenntWorumEsGeht(@Nullable String bezeichnung, boolean rechnung, Fristart erwartet) {
        assertThat(Fristen.art(bezeichnung, rechnung)).isEqualTo(erwartet);
    }

    @Test
    void zeigtNurWasAnstehtDasNaechsteZuerst() {
        UUID dokument = dokument(erika, "Brief");
        frist(dokument, "Zu spät", heute.minusDays(Fristen.TAGE_DANACH + 1));
        frist(dokument, "Irgendwann", heute.plusDays(400));
        fakt(dokument, "frist", "Nur ein Monat", heute.plusMonths(2).toString().substring(0, 7));
        fakt(dokument, "datum", "Kein Auftrag", heute.plusDays(3).toString());
        frist(dokument, "Antwort bis", heute.plusDays(30));
        frist(dokument, "Heute", heute);
        frist(dokument, "Gerade vorbei", heute.minusDays(Fristen.TAGE_DANACH));

        Fristenliste liste = eigene(null);
        assertThat(liste.anzahl()).isEqualTo(3);
        assertThat(liste.fristen())
                .extracting(frist -> frist.angabe().bezeichnung(), Frist::tage)
                .containsExactly(tuple("Gerade vorbei", -7), tuple("Heute", 0), tuple("Antwort bis", 30));
        assertThat(liste.erste(1).fristen()).hasSize(1);
        assertThat(liste.erste(1).anzahl()).isEqualTo(3);
    }

    @Test
    void derselbeTagStehtJeDokumentNurEinmalDa() {
        UUID brief = dokument(erika, "Brief");
        frist(brief, "Frist", heute.plusDays(5));
        frist(brief, "Zahlbar bis", heute.plusDays(5));
        frist(brief, "Bitte zahlen bis", heute.plusDays(5));
        frist(dokument(erika, "Brief"), "Frist", heute.plusDays(5));
        assertThat(eigene(null).fristen())
                .extracting(Frist::art, frist -> frist.angabe().bezeichnung())
                .containsExactly(tuple(Fristart.ZAHLUNG, "Zahlbar bis"), tuple(Fristart.SONSTIGE, "Frist"));
    }

    @Test
    void nenntDenBetragNurWennErFeststeht() {
        UUID eindeutig = dokument(erika, "Rechnung");
        frist(eindeutig, "Zahlbar bis", heute.plusDays(1));
        fakt(eindeutig, "betrag", "Betrag ohne Umsatzsteuer", "100.00");
        fakt(eindeutig, "betrag", "Rechnungsbetrag", "119.00");
        UUID angezahlt = dokument(erika, "Rechnung");
        frist(angezahlt, "Zahlbar bis", heute.plusDays(2));
        fakt(angezahlt, "betrag", "Rechnungsbetrag", "119.00");
        fakt(angezahlt, "betrag", "Zahlbetrag", "19.00");
        UUID mehrdeutig = dokument(erika, "Rechnung");
        frist(mehrdeutig, "Zahlbar bis", heute.plusDays(3));
        fakt(mehrdeutig, "betrag", "Gesamtbetrag", "10.00");
        fakt(mehrdeutig, "betrag", "Rechnungssumme", "20.00");
        // Die erste Rate ist längst vorbei, trotzdem ist nicht der ganze Betrag fällig.
        UUID raten = dokument(erika, "Bescheid");
        frist(raten, "Fällig am", heute.minusDays(100));
        frist(raten, "Fällig bis", heute.plusDays(4));
        fakt(raten, "betrag", "Gesamtbetrag", "600.00");
        UUID bezahlt = dokument(erika, "Rechnung");
        frist(bezahlt, "Zahlbar bis", heute.plusDays(5));
        fakt(bezahlt, "betrag", "Rechnungsbetrag", "119.00");
        fakt(bezahlt, "betrag", "Zahlbetrag", "0.00");

        assertThat(eigene(Fristart.ZAHLUNG).fristen())
                .extracting(
                        frist -> frist.dokument().id(),
                        frist -> frist.betrag() == null ? null : frist.betrag().wert())
                .containsExactly(
                        tuple(eindeutig, "119.00"),
                        tuple(angezahlt, "19.00"),
                        tuple(mehrdeutig, null),
                        tuple(raten, null));
    }

    @Test
    void ferneKuendigungstageStehenNurUnterAllenFristen() {
        UUID vertrag = dokument(erika, "Vertrag");
        frist(vertrag, "Kündigung bis", heute.plusDays(Fristen.KUENDIGUNG_TAGE_VORAUS));
        frist(vertrag, "Kündigung danach bis", heute.plusDays(Fristen.KUENDIGUNG_TAGE_VORAUS + 1));
        assertThat(eigene(Fristart.KUENDIGUNG).anzahl()).isOne();
        assertThat(eigene(null).anzahl()).isEqualTo(2);
        assertThat(eigene(Fristart.ZAHLUNG).anzahl()).isZero();
    }

    @Test
    void eineBerichtigungGiltAuchHier() {
        UUID dokument = dokument(erika, "Rechnung");
        frist(dokument, "Zahlbar bis", heute.plusDays(80));
        String richtig = heute.plusDays(8).toString();
        aendere(
                "insert into faktpruefung (dokument_id, art, gelesen, wert, vergleichswert) values (?, 'frist', ?, ?, ?)",
                dokument,
                heute.plusDays(80).toString(),
                richtig,
                richtig);
        assertThat(eigene(null).fristen()).extracting(Frist::tage).containsExactly(8);
    }

    @Test
    void beginntMitDenEigenenUndKenntAuchDieVerantwortung() {
        UUID ordner = daten.ordner(null);
        UUID vonMax = dokument(ordner, max, "Rechnung");
        frist(vonMax, "Zahlbar bis", heute.plusDays(3));
        aendere("insert into verantwortung (ordner_id, person_id) values (?, ?)", ordner, erika);

        assertThat(api(erika, "/api/ueberblick"))
                .bodyJson()
                .extractingPath("$.fristen.anzahl")
                .isEqualTo(0);
        assertThat(api(erika, "/api/ueberblick?besitzer=" + max))
                .bodyJson()
                .extractingPath("$.bereiche[?(@.art == 'RECHNUNGEN')].anzahl")
                .asArray()
                .containsExactly(1);
        assertThat(nummern(erika, "/api/fristen?verantwortlich=true")).contains(nummer(vonMax));
        assertThat(nummern(max, "/api/fristen?verantwortlich=true")).doesNotContain(nummer(vonMax));
        assertThat(nummern(max, "/api/fristen")).containsExactly(nummer(vonMax));
        assertThat(nummern(erika, "/api/fristen?alle=true&art=ZAHLUNG")).contains(nummer(vonMax));
    }

    /** Auch wer sein eigenes Dokument nicht mehr sehen darf, erfährt nichts davon. */
    @Test
    void verborgeneDokumenteAendernKeineZahl() {
        String vorher = text(erika, "/api/ueberblick?alle=true");
        String vorherMeine = text(erika, "/api/ueberblick");
        List<UUID> verborgene = List.of(dokument(erika, "Rechnung"), dokument(erika, "Vertrag"));
        frist(verborgene.getFirst(), "Zahlbar bis", heute.plusDays(1));
        frist(verborgene.getLast(), "Kündigung bis", heute.plusDays(2));
        assertThat(text(erika, "/api/ueberblick?alle=true")).isNotEqualTo(vorher);

        verborgene.forEach(dokument -> daten.beschraenkeDokument(dokument, max));
        for (String wer : List.of("alle=true", "verantwortlich=true", "besitzer=" + erika, "")) {
            assertThat(text(erika, "/api/ueberblick?" + wer))
                    .doesNotContain(
                            verborgene.getFirst().toString(),
                            verborgene.getLast().toString());
        }
        assertThat(text(erika, "/api/ueberblick?alle=true")).isEqualTo(vorher);
        // Verträge aus anderen Tests, die allen gehören, stehen vorher wie nachher darin.
        assertThat(text(erika, "/api/ueberblick")).isEqualTo(vorherMeine);
        assertThat(api(erika, "/api/ueberblick"))
                .bodyJson()
                .extractingPath("$.fristen.anzahl")
                .isEqualTo(0);
        assertThat(meldung(erika, Instant.EPOCH)).isEmpty();
        assertThat(meldung(max, Instant.EPOCH)).isPresent();
        assertThat(faellig(erika, Instant.EPOCH)).isEmpty();
        assertThat(faellig(max, Instant.EPOCH)).isPresent();
    }

    @Test
    void anJedeFristErinnertDieAppEinmal() {
        UUID dokument = dokument(erika, "Brief");
        frist(dokument, "Antwort bis", heute.plusDays(EndendeFristen.TAGE_VORHER));
        frist(dokument, "Später", heute.plusDays(EndendeFristen.TAGE_VORHER + 1));
        frist(dokument, "Vorbei", heute.minusDays(1));

        Instant gestern = uhr.instant().minus(Duration.ofDays(1));
        Meldung meldung = meldung(erika, gestern).orElseThrow();
        assertThat(Deutsch.von(meldung.text())).isEqualTo("Eine Frist endet in den nächsten 7 Tagen.");
        assertThat(meldung.adresse()).isEqualTo("/ueberblick?wer=verantwortlich");
        assertThat(meldung(erika, meldung.bis())).isEmpty();

        // Eine Rechnung, die erst danach kommt, ist neu, obwohl ihre Frist früher endet.
        frist(dokument(erika, "Rechnung"), "Zahlbar bis", heute.plusDays(2));
        assertThat(meldung(erika, meldung.bis()).orElseThrow().text().werte()).containsEntry("anzahl", 1L);

        // Ebenso, wer sich erst seitdem darum kümmert.
        Instant danach = meldung(erika, meldung.bis()).orElseThrow().bis();
        assertThat(meldung(max, danach)).isEmpty();
        aendere(
                "insert into dokument_neu (dokument_id, person_id, seit) values (?, ?, now() + interval '1 second')",
                dokument,
                max);
        assertThat(meldung(max, danach)).isPresent();
    }

    @Test
    void amVortagUndAmTagSelbstErinnertDieAppWieder() {
        Instant vorgestern = uhr.instant().minus(Duration.ofDays(2));
        frist(dokument(erika, "Brief"), "Heute", heute);
        frist(dokument(erika, "Brief"), "Übermorgen", heute.plusDays(2));
        fakt(dokument(erika, "Brief"), "datum", "Elternabend", heute.plusDays(1).toString());
        UUID verpasst = dokument(erika, "Brief");
        frist(verpasst, "Antwort bis", heute.minusDays(1));
        frist(verpasst, "Schon gemeldet", heute.minusDays(3));
        eingelesenVor(10, verpasst);
        // War schon vorbei, als sie dazukam.
        frist(dokument(erika, "Brief"), "Alt", heute.minusDays(1));

        Meldung meldung = faellig(erika, vorgestern).orElseThrow();
        assertThat(Deutsch.von(meldung.text()))
                .isEqualTo("Heute steht etwas an. Morgen steht etwas an. Eine Frist ist vorbei und noch offen.");
        assertThat(faellig(erika, meldung.bis())).isEmpty();
        // Die beiden stehen nicht auch noch in der Meldung für die nächsten Tage.
        assertThat(Deutsch.von(meldung(erika, vorgestern.minus(Duration.ofDays(9)))
                        .orElseThrow()
                        .text()))
                .isEqualTo("Eine Frist endet in den nächsten 7 Tagen.");

        frist(dokument(erika, "Brief"), "Eilt", heute);
        assertThat(faellig(erika, meldung.bis()).orElseThrow().text().werte()).containsEntry("heute", 1L);
        eigene(null).fristen().forEach(frist -> setzeErledigt(erika, frist, true));
        assertThat(faellig(erika, vorgestern)).isEmpty();
    }

    @Test
    void einTerminStehtMitUhrzeitImKalender() {
        LocalDate tag = heute.plusDays(5);
        UUID brief = dokument(erika, "Brief");
        aendere("update seite set text = 'xx, um 19:30 Uhr im Raum 104' where dokument_id = ?", brief);
        aendere("update dokument set datum = ? where id = ?", heute, brief);
        fakt(brief, "betrag", "Platzhalter", "1.00");
        fakt(brief, "datum", "Klassentreffen", tag.toString());
        fakt(brief, "datum", "Schreiben vom", heute.toString());
        fakt(brief, "datum", "Vertragsbeginn", tag.plusDays(1).toString());
        fakt(brief, "datum", "Termin", heute.minusDays(2).toString());

        Frist termin = eigene(null).fristen().getFirst();
        assertThat(eigene(Fristart.TERMIN).anzahl()).isOne();
        assertThat(eigene(null).anzahl()).isOne();
        assertThat(termin)
                .extracting(Frist::art, Frist::tag, Frist::uhrzeit)
                .containsExactly(Fristart.TERMIN, tag, "19:30");
        String datei = text(erika, kalender(termin));
        String beginn = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
                .withZone(ZoneOffset.UTC)
                .format(tag.atTime(19, 30).atZone(uhr.getZone()));
        assertThat(datei).contains("DTSTART:" + beginn, "TRIGGER:-PT24H");

        setzeErledigt(erika, termin, true);
        assertThat(eigene(null).anzahl()).isZero();
        assertThat(tage(erika, heute, heute.plusDays(30))).containsExactly(tag.toString());

        // Nennt das Dokument denselben Tag auch als Frist, steht er einmal da.
        frist(brief, "Teilnahme", tag);
        assertThat(eigene(null).fristen()).extracting(Frist::art).containsExactly(Fristart.SONSTIGE);
    }

    @Test
    void derKalenderZeigtAuchVergangenesAberNurAusDemZeitraum() {
        UUID brief = dokument(erika, "Brief");
        LocalDate von = heute.minusDays(300);
        frist(brief, "Davor", von.minusDays(1));
        frist(brief, "Erster Tag", von);
        frist(brief, "Letzter Tag", von.plusDays(30));
        frist(brief, "Danach", von.plusDays(31));
        assertThat(tage(erika, von, von.plusDays(30)))
                .containsExactly(von.toString(), von.plusDays(30).toString());
        daten.beschraenkeDokument(brief, max);
        assertThat(tage(erika, von, von.plusDays(30))).isEmpty();
        assertThat(api(erika, "/api/kalender?von=2026-01-01&bis=2026-12-31")).hasStatus(400);
        assertThat(api(erika, "/api/kalender?von=2026-01-02&bis=2026-01-01")).hasStatus(400);
    }

    private List<String> tage(UUID wer, LocalDate von, LocalDate bis) {
        return JsonPath.read(text(wer, "/api/kalender?von=" + von + "&bis=" + bis), "$[*].tag");
    }

    private Optional<Meldung> faellig(UUID wer, Instant seit) {
        return Zugriff.alsPerson(wer, () -> faellige.meldung(wer, seit));
    }

    @Test
    void erledigtesVerschwindetFuerAlleUndLaesstSichWiederOeffnen() throws Exception {
        UUID dokument = dokument(erika, "Rechnung");
        frist(dokument, "Zahlbar bis", heute.plusDays(3));
        frist(dokument, "Kündigung bis", heute.plusDays(3));
        Frist zahlung = eigene(Fristart.ZAHLUNG).fristen().getFirst();

        setzeErledigt(max, zahlung, true);
        assertThat(eigene(null).fristen()).extracting(Frist::art).containsExactly(Fristart.KUENDIGUNG);
        assertThat(meldung(erika, Instant.EPOCH).orElseThrow().text().werte()).containsEntry("anzahl", 1L);
        assertThat(nummern(erika, "/api/fristen?erledigt=true")).containsExactly(nummer(dokument));
        assertThat(api(erika, "/api/fristen?erledigt=true"))
                .bodyJson()
                .extractingPath("$.fristen[0].erledigt")
                .isEqualTo(Map.of("person", name(max), "am", heute.toString()));

        // Das zweite Mal ändert nichts und steht auch nicht noch einmal im Verlauf.
        setzeErledigt(erika, zahlung, true);
        assertThat(eintraege(dokument)).isOne();

        // Neu gelesen heißt neue Angabe. Erledigt bleibt die Frist trotzdem, auch nach einer Berichtigung.
        aendere("delete from fakt where dokument_id = ?", dokument);
        frist(dokument, "Zahlbar bis", heute.plusDays(3));
        aendere(
                "insert into faktpruefung (dokument_id, art, gelesen, wert, vergleichswert) values (?, 'frist', ?, ?, ?)",
                dokument,
                heute.plusDays(3).toString(),
                heute.plusDays(5).toString(),
                heute.plusDays(5).toString());
        assertThat(eigene(null).anzahl()).isZero();

        Frist wieder = Zugriff.alsPerson(erika, () -> fristen.erledigte(erika, Vorfilter.von(erika), null))
                .fristen()
                .getFirst();
        assertThat(wieder.tage()).isEqualTo(5);
        setzeErledigt(erika, wieder, false);
        assertThat(eigene(null).anzahl()).isOne();
        assertThat(eintraege(dokument)).isEqualTo(2);
    }

    @Test
    void offeneRechnungenBleibenLaengerStehenWennSieVorherDaWaren() {
        UUID vergessen = dokument(erika, "Rechnung");
        frist(vergessen, "Zahlbar bis", heute.minusDays(Fristen.RECHNUNG_TAGE_DANACH));
        eingelesenVor(91, vergessen);
        UUID zuAlt = dokument(erika, "Rechnung");
        frist(zuAlt, "Zahlbar bis", heute.minusDays(Fristen.RECHNUNG_TAGE_DANACH + 1));
        eingelesenVor(100, zuAlt);
        // Diese lag beim Einlesen schon lange da und ist vermutlich bezahlt.
        frist(dokument(erika, "Rechnung"), "Zahlbar bis", heute.minusDays(Fristen.TAGE_DANACH + 1));

        assertThat(nummern(erika, "/api/fristen?art=ZAHLUNG")).containsExactly(nummer(vergessen));
        assertThat(eigene(null).anzahl()).isZero();
        assertThat(api(erika, "/api/ueberblick"))
                .bodyJson()
                .extractingPath("$.bereiche[?(@.art == 'RECHNUNGEN')].anzahl")
                .asArray()
                .containsExactly(1);

        setzeErledigt(erika, eigene(Fristart.ZAHLUNG).fristen().getFirst(), true);
        assertThat(eigene(Fristart.ZAHLUNG).anzahl()).isZero();
        assertThat(nummern(erika, "/api/fristen?art=ZAHLUNG&erledigt=true")).containsExactly(nummer(vergessen));
    }

    @Test
    void werMitSkontoZahltMussNichtNochEinmalZahlen() {
        UUID skonto = dokument(erika, "Rechnung");
        frist(skonto, "Mit 2 % Skonto zahlbar bis", heute.plusDays(3));
        frist(skonto, "Zahlbar bis", heute.plusDays(20));
        frist(skonto, "Widerspruch bis", heute.plusDays(21));
        UUID raten = dokument(erika, "Rechnung");
        frist(raten, "Erste Rate zahlbar bis", heute.plusDays(4));
        frist(raten, "Zweite Rate zahlbar bis", heute.plusDays(30));

        setzeErledigt(erika, eigene(Fristart.ZAHLUNG).fristen().getFirst(), true);
        setzeErledigt(erika, eigene(Fristart.ZAHLUNG).fristen().getFirst(), true);
        assertThat(eigene(null).fristen())
                .extracting(frist -> frist.dokument().id(), Frist::tage)
                .containsExactly(tuple(skonto, 21), tuple(raten, 30));
    }

    @Test
    void neueFristenSchlaegtDieAppEinmalFuerDenKalenderVor() {
        UUID dokument = dokument(erika, "Brief");
        frist(dokument, "Bald", heute.plusDays(EndendeFristen.TAGE_VORHER));
        frist(dokument, "Antwort bis", heute.plusDays(EndendeFristen.TAGE_VORHER + 1));
        frist(dokument, "Später", heute.plusDays(100));

        Instant gestern = uhr.instant().minus(Duration.ofDays(1));
        Meldung meldung =
                Zugriff.alsPerson(erika, () -> neue.meldung(erika, gestern)).orElseThrow();
        assertThat(Deutsch.von(meldung.text())).isEqualTo("2 neue Fristen: In den Kalender übernehmen?");
        // Dahinter steht genau das, was die Zeile zählt.
        assertThat(meldung.adresse()).isEqualTo("/ueberblick/fristen?wer=verantwortlich&neuSeit=" + gestern);
        assertThat(nummern(erika, "/api/fristen?verantwortlich=true&neuSeit=" + gestern))
                .hasSize(2);
        assertThat(Zugriff.alsPerson(erika, () -> neue.meldung(erika, meldung.bis())))
                .isEmpty();
    }

    @Test
    void derKalenderBekommtDenRichtigenTagUndEineErinnerung() {
        UUID dokument = dokument(erika, "Rechnung");
        aendere(
                "update dokument set titel = ? where id = ?",
                "Größere Reparatur; Rad, Kette und Bremse in der Werkstatt Müller & Söhne",
                dokument);
        frist(dokument, "Zahlbar bis", heute.plusDays(10));
        fakt(dokument, "betrag", "Rechnungsbetrag", "89.50");
        Frist frist = eigene(null).fristen().getFirst();

        MvcTestResult antwort = api(max, kalender(frist));
        assertThat(antwort)
                .hasStatusOk()
                .hasContentType("text/calendar;charset=UTF-8")
                .hasHeader("Content-Disposition", "attachment; filename=\"Frist.ics\"");
        String datei = text(max, kalender(frist));
        assertThat(datei.split("\r\n"))
                .allSatisfy(zeile ->
                        assertThat(zeile.getBytes(StandardCharsets.UTF_8)).hasSizeLessThanOrEqualTo(75));
        String tag = heute.plusDays(10).toString().replace("-", "");
        String danach = heute.plusDays(11).toString().replace("-", "");
        assertThat(datei.replace("\r\n ", "").split("\r\n"))
                .startsWith("BEGIN:VCALENDAR", "VERSION:2.0")
                .endsWith("END:VEVENT", "END:VCALENDAR")
                .contains(
                        "DTSTART;VALUE=DATE:" + tag,
                        "DTEND;VALUE=DATE:" + danach,
                        "SUMMARY:Zahlbar bis: Größere Reparatur\\; Rad\\, Kette und Bremse in der Werkstatt Müller & Söhne",
                        // Drei Tage vorher um neun
                        "TRIGGER:-PT63H",
                        "DESCRIPTION:89.50\\nhttp://nas.fritz.box:8080/dokumente/" + nummer(dokument));

        // Zweimal übernommen ist es derselbe Eintrag, auch mit dem berichtigten Tag.
        aendere(
                "insert into faktpruefung (dokument_id, art, gelesen, wert, vergleichswert) values (?, 'frist', ?, ?, ?)",
                dokument,
                heute.plusDays(10).toString(),
                heute.plusDays(1).toString(),
                heute.plusDays(1).toString());
        String berichtigt = text(max, kalender(frist));
        assertThat(zeile(berichtigt, "UID:")).isEqualTo(zeile(datei, "UID:"));
        assertThat(zeile(berichtigt, "DTSTART"))
                .endsWith(heute.plusDays(1).toString().replace("-", ""));
        // Morgen ist es so weit, für früher ist es zu spät.
        assertThat(zeile(berichtigt, "TRIGGER:")).isEqualTo("TRIGGER:PT9H");
    }

    @Test
    void anEineKuendigungErinnertDerKalenderFrueher() {
        frist(dokument(erika, "Vertrag"), "Kündigung bis", heute.plusDays(60));
        assertThat(text(erika, kalender(eigene(null).fristen().getFirst()))).contains("TRIGGER:-PT327H\r\n");
    }

    @Test
    void ohneTagGibtEsKeinenKalendereintrag() {
        UUID dokument = dokument(erika, "Vertrag");
        fakt(dokument, "frist", "Nur ein Monat", heute.plusMonths(2).toString().substring(0, 7));
        UUID angabe = Zugriff.alsDienst(() -> jdbc.sql("select id from fakt where dokument_id = ?")
                .param(dokument)
                .query(UUID.class)
                .single());
        assertThat(api(erika, "/api/dokumente/" + nummer(dokument) + "/fristen/" + angabe + "/kalender"))
                .hasStatus(404);
    }

    @Test
    void rechnetDieEinspruchsfristAusUndZeigtDenWeg() {
        // Vor drei Wochen, damit die Frist in jedem Fall noch läuft.
        LocalDate tag = heute.minusDays(21);
        bescheid(true, tag);
        Frist frist = eigene(Fristart.EINSPRUCH).fristen().getFirst();
        Einspruchsfrist ohneLand = Einspruchsfrist.nachBrief(tag, null);
        assertThat(frist.tag()).isEqualTo(ohneLand.ende());
        assertThat(frist.angabe().wert()).isEqualTo(tag.toString());
        assertThat(frist.rechenweg())
                .isEqualTo(new Rechenweg(
                        tag,
                        false,
                        null,
                        ohneLand.bekanntgabe(),
                        frist.rechenweg().kalendertag(),
                        List.of(Zweifel.UNGEPRUEFT, Zweifel.BUNDESLAND_FEHLT),
                        Einspruchsfrist.RECHTSSTAND));
        assertThat(eigene(null).fristen()).containsExactly(frist);

        // Mit Bundesland und geprüftem Datum steht alles fest.
        assertThat(aendereApi("/api/bundesland", "{\"land\": \"SACHSEN\"}")).hasStatus(204);
        assertThat(api(max, "/api/bundesland")).bodyJson().isLenientlyEqualTo("{\"land\": \"SACHSEN\"}");
        String richtig = tag.plusDays(1).toString();
        aendere(
                "insert into faktpruefung (dokument_id, art, gelesen, wert, vergleichswert) values (?, 'bescheiddatum', ?, ?, ?)",
                frist.dokument().id(),
                tag.toString(),
                richtig,
                richtig);
        Frist sicher = eigene(Fristart.EINSPRUCH).fristen().getFirst();
        assertThat(sicher.rechenweg().zweifel()).isEmpty();
        assertThat(sicher.tag())
                .isEqualTo(Einspruchsfrist.nachBrief(tag.plusDays(1), Bundesland.SACHSEN)
                        .ende());
    }

    @Test
    void beiMehrerenTagenZaehltDerFruehesteBisJemandNachsieht() {
        UUID dokument = bescheid(true, heute.minusDays(5), heute.minusDays(12));
        Frist frist = eigene(null).fristen().getFirst();
        assertThat(frist.tag())
                .isEqualTo(Einspruchsfrist.nachBrief(heute.minusDays(12), null).ende());
        assertThat(frist.rechenweg().zweifel()).contains(Zweifel.MEHRERE_TAGE);

        String geprueft = heute.minusDays(5).toString();
        aendere(
                "insert into faktpruefung (dokument_id, art, gelesen, wert, vergleichswert) values (?, 'bescheiddatum', ?, ?, ?)",
                dokument,
                geprueft,
                geprueft,
                geprueft);
        Frist danach = eigene(null).fristen().getFirst();
        assertThat(danach.tag())
                .isEqualTo(Einspruchsfrist.nachBrief(heute.minusDays(5), null).ende());
        assertThat(danach.rechenweg().zweifel()).containsExactly(Zweifel.BUNDESLAND_FEHLT);
    }

    /** Sonst verschwände sie, obwohl sie vielleicht noch läuft. */
    @Test
    void bleibtStehenSolangeSieNachDemSpaeterenTagNochLaeuft() {
        bescheid(true, heute.minusDays(60), heute.minusDays(10));
        assertThat(eigene(null).fristen())
                .extracting(Frist::tag)
                .containsExactly(
                        Einspruchsfrist.nachBrief(heute.minusDays(60), null).ende());
    }

    @Test
    void elektronischZaehltDerTagDerBereitstellung() {
        LocalDate tag = heute.minusDays(10);
        UUID dokument = bescheid(false, tag);
        Frist vermutet = eigene(null).fristen().getFirst();
        assertThat(vermutet.tag())
                .isEqualTo(Einspruchsfrist.nachDatenabruf(tag, null).ende());
        assertThat(vermutet.rechenweg().zweifel())
                .containsExactly(Zweifel.BEREITSTELLUNG_FEHLT, Zweifel.BUNDESLAND_FEHLT);

        String adresse = "/api/dokumente/" + nummer(dokument) + "/bereitstellung";
        assertThat(aendereApi(adresse, "{\"tag\": \"" + heute.minusDays(8) + "\"}"))
                .hasStatus(204);
        Frist bekannt = eigene(null).fristen().getFirst();
        assertThat(bekannt.tag())
                .isEqualTo(
                        Einspruchsfrist.nachDatenabruf(heute.minusDays(8), null).ende());
        assertThat(bekannt.rechenweg().bereitgestellt()).isEqualTo(heute.minusDays(8));
        assertThat(bekannt.rechenweg().zweifel()).containsExactly(Zweifel.BUNDESLAND_FEHLT);

        assertThat(aendereApi(adresse, "{\"tag\": \"" + heute.plusDays(1) + "\"}"))
                .hasStatus(400);
        assertThat(aendereApi(adresse, "{\"tag\": \"2024-12-31\"}")).hasStatus(400);
        assertThat(aendereApi(adresse, "{}")).hasStatus(204);
        assertThat(eigene(null).fristen()).containsExactly(vermutet);
        // Ein anderes Dokument hat keinen solchen Tag.
        assertThat(aendereApi("/api/dokumente/" + nummer(dokument(erika, "Brief")) + "/bereitstellung", "{}"))
                .hasStatus(404);
    }

    @Test
    void alteBescheideRechnetDieAppNichtAus() {
        bescheid(true, LocalDate.of(2024, 12, 31));
        assertThat(eigene(null).fristen()).isEmpty();
    }

    @Test
    void derEinspruchStehtEineWocheVorherImKalender() {
        LocalDate tag = heute.minusDays(5);
        UUID dokument = bescheid(true, tag);
        aendere("update dokument set titel = 'Steuerbescheid 2025' where id = ?", dokument);
        Frist frist = eigene(null).fristen().getFirst();
        LocalDate ende = Einspruchsfrist.nachBrief(tag, null).ende();
        assertThat(frist.rechenweg().kalendertag()).isEqualTo(ende.minusDays(7));
        String datei = text(erika, kalender(frist));
        assertThat(zeile(datei, "DTSTART"))
                .endsWith(":" + ende.minusDays(7).toString().replace("-", ""));
        assertThat(zeile(datei, "SUMMARY:"))
                .isEqualTo("SUMMARY:Einspruch bis "
                        + DateTimeFormatter.ofPattern("dd.MM.yyyy").format(ende) + ": Steuerbescheid 2025");
        assertThat(zeile(datei, "TRIGGER:")).isEqualTo("TRIGGER:PT9H");

        setzeErledigt(erika, frist, true);
        assertThat(eigene(null).fristen()).isEmpty();
        assertThat(nummern(erika, "/api/fristen?erledigt=true&art=EINSPRUCH")).containsExactly(nummer(dokument));
    }

    /** @param vomBild sonst stand der Text in der Datei */
    private UUID bescheid(boolean vomBild, LocalDate... tage) {
        UUID dokument = dokument(erika, "Bescheid");
        if (vomBild) {
            aendere("update seite set gewinnung = 'texterkennung' where dokument_id = ?", dokument);
        }
        for (LocalDate tag : tage) {
            fakt(dokument, "bescheiddatum", null, tag.toString());
        }
        if (vomBild) {
            aendere("update fakt set pruefung = 'offen' where dokument_id = ?", dokument);
        }
        return dokument;
    }

    private MvcTestResult aendereApi(String adresse, String inhalt) {
        return mockMvc.put()
                .uri(adresse)
                .contentType(MediaType.APPLICATION_JSON)
                .content(inhalt)
                .with(angemeldet(erika, Rolle.NUTZER))
                .with(csrf())
                .exchange();
    }

    private static String kalender(Frist frist) {
        return "/api/dokumente/" + frist.dokument().nummer() + "/fristen/"
                + frist.angabe().id() + "/kalender";
    }

    private static String zeile(String datei, String anfang) {
        return datei.lines()
                .filter(zeile -> zeile.startsWith(anfang))
                .findFirst()
                .orElseThrow();
    }

    private void setzeErledigt(UUID wer, Frist frist, boolean erledigt) {
        Zugriff.alsPerson(wer, () -> {
            erledigung.setze(wer, frist.dokument().nummer(), frist.angabe().id(), erledigt);
            return null;
        });
    }

    private String name(UUID person) {
        return Zugriff.alsDienst(() -> jdbc.sql("select name from person where id = ?")
                .param(person)
                .query(String.class)
                .single());
    }

    private long eintraege(UUID dokument) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select count(*) from protokoll where dokument_id = ? and art = 'frist_erledigt'")
                        .param(dokument)
                        .query(Long.class)
                        .single());
    }

    private Fristenliste eigene(@Nullable Fristart art) {
        return Zugriff.alsPerson(erika, () -> fristen.liste(erika, Vorfilter.von(erika), art));
    }

    private Optional<Meldung> meldung(UUID wer, Instant seit) {
        return Zugriff.alsPerson(wer, () -> endende.meldung(wer, seit));
    }

    private MvcTestResult api(UUID wer, String adresse) {
        return mockMvc.get()
                .uri(adresse)
                .header("Host", "nas.fritz.box:8080")
                .with(angemeldet(wer, Rolle.NUTZER))
                .exchange();
    }

    private String text(UUID wer, String adresse) {
        return new String(api(wer, adresse).getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private List<Integer> nummern(UUID wer, String adresse) {
        return JsonPath.read(text(wer, adresse), "$.fristen[*].dokument.nummer");
    }

    private int nummer(UUID dokument) {
        return Math.toIntExact(daten.nummer(dokument));
    }

    private UUID dokument(UUID besitzer, String art) {
        return dokument(daten.ordner(null), besitzer, art);
    }

    private UUID dokument(UUID ordner, UUID besitzer, String art) {
        UUID dokument = daten.dokument(ordner, null);
        angelegt.add(dokument);
        aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, besitzer);
        aendere(
                "update dokument set dokumenttyp_id = (select id from dokumenttyp where name = ?) where id = ?",
                art,
                dokument);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'struktur')", dokument);
        return dokument;
    }

    /** Das darf die App selbst nicht ändern. */
    private void eingelesenVor(int tagen, UUID dokument) {
        var eigentuemer =
                new DriverManagerDataSource(datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword());
        JdbcClient.create(eigentuemer)
                .sql("update dokument set erstellt_am = now() - make_interval(days => ?) where id = ?")
                .params(tagen, dokument)
                .update();
    }

    private void frist(UUID dokument, String bezeichnung, LocalDate tag) {
        fakt(dokument, "frist", bezeichnung, tag.toString());
    }

    private void fakt(UUID dokument, String art, @Nullable String bezeichnung, String wert) {
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                select ?, 1, count(*), count(*) + 1, ?, ?, ?, ?, 'text' from fakt where dokument_id = ?
                """, dokument, art, bezeichnung, wert, wert, dokument);
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
