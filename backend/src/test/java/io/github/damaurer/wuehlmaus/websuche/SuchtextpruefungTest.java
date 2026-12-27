package io.github.damaurer.wuehlmaus.websuche;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.testsatz.Testdokument;
import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Ob Namen, Anschriften und Nummern der gemeinsamen Testdokumente in einem Suchtext auffallen. */
@SpringBootTest
@Import(Datenbankcontainer.class)
class SuchtextpruefungTest {

    private static final Pattern NAME = Pattern.compile("(?:Frau|Herrn?|Dr\\.) (\\p{Lu}\\p{Ll}+(?: \\p{Lu}\\p{Ll}+)?)"
            + "|((?:Jonas|Mira|Lina) Beispiel)|\\p{Lu}\\. (Lehrmann)|(Lore Lindenhof|Gerd Grünspan)");
    private static final Pattern ANSCHRIFT = Pattern.compile("(\\p{Lu}\\p{L}+ \\d{1,3}), (\\d{5} \\p{Lu}\\p{L}+)");

    /** Hinter allem, was „…nummer“ oder „…zeichen“ heißt. Einzelne Buchstaben davor verraten nichts. */
    private static final Pattern NUMMER = Pattern.compile(
            "\\p{L}*(?:nummer|zeichen):? +(?:\\p{Lu}{1,3} )?((?=[^\\n]*\\d)[\\p{Lu}\\d]+(?:[./-][\\p{Lu}\\d]+| [\\p{Lu}\\d]*\\d[\\p{Lu}\\d]*)*)");

    private static final Pattern IBAN = Pattern.compile("\\b(DE\\d{2}(?: \\d{4}){4} \\d{2})\\b");
    private static final Pattern TELEFON = Pattern.compile("Telefon (0[\\d ]{6,20}\\d)");

    @Autowired
    private Suchtextpruefung pruefung;

    @Autowired
    private JdbcClient jdbc;

    private Testdokumente daten;
    private UUID mira;

    @BeforeEach
    void legeAn() {
        Zugriff.alsDienst(() -> jdbc.sql("delete from dokument").update());
        daten = new Testdokumente(jdbc);
        mira = daten.person("Mira Beispiel");
        daten.person("Jonas Beispiel");
    }

