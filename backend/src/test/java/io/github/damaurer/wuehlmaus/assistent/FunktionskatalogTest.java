package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Auskunft;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.einlesen.Einlesestand.Stand;
import io.github.damaurer.wuehlmaus.testsatz.Testfrage;
import io.github.damaurer.wuehlmaus.testsatz.Testgespraech.Schritt;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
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

/** Eine neue Funktion ist hier von selbst dabei, mit ihren Beispielen. */
@SpringBootTest
@Import(Datenbankcontainer.class)
class FunktionskatalogTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    private Testdokumente daten;
    private UUID erika;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        // Nach Ausgaben gefragt antwortet die App nur, wenn sie eine passende Buchung kennt.
        UUID auszug = dokument("Kontoauszug " + erika, erika);
        aendere(
                "insert into kontoexport (dokument_id, art, konto, kopf, zeilen) values (?, 'camt', '', '', '[]')",
                auszug);
        aendere("""
                insert into buchung (dokument_id, nr, vorgang, konto, tag, betrag, waehrung, name, iban, zweck, referenz)
                values (?, 1, ?, '', '2026-11-20', -85, 'EUR', 'Stadtwerke Musterstadt', '', 'Abschlag', '')
                """, auszug, auszug);
    }

    @Test
    void jedesBeispielMeintGenauSeineFunktion() {
        assertThat(katalog.funktionen()).isNotEmpty();
        for (Chatfunktion funktion : katalog.funktionen()) {
            assertThat(funktion.beispiele())
                    .as(funktion.getClass().getSimpleName())
                    .isNotEmpty();
            for (String beispiel : funktion.beispiele()) {
                assertThat(katalog.funktionen())
                        .as(beispiel)
                        .filteredOn(andere -> nimmAn(new Funktionskatalog(List.of(andere)), beispiel) != null
                                && !istAbsage(nimmAn(new Funktionskatalog(List.of(andere)), beispiel)))
                        .containsExactly(funktion);
            }
        }
    }

    @Test
    void fragenAnDieDokumenteBleibenFragen() {
        Stream.concat(
                        Testsatz.fragen().stream().map(Testfrage::frage),
                        Testsatz.gespraeche().stream()
                                .flatMap(gespraech -> gespraech.fragen().stream())
                                .map(Schritt::frage))
                .forEach(frage -> assertThat(nimmAn(katalog, frage)).as(frage).isNull());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Hallo",
                "Suche bei allen",
                "Zeig mir den Mietvertrag",
                "Zeig mir alle Rechnungen von 2024",
                "Öffne den Vertrag, den es nicht gibt",
                "Schick mir bitte die Steuernummer",
                "Kannst du mir den Mietvertrag schicken?",
                "Teile mir mit, wann der Vertrag endet",
                "Gib mir die Adresse der Hausverwaltung",
                "Wie kann ich den Handyvertrag kündigen?",
                "Kann ich die Kontoauszüge von 2015 löschen?",
                "Ist es erlaubt, die Rechnung zu ändern?",
                "Wo steht, wie ich mein Konto bei der Bank löschen kann?",
                "Wann habe ich das Konto bei der Hamsterbank eröffnet?",
                "Wie lautet das Passwort für den Router?",
                "Was hat sich an meinem Vertrag geändert?",
                "Welche Einstellungen hat die Heizung?",
                "Erstelle eine Übersicht meiner Versicherungen",
                "Wie viele Dokumente habe ich von der Bank?",
                "Zu welcher Gruppe gehört mein Tarif?",
                "Zeig mir die Gruppenversicherung",
                "Welche Dokumente brauche ich für die Steuer?",
                "Schalte das Licht aus",
                "Zeig mir die Quellen",
                "Woher kommen die Kosten?",
                "Antworte auf Englisch: Wann endet der Vertrag?",
                "Antworte kurz: Wie hoch ist die Miete?",
                "Antworte mir, ob der Vertrag noch läuft",
                "Antworte in einem Satz, was die Versicherung kostet",
                "Was hat die Versicherung geantwortet?",
                "Kannst du mir antworten?"
            })
    void imZweifelIstEsEineFrage(String nachricht) {
        assertThat(nimmAn(katalog, nachricht)).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Lösche alle Dokumente",
                "Bitte lösche Dokument 12 endgültig!",
                "Kannst du bitte die alte Rechnung löschen?",
                "Ändere den Absender von Dokument 12",
                "Sperre den Arbeitsvertrag für Max",
                "Lege einen Ordner Urlaub an",
                "Spiele die Sicherung von gestern zurück",
                "Schicke die Rechnung an die Versicherung",
                "Kannst du den Mietvertrag an meine Schwester mailen?",
                "Leite den Brief an Max weiter"
            })
    void wasNochNichtGehtSagtDieAppSelbst(String nachricht) {
        Ergebnis ergebnis = nimmAn(katalog, nachricht);
        assertThat(ergebnis).isNotNull();
        assertThat(Deutsch.von(ergebnis.text())).contains("nichts geändert").contains("Öffne Dokument 12.");
        assertThat(ergebnis.plan()).isNull();
        assertThat(ergebnis.sprung()).isNull();
    }

    @Test
    void passenZweiFunktionenFragtDieAppNachUndTutNichts() {
        Lesen eine = lesen("Zeig mir den Stand");
        Lesen andere = lesen("Zeig mir das Wetter");
        Ergebnis ergebnis = nimmAn(new Funktionskatalog(List.of(eine, andere)), "Zeig etwas");
        assertThat(Deutsch.von(ergebnis.text()))
                .contains("Was davon meinst du?")
                .contains("– Zeig mir den Stand\n– Zeig mir das Wetter");
        assertThat(ergebnis.gezeigt()).isEmpty();
        assertThat(ergebnis.sprung()).isNull();
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            Lege ein Konto für Lina an,       PERSONEN
            Mach Max zum Verwalter,           PERSONEN
            Nimm Max die Verwalterrolle weg,  PERSONEN
            Lege eine Gruppe für die Kinder an, GRUPPEN
            Füge Max zur Gruppe Eltern hinzu, GRUPPEN
            Wo kann ich das LLM einstellen?,  LLM
            Ändere den API-Schlüssel,         LLM
            Öffne die Einrichtung,            EINRICHTUNG
            Was muss noch eingerichtet werden?, EINRICHTUNG
            Mach bitte ein Backup,            SICHERUNG
            Füge eine neue Quelle hinzu,      QUELLEN
            Überwache den Ordner Downloads,   QUELLEN
            Wie kann ich einen Scanner anschließen?, QUELLEN
            """)
    void woNurDerVerwalterEtwasDarfFuehrtDerWegNurIhnHin(String nachricht, Sprungziel ziel) {
        Ergebnis alsNutzerin = nimmAn(katalog, nachricht);
        assertThat(alsNutzerin.sprung()).isNull();
        assertThat(Deutsch.von(alsNutzerin.text())).contains("nur der Verwalter");
        Zugriff.alsDienst(() -> jdbc.sql("update person set rolle = 'verwalter' where id = ?")
                .param(erika)
                .update());
        assertThat(nimmAn(katalog, nachricht).sprung()).isEqualTo(ziel);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Öffne den Postausgang",
                "Wo finde ich die gesendeten E-Mails?",
                "Schreibe eine E-Mail an Max",
                "Schicke den Mietvertrag per E-Mail an Max",
                "Kannst du die Rechnung per E-Mail an die Versicherung schicken?",
                "Welche E-Mails habe ich verschickt?"
            })
    void werEineEmailVerschickenWillKommtZumPostausgang(String nachricht) {
        Ergebnis ergebnis = nimmAn(katalog, nachricht);
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.POSTAUSGANG);
        assertThat(Deutsch.von(ergebnis.text())).contains("Ohne deine Bestätigung verschicke ich nichts.");
    }

    @Test
    void einDokumentErscheintNachNummerUndTitelMitDenRechtenDerPerson() {
        UUID eigenes = dokument("Mietvertrag", erika);
        UUID fremdes = dokument("Lohnzettel", daten.person("Max"));
        UUID geheim = dokument("Mietvertrag geheim", erika);
        daten.beschraenkeDokument(geheim);

        assertThat(gezeigt("Öffne Dokument " + daten.nummer(eigenes))).containsExactly(eigenes);
        assertThat(gezeigt("öffne den mietvertrag")).containsExactly(eigenes);
        assertThat(gezeigt("Zeig mir „Mietvertrag“")).containsExactly(eigenes);
        // Nach der Nummer auch das einer anderen Person, nach dem Titel sucht die App dort nicht von selbst.
        assertThat(gezeigt("Öffne Dokument " + daten.nummer(fremdes))).containsExactly(fremdes);
        assertThat(nimmAn(katalog, "Öffne den Lohnzettel")).isNull();

        assertThat(nimmAn(katalog, "Öffne Dokument " + daten.nummer(geheim)))
                .isEqualTo(nimmAn(katalog, "Öffne Dokument 999999999"))
                .satisfies(ergebnis -> assertThat(Deutsch.von(ergebnis.text())).contains("welches Dokument"));

        UUID zweites = dokument("Mietvertrag", erika);
        Ergebnis mehrere = nimmAn(katalog, "Öffne den Mietvertrag");
        assertThat(Deutsch.von(mehrere.text())).contains("mehrere Dokumente").doesNotContain("geheim");
        assertThat(mehrere.gezeigt()).isEmpty();
        assertThat(mehrere.genannt()).extracting(d -> d.id()).containsExactlyInAnyOrder(eigenes, zweites);
    }

    @Test
    void derStandDesEinlesensStehtImText() {
        assertThat(Deutsch.von(EinlesestandZeigen.text(new Stand(0, 0, 0, 0, 0))))
                .contains("noch kein Dokument");
        assertThat(Deutsch.von(EinlesestandZeigen.text(new Stand(1, 1, 0, 0, 0))))
                .isEqualTo("Das einzige Dokument ist gelesen.");
        assertThat(Deutsch.von(EinlesestandZeigen.text(new Stand(1200, 1200, 0, 0, 0))))
                .isEqualTo("Alle 1.200 Dokumente sind gelesen.");
        assertThat(Deutsch.von(EinlesestandZeigen.text(new Stand(1, 0, 1, 0, 0))))
                .isEqualTo("Es gibt ein Dokument. Eines wartet noch.");
        assertThat(Deutsch.von(EinlesestandZeigen.text(new Stand(1200, 1000, 196, 1, 3))))
                .isEqualTo("Von 1.200 Dokumenten sind 1.000 gelesen. 196 warten noch. Eines ließ sich nicht lesen."
                        + " 3 sind nicht lesbar, haben aber Titel und Kategorie von Hand.");
    }

    @Test
    void auchSehrLangeNachrichtenDauernNichtLange() {
        long anfang = System.nanoTime();
        for (String text : List.of("bitte ", "zeig mir ", "einlesen gelesen ", "ändere mein ", "für von ", "a ")) {
            nimmAn(katalog, text.repeat(4000 / text.length()));
            nimmAn(katalog, "Kannst du " + text.repeat(3900 / text.length()));
        }
        assertThat(System.nanoTime() - anfang).isLessThan(5_000_000_000L);
    }

    private static Lesen lesen(String beispiel) {
        return new Lesen() {
            @Override
            public List<String> beispiele() {
                return List.of(beispiel);
            }

            @Override
            public Auskunft lies(Auftrag auftrag) {
                return new Auskunft(
                        Text.von("allgemein.wortlaut", "text", "Gelesen"),
                        List.of(),
                        List.of(),
                        Sprungziel.EINSTELLUNGEN);
            }
        };
    }

    private static boolean istAbsage(Ergebnis ergebnis) {
        return Deutsch.von(ergebnis.text()).startsWith("Das kann ich im Chat nicht erledigen");
    }

    private List<UUID> gezeigt(String nachricht) {
        return nimmAn(katalog, nachricht).gezeigt().stream().map(d -> d.id()).toList();
    }

    private @Nullable Ergebnis nimmAn(Funktionskatalog katalog, String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }

    private UUID dokument(String titel, UUID besitzer) {
        UUID neu = daten.dokument(daten.ordner(null), null);
        Zugriff.alsDienst(() -> {
            jdbc.sql("insert into dokument_besitzer values (?, ?)")
                    .params(neu, besitzer)
                    .update();
            return jdbc.sql("update dokument set titel = ? where id = ?")
                    .params(titel, neu)
                    .update();
        });
        return neu;
    }
}
