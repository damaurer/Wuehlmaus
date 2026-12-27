package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(Datenbankcontainer.class)
class FristenZeigenTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    private final List<UUID> angelegt = new ArrayList<>();
    private Testdokumente daten;
    private UUID erika;
    private LocalDate heute;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        heute = LocalDate.now(uhr);
    }

    @AfterEach
    void raeumeAuf() {
        aendere("delete from fakt where dokument_id = any (?)", (Object) angelegt.toArray(UUID[]::new));
    }

    @Test
    void fuehrtZumKalenderUndNenntTermine() {
        assertThat(Deutsch.von(frage("Welche Termine habe ich demnächst?").text()))
                .isEqualTo("In deinen Dokumenten habe ich für die nächste Zeit keinen Termin gefunden.");
        UUID einladung = dokument("Einladung", "Antwort bis", heute.plusDays(3));
        aendere(
                "insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)"
                        + " values (?, 1, 0, 1, 'datum', 'Elternabend', ?, ?, 'text')",
                einladung,
                heute.plusDays(5).toString(),
                heute.plusDays(5).toString());

        Ergebnis termine = frage("Welche Termine stehen an?");
        assertThat(Deutsch.von(termine.text())).isEqualTo("""
                        Ein Termin steht in deinen Dokumenten. Das ist der nächste:

                        Dokument %d: „Einladung“, Elternabend: %s""".formatted(daten.nummer(einladung), heute.plusDays(5)));
        assertThat(termine.sprung()).isEqualTo(Sprungziel.KALENDER);

        Ergebnis kalender = frage("Zeig mir den Kalender");
        assertThat(Deutsch.von(kalender.text())).startsWith("2 Fristen und Termine stehen in deinen Dokumenten.");
        assertThat(kalender.sprung()).isEqualTo(Sprungziel.KALENDER);
    }

    @Test
    void nenntDieNaechstenUndFuehrtZumUeberblick() {
        assertThat(Deutsch.von(frage("Was steht an?").text()))
                .isEqualTo("In deinen Dokumenten habe ich für die nächste Zeit keine Frist gefunden.");
        UUID rechnung = dokument("Reifenwechsel", "Zahlbar bis", heute.plusDays(3));
        UUID vertrag = dokument("Internetvertrag", "Kündigung bis", heute.plusDays(9));
        UUID vorbei = dokument("Umfrage", "Antwort bis", heute.minusDays(1));

        Ergebnis alle = frage("Welche Fristen stehen demnächst an?");
        assertThat(Deutsch.von(alle.text())).isEqualTo("""
                        3 Fristen stehen in deinen Dokumenten. Das sind die nächsten 3:

                        Dokument %d: „Umfrage“, Antwort bis: %s (schon vorbei)
                        Dokument %d: „Reifenwechsel“, Zahlbar bis: %s
                        Dokument %d: „Internetvertrag“, Kündigung bis: %s""".formatted(
                        daten.nummer(vorbei),
                        heute.minusDays(1),
                        daten.nummer(rechnung),
                        heute.plusDays(3),
                        daten.nummer(vertrag),
                        heute.plusDays(9)));
        assertThat(alle.gezeigt()).extracting(d -> d.id()).containsExactly(vorbei, rechnung, vertrag);
        assertThat(alle.sprung()).isEqualTo(Sprungziel.UEBERBLICK);

        Ergebnis rechnungen = frage("Welche Rechnungen muss ich noch bezahlen?");
        assertThat(Deutsch.von(rechnungen.text()))
                .startsWith(
                        "Eine Zahlungsfrist steht in deinen Dokumenten. Ob schon bezahlt ist, weiß ich nur, wenn es jemand abhakt.")
                .contains("Reifenwechsel")
                .doesNotContain("Internetvertrag");
        assertThat(rechnungen.sprung()).isEqualTo(Sprungziel.RECHNUNGEN);
    }

    @Test
    void nenntDieEinspruchsfristMitRechenweg() {
        assertThat(Deutsch.von(frage("Wann endet die Einspruchsfrist?").text()))
                .startsWith("Zu deinen Dokumenten habe ich keine laufende Einspruchsfrist gefunden.");
        UUID bescheid = dokument("Steuerbescheid 2025", "Antwort bis", heute.plusDays(90));
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                values (?, 1, 0, 1, 'bescheiddatum', ?, ?, 'text')
                """, bescheid, heute.toString(), heute.toString());

        Ergebnis ergebnis = frage("Bis wann kann ich gegen den Steuerbescheid Einspruch einlegen?");
        assertThat(Deutsch.von(ergebnis.text()))
                .startsWith("Eine Einspruchsfrist habe ich ausgerechnet. Das ist die nächste:")
                .contains("Dokument %d: „Steuerbescheid 2025“, Einspruch bis ".formatted(daten.nummer(bescheid)))
                .contains("Der Bescheid ist vom " + tag(heute) + " und gilt ab " + tag(heute.plusDays(4)))
                .contains("vorsichtig gerechnet")
                .endsWith("Das ist keine Rechtsauskunft.");
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.FRISTEN);
    }

    private static String tag(LocalDate tag) {
        return DateTimeFormatter.ofPattern("dd.MM.yyyy").format(tag);
    }

    private Ergebnis frage(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    private UUID dokument(String titel, String bezeichnung, LocalDate tag) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        angelegt.add(dokument);
        aendere("update dokument set titel = ? where id = ?", titel, dokument);
        aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, erika);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'struktur')", dokument);
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, 1, 0, 1, 'frist', ?, ?, ?, 'text')
                """, dokument, bezeichnung, tag.toString(), tag.toString());
        return dokument;
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