    @Test
    void namenAnschriftenUndNummernAusDemTestbestandFallenAuf() {
        leseTestbestand();

        Set<String> uebersehen = new TreeSet<>();
        int geprueft = 0;
        for (Pattern muster : List.of(NAME, ANSCHRIFT, NUMMER, IBAN, TELEFON)) {
            Set<String> werte = new TreeSet<>();
            for (Testdokument dokument : Testsatz.dokumente()) {
                Matcher treffer = muster.matcher(dokument.text());
                while (treffer.find()) {
                    for (int gruppe = 1; gruppe <= treffer.groupCount(); gruppe++) {
                        if (treffer.group(gruppe) != null) {
                            werte.add(treffer.group(gruppe));
                        }
                    }
                }
            }
            assertThat(werte).as(muster.pattern()).hasSizeGreaterThan(3);
            for (String wert : werte) {
                geprueft++;
                String frage = "erfahrungen mit " + wert + " vergleich";
                if (!String.join(" ", auffaellig(frage)).contains(wert)) {
                    uebersehen.add(wert + " → " + auffaellig(frage));
                }
            }
        }
        assertThat(uebersehen).isEmpty();
        assertThat(geprueft).isGreaterThan(100);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Kündigungsfrist für Mietwohnungen",
                "Pendlerpauschale 2026",
                "Steuererklärung 2025/2026 Abgabefrist",
                "Rechnung Strom",
                "Was kostet eine Wärmepumpe mit 10 kW",
                "Elterngeld Höchstbetrag 1.800,00 €",
                "Freibetrag 12.096 Euro",
                "Gebrauchtwagen unter 100 000 km",
                "Öffnungszeiten Wertstoffhof",
                "Garantie und Gewährleistung Unterschied",
                "§ 35a EStG Handwerker",
                "Bescheid Einspruch Muster",
                "Zählerstand melden",
                "Herr der Ringe 3",
                "Inflation im Januar 2025"
            })
    void allgemeineFragenFallenNichtAuf(String text) {
        leseTestbestand();

        assertThat(auffaellig(text)).isEmpty();
    }

    @Test
    void gespeichertesFaelltInJederSchreibweiseAuf() {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        fakt(dokument, "nummer", "KD 118", "KD118");
        fakt(dokument, "betrag", "1.234,50 €", "1234.50");
        fakt(dokument, "geburtsdatum", "3.4.1985", "1985-04-03");
        daten.aendere("""
                insert into stammdatum (person_id, art, wert, vergleichswert, herkunft)
                values (?, 'anschrift', 'Mühlbachl 5, 00815 Musterhausen', 'MÜHLBACHL500815MUSTERHAUSEN', 'eingabe')
                """, mira);

        assertThat(auffaellig("was ist kd-118 wert")).containsExactly("kd-118");
        assertThat(auffaellig("Nachzahlung 1234,50 Euro zu hoch")).containsExactly("1234,50 Euro");
        assertThat(auffaellig("geboren 3. April 1985 Rente")).containsExactly("3. April 1985");
        assertThat(auffaellig("Müllabfuhr mühlbachl")).containsExactly("mühlbachl");
        assertThat(auffaellig("Mühlbachler Käse")).isEmpty();
    }

    @Test
    void namenFallenAuchKleingeschriebenUndImGenitivAuf() {
        lies(daten.ordner(null), "Sehr geehrte Frau Lindwurm,\nIhr Arzt Dr. Kraut");

        assertThat(auffaellig("miras schule")).containsExactly("miras");
        assertThat(auffaellig("Praxis Lindwurms Bewertung")).containsExactly("Lindwurms");
        assertThat(auffaellig("praxis dr. kraut")).containsExactly("kraut");
        assertThat(auffaellig("jonas beispiel")).containsExactly("jonas beispiel");
        assertThat(auffaellig("schreib an a.b@verein.example")).containsExactly("a.b@verein.example");
    }

    @Test
    void wasInBeschraenktenDokumentenStehtVerraetDerHinweisNicht() {
        UUID geheim = daten.ordner(null);
        UUID jonas = daten.person("Jonas Anders");
        daten.beschraenkeOrdner(geheim, jonas);
        UUID dokument = lies(geheim, "Herr Lindwurm\nAktenzeichen: R2-77");
        fakt(dokument, "nummer", "KD 118", "KD118");
        String text = "Lindwurm R2-77 KD118";

        assertThat(auffaellig(text)).isEmpty();
        assertThat(Zugriff.alsPerson(jonas, () -> pruefung.pruefe(jonas, text))).hasSize(3);
    }

    @Test
    void jederFundSagtWasErIst() {
        assertThat(Zugriff.alsPerson(mira, () -> pruefung.pruefe(mira, "Mira, Ahornweg 7, Tel. 030 23125 450")))
                .extracting(fund -> Deutsch.von(fund.was()))
                .containsExactly("Name", "Anschrift", "Nummer");
    }

    private List<String> auffaellig(String text) {
        return Zugriff.alsPerson(mira, () -> pruefung.pruefe(mira, text)).stream()
                .map(fund -> text.substring(fund.anfang(), fund.ende()))
                .toList();
    }

    private void leseTestbestand() {
        UUID offen = daten.ordner(null);
        for (Testdokument dokument : Testsatz.dokumente()) {
            lies(offen, dokument.seiten().toArray(String[]::new));
        }
    }

    private UUID lies(UUID ordner, String... seiten) {
        UUID dokument = daten.dokument(ordner, null);
        for (int nr = 1; nr <= seiten.length; nr++) {
            daten.aendere(
                    "insert into seite (dokument_id, nr, text, gewinnung) values (?, ?, ?, 'struktur')",
                    dokument,
                    nr,
                    seiten[nr - 1]);
            daten.aendere(
                    "insert into abschnitt (dokument_id, seite, nr, text) values (?, ?, 1, ?)",
                    dokument,
                    nr,
                    seiten[nr - 1]);
        }
        return dokument;
    }

    private void fakt(UUID dokument, String art, String wert, String vergleichswert) {
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'struktur') on conflict do nothing",
                dokument,
                wert);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                values (?, 1, (select count(*) from fakt where dokument_id = ?), 100, ?, ?, ?, 'text')
                """, dokument, dokument, art, wert, vergleichswert);
    }
}
