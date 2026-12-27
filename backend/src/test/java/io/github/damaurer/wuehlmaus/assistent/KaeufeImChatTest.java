package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Schreibenziel;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(Datenbankcontainer.class)
class KaeufeImChatTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private JdbcClient jdbc;

    private Testdokumente daten;
    private UUID erika;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        // Die Unterlagen anderer Personen gehörten sonst auch dazu.
        daten.aendere("delete from dokument");
        erika = daten.person("Erika " + UUID.randomUUID());
    }

    @AfterEach
    void raeumeAuf() {
        daten.aendere("delete from dokument");
    }

    /** Die Beispielfrage aus dem Issue. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Die Waschmaschine ist kaputt",
                "Unsere Waschmaschine ist leider kaputt gegangen, was nun?",
                "Der Waschautomat läuft nicht mehr!",
                "Meine Schleuderix funktioniert nicht"
            })
    void einKaputtesGeraetFuehrtZuBelegGarantieAnleitungUndReklamation(String nachricht) {
        long beleg = daten.nummer(waschmaschine("Wir geben drei Jahre Garantie ab Rechnungsdatum."));
        long anleitung = daten.nummer(
                dokument("Bedienungsanleitung Schleuderix Waschmaschine", "Sonstiges", null, "Vor dem Waschen"));

        Ergebnis ergebnis = nimmAn(nachricht);
        assertThat(Deutsch.von(ergebnis.text()))
                .startsWith("Das habe ich zu „Waschmaschine Schleuderix 8“:\n\nBeleg: Dokument " + beleg
                        + ", „Rechnung“, gekauft am 16.02.2024 bei Elektro Beispiel ")
                .contains(
                        "Garantie: bis 16.02.2027. In Dokument " + beleg
                                + " steht auf Seite 1: „Wir geben drei Jahre Garantie ab Rechnungsdatum.“",
                        "Anleitung: Dokument " + anleitung,
                        "Reklamation: Der Entwurf an den Verkäufer liegt bereit.");
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.SCHREIBEN);
        assertThat(ergebnis.angaben()).isEqualTo(new Schreibenziel(beleg, Schreibenart.REKLAMATION));
        assertThat(ergebnis.gezeigt()).hasSize(2);
    }

    @Test
    void einUnbekanntesGarantieendeHeisstUnbekannt() {
        waschmaschine("Vielen Dank für Ihren Einkauf.");
        assertThat(antwort("Haben wir noch Garantie auf die Waschmaschine?"))
                .contains("Garantie: Das Ende ist unbekannt.", "Anleitung: Dazu habe ich keine gefunden.")
                .doesNotContain("Reklamation");
        assertThat(nimmAn("Wann läuft die Garantie für die Waschmaschine ab?").sprung())
                .isEqualTo(Sprungziel.KAEUFE);
    }

    @Test
    void beiMehrerenFragtSieNachUndVerstehtDieNummer() {
        long erste = daten.nummer(waschmaschine("Garantie: 24 Monate"));
        waschmaschine("Ohne Angabe");
        assertThat(antwort("Die Waschmaschine ist kaputt"))
                .startsWith("Dazu passen 2 Käufe.")
                .contains("Dokument " + erste + ": „Waschmaschine Schleuderix 8“, Garantie", "Garantieende unbekannt");
        assertThat(antwort("Dokument " + erste + " ist kaputt"))
                .contains("abgelaufen am 16.02.2026", "Ab wann sie zählt");
        assertThat(antwort("Zeig mir meine Käufe")).startsWith("Du hast ").contains("Dokument " + erste);
    }

    @Test
    void reklamiereFuehrtZumBelegUndNichtZurAnleitung() {
        long beleg = daten.nummer(waschmaschine(""));
        dokument("Bedienungsanleitung Waschmaschine", "Sonstiges", null, "Vor dem Waschen");
        assertThat(nimmAn("Reklamiere die Waschmaschine").angaben())
                .isEqualTo(new Schreibenziel(beleg, Schreibenart.REKLAMATION));
    }

    @Test
    void traegtDasGarantieendeErstNachDerKarteEin() {
        UUID beleg = waschmaschine("");
        Plan<?> plan = nimmAn("Die Garantie für die Waschmaschine läuft bis 16.02.2029")
                .plan();
        assertThat(Deutsch.von(plan.vorschau().aenderungen().getFirst().nachher()))
                .isEqualTo("Garantie bis 16.02.2029");
        assertThat(antwort("Haben wir noch Garantie auf die Waschmaschine?")).contains("unbekannt");

        fuehreAus(plan, true);
        assertThat(antwort("Haben wir noch Garantie auf die Waschmaschine?"))
                .contains("Garantie: bis 16.02.2029, selbst eingetragen");
        assertThatThrownBy(() -> fuehreAus(plan, true)).isInstanceOf(Abgelehnt.class);
        fuehreAus(plan, false);
        assertThat(antwort("Haben wir noch Garantie auf die Waschmaschine?")).contains("unbekannt");

        String nummer = "Dokument " + daten.nummer(beleg);
        fuehreAus(nimmAn(nummer + " ist kein Kauf").plan(), true);
        assertThat(nimmAn(nummer + " ist kaputt")).isNull();
        fuehreAus(nimmAn("Nimm " + nummer + " in die Käufe auf").plan(), true);
        assertThat(nimmAn(nummer + " ist kaputt")).isNotNull();

        assertThat(nimmAn("Die Garantie für die Waschmaschine läuft bis 31.02.2029")
                        .plan())
                .isNull();
        assertThat(nimmAn("Die Garantie für die Waschmaschine läuft bis 16.02.1066")
                        .plan())
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Die Heizung ist kaputt",
                "Wie lange haben wir Garantie auf das Dach?",
                "Was steht in der Garantie der Waschmaschine?",
                "Was mache ich, wenn die Waschmaschine kaputt ist?"
            })
    void anderesBleibtEineFrage(String nachricht) {
        waschmaschine("");
        assertThat(nimmAn(nachricht)).isNull();
    }

    private UUID waschmaschine(String text) {
        return dokument(
                "Rechnung",
                "Rechnung",
                "Elektro Beispiel " + UUID.randomUUID(),
                "Rechnung\nWaschmaschine Schleuderix 8 549,00 €\n\n" + text);
    }

    private UUID dokument(String titel, String art, @Nullable String absender, String text) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        if (absender != null) {
            daten.aendere("insert into absender (name) values (?)", absender);
        }
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        daten.aendere("""
                update dokument set titel = ?, datum = date '2024-02-16',
                                    absender_id = (select id from absender where name = ?),
                                    dokumenttyp_id = (select id from dokumenttyp where name = ?)
                 where id = ?
                """, titel, absender, art, dokument);
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'struktur')", dokument, text);
        return dokument;
    }

    private void fuehreAus(Plan<?> plan, boolean hin) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            wechsle(plan, hin);
            return true;
        }));
    }

    private <A> void wechsle(Plan<A> plan, boolean hin) {
        if (hin) {
            plan.art().fuehreAus(erika, plan.angaben());
        } else {
            plan.art().nimmZurueck(erika, plan.angaben());
        }
    }

    private String antwort(String nachricht) {
        return Deutsch.von(nimmAn(nachricht).text());
    }

    private @Nullable Ergebnis nimmAn(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }
}
