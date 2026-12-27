package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Kategorien;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Von der Nachricht zur Karte und bis zur Wirkung. Dass Karten nur einmal gelten, zeigt AenderungImChatTest. */
@SpringBootTest
@Import(Datenbankcontainer.class)
class BeschraenkenImChatTest {

    @Autowired
    private Funktionskatalog katalog;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Kategorien kategorien;

    @Autowired
    private TransactionTemplate transaktion;

    private Testdokumente daten;
    private String kennung;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        // Je Test eigene Namen, denn „Max“ gäbe es sonst mehrmals.
        kennung = UUID.randomUUID().toString().substring(0, 8);
        erika = daten.person("Erika" + kennung);
        max = daten.person("Max" + kennung);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Nur ich soll Dokument %d sehen",
                "Nur ich darf Dokument %d sehen!",
                "Bitte nur ich soll Dokument %d sehen können",
                "Dokument %d soll nur ich sehen",
                "Beschränke Dokument %d auf mich",
                "Kannst du Dokument %d bitte auf mich beschränken?"
            })
    void erstDieKarteDannNurNochIch(String nachricht) {
        UUID dokument = ordneEin(erika, "Bank", "Vertrag");
        Ergebnis ergebnis = nimmAn(nachricht.formatted(daten.nummer(dokument)));
        assertThat(ergebnis.plan().dokumente()).containsExactly(dokument);
        var zeile = ergebnis.plan().vorschau().aenderungen().getFirst();
        assertThat(Deutsch.von(zeile.vorher())).isEqualTo("Alle");
        assertThat(Deutsch.von(zeile.nachher())).isEqualTo("Erika" + kennung);
        assertThat(sieht(max, dokument)).isTrue();

        fuehreAus(ergebnis.plan(), true);
        assertThat(sieht(max, dokument)).isFalse();
        assertThat(sieht(erika, dokument)).isTrue();
        fuehreAus(ergebnis.plan(), false);
        assertThat(sieht(max, dokument)).isTrue();
    }

    @Test
    void gehaltsabrechnungenSindAlleEigenenLohnabrechnungen() {
        UUID eine = ordneEin(erika, "Arbeit", "Lohnabrechnung");
        UUID andere = ordneEin(erika, "Arbeit", "Lohnabrechnung");
        UUID vertrag = ordneEin(erika, "Arbeit", "Vertrag");
        UUID vonMax = ordneEin(max, "Arbeit", "Lohnabrechnung");
        Ergebnis ergebnis = nimmAn("Nur ich soll die Gehaltsabrechnungen sehen");
        assertThat(ergebnis.plan().dokumente()).containsExactlyInAnyOrder(eine, andere);
        assertThat(Deutsch.von(ergebnis.plan().vorschau().hinweis()))
                .contains("Lohnabrechnung " + eine, "Künftige Dokumente", "Ordner");
        fuehreAus(ergebnis.plan(), true);
        assertThat(sieht(max, eine)).isFalse();
        assertThat(sieht(max, andere)).isFalse();
        assertThat(sieht(max, vertrag)).isTrue();
        assertThat(sieht(max, vonMax)).isTrue();
        assertThat(Deutsch.von(nimmAn("Nur ich soll meine Lohnzettel sehen").text()))
                .contains("schon so");
        assertThat(Deutsch.von(nimmAn("Nur ich soll alle Mahnungen sehen").text()))
                .contains("weiß nicht, was");
    }

    @Test
    void einOrdnerGiltSamtInhaltUndMitNamenOderGruppe() {
        UUID dokument = ordneEin(erika, "Gesundheit", "Brief");
        UUID andere = daten.person("Lina" + kennung);
        UUID gruppe = daten.gruppe(max);
        String gruppenname = Zugriff.alsDienst(() -> jdbc.sql("select name from gruppe where id = ?")
                .param(gruppe)
                .query(String.class)
                .single());
        for (String wer : List.of("Max" + kennung, "die Gruppe " + gruppenname)) {
            Plan<?> plan = nimmAn("Nur " + wer + " und ich dürfen meinen Ordner Gesundheit sehen")
                    .plan();
            assertThat(Deutsch.von(plan.vorschau().titel())).contains("Erika" + kennung + " / Gesundheit");
            fuehreAus(plan, true);
            assertThat(sieht(max, dokument)).isTrue();
            assertThat(sieht(andere, dokument)).isFalse();
            fuehreAus(plan, false);
        }
        Ergebnis mehrdeutig = nimmAn("Nur ich soll den Ordner Raumfahrt sehen");
        assertThat(mehrdeutig.plan()).isNull();
        assertThat(Deutsch.von(mehrdeutig.text())).contains("Welchen Ordner", "Erika" + kennung + " / Gesundheit");
    }

    @Test
    void sehenEsDanachMehrStehtDasAufDerKarte() {
        UUID dokument = ordneEin(erika, "Bank", "Vertrag");
        daten.beschraenkeDokument(dokument, erika);
        Plan<?> plan = nimmAn("Alle dürfen Dokument " + daten.nummer(dokument) + " wieder sehen")
                .plan();
        assertThat(Deutsch.von(plan.vorschau().hinweis())).startsWith("Danach").contains("Max" + kennung);
        fuehreAus(plan, true);
        assertThat(sieht(max, dokument)).isTrue();
    }

    @Test
    void ohneMichOderMitUnbekanntenGehtEsNicht() {
        long nummer = daten.nummer(ordneEin(erika, "Bank", "Vertrag"));
        Ergebnis ohneMich = nimmAn("Nur Max" + kennung + " soll Dokument " + nummer + " sehen");
        assertThat(ohneMich.plan()).isNull();
        assertThat(Deutsch.von(ohneMich.text())).contains("selbst aussperren");
        Ergebnis unbekannt = nimmAn("Nur ich und Rumpelstilzchen dürfen Dokument " + nummer + " sehen");
        assertThat(unbekannt.plan()).isNull();
        assertThat(Deutsch.von(unbekannt.text())).contains("wen du alles meinst", "Max" + kennung);
    }

    @Test
    void verborgenesUndUnbekanntesKlingenGleich() {
        UUID geheim = ordneEin(max, "Auto", "Mahnung");
        daten.beschraenkeDokument(geheim, max);
        for (String nachricht : List.of("Nur ich soll Dokument %d sehen", "Wer kann Dokument %d sehen?")) {
            assertThat(nimmAn(nachricht.formatted(daten.nummer(geheim))))
                    .isEqualTo(nimmAn(nachricht.formatted(999_999_999)));
        }
        assertThat(Deutsch.von(nimmAn("Nur ich soll den Ordner Max" + kennung + " / Auto sehen")
                        .text()))
                .isEqualTo(Deutsch.von(nimmAn("Nur ich soll den Ordner Max" + kennung + " / Rente sehen")
                        .text()))
                .doesNotContain("Max" + kennung + " / Auto");
    }

    @Test
    void sagtWerEsSieht() {
        UUID dokument = ordneEin(erika, "Bank", "Vertrag");
        String frage = "Wer kann Dokument " + daten.nummer(dokument) + " sehen?";
        assertThat(Deutsch.von(nimmAn(frage).text())).startsWith("Alle");
        daten.beschraenkeDokument(dokument, erika);
        assertThat(Deutsch.von(nimmAn(frage).text())).endsWith("nur sichtbar für: Erika" + kennung + ".");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Wer darf die Wohnung sehen?",
                "Darf nur ich den Vertrag sehen?",
                "Können alle meine Dokumente sehen?",
                "Kann ich alle Rechnungen sehen?",
                "Wer sieht nach der Heizung?"
            })
    void fragenBleibenFragen(String nachricht) {
        assertThat(nimmAn(nachricht)).isNull();
    }

    private UUID ordneEin(UUID besitzer, String kategorie, String art) {
        UUID dokument = daten.dokument(null, besitzer);
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> zuordnungen.ordneZu(
                    dokument,
                    new Zuordnungen.Vorschlag(
                            art,
                            "Musterwerke",
                            LocalDate.of(2025, 8, 3),
                            null,
                            art + " " + dokument,
                            new Zuordnungen.Ziel(
                                    besitzer, kategorien.finde(kategorie).orElseThrow()),
                            List.of(),
                            false,
                            false,
                            List.of())));
            return true;
        });
        return dokument;
    }

    private @Nullable Ergebnis nimmAn(String nachricht) {
        return Zugriff.alsPerson(erika, () -> katalog.nimmAn(erika, nachricht, null, List.of()));
    }

    private boolean sieht(UUID person, UUID dokument) {
        return Zugriff.alsPerson(
                person,
                () -> jdbc.sql("select exists (select from dokument where id = ?)")
                        .param(dokument)
                        .query(Boolean.class)
                        .single());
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
