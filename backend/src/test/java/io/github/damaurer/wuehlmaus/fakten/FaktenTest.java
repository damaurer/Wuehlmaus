package io.github.damaurer.wuehlmaus.fakten;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmAttrappe;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.personen.Testanmeldung;
import io.github.damaurer.wuehlmaus.texte.ERechnung;
import io.github.damaurer.wuehlmaus.texte.ERechnungen;
import io.github.damaurer.wuehlmaus.texte.Testrechnungen;
import io.github.damaurer.wuehlmaus.texte.Testrechnungen.Gelesen;
import io.github.damaurer.wuehlmaus.texte.TextGelesen;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/** Vom gelesenen Text bis zu den Fakten in der Datenbank. Das LLM antwortet, was der Test vorgibt. */
@SpringBootTest(properties = {"wuehlmaus.llm.nachsehen=200ms", "wuehlmaus.auftraege.nachfrage=50ms"})
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class FaktenTest {

    private static final String IBAN = "DE89 3704 0044 0532 0130 00";
    private static final String FALSCHE_IBAN = "DE89 3704 0044 0532 0130 01";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Llm llm;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ERechnungen rechnungen;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private ApplicationEventPublisher ereignisse;

    private Testdokumente daten;
    private LlmAttrappe server;
    private UUID erika;
    private UUID max;

    private record Zeile(
            int seite,
            int anfang,
            int ende,
            String art,
            @Nullable String bezeichnung,
            String wert,
            String pruefung,
            @Nullable Boolean fremd,
            @Nullable UUID personId,
            @Nullable LocalDate giltAb,
            @Nullable LocalDate gueltigBis,
            List<UUID> personen,
            boolean gemeinsam) {}

    @BeforeEach
    void starte() throws Exception {
        daten = new Testdokumente(jdbc);
        // Personen aus anderen Tests derselben Datenbank dürfen hier nicht gleich heißen.
        erika = daten.person("Erika" + name());
        max = daten.person("Max" + name());
        server = new LlmAttrappe();
        mockMvc.perform(put("/api/llm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adresse\": \"" + server.adresse()
                                + "\", \"modell\": \"probe\", \"ausserhalbBestaetigt\": false}")
                        .with(Testanmeldung.angemeldet(erika, Person.Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        warteBis(llm::bereit);
    }

    @AfterEach
    void beende() {
        server.close();
    }

    @Test
    void speichertNurWasDastehtMitSeiteUndStelle() throws Exception {
        String seite2 = "Kundennummer 4711-A\nIhr Abschlag ab dem 01.03.2025: 95,00 EUR";
        server.fakten = antwort(
                angabe("nummer", "Kundennummer", "4711-A", "", ""),
                angabe("betrag", "Abschlag", "95,00 EUR", "2025-03-01", ""),
                angabe("betrag", "Nachzahlung", "12,00 EUR", "", ""));
        UUID dokument = lies("struktur", "Hallo,\nIBAN: " + IBAN, seite2);

        assertThat(fakten(dokument))
                .extracting(Zeile::seite, Zeile::art, Zeile::bezeichnung, Zeile::wert, Zeile::pruefung, Zeile::giltAb)
                .containsExactlyInAnyOrder(
                        tuple(1, "iban", null, IBAN, "pruefziffer", null),
                        tuple(2, "nummer", "Kundennummer", "4711-A", "text", null),
                        tuple(2, "betrag", "Abschlag", "95,00 EUR", "text", LocalDate.of(2025, 3, 1)));
        assertThat(fakten(dokument))
                .filteredOn(fakt -> fakt.seite() == 2)
                .allSatisfy(fakt ->
                        assertThat(seite2.substring(fakt.anfang(), fakt.ende())).isEqualTo(fakt.wert()));
    }

    @Test
    void falschePruefzifferGiltNieAlsGeprueft() throws Exception {
        UUID dokument = lies("struktur", "IBAN: " + FALSCHE_IBAN);
        assertThat(fakten(dokument)).extracting(Zeile::pruefung).containsExactly("offen");
        // Auch ein Fehler im Programm könnte sie nicht als geprüft speichern.
        for (String pruefung : List.of("pruefziffer", "text")) {
            assertThatThrownBy(
                            () -> Zugriff.alsDienst(() -> jdbc.sql("update fakt set pruefung = ? where dokument_id = ?")
                                    .params(pruefung, dokument)
                                    .update()))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void vomBildAbgelesenesBleibtOffen() throws Exception {
        server.fakten = antwort(angabe("betrag", "Summe", "95,00 EUR", "", ""));
        for (String gewinnung : List.of("texterkennung", "textebene_scan")) {
            UUID dokument = lies(gewinnung, "IBAN: " + IBAN + "\nSumme 95,00 EUR");
            assertThat(fakten(dokument))
                    .extracting(Zeile::art, Zeile::pruefung)
                    .containsExactlyInAnyOrder(tuple("iban", "pruefziffer"), tuple("betrag", "offen"));
        }
    }

    @Test
    void personUndDatumFolgenDemDokument() throws Exception {
        server.fakten = antwort(angabe("betrag", "Summe", "95,00 EUR", "", ""));
        UUID dokument = lies("struktur", "Summe 95,00 EUR");
        Zeile ohne = fakten(dokument).getFirst();
        assertThat(ohne.giltAb()).as("nie der Tag des Einlesens").isNull();
        assertThat(ohne.personen()).isEmpty();

        aendere("update dokument set datum = date '2024-05-06' where id = ?", dokument);
        aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, max);
        Zeile mit = fakten(dokument).getFirst();
        assertThat(mit.giltAb()).isEqualTo(LocalDate.of(2024, 5, 6));
        assertThat(mit.personen()).containsExactly(max);
    }

    @Test
    void eineNummerGehoertDemInhaber() throws Exception {
        String name = Zugriff.alsDienst(() -> jdbc.sql("select name from person where id = ?")
                .param(erika)
                .query(String.class)
                .single());
        server.fakten = """
                {"nummern": {"Kontoinhaber von %s": "%s"}, "angaben": []}""".formatted(IBAN, name);
        UUID dokument = lies("struktur", "Kontoinhaber " + name + "\nIBAN: " + IBAN);
        assertThat(fakten(dokument))
                .extracting(Zeile::fremd, Zeile::personId, Zeile::personen)
                .containsExactly(tuple(false, erika, List.of(erika)));
    }

    @Test
    void anschriftUndGeburtsdatumGehoerenDerGenanntenPerson() throws Exception {
        String name = Zugriff.alsDienst(() -> jdbc.sql("select name from person where id = ?")
                .param(max)
                .query(String.class)
                .single());
        UUID dokument = lies(
                "struktur",
                "Amt\nMarkt 1\n12345 Musterstadt\n\n" + name + "\nAhornweg 7\n12345 Musterstadt\n\n" + name
                        + ", geboren am 14.03.1986");

        assertThat(fakten(dokument))
                .extracting(Zeile::art, Zeile::wert, Zeile::pruefung, Zeile::personen)
                .containsExactly(
                        tuple("anschrift", "Ahornweg 7\n12345 Musterstadt", "text", List.of(max)),
                        tuple("geburtsdatum", "14.03.1986", "text", List.of(max)));
    }

    /** Der Aussteller ist fremd, und das LLM könnte höchstens etwas verfälschen. */
    @Test
    void eineXmlRechnungBrauchtKeinLlm() throws Exception {
        Gelesen gelesen = Testrechnungen.lies(Testrechnungen.beispiel("xrechnung-ubl-discount.xml"));
        server.fakten = antwort(angabe("betrag", "Falsch", "1.680,00 EUR", "", ""));
        UUID dokument = daten.dokument(null, erika);
        liesErneut(dokument, "struktur", gelesen.rechnung(), gelesen.seiten().toArray(String[]::new));

        assertThat(fakten(dokument))
                .extracting(Zeile::art, Zeile::bezeichnung, Zeile::wert, Zeile::pruefung, Zeile::fremd)
                .contains(
                        tuple("nummer", "Rechnungsnummer", "2026-000144", "text", false),
                        tuple("betrag", "Zahlbetrag", "1.680,00 EUR", "text", false),
                        tuple("frist", "Zahlbar bis", "08.09.2026", "text", false),
                        tuple("iban", null, "DE02 1203 0000 0000 2020 51", "pruefziffer", true))
                .doesNotHaveDuplicates();
        assertThat(fakten(dokument)).extracting(Zeile::bezeichnung).doesNotContain("Falsch");
        assertThat(Zugriff.alsDienst(() -> anzahl("""
                        select count(*) from auftrag where art = 'fakten_auslesen' and angaben ->> 'dokument' = ?::text
                        """, dokument))).isZero();
    }

    @Test
    void beiZugferdLiestDasLlmNurDieSichtbarenSeiten() throws Exception {
        Gelesen gelesen = Testrechnungen.lies(Testrechnungen.beispiel("xrechnung-ubl-discount.xml"));
        ERechnung rechnung =
                new ERechnung(2, "ZUGFeRD", false, gelesen.rechnung().angaben());
        server.fakten = antwort(
                angabe("betrag", "Summe", "1.680,00 EUR", "", ""), angabe("nummer", "Kundennummer", "4711-A", "", ""));
        UUID dokument = daten.dokument(null, erika);
        liesErneut(
                dokument,
                "textebene",
                rechnung,
                "Kundennummer 4711-A, Summe 1.680,00 EUR",
                gelesen.seiten().getFirst());

        assertThat(fakten(dokument))
                .filteredOn(fakt -> fakt.seite() == 1)
                .extracting(Zeile::bezeichnung)
                .as("Den Betrag nennen die Daten schon, und zwar genauer")
                .containsExactly("Kundennummer");
        assertThat(server.faktenAnfragen.toString()).contains("4711-A").doesNotContain("Musterlieferant");
    }

    @Test
    void aeltereWerteBleibenAlsVerlauf() throws Exception {
        server.fakten = antwort(angabe("betrag", "Miete", "900,00 EUR", "", ""));
        UUID alt = lies("struktur", "Miete 900,00 EUR");
        server.fakten = antwort(angabe("betrag", "Miete", "950,00 EUR", "", ""));
        UUID neu = lies("struktur", "Miete 950,00 EUR");
        assertThat(fakten(alt)).extracting(Zeile::wert).containsExactly("900,00 EUR");
        assertThat(fakten(neu)).extracting(Zeile::wert).containsExactly("950,00 EUR");
    }

    @Test
    void neuGelesenerTextErsetztDieFakten() throws Exception {
        UUID dokument = lies("texterkennung", "IBAN: " + FALSCHE_IBAN);
        liesErneut(dokument, "struktur", "IBAN: " + IBAN);
        assertThat(fakten(dokument))
                .extracting(Zeile::wert, Zeile::pruefung)
                .containsExactly(tuple(IBAN, "pruefziffer"));
    }

    @Test
    void langeDokumenteTeilFuerTeil() throws Exception {
        server.fakten = antwort(angabe("betrag", "Summe", "95,00 EUR", "", ""));
        String fuelltext = "Das ist ein Satz ohne Angaben.\n".repeat(120);
        UUID dokument = lies("struktur", fuelltext, fuelltext, "Summe 95,00 EUR");
        assertThat(fakten(dokument)).extracting(Zeile::seite).containsExactly(3);
        assertThat(server.faktenAnfragen).hasSizeGreaterThan(1);
    }

    @Test
    void ohneBrauchbareAntwortBleibenDieNummern() throws Exception {
        server.fakten = "Das weiß ich nicht.";
        UUID dokument = lies("struktur", "IBAN: " + IBAN);
        assertThat(fakten(dokument)).extracting(Zeile::wert, Zeile::fremd).containsExactly(tuple(IBAN, null));
    }

    @Test
    void werDasDokumentNichtSiehtSiehtAuchKeineFakten() throws Exception {
        UUID dokument = lies("struktur", "IBAN: " + IBAN);
        daten.beschraenkeDokument(dokument, erika);
        String anzahl = "select count(*) from fakt_geltung where dokument_id = ?";
        assertThat(Zugriff.alsPerson(erika, () -> anzahl(anzahl, dokument))).isEqualTo(1);
        assertThat(Zugriff.alsPerson(max, () -> anzahl(anzahl, dokument))).isZero();
    }

    private int anzahl(String sql, UUID dokument) {
        return jdbc.sql(sql).param(dokument).query(Integer.class).single();
    }

    private UUID lies(String gewinnung, String... seiten) throws InterruptedException {
        UUID dokument = daten.dokument(null, erika);
        liesErneut(dokument, gewinnung, seiten);
        return dokument;
    }

    private void liesErneut(UUID dokument, String gewinnung, String... seiten) throws InterruptedException {
        liesErneut(dokument, gewinnung, null, seiten);
    }

    private void liesErneut(UUID dokument, String gewinnung, @Nullable ERechnung rechnung, String... seiten)
            throws InterruptedException {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql("delete from seite where dokument_id = ?").param(dokument).update();
            jdbc.sql("delete from textstand where dokument_id = ?")
                    .param(dokument)
                    .update();
            for (int i = 0; i < seiten.length; i++) {
                jdbc.sql("insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, ?)")
                        .params(dokument, i + 1, seiten[i], gewinnung)
                        .update();
            }
            jdbc.sql("""
                            insert into textstand (dokument_id, sha256, ergebnis, unvollstaendig)
                            values (?, sha256('x'), 'gelesen', false)
                            """).param(dokument).update();
            if (rechnung != null) {
                Testrechnungen.speichere(rechnungen, dokument, rechnung);
            }
            ereignisse.publishEvent(new TextGelesen(dokument));
            return true;
        }));
        // Der nächste Auftrag entsteht in derselben Transaktion, in der der vorige endet.
        warteBis(() -> {
            // Nach einem Fehlschlag vergeht sonst eine halbe Minute bis zum nächsten Versuch.
            aendere("""
                    update auftrag set fruehestens_am = now()
                     where art = 'fakten_auslesen' and zustand = 'bereit' and fruehestens_am > now()
                       and angaben ->> 'dokument' = ?::text
                    """, dokument);
            return Zugriff.alsDienst(() -> anzahl("""
                    select count(*) from auftrag
                     where art in ('fakten_muster', 'fakten_auslesen') and zustand <> 'fertig'
                       and angaben ->> 'dokument' = ?::text
                    """, dokument)) == 0;
        });
    }

    /** Ohne Angaben zu Verträgen, siehe VertragsmusterTest. */
    private List<Zeile> fakten(UUID dokument) {
        return Zugriff.alsDienst(() -> jdbc.sql(
                        "select * from fakt_geltung where dokument_id = ? and art <> 'vertrag' order by seite, anfang")
                .param(dokument)
                .query((satz, nr) -> new Zeile(
                        satz.getInt("seite"),
                        satz.getInt("anfang"),
                        satz.getInt("ende"),
                        satz.getString("art"),
                        satz.getString("bezeichnung"),
                        satz.getString("wert"),
                        satz.getString("pruefung"),
                        satz.getObject("fremd", Boolean.class),
                        satz.getObject("person_id", UUID.class),
                        satz.getObject("gilt_ab", LocalDate.class),
                        satz.getObject("gueltig_bis", LocalDate.class),
                        List.of((UUID[]) satz.getArray("personen").getArray()),
                        satz.getBoolean("gemeinsam")))
                .list());
    }

    private void aendere(String sql, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(sql).params(werte).update());
    }

    private static String antwort(String... angaben) {
        return "{\"angaben\": [" + String.join(",", angaben) + "]}";
    }

    private static String angabe(String art, String bezeichnung, String wert, String ab, String bis) {
        return """
                {"art": "%s", "bezeichnung": "%s", "wert": "%s", "ab": "%s", "bis": "%s"}""".formatted(art, bezeichnung, wert, ab, bis);
    }

    /** Nur Buchstaben, denn Ziffern trennen für den Haushalt Namen. */
    private static String name() {
        return UUID.randomUUID().toString().replaceAll("[^a-f]", "").concat("xyz");
    }

    private static void warteBis(BooleanSupplier bedingung) throws InterruptedException {
        long bis = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!bedingung.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Es dauert zu lange").isLessThan(bis);
            Thread.sleep(20);
        }
    }
}
