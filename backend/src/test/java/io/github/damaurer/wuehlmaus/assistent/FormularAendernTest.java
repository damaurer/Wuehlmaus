package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(Datenbankcontainer.class)
class FormularAendernTest {

    private static final String NEU = "DE75 5121 0800 1245 1261 99";
    private static final String ALT = "DE02 1203 0000 0000 2020 51";

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    private Testdokumente daten;
    private UUID jonas;
    private UUID antrag;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        // Gemeinsame Formulare anderer Tests wären sonst auch für Jonas offen.
        daten.aendere("update formular set gesperrt = true");
        jonas = daten.person("Jonas Beispiel");
        antrag = formular("Betreuungsantrag");
        angabe(ALT, "now() - interval '2 years'", "now() - interval '1 year'");
        angabe(NEU, "now() - interval '1 year'", "null");
    }

    /** „auch im Chat ‚Trag die neue IBAN ein‘“ */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Trag die neue IBAN ein                                     | DE75 5121 0800 1245 1261 99
            Trag bitte die aktuelle IBAN in den Betreuungsantrag ein   | DE75 5121 0800 1245 1261 99
            Trag die alte IBAN ein                                     | DE02 1203 0000 0000 2020 51
            Kannst du die alte Kontonummer ins Formular eintragen?     | DE02 1203 0000 0000 2020 51
            Nimm die alte IBAN                                         | DE02 1203 0000 0000 2020 51
            Setz die IBAN DE12500105170648489890 ins Formular ein      | DE12 5001 0517 0648 4898 90
            """)
    void bereitetEineKarteVor(String auftrag, String wert) {
        // Damit auch der aktuelle Wert eine Änderung ist
        eintrag("DE00");
        Ergebnis ergebnis = frage(auftrag);
        assertThat(ergebnis.plan()).as(Deutsch.von(ergebnis.text())).isNotNull();
        assertThat(ergebnis.plan().vorschau().aenderungen())
                .extracting(Aenderung::nachher)
                .containsExactly(Text.von("allgemein.wortlaut", "text", wert));
        assertThat(eintraege()).containsExactly("DE00");
    }

    @Test
    void ausfuehrenUndZuruecknehmenAendernNurDiesesFormular() {
        Plan<?> plan = frage("Trag die alte IBAN ein").plan();
        fuehreAus(plan, true);
        assertThat(eintraege()).containsExactly(ALT);
        fuehreAus(plan, false);
        assertThat(eintraege()).isEmpty();
        assertThat(Zugriff.<Integer, RuntimeException>alsDienst(
                        () -> jdbc.sql("select count(*) from stammdatum where person_id = ?")
                                .param(jonas)
                                .query(Integer.class)
                                .single()))
                .isEqualTo(2);
    }

    @Test
    void sagtWasNichtGeht() {
        assertThat(antwort("Trag die neue IBAN ein")).contains("steht schon");
        assertThat(antwort("Trag die neue Steuernummer ein")).contains("kein Feld");
        assertThat(antwort("Trag die alte Anschrift ein")).contains("keinen früheren Wert");
        assertThat(antwort("Trag die neue IBAN in Dokument 999999999 ein")).isNotEmpty();
        UUID zweites = formular("Kindergeldantrag");
        assertThat(frage("Trag die alte IBAN ein").plan()).isNull();
        assertThat(frage("Trag die alte IBAN in den Kindergeldantrag ein")
                        .plan()
                        .dokumente())
                .containsExactly(zweites);
        daten.aendere("""
                insert into formular_erledigt (dokument_id, sha256, person_id)
                select dokument_id, sha256, ? from formular where dokument_id in (?, ?)
                """, jonas, antrag, zweites);
        assertThat(antwort("Trag die alte IBAN ein")).contains("kein Formular offen");
        assertThat(antwort("Trag die alte IBAN in den Kindergeldantrag ein")).contains("kein offenes Formular");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"Welche Formulare muss ich noch ausfüllen?", "Welche Formulare sind offen?", "Zeig die Formulare"
            })
    void nenntDieOffenen(String auftrag) {
        Ergebnis ergebnis = frage(auftrag);
        assertThat(Deutsch.von(ergebnis.text())).startsWith("1 Formular wartet");
        assertThat(ergebnis.gezeigt()).extracting(d -> d.id()).containsExactly(antrag);
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.FORMULARE);
    }

    private UUID formular(String titel) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        daten.aendere("update dokument set titel = ?, gemeinsam = false where id = ?", titel, dokument);
        daten.aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, jonas);
        daten.aendere("""
                insert into formular (dokument_id, sha256, gesperrt, unvollstaendig, text, zugeordnet, zugeordnet_am)
                values (?, sha256('x'), false, false, '', true, now())
                """, dokument);
        daten.aendere("""
                insert into formularfeld (dokument_id, nr, seite, art, beschriftung, angabe)
                values (?, 1, 1, 'text', 'IBAN', 'iban'), (?, 2, 1, 'text', 'Anschrift', 'anschrift')
                """, dokument, dokument);
        return dokument;
    }

    private void angabe(String iban, String ab, String bis) {
        daten.aendere("""
                insert into stammdatum (person_id, art, wert, vergleichswert, herkunft, gueltig_ab, gueltig_bis)
                values (?, 'iban', ?, replace(?, ' ', ''), 'eingabe', (%s)::date, (%s)::date)
                """.formatted(ab, bis), jonas, iban, iban);
    }

    private void eintrag(String wert) {
        daten.aendere(
                "insert into formulareintrag (dokument_id, person_id, sha256, nr, wert) values (?, ?, sha256('x'), 1, ?)",
                antrag,
                jonas,
                wert);
    }

    private List<String> eintraege() {
        return Zugriff.alsPerson(
                jonas,
                () -> jdbc.sql("select wert from formulareintrag")
                        .query(String.class)
                        .list());
    }

    private <A> void fuehreAus(Plan<A> plan, boolean hin) {
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> {
                if (hin) {
                    plan.art().fuehreAus(jonas, plan.angaben());
                } else {
                    plan.art().nimmZurueck(jonas, plan.angaben());
                }
            });
            return true;
        });
    }

    private String antwort(String auftrag) {
        Ergebnis ergebnis = frage(auftrag);
        assertThat(ergebnis.plan()).isNull();
        return Deutsch.von(ergebnis.text());
    }

    private @Nullable Ergebnis frage(String frage) {
        return Zugriff.alsPerson(jonas, () -> katalog.nimmAn(jonas, frage, null, List.of()));
    }
}
