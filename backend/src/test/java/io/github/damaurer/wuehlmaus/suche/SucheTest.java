package io.github.damaurer.wuehlmaus.suche;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.modelle.EingebautesModell;
import io.github.damaurer.wuehlmaus.suche.Suche.Filter;
import io.github.damaurer.wuehlmaus.suche.Suche.Fundstelle;
import io.github.damaurer.wuehlmaus.suche.Suche.Marke;
import io.github.damaurer.wuehlmaus.suche.Suche.Stelle;
import io.github.damaurer.wuehlmaus.suche.Suche.Suchergebnis;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Rangfolge, Filter und Rechte der Suche. Der Wächter ist hier zu langsam, um Vektoren selbst zu ergänzen. */
@SpringBootTest(properties = "wuehlmaus.eingebautes-modell.nachsehen=1h")
@Import(Datenbankcontainer.class)
class SucheTest {

    private static final Filter ALLE = Filter.ALLES;
    private static final ModellAttrappe MODELL = starte();

    @DynamicPropertySource
    static void adresse(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.eingebautes-modell.adresse", MODELL::adresse);
    }

    @AfterAll
    static void beende() {
        MODELL.close();
    }

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private EingebautesModell eingebautesModell;

    @Autowired
    private Abschnitte abschnitte;

    @Autowired
    private Suche suche;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;
    private UUID offen;

    @BeforeEach
    void legeAn() {
        MODELL.laedtNoch = false;
        assertThat(eingebautesModell.pruefe()).isTrue();
        Zugriff.alsDienst(() -> jdbc.sql("delete from dokument").update());
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        max = daten.person("Max");
        offen = daten.ordner(null);
    }

    @Test
    void gleicheBedeutungFindetAuchOhneGemeinsameWoerter() {
        UUID aehnlich = lies(offen, "Kündigung zum Jahresende");
        lies(offen, "Rechnung über Holz");
        // Die Attrappe gibt gleichem Text denselben Vektor. Hier ohne gemeinsame Wörter im Volltext.
        aendere("update abschnitt set text = 'Vertrag endet' where dokument_id = ?", aehnlich);

        Suchergebnis ergebnis = suche(erika, "Kündigung zum Jahresende", ALLE);

        assertThat(ergebnis.nurWortlaut()).isFalse();
        assertThat(ergebnis.treffer().getFirst().dokument().id()).isEqualTo(aehnlich);
    }

    @Test
    void ohneModellSuchtSieNurNachDemWortlaut() {
        UUID eins = lies(offen, "Die Kundennummer steht oben");
        UUID beide = lies(offen, "Kundennummer 0815 der Stadtwerke");
        lies(offen, "Etwas anderes");
        MODELL.laedtNoch = true;

        Suchergebnis ergebnis = suche(erika, "Wie ist die Kundennummer bei den Stadtwerken?", ALLE);

        assertThat(ergebnis.nurWortlaut()).isTrue();
        assertThat(dokumente(ergebnis)).containsExactly(beide, eins);
    }

    @Test
    void ohneVektorIstEinAbschnittTrotzdemZuFinden() {
        for (int i = 0; i < 30; i++) {
            lies(offen, "Etwas anderes " + i);
        }
        UUID neu = lies(offen, "Vertrag 0815-4711");
        aendere("update abschnitt set vektor = null, vektor_modell = null where dokument_id = ?", neu);

        assertThat(dokumente(suche(erika, "0815-4711", ALLE)).getFirst()).isEqualTo(neu);
    }

    @Test
    void vektorenEinesAnderenModellsZaehlenNicht() {
        UUID frueher = lies(offen, "Kündigung");
        aendere("update abschnitt set text = 'Vertrag', vektor_modell = 'frueher' where dokument_id = ?", frueher);

        assertThat(suche(erika, "Kündigung", ALLE).treffer()).isEmpty();
    }

    @Test
    void jedesDokumentErscheintEinmalMitSeinenBestenStellen() {
        UUID dokument = lies(offen, "Garten", "Miete und Kaution", "Miete", "Miete Kaution Nebenkosten", "Hof");

        Suchergebnis ergebnis = suche(erika, "Miete Kaution Nebenkosten", ALLE);

        assertThat(dokumente(ergebnis)).containsExactly(dokument);
        assertThat(ergebnis.treffer().getFirst().stellen()).hasSize(3).first().satisfies(stelle -> {
            assertThat(stelle.seite()).isEqualTo(4);
            assertThat(stelle.text()).isEqualTo("Miete Kaution Nebenkosten");
        });
    }

    @Test
    void markiertWoerterDerFrageInJederBeugung() {
        lies(offen, "Die Verträge 😀 endeten <b>sofort</b>. Vertrag Nr. 0815-4711");

        Stelle stelle = suche(erika, "Wann endet der Vertrag 0815-4711?", ALLE)
                .treffer()
                .getFirst()
                .stellen()
                .getFirst();

        assertThat(markiert(stelle.text(), stelle.marken())).contains("Verträge", "endeten", "Vertrag", "0815");
        assertThat(markiert(stelle.text(), stelle.marken())).doesNotContain("Die", "sofort", "Nr");
    }

