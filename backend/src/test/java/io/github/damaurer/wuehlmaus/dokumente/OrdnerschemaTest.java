package io.github.damaurer.wuehlmaus.dokumente;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testlauf;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(Datenbankcontainer.class)
class OrdnerschemaTest {

    @Autowired
    private Ordnerschema schema;

    @Autowired
    private Kategorien kategorien;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    private Testdokumente daten;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
    }

    @Test
    void jedesTestdokumentHatGenauEinenPfad() {
        Map<String, UUID> personen = new HashMap<>();
        Set<String> pfade = new HashSet<>();
        for (Testdokument dokument : Testsatz.dokumente()) {
            String[] erwartet = dokument.ordner().split("/"); // Besitzer, Kategorie, Jahr
            // Vornamen sind in anderen Tests vergeben, deshalb heißen die Ordner hier anders.
            UUID besitzer = erwartet[0].equals(Ordnerschema.GEMEINSAM)
                    ? null
                    : personen.computeIfAbsent(erwartet[0], name -> daten.person(name + " " + UUID.randomUUID()));
            UUID kategorie = kategorie(erwartet[1]);
            // Um welches Jahr es geht, muss im Text stehen. Außerhalb der Steuern darf es nichts ändern.
            boolean steuern = erwartet[1].equals("Steuern");
            int betroffenes = steuern ? Integer.parseInt(erwartet[2]) : 1999;
            if (steuern) {
                assertThat(dokument.text()).contains(erwartet[2]);
            }

            UUID abgelegt = lege(besitzer, kategorie, dokument.datum(), betroffenes);
            String ordner = pfad(abgelegt);
            String[] teile = ordner.split("/");

            assertThat(teile).as(dokument.name()).hasSize(4);
            assertThat(teile[0]).isEqualTo("Archiv");
            assertThat(teile[1]).startsWith(erwartet[0]);
            assertThat(teile[2] + "/" + teile[3]).as(dokument.name()).isEqualTo(erwartet[1] + "/" + erwartet[2]);
            assertThat(pfad(lege(besitzer, kategorie, dokument.datum(), betroffenes)))
                    .isEqualTo(ordner);
            assertThat(pfade.add(ordner + "/"
                            + Namen.datei(
                                    dokument.datum(),
                                    dokument.absender(),
                                    dokument.art() + " " + dokument.name(),
                                    Namen.endung(dokument.dateiname()),
                                    List.of())))
                    .isTrue();
        }
        assertThat(pfade).hasSize(100);
    }

    @Test
    void startsatzIstDerAusDemTestlauf() {
        Map<String, String> startsatz = new HashMap<>();
        Zugriff.alsDienst(() -> jdbc.sql("select name, umfasst from kategorie where vorgegeben")
                        .query((satz, zeile) -> Map.entry(satz.getString("name"), satz.getString("umfasst")))
                        .list())
                .forEach(k -> startsatz.put(k.getKey(), k.getValue()));

        assertThat(startsatz).hasSize(15).isEqualTo(Testlauf.kategorien());
    }

    @Test
    void ohneDatumGibtEsEinenEigenenOrdner() {
        UUID person = daten.person("Ohne " + UUID.randomUUID());

        assertThat(pfad(lege(person, kategorie("Wohnen"), null, 2020))).endsWith("/Wohnen/Ohne Jahr");
        assertThat(pfad(lege(person, kategorie("Steuern"), null, 2020))).endsWith("/Steuern/2020");
        assertThat(pfad(lege(person, kategorie("Steuern"), LocalDate.of(2025, 1, 2), null)))
                .endsWith("/Steuern/2025");
    }

    @Test
    void beschraenktesLiegtGetrenntUndDerOrdnerBleibtDerselbe() {
        UUID person = daten.person("Mia " + UUID.randomUUID());
        UUID dokument = lege(person, kategorie("Gesundheit"), LocalDate.of(2025, 1, 2), null);
        String offen = pfad(dokument);

        daten.beschraenkeDokument(dokument, person);

        assertThat(offen).startsWith("Archiv/");
        assertThat(pfad(dokument)).isEqualTo(offen.replaceFirst("Archiv", "Beschränkt"));
    }

    @Test
    void ordnerEinerPersonBleibenIhre() {
        String name = "Kim " + UUID.randomUUID().toString().substring(0, 8);
        UUID kim = daten.person(name);
        UUID wohnen = kategorie("Wohnen");
        UUID ordner = ordner(kim, wohnen, 2025);
        String vorher = pfad(daten.dokument(ordner, null));

        // Eine zweite Person mit demselben Namen
        UUID andere = daten.person(name.toUpperCase());
        assertThat(pfad(daten.dokument(ordner(andere, wohnen, 2025), null)))
                .isEqualTo("Archiv/" + name.toUpperCase() + " (2)/Wohnen/2025");

        // Wer umbenannt wird, behält den Ordner. Sonst müssten alle Dateien umziehen.
        daten.aendere("update person set name = 'Anders' where id = ?", kim);
        assertThat(ordner(kim, wohnen, 2025)).isEqualTo(ordner);
        assertThat(vorher).isEqualTo("Archiv/" + name + "/Wohnen/2025");

        // Der Name gehört den gemeinsamen Dokumenten, auch wenn es die noch nicht gibt.
        assertThat(pfad(daten.dokument(ordner(daten.person("gemeinsam"), wohnen, 2025), null)))
                .startsWith("Archiv/gemeinsam (2)/");
    }

    @Test
    void gleichzeitigEntstehtEinOrdnerNurEinmal() {
        UUID person = daten.person("Eile " + UUID.randomUUID());
        UUID kategorie = kategorie("Bank");

        List<CompletableFuture<UUID>> versuche = IntStream.range(0, 8)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> ordner(person, kategorie, 2025)))
                .toList();

        assertThat(versuche.stream().map(CompletableFuture::join).distinct()).hasSize(1);
    }

    @Test
    void aehnlicheKategorienFallenAuf() {
        UUID person = daten.person("Erika");
        assertThat(aehnliche(person, "Versicherungen")).first().isEqualTo("Versicherung");
        assertThat(aehnliche(person, "Kfz-Versicherung")).first().isEqualTo("Versicherung");
        assertThat(aehnliche(person, "Autoversicherung")).first().isEqualTo("Versicherung");
        assertThat(aehnliche(person, "Versichrung")).first().isEqualTo("Versicherung");
        assertThat(aehnliche(person, "Wohnungen")).first().isEqualTo("Wohnen");
        assertThat(aehnliche(person, "Steuerberater")).first().isEqualTo("Steuern");
        assertThat(aehnliche(person, "Strom")).containsExactly("Energie");
        assertThat(aehnliche(person, "Miete")).containsExactly("Wohnen");
        assertThat(aehnliche(person, "Haustiere")).isEmpty();
        assertThat(aehnliche(person, "'%_\\")).isEmpty();
    }

    @Test
    void eigeneKategorieVerraetSichNicht() {
        UUID erika = daten.person("Erika");
        UUID max = daten.person("Max");
        String name = "Scheidung" + UUID.randomUUID().toString().replaceAll("[^a-f]", "");
        UUID kategorie = daten.neu("insert into kategorie (name) values (?) returning id", name);
        UUID ordner = ordner(erika, kategorie, 2025);
        UUID dokument = daten.dokument(ordner, null);
        daten.aendere("update dokument set kategorie_id = ? where id = ?", kategorie, dokument);
        daten.beschraenkeDokument(dokument, erika);

        assertThat(aehnliche(erika, name + "en")).contains(name);
        assertThat(aehnliche(max, name + "en")).doesNotContain(name);
        assertThat(Zugriff.alsPerson(erika, () -> kategorien.gibtEs(name.toUpperCase())))
                .isTrue();
        assertThat(Zugriff.alsPerson(max, () -> kategorien.gibtEs(name))).isFalse();
        assertThat(ordnernamen(erika)).contains(name);
        assertThat(ordnernamen(max)).doesNotContain(name);
    }

    private List<String> aehnliche(UUID person, String name) {
        return Zugriff.alsPerson(person, () -> new ArrayList<>(kategorien.aehnliche(name)));
    }

    private List<String> ordnernamen(UUID person) {
        return Zugriff.alsPerson(
                person,
                () -> jdbc.sql("select name from ordner").query(String.class).list());
    }

    private UUID kategorie(String name) {
        return Zugriff.alsDienst(() -> jdbc.sql("select id from kategorie where name = ?")
                .param(name)
                .query(UUID.class)
                .single());
    }

    private UUID ordner(@Nullable UUID besitzer, UUID kategorie, @Nullable Integer jahr) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> schema.ordner(besitzer, kategorie, jahr)));
    }

    private UUID lege(
            @Nullable UUID besitzer, UUID kategorie, @Nullable LocalDate datum, @Nullable Integer betroffenes) {
        Integer jahr = Zugriff.alsDienst(
                () -> schema.jahr(kategorie, datum, betroffenes).orElse(null));
        return daten.dokument(ordner(besitzer, kategorie, jahr), null);
    }

    private String pfad(UUID dokument) {
        return Zugriff.alsDienst(() -> schema.verzeichnis(dokument).wert());
    }
}
