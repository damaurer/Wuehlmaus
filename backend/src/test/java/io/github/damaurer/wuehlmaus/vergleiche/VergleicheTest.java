package io.github.damaurer.wuehlmaus.vergleiche;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle.Meldung;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Vom Text der Dokumente bis zur Antwort der API, samt Rechten, Überblick und Hinweis beim Öffnen. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class VergleicheTest {

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    @Autowired
    private AuffaelligeVergleiche hinweis;

    private final List<UUID> angelegt = new ArrayList<>();
    private Testdokumente daten;
    private LocalDate heute;
    private int jahr;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        heute = LocalDate.now(uhr);
        jahr = heute.getYear() - 1;
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
        // Gemeinsames aus anderen Tests stünde hier mit in den Listen.
        aendere("update dokument set absender_id = null, dokumenttyp_id = null");
        aendere("delete from fakt where art = 'vertrag'");
        aendere("delete from erechnung");
    }

    @AfterEach
    void raeumeAuf() {
        aendere("delete from kontoexport where dokument_id = any (?)", (Object) angelegt.toArray(UUID[]::new));
        aendere("delete from fakt where dokument_id = any (?)", (Object) angelegt.toArray(UUID[]::new));
        aendere("update dokument set absender_id = null, dokumenttyp_id = null where id = any (?)", (Object)
                angelegt.toArray(UUID[]::new));
    }

    @Test
    void eineAbrechnungZeigtDieAbweichungMitBeidenFundstellen() {
        String textVorher = "Hausverwaltung\n\nBetriebskostenabrechnung %d\nHeizung 1.000,00 EUR\nAufzug 300,00 EUR"
                .formatted(jahr - 1);
        String textJetzt = "Betriebskostenabrechnung %d\n\nHeizung 1.300,00 EUR\nAufzug 305,00 EUR\nGarten 50,00 EUR"
                .formatted(jahr);
        UUID vorher = abrechnung(erika, textVorher);
        assertThat(JsonPath.<List<Object>>read(lies(erika, "/api/vergleiche"), "$.abrechnungen"))
                .isEmpty();
        UUID jetzt = abrechnung(erika, textJetzt);

        Object liste = lies(erika, "/api/vergleiche");
        assertThat(JsonPath.<List<Integer>>read(liste, "$.abrechnungen[*].dokument.nummer"))
                .containsExactly(nummer(jetzt));
        assertThat(JsonPath.<List<String>>read(liste, "$.abrechnungen[0].werte[*].name"))
                .containsExactly("Heizung", "Aufzug");
        assertThat(JsonPath.<Integer>read(liste, "$.abrechnungen[0].werte[0].prozent"))
                .isEqualTo(30);
        assertThat(JsonPath.<List<Boolean>>read(liste, "$.abrechnungen[0].werte[*].auffaellig"))
                .containsExactly(true, false);
        assertThat(JsonPath.<Boolean>read(liste, "$.abrechnungen[0].verschiedenLang"))
                .isFalse();
        Map<String, Object> stelle = JsonPath.read(liste, "$.abrechnungen[0].werte[0].jetzt");
        assertThat(stelle).containsEntry("dokument", nummer(jetzt)).containsEntry("seite", 1);
        assertThat(ausschnitt(textJetzt, stelle)).isEqualTo("1.300,00 EUR");
        stelle = JsonPath.read(liste, "$.abrechnungen[0].werte[0].vorher");
        assertThat(stelle).containsEntry("dokument", nummer(vorher));
        assertThat(ausschnitt(textVorher, stelle)).isEqualTo("1.000,00 EUR");

        assertThat(anzahlImUeberblick(erika)).containsExactly(1);
        assertThat(melde(Instant.EPOCH))
                .hasValueSatisfying(
                        meldung -> assertThat(meldung.text().werte()).containsEntry("anzahl", 1L));
        assertThat(melde(uhr.instant().plusSeconds(1))).isEmpty();

        Object einzeln = lies(erika, "/api/dokumente/" + nummer(jetzt) + "/vergleich");
        assertThat(JsonPath.<Integer>read(einzeln, "$.abrechnung.vorgaenger.nummer"))
                .isEqualTo(nummer(vorher));
        assertThat(JsonPath.<Map<String, Object>>read(
                        lies(erika, "/api/dokumente/" + nummer(vorher) + "/vergleich"), "$"))
                .isEmpty();
    }

    @Test
    void verschiedenLangeZeitraeumeSindGekennzeichnet() {
        abrechnung(
                erika, "Stromabrechnung\nZeitraum: 01.07.%1$d bis 31.12.%1$d\nKosten 200,00 EUR".formatted(jahr - 1));
        abrechnung(erika, "Stromabrechnung\nZeitraum: 01.01.%1$d bis 31.12.%1$d\nKosten 600,00 EUR".formatted(jahr));

        Object liste = lies(erika, "/api/vergleiche");
        assertThat(JsonPath.<Boolean>read(liste, "$.abrechnungen[0].verschiedenLang"))
                .isTrue();
        assertThat(JsonPath.<Integer>read(liste, "$.abrechnungen[0].zeitraumVorher.tage"))
                .isEqualTo(184);
        // Dreimal so viel in der doppelten Zeit ist die Hälfte mehr am Tag.
        assertThat(JsonPath.<Integer>read(liste, "$.abrechnungen[0].werte[0].prozent"))
                .isBetween(50, 52);
        assertThat(JsonPath.<Boolean>read(liste, "$.abrechnungen[0].auffaellig"))
                .isFalse();
        assertThat(melde(Instant.EPOCH)).isEmpty();
    }

    @Test
    void werEinesDerBeidenNichtSiehtErfaehrtNichts() {
        UUID vorher = abrechnung(null, "Gebührenbescheid %d\nMüll 100,00 EUR".formatted(jahr - 1));
        UUID jetzt = abrechnung(null, "Gebührenbescheid %d\nMüll 200,00 EUR".formatted(jahr));
        assertThat(JsonPath.<List<Object>>read(lies(max, "/api/vergleiche"), "$.abrechnungen"))
                .hasSize(1);

        daten.beschraenkeDokument(vorher, erika);
        assertThat(JsonPath.<List<Object>>read(lies(max, "/api/vergleiche?alle=true"), "$.abrechnungen"))
                .isEmpty();
        assertThat(anzahlImUeberblick(max)).isEmpty();
        assertThat(JsonPath.<Map<String, Object>>read(lies(max, "/api/dokumente/" + nummer(jetzt) + "/vergleich"), "$"))
                .isEmpty();
        assertThat(JsonPath.<List<Object>>read(lies(erika, "/api/vergleiche"), "$.abrechnungen"))
                .hasSize(1);
    }

    @Test
    void einSchreibenMeldetDieHoeherenKosten() {
        vertrag("Internet", "Vertrag", heute.minusYears(2), "Kosten 39,95 €", "NUMMER A12345", "KOSTEN 39.95 MONAT");
        UUID schreiben = vertrag(
                "Neuer Preis",
                "Brief",
                heute.minusMonths(1),
                "Kosten 44,95 €",
                "NUMMER A12345",
                "KOSTEN 44.95 MONAT",
                "KUENDIGUNGSTAG " + heute.plusDays(20));

        Object liste = lies(erika, "/api/vergleiche");
        assertThat(JsonPath.<List<String>>read(liste, "$.preise[*].name")).containsExactly("Internet");
        assertThat(JsonPath.<String>read(liste, "$.preise[0].quelle")).isEqualTo("SCHREIBEN");
        assertThat(JsonPath.<Integer>read(liste, "$.preise[0].prozent")).isEqualTo(13);
        assertThat(JsonPath.<Integer>read(liste, "$.preise[0].jetzt.dokument")).isEqualTo(nummer(schreiben));
        assertThat(JsonPath.<String>read(liste, "$.preise[0].kuendbarBis"))
                .isEqualTo(heute.plusDays(20).toString());
        assertThat(melde(Instant.EPOCH)).isPresent();
        assertThat(JsonPath.<Double>read(
                        lies(erika, "/api/dokumente/" + nummer(schreiben) + "/vergleich"), "$.preis.vorher.wert"))
                .isEqualTo(39.95);
    }

    @Test
    void auchEinEinzelnesSchreibenMitBeidenPreisenZaehlt() {
        vertrag(
                "Fitness",
                "Vertrag",
                heute.minusMonths(2),
                "Ihr Beitrag steigt von 19,90 € auf 24,90 € im Monat.",
                "NUMMER B12345",
                "KOSTEN 24.90 MONAT");
        Object liste = lies(erika, "/api/vergleiche");
        assertThat(JsonPath.<Double>read(liste, "$.preise[0].vorher.wert")).isEqualTo(19.9);
        assertThat(JsonPath.<String>read(liste, "$.preise[0].takt")).isEqualTo("MONAT");
    }

    @Test
    void hoehereAbbuchungenMeldenDiePreiserhoehung() {
        UUID vertrag = vertrag("Streaming", "Vertrag", heute.minusYears(2), "Kosten 9,99 €", "KOSTEN 9.99 MONAT");
        UUID export = dokument(erika, "Umsätze");
        aendere(
                "insert into kontoexport (dokument_id, art, konto, kopf, zeilen) values (?, 'camt', '', '', '[]')",
                export);
        for (int i = 1; i <= 6; i++) {
            buche(export, i, heute.minusMonths(i), new BigDecimal(i > 3 ? "-9.99" : "-12.99"));
        }

        Object liste = lies(erika, "/api/vergleiche");
        assertThat(JsonPath.<List<Integer>>read(liste, "$.preise[*].dokument.nummer"))
                .containsExactly(nummer(vertrag));
        assertThat(JsonPath.<String>read(liste, "$.preise[0].quelle")).isEqualTo("BUCHUNGEN");
        assertThat(JsonPath.<String>read(liste, "$.preise[0].seit"))
                .isEqualTo(heute.minusMonths(3).toString());
        assertThat(JsonPath.<Integer>read(liste, "$.preise[0].jetzt.dokument")).isEqualTo(nummer(export));

        // Wer den Vertrag sieht, aber nicht die Buchungen, erfährt auch die Erhöhung nicht.
        aendere("update dokument set gemeinsam = true where id = ?", vertrag);
        aendere("delete from dokument_besitzer where dokument_id = ?", vertrag);
        assertThat(JsonPath.<List<Object>>read(lies(max, "/api/vergleiche"), "$.preise"))
                .hasSize(1);
        daten.beschraenkeDokument(export, erika);
        assertThat(JsonPath.<List<Object>>read(lies(max, "/api/vergleiche"), "$.preise"))
                .isEmpty();
    }

    private void buche(UUID export, int nr, LocalDate tag, BigDecimal betrag) {
        aendere("""
                insert into buchung (dokument_id, nr, vorgang, konto, tag, betrag, waehrung, name, iban, zweck, referenz)
                values (?, ?, gen_random_uuid(), '', ?, ?, 'EUR', 'HAMSTERWERKE', '', 'Beitrag', '')
                """, export, nr, tag, betrag);
    }

    private Optional<Meldung> melde(Instant seit) {
        return Zugriff.alsPerson(erika, () -> hinweis.meldung(erika, seit));
    }

    private List<Integer> anzahlImUeberblick(UUID wer) {
        return JsonPath.read(lies(wer, "/api/ueberblick"), "$.bereiche[?(@.art == 'VERGLEICH')].anzahl");
    }

    private static String ausschnitt(String text, Map<String, Object> stelle) {
        return text.substring((int) stelle.get("anfang"), (int) stelle.get("ende"));
    }

    /** @param besitzer {@code null} für ein gemeinsames */
    private UUID abrechnung(@Nullable UUID besitzer, String text) {
        UUID dokument = dokument(besitzer, text);
        aendere("update dokument set datum = ? where id = ?", heute.minusMonths(1), dokument);
        return dokument;
    }

    private UUID vertrag(String titel, String art, LocalDate tag, String text, String... angaben) {
        UUID dokument = dokument(erika, text);
        aendere("""
                update dokument set titel = ?, datum = ?,
                                    dokumenttyp_id = (select id from dokumenttyp where name = ?)
                 where id = ?
                """, titel, tag, art, dokument);
        for (String angabe : angaben) {
            aendere("""
                    insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                    values (?, 1, 7, 12, 'vertrag', 'x', ?, 'text')
                    """, dokument, angabe);
        }
        return dokument;
    }

    private UUID dokument(@Nullable UUID besitzer, String text) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        angelegt.add(dokument);
        if (besitzer == null) {
            aendere("update dokument set gemeinsam = true where id = ?", dokument);
        } else {
            aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, besitzer);
        }
        aendere("insert into absender (name) values ('Hamsterwerke GmbH') on conflict do nothing");
        aendere(
                "update dokument set absender_id = (select id from absender where name = 'Hamsterwerke GmbH') where id = ?",
                dokument);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'textebene')", dokument, text);
        return dokument;
    }

    private Object lies(UUID wer, String adresse) {
        return JsonPath.parse(new String(
                        mockMvc.get()
                                .uri(adresse)
                                .with(angemeldet(wer, Rolle.NUTZER))
                                .exchange()
                                .getResponse()
                                .getContentAsByteArray(),
                        StandardCharsets.UTF_8))
                .json();
    }

    private int nummer(UUID dokument) {
        return Math.toIntExact(daten.nummer(dokument));
    }

    private void aendere(String befehl, @Nullable Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