    @Test
    void fundstellenZaehlenImTextDerGanzenSeite() {
        UUID dokument = lies(offen, "Garten", "Miete", "Kaution und Nebenkosten zur Miete", "Hof");
        aendere("update seite set text = 'Oben 😀. ' || text where dokument_id = ?", dokument);

        List<Fundstelle> stellen = fundstellen(dokument, "Miete Kaution");

        assertThat(stellen).extracting(Fundstelle::seite).containsExactly(3, 2);
        String seite = "Oben 😀. Kaution und Nebenkosten zur Miete";
        assertThat(seite.substring(
                        stellen.getFirst().anfang(), stellen.getFirst().ende()))
                .isEqualTo("Kaution und Nebenkosten zur Miete");
        assertThat(markiert(seite, stellen.getFirst().marken())).containsExactly("Kaution", "Miete");
    }

    @Test
    void passtNurDieBedeutungBleibtEineStelleOhneMarken() {
        UUID dokument = lies(offen, "Garten", "Kündigung", "Hof");
        aendere("update abschnitt set text = 'Vertrag endet' where dokument_id = ? and seite = 2", dokument);

        assertThat(fundstellen(dokument, "Kündigung")).singleElement().satisfies(stelle -> {
            assertThat(stelle.seite()).isEqualTo(2);
            assertThat(stelle.marken()).isEmpty();
        });
    }

    @Test
    void ohnePassendesWortUndOhneVektorGibtEsKeineStelle() {
        UUID dokument = lies(offen, "Garten");
        aendere("update abschnitt set vektor = null, vektor_modell = null where dokument_id = ?", dokument);

        assertThat(fundstellen(dokument, "Kündigung")).isEmpty();
    }

    private List<Fundstelle> fundstellen(UUID dokument, String frage) {
        return Zugriff.alsPerson(erika, () -> suche.fundstellen(erika, daten.nummer(dokument), frage));
    }

    private static List<String> markiert(String text, List<Marke> marken) {
        return marken.stream()
                .map(marke -> text.substring(marke.anfang(), marke.ende()))
                .toList();
    }

