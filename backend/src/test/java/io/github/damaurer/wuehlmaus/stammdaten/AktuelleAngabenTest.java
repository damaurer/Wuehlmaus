package io.github.damaurer.wuehlmaus.stammdaten;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.AktuelleAngabe;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.Angabenwert;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.Hinweis;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Heute ist der echte heutige Tag. Alle anderen liegen so viele Tage davor oder danach. */
@SpringBootTest
@Import(Datenbankcontainer.class)
class AktuelleAngabenTest {

    private static final String ALT = "198/215/00001";
    private static final String NEU = "473/902/88776";
    private static final String DRITTE = "655/344/12121";

    @Autowired
    private AktuelleAngaben angaben;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    private Testdokumente daten;
    private LocalDate heute;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        heute = LocalDate.now(uhr);
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
    }

    @Test
    void ohneAngabenGiltNichts() {
        prueft(steuernummer(), null, null);
        assertThat(zu(erika, Stammdatenart.TELEFON).gilt()).isNull();
    }

    @Test
    void einAlterBriefVerdraengtNichtsAuchWennErZuletztEingelesenIst() {
        dokument(NEU, -300);
        dokument(ALT, -2000);
        AktuelleAngabe angabe = steuernummer();
        prueft(angabe, NEU, null);
        assertThat(angabe.gilt().seit()).isEqualTo(heute.minusDays(300));
        assertThat(angabe.gilt().bestaetigt()).isFalse();
        assertThat(angabe.weitere()).extracting(fund -> fund.angabe().wert()).containsExactly(ALT);
    }

    @Test
    void eineAngekuendigteAenderungZaehltAbIhremStichtag() {
        dokument(ALT, -400);
        UUID ankuendigung = dokument(NEU, -20);
        aendere("update fakt set gueltig_ab = ? where dokument_id = ?", heute.plusDays(1), ankuendigung);
        // Wer die neue schon vorher nennt, ohne den Tag zu wiederholen, zieht ihn nicht vor.
        dokument(NEU, -5);
        AktuelleAngabe davor = steuernummer();
        prueft(davor, ALT, null);
        assertThat(davor.weitere()).extracting(fund -> fund.angabe().wert()).containsExactly(NEU);

        aendere("update fakt set gueltig_ab = ? where dokument_id = ?", heute, ankuendigung);
        prueft(steuernummer(), NEU, Hinweis.GEWECHSELT, ALT);
    }

    @Test
    void auchBeiEigenenAngabenZaehltDerStichtag() {
        eigene("steuernummer", ALT, -500, -500, null);
        eigene("steuernummer", NEU, 3, 0, null);
        dokument(NEU, -1);
        prueft(steuernummer(), ALT, null);
        aendere("delete from stammdatum where person_id = ? and gueltig_ab > current_date", erika);
        eigene("steuernummer", NEU, -3, -10, null);
        prueft(steuernummer(), NEU, Hinweis.GEWECHSELT, ALT);
        assertThat(Deutsch.von(steuernummer().hinweistext()))
                .isEqualTo("Dieser Wert ist neu, Stand "
                        + DateTimeFormatter.ofPattern("dd.MM.yyyy").format(heute.minusDays(3)) + ". Davor war es „"
                        + ALT + "“.");
    }

    @Test
    void abgelaufenesWirdNichtEingesetzt() {
        dokument(ALT, -900);
        UUID neuer = dokument(NEU, -400);
        aendere("update fakt set gueltig_bis = ? where dokument_id = ?", heute, neuer);
        prueft(steuernummer(), NEU, null);
        aendere("update fakt set gueltig_bis = ? where dokument_id = ?", heute.minusDays(1), neuer);
        prueft(steuernummer(), ALT, Hinweis.ABGELAUFEN, NEU);
    }

    @Test
    void einAbgelaufenerAusweisHatKeinenErsatzUnterDenAelteren() {
        fakt("nummer", "Ausweisnummer", "L01X00T47", "text", -5000);
        UUID ausweis = fakt("nummer", "Personalausweisnummer", "T22000129", "text", -3700);
        prueft(zu(erika, Stammdatenart.AUSWEISNUMMER), "T22000129", null);
        aendere("update fakt set gueltig_bis = ? where dokument_id = ?", heute.minusDays(40), ausweis);
        // Dass sie noch jemand nennt, verlängert sie nicht.
        fakt("nummer", "Ausweisnummer", "T22000129", "text", -2);
        AktuelleAngabe angabe = zu(erika, Stammdatenart.AUSWEISNUMMER);
        prueft(angabe, null, Hinweis.ABGELAUFEN, "T22000129");
        assertThat(Deutsch.von(angabe.hinweistext())).contains("abgelaufen. Einen neueren Wert kennt");

        fakt("nummer", "Ausweisnummer", "L9988776M", "text", -1);
        prueft(zu(erika, Stammdatenart.AUSWEISNUMMER), "L9988776M", Hinweis.GEWECHSELT, "T22000129");
    }

    @Test
    void eigeneAbgelaufeneAngabenZaehlenNicht() {
        eigene("ausweisnummer", "L01X00T47", -3700, -300, -1);
        prueft(zu(erika, Stammdatenart.AUSWEISNUMMER), null, Hinweis.ABGELAUFEN, "L01X00T47");
    }

    @Test
    void beiGleichstandGewinntDerSicherereUndDerAndereStehtDabei() {
        dokument(ALT, -700);
        dokument(NEU, -700);
        fakt("steuernummer", null, DRITTE, "offen", -700);
        AktuelleAngabe angabe = steuernummer();
        assertThat(angabe.hinweis()).isEqualTo(Hinweis.WIDERSPRUCH);
        assertThat(angabe.gilt().ungeprueft()).isFalse();
        assertThat(angabe.andere())
                .hasSize(2)
                .last()
                .satisfies(wert -> assertThat(wert.wert()).isEqualTo(DRITTE));
        assertThat(Deutsch.von(angabe.hinweistext())).contains("und ein weiterer Wert. Prüfe, was stimmt.");

        eigene("steuernummer", ALT, -700, -700, null);
        prueft(steuernummer(), ALT, null);
    }

    @Test
    void werteAusDerselbenZeitWidersprechenSichFruehereNicht() {
        dokument(ALT, -1000);
        dokument(NEU, -800);
        dokument(ALT, -790);
        dokument(NEU, -500);
        prueft(steuernummer(), NEU, null);
        dokument(ALT, -510);
        prueft(steuernummer(), NEU, Hinweis.WIDERSPRUCH, ALT);
    }

    @Test
    void einDokumentOhneDatumGewinntNurWennEsSonstNichtsGibt() {
        dokument(ALT, null);
        prueft(steuernummer(), ALT, null);
        dokument(NEU, -500);
        prueft(steuernummer(), NEU, Hinweis.WIDERSPRUCH, ALT);
        eigene("steuernummer", NEU, null, -100, null);
        prueft(steuernummer(), NEU, null);
    }

    @Test
    void einNeueresDokumentSchlaegtDieEigeneAngabeEinAelteresNicht() {
        eigene("steuernummer", ALT, -900, -400, null);
        dokument(DRITTE, -401);
        AktuelleAngabe eigene = steuernummer();
        prueft(eigene, ALT, null);
        assertThat(eigene.gilt().bestaetigt()).isTrue();
        assertThat(eigene.gilt().fund()).isNull();

        dokument(NEU, -200);
        AktuelleAngabe angabe = steuernummer();
        prueft(angabe, NEU, Hinweis.NEUER_ALS_ANGABE, ALT);
        assertThat(angabe.gilt().fund()).isNotNull();

        // Danach steht wieder die eigene in einem Dokument.
        dokument(ALT, -100);
        prueft(steuernummer(), ALT, Hinweis.WIDERSPRUCH, NEU);
        assertThat(steuernummer().gilt().fund()).isNotNull();
    }

    @Test
    void wasLautDerPersonNichtStimmtOderFrueherWarKommtNichtZurueck() {
        UUID falsch = dokument(NEU, -10);
        aendere("""
                insert into stammdatum_abgelehnt (person_id, art, vergleichswert, dokument_id)
                values (?, 'steuernummer', ?, ?)
                """, erika, NEU.replace("/", ""), falsch);
        AktuelleAngabe angabe = steuernummer();
        prueft(angabe, null, null);
        assertThat(angabe.abgelehnte()).hasSize(1);
        assertThat(angabe.weitere()).isEmpty();

        eigene("steuernummer", ALT, -900, -900, null);
        eigene("steuernummer", DRITTE, -500, -500, null);
        dokument(ALT, -1);
        prueft(steuernummer(), DRITTE, null);
    }

    @Test
    void wasImmerGleichBleibtAendertKeinDokument() {
        eigene("steuer_id", "04 271 635 847", null, -500, null);
        fakt("steuer_id", null, "86 095 742 719", "pruefziffer", -5);
        prueft(zu(erika, Stammdatenart.STEUER_ID), "04 271 635 847", Hinweis.WIDERSPRUCH, "86 095 742 719");
    }

    @Test
    void verlesenesGewinntNichtUndFalschePruefziffernZaehlenNie() {
        dokument(ALT, -300);
        fakt("steuernummer", null, "198/215/00007", "offen", -5);
        prueft(steuernummer(), ALT, Hinweis.WIDERSPRUCH, "198/215/00007");
        fakt("steuernummer", null, NEU, "offen", -4);
        AktuelleAngabe angabe = steuernummer();
        prueft(angabe, NEU, Hinweis.GEWECHSELT, ALT);
        assertThat(angabe.gilt().ungeprueft()).isTrue();

        fakt("iban", null, "DE03 1203 0000 0000 2020 51", "offen", -5);
        prueft(zu(erika, Stammdatenart.IBAN), null, null);
    }

    @Test
    void esZaehltNurWasDieBetroffenePersonSehenDarf() {
        dokument(ALT, -900);
        UUID verborgen = dokument(NEU, -5);
        prueft(steuernummer(), NEU, Hinweis.GEWECHSELT, ALT);
        daten.beschraenkeDokument(verborgen, max);
        AktuelleAngabe angabe = steuernummer();
        prueft(angabe, ALT, null);
        assertThat(angabe.weitere()).isEmpty();
        // Max darf es sehen, die Nummer ist trotzdem nicht seine.
        prueft(zu(max, Stammdatenart.STEUERNUMMER), null, null);
    }

    private void prueft(AktuelleAngabe angabe, @Nullable String gilt, @Nullable Hinweis hinweis, String... andere) {
        assertThat(angabe.gilt() == null ? null : angabe.gilt().wert())
                .as(angabe.toString())
                .isEqualTo(gilt);
        assertThat(angabe.hinweis()).as(angabe.toString()).isEqualTo(hinweis);
        assertThat(angabe.andere()).extracting(Angabenwert::wert).containsExactly(andere);
        assertThat(angabe.hinweistext() == null).isEqualTo(hinweis == null);
    }

    private AktuelleAngabe steuernummer() {
        return zu(erika, Stammdatenart.STEUERNUMMER);
    }

    private AktuelleAngabe zu(UUID person, Stammdatenart art) {
        return Zugriff.alsPerson(person, () -> angaben.zu(person, art));
    }

    private void eigene(String art, String wert, @Nullable Integer ab, int eingetragen, @Nullable Integer bis) {
        aendere(
                """
                insert into stammdatum (person_id, art, wert, vergleichswert, gueltig_ab, gueltig_bis, herkunft, eingetragen_am)
                values (?, ?, ?, ?, ?, ?, 'eingabe', now() + make_interval(days => ?))
                """,
                erika,
                art,
                wert,
                wert.replaceAll("[ /]", ""),
                ab == null ? null : heute.plusDays(ab),
                bis == null ? null : heute.plusDays(bis),
                eingetragen);
    }

    private UUID dokument(String steuernummer, @Nullable Integer tag) {
        return fakt("steuernummer", null, steuernummer, "text", tag);
    }

    /** @param tag Datum des Dokuments, vor heute negativ */
    private UUID fakt(String art, @Nullable String was, String wert, String pruefung, @Nullable Integer tag) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        aendere("update dokument set datum = ? where id = ?", tag == null ? null : heute.plusDays(tag), dokument);
        aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'textebene')", dokument);
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung, fremd)
                values (?, 1, 0, 1, ?, ?, ?, ?, ?, false)
                """, dokument, art, was, wert, wert.replaceAll("[ /]", ""), pruefung);
        return dokument;
    }

    private void aendere(String befehl, @Nullable Object... werte) {
        daten.aendere(befehl, werte);
    }
}
