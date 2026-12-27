package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Rolle;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Kategorien;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
import io.github.damaurer.wuehlmaus.dokumente.Papierregeln;
import io.github.damaurer.wuehlmaus.dokumente.Papierregeln.Papierwunsch;
import io.github.damaurer.wuehlmaus.dokumente.Papierregeln.Regelbesitz;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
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
class AbheftenImChatTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private Papieroriginale originale;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private Papierregeln regeln;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Kategorien kategorien;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private JdbcClient jdbc;

    private Testdokumente daten;
    private UUID erika;
    private UUID ort;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        ort = daten.ort("Haus " + UUID.randomUUID(), "Ordner Bank");
        entferneRegeln();
        Zugriff.alsPerson(erika, () -> {
            regeln.legeAn(erika, new Papierwunsch(ort, "Bank", Regelbesitz.PERSON, erika, null), false);
            return true;
        });
    }

    /** Ohne Verantwortliche sehen alle auch, was andere Tests abzuheften haben. */
    @AfterEach
    void entferneRegeln() {
        Zugriff.alsDienst(() -> jdbc.sql("delete from papierregel").update());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Ich habe die drei Briefe abgeheftet",
                "Ich habe alle drei abgeheftet.",
                "Ich hab jetzt alles abgeheftet",
                "habe alles abgeheftet!",
                "Ich habe sie alle eingeheftet",
                "Alle 3 Dokumente sind jetzt abgeheftet",
                "Die Briefe sind abgeheftet"
            })
    void mehrereAufEinmalErstNachDerKarte(String nachricht) {
        List<UUID> briefe = List.of(brief("A"), brief("B"), brief("C"));
        Ergebnis ergebnis = nimmAn(nachricht);
        assertThat(ergebnis.plan().dokumente()).containsExactlyInAnyOrderElementsOf(briefe);
        var zeile = ergebnis.plan().vorschau().aenderungen().getFirst();
        assertThat(Deutsch.von(zeile.vorher())).contains("Haus ");
        assertThat(Deutsch.von(zeile.nachher())).startsWith("liegt in Haus ").endsWith(" › Ordner Bank");
        assertThat(briefe).allMatch(brief -> zustand(brief) == Originalzustand.VORGESCHLAGEN);

        fuehreAus(ergebnis.plan(), true);
        assertThat(briefe).allMatch(brief -> zustand(brief) == Originalzustand.BESTAETIGT);
        assertThat(Deutsch.von(nimmAn(nachricht).text())).isEqualTo("Gerade ist nichts abzuheften.");
        fuehreAus(ergebnis.plan(), false);
        assertThat(briefe).allMatch(brief -> zustand(brief) == Originalzustand.VORGESCHLAGEN);
    }

    @Test
    void stimmtDieZahlNichtFragtSieNach() {
        brief("A");
        brief("B");
        for (String nachricht :
                List.of("Ich habe die drei Briefe abgeheftet", "Ich habe beide Kontoauszüge abgeheftet")) {
            Ergebnis ergebnis = nimmAn(nachricht);
            assertThat(ergebnis.plan()).isNull();
            assertThat(Deutsch.von(ergebnis.text())).startsWith("Abzuheften sind 2 Dokumente.");
        }
    }

    @Test
    void zuerstZaehltWasGeradeGezeigtWar() {
        UUID eines = brief("A");
        UUID zweites = brief("B");
        brief("C");
        for (String nachricht : List.of("Ich habe beide abgeheftet", "Ich habe sie abgeheftet")) {
            Ergebnis ergebnis = Zugriff.alsPerson(
                    erika, () -> katalog.nimmAn(erika, nachricht, antwortMit(eines, zweites), List.of()));
            assertThat(ergebnis.plan().dokumente()).as(nachricht).containsExactlyInAnyOrder(eines, zweites);
        }
    }

    @Test
    void einzelneMitNummerOderTitel() {
        UUID vertrag = brief("Mietvertrag");
        brief("Kontoauszug");
        assertThat(nimmAn("Ich habe den Mietvertrag abgeheftet").plan().dokumente())
                .containsExactly(vertrag);
        String nummer = "Dokument " + daten.nummer(vertrag);
        Plan<?> plan = nimmAn(nummer + " ist geschreddert").plan();
        assertThat(Deutsch.von(plan.vorschau().aenderungen().getFirst().nachher()))
                .isEqualTo("Vernichtet");

        fuehreAus(nimmAn("Ich habe " + nummer + " abgeheftet").plan(), true);
        Ergebnis nochmal = nimmAn("Ich habe " + nummer + " abgeheftet");
        assertThat(nochmal.plan()).isNull();
        assertThat(Deutsch.von(nochmal.text())).startsWith("Das Original von „Mietvertrag“ liegt hier:");
        // Inzwischen hat jemand etwas anderes gesagt.
        assertThatThrownBy(() -> fuehreAus(plan, true)).isInstanceOf(Abgelehnt.class);

        UUID ohneOrt = brief("Zeugnis");
        originale.gibAn(erika, ohneOrt, Originalzustand.NUR_DIGITAL, null);
        assertThat(Deutsch.von(nimmAn("Ich habe das Zeugnis abgeheftet").text()))
                .startsWith("Ich weiß nicht, wohin das Original von „Zeugnis“ gehört.");
    }

    @Test
    void zuVieleFuerEineKarteGehenUeberDieListe() {
        for (int i = 0; i < 21; i++) {
            brief("Brief " + i);
        }
        Ergebnis ergebnis = nimmAn("Ich habe alles abgeheftet");
        assertThat(ergebnis.plan()).isNull();
        assertThat(Deutsch.von(ergebnis.text())).startsWith("Das sind 21 Dokumente");
        Ergebnis liste = nimmAn("Was muss ich noch abheften?");
        assertThat(Deutsch.von(liste.text())).startsWith("21 Dokumente sind noch abzuheften. Hier sind 5 davon");
        assertThat(liste.gezeigt()).hasSize(5);
    }

    @Test
    void sagtWasNochAbzuheftenIst() {
        assertThat(Deutsch.von(nimmAn("Was ist noch abzuheften?").text())).isEqualTo("Gerade ist nichts abzuheften.");
        UUID brief = brief("Kontoauszug");
        Ergebnis ergebnis = nimmAn("Welche Briefe muss ich noch abheften?");
        assertThat(Deutsch.von(ergebnis.text()))
                .startsWith("Ein Dokument ist noch abzuheften.")
                .contains("Dokument " + daten.nummer(brief) + ": „Kontoauszug“ gehört in Haus ", " › Ordner Bank");
        assertThat(ergebnis.sprung()).isEqualTo(Sprungziel.ABHEFTEN);
    }

    @Test
    void unterscheidetLiegtInUndSollLiegenIn() {
        UUID brief = brief("Kontoauszug");
        String frage = "Wo liegt Dokument " + daten.nummer(brief) + "?";
        assertThat(Deutsch.von(nimmAn(frage).text()))
                .contains("soll in ", " › Ordner Bank liegen", "nur ein Vorschlag", "noch nicht bestätigt");
        daten(brief, "update zuordnung set zustand = 'automatisch', entschieden_am = now() where dokument_id = ?");
        assertThat(Deutsch.von(nimmAn(frage).text()))
                .contains("soll in ", " › Ordner Bank liegen", "noch nicht bestätigt")
                .doesNotContain("liegt hier", "Vorschlag");
        fuehreAus(nimmAn("Ich habe alles abgeheftet").plan(), true);
        assertThat(Deutsch.von(nimmAn(frage).text()))
                .contains("liegt hier: Haus ")
                .doesNotContain("nicht bestätigt");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Habe ich den Mietvertrag abgeheftet?",
                "Ist der Mietvertrag abgeheftet?",
                "Ich habe die Prüfung abgelegt",
                "Wann habe ich die Unterlagen vernichtet?",
                "Was habe ich 2024 abgeheftet?"
            })
    void anderesIstKeinAuftrag(String nachricht) {
        brief("Mietvertrag");
        Ergebnis ergebnis = nimmAn(nachricht);
        assertThat(ergebnis == null ? null : ergebnis.plan()).isNull();
    }

    private UUID brief(String titel) {
        UUID dokument = daten.dokument(null, erika);
        daten(
                dokument,
                "insert into seite (dokument_id, nr, text, gewinnung, guete) values (?, 1, '', 'texterkennung', 90)");
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> zuordnungen.ordneZu(
                    dokument,
                    new Zuordnungen.Vorschlag(
                            "Brief",
                            null,
                            LocalDate.of(2025, 8, 3),
                            null,
                            titel,
                            new Zuordnungen.Ziel(erika, kategorien.finde("Bank").orElseThrow()),
                            List.of(),
                            false,
                            false,
                            List.of())));
            return true;
        });
        return dokument;
    }

    private void daten(UUID dokument, String befehl) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).param(dokument).update());
    }

    private Originalzustand zustand(UUID dokument) {
        return dokument(dokument).original().zustand();
    }

    private Dokument dokument(UUID dokument) {
        return Zugriff.alsPerson(erika, () -> dokumente.finde(erika, daten.nummer(dokument)));
    }

    private Nachricht antwortMit(UUID... gezeigt) {
        List<Karte> karten = Arrays.stream(gezeigt)
                .map(dokument -> new Karte(1, dokument(dokument), 1, false))
                .toList();
        return new Nachricht(
                UUID.randomUUID(),
                Rolle.WUEHLMAUS,
                "",
                null,
                Zustand.FERTIG,
                null,
                Instant.now(),
                karten,
                null,
                List.of(),
                null,
                true,
                null,
                null,
                null,
                List.of(),
                List.of(),
                false);
    }

    private @Nullable Ergebnis nimmAn(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    /** So, wie es die Bestätigungskarten tun. */
    private <A> void fuehreAus(Plan<A> plan, boolean hin) {
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> {
                if (hin) {
                    plan.art().fuehreAus(erika, plan.angaben());
                } else {
                    plan.art().nimmZurueck(erika, plan.angaben());
                }
            });
            return true;
        });
    }
}