    @Test
    void jederFilterSchraenktBeideSuchenEin() {
        UUID art = neu("insert into dokumenttyp (name) values (gen_random_uuid()::text) returning id");
        UUID absender = neu("insert into absender (name) values (gen_random_uuid()::text) returning id");
        UUID kategorie = neu("insert into kategorie (name) values (gen_random_uuid()::text) returning id");
        UUID passend = lies(offen, "Beitrag");
        lies(offen, "Beitrag");
        aendere("insert into dokument_besitzer values (?, ?)", passend, erika);
        aendere(
                "update dokument set jahr = 2023, dokumenttyp_id = ?, kategorie_id = ?, absender_id = ? where id = ?",
                art,
                kategorie,
                absender,
                passend);

        assertThat(suche(max, "Beitrag", ALLE).treffer()).hasSize(2);
        for (Filter filter : List.of(
                Filter.bei(Set.of(erika)),
                new Filter(Set.of(), Set.of(2023, 1999), Set.of(), Set.of(), Set.of()),
                new Filter(Set.of(), Set.of(), Set.of(art), Set.of(), Set.of()),
                new Filter(Set.of(), Set.of(), Set.of(), Set.of(kategorie), Set.of()),
                new Filter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(absender)),
                new Filter(Set.of(erika, max), Set.of(2023), Set.of(art), Set.of(kategorie), Set.of(absender)))) {
            assertThat(dokumente(suche(max, "Beitrag", filter))).containsExactly(passend);
        }
        assertThat(suche(
                                max,
                                "Beitrag",
                                new Filter(Set.of(erika), Set.of(2024), Set.of(art), Set.of(), Set.of(absender)))
                        .treffer())
                .isEmpty();
    }

    @Test
    void werJahrOderAbsenderNenntBekommtSolcheZuerstUndAndereDanach() {
        UUID absender = neu("insert into absender (name) values ('Ziesel Werke GmbH') returning id");
        UUID kategorie = neu("select id from kategorie where name = 'Energie'");
        UUID alt = lies(offen, "Abschlag");
        aendere(
                "update dokument set jahr = 2021, absender_id = ?, kategorie_id = ? where id = ?",
                absender,
                kategorie,
                alt);
        for (int i = 0; i < 6; i++) {
            lies(offen, "Abschlag");
        }

        // Ohne Angabe stehen neuere vorn.
        assertThat(passende("Abschlag", Set.of())).hasSize(5).doesNotContain(alt);
        assertThat(passende("Abschlag", Set.of(2021))).hasSize(5).startsWith(alt);
        assertThat(passende("Abschlag Zieselwerke Energie", Set.of())).startsWith(alt);
        assertThat(passende("Abschlag von Ziesel", Set.of())).startsWith(alt);
        assertThat(passende("Abschlag GmbH", Set.of())).doesNotContain(alt);
        assertThat(passende("Abschlag", Set.of(1999))).hasSize(5);
    }

    private List<UUID> passende(String frage, Set<Integer> jahre) {
        return Zugriff.alsPerson(erika, () -> suche.passende(erika, frage, Set.of(), jahre, 5)).stream()
                .map(treffer -> treffer.dokument().id())
                .toList();
    }

    @Test
    void gemeinsamesUndSelbstEingeliefertesZaehltZuDenEigenen() {
        UUID gemeinsam = lies(offen, "Beitrag");
        aendere("update dokument set gemeinsam = true where id = ?", gemeinsam);
        UUID eingeliefert = daten.dokument(null, erika);
        schreibe(eingeliefert, "Beitrag");
        lies(offen, "Beitrag");

        assertThat(dokumente(suche(erika, "Beitrag", Filter.bei(Set.of(erika)))))
                .containsExactlyInAnyOrder(gemeinsam, eingeliefert);
    }

    /** Ruft die Funktionen der Datenbank ohne Umweg auf, denn sie umgehen den Zeilenschutz. */
    @Test
    void dieFunktionenLiefernUnbefugtenNichts() {
        UUID beschraenkt = daten.ordner(null);
        daten.beschraenkeOrdner(beschraenkt, erika);
        lies(beschraenkt, "Geheimsache");
        UUID eingang = daten.dokument(null, erika);
        schreibe(eingang, "Geheimsache");
        String vektor = Zugriff.alsDienst(() -> jdbc.sql("select vektor::text from abschnitt where dokument_id = ?")
                .param(eingang)
                .query(String.class)
                .single());
        var abfrage = jdbc.sql("""
                        select (select count(*) from suche_wortlaut('Geheimsache', null, null, null, null, null, 10)),
                               (select count(*) from suche_bedeutung(
                                  cast(? as vector), 'probe-1', null, null, null, null, null, 10))
                        """).param(vektor).query((satz, zeile) -> List.of(satz.getInt(1), satz.getInt(2)));

        assertThat(Zugriff.alsPerson(erika, abfrage::single)).containsExactly(2, 2);
        assertThat(Zugriff.alsPerson(max, abfrage::single)).containsExactly(0, 0);
        // Ohne Angabe, für wen: niemand
        assertThat(abfrage.single()).containsExactly(0, 0);
        assertThat(suche(max, "Geheimsache", ALLE).treffer()).isEmpty();
    }

    @Test
    void sonderzeichenInDerFrageStoerenNicht() {
        UUID dokument = lies(offen, "O'Neill \\ Söhne");

        for (String frage : List.of("O'Neill", "\\ Neill' | & !(", "' or 1=1 -- Neill", "Neill\0", "%Neill:*")) {
            assertThat(dokumente(suche(erika, frage, ALLE))).as(frage).contains(dokument);
        }
        // Nur Füllwörter und Zeichen: Der Wortlaut hat nichts zu suchen.
        assertThat(suche(erika, "?!", ALLE).nurWortlaut()).isFalse();
        assertThat(suche(erika, "und der", ALLE).nurWortlaut()).isFalse();
    }

    @Test
    void leereUndZuLangeFragenLehntSieAb() {
        assertThatThrownBy(() -> suche(erika, "  ", ALLE)).isInstanceOf(Abgelehnt.class);
        assertThatThrownBy(() -> suche(erika, "a".repeat(Suche.ZEICHEN_HOECHSTENS + 1), ALLE))
                .isInstanceOf(Abgelehnt.class);
    }

    private Suchergebnis suche(UUID ich, String frage, Filter filter) {
        return Zugriff.alsPerson(ich, () -> suche.suche(ich, frage, filter));
    }

    private static List<UUID> dokumente(Suchergebnis ergebnis) {
        return ergebnis.treffer().stream()
                .map(treffer -> treffer.dokument().id())
                .toList();
    }

    private UUID lies(UUID ordner, String... seiten) {
        UUID dokument = daten.dokument(ordner, null);
        schreibe(dokument, seiten);
        return dokument;
    }

    private void schreibe(UUID dokument, String... seiten) {
        for (int i = 0; i < seiten.length; i++) {
            aendere(
                    "insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, 'struktur')",
                    dokument,
                    i + 1,
                    seiten[i]);
            UUID abschnitt = neu(
                    "insert into abschnitt (dokument_id, seite, nr, text) values (?, ?, 1, ?) returning id",
                    dokument,
                    i + 1,
                    seiten[i]);
            String text = seiten[i];
            Zugriff.alsDienst(() -> {
                abschnitte.speichere(abschnitt, eingebautesModell.berechne(text));
                return true;
            });
        }
    }

    private void aendere(String befehl, Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }

    private UUID neu(String befehl, Object... werte) {
        return Zugriff.alsDienst(
                () -> jdbc.sql(befehl).params(werte).query(UUID.class).single());
    }

    private static ModellAttrappe starte() {
        try {
            return new ModellAttrappe();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
