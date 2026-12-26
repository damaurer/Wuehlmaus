package io.github.damaurer.wuehlmaus.erwartungen;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.jayway.jsonpath.JsonPath;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle.Meldung;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class ErwartungenTest {

    @Autowired
    private MockMvcTester mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock uhr;

    @Autowired
    private FehlendeDokumente fehlende;

    @Autowired
    private NeueErwartungen neue;

    private final List<UUID> angelegt = new ArrayList<>();
    private Testdokumente daten;
    private String bank;
    private LocalDate heute;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        heute = LocalDate.now(uhr);
        bank = "Bank " + UUID.randomUUID();
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
    }

    /** Sonst stehen sie in den Listen und Meldungen anderer Tests. */
    @AfterEach
    void raeumeAuf() {
        aendere("delete from erwartung");
        aendere("update dokument set absender_id = null where id = any (?)", (Object) angelegt.toArray(UUID[]::new));
    }

    @Test
    void schlaegtVorErinnertUndEndetWennNichtsMehrKommt() {
        // Vor 5, 4, 2 und 1 Monaten: Es fehlt genau einer.
        List<UUID> auszuege = auszuege(erika, 6, 5, 4, 2, 1);
        LocalDate luecke = tag(3);
        Object liste = lies(erika);
        assertThat(JsonPath.<List<String>>read(liste, "$[*].zustand")).containsExactly("VORSCHLAG");
        assertThat(JsonPath.<String>read(liste, "$[0].rhythmus")).isEqualTo("MONAT");
        assertThat(JsonPath.<Integer>read(liste, "$[0].dokumente")).isEqualTo(5);
        assertThat(JsonPath.<Integer>read(liste, "$[0].dokument.nummer")).isEqualTo(nummer(auszuege.getLast()));
        String tag = JsonPath.read(liste, "$[0].fehlt[0]");
        assertThat(LocalDate.parse(tag)).isBetween(luecke.minusDays(3), luecke.plusDays(3));
        assertThat(JsonPath.<List<String>>read(liste, "$[0].fehlt")).hasSize(1);
        // Solange es ein Vorschlag ist, meldet die App noch nichts Fehlendes.
        assertThat(melde(fehlende, Instant.EPOCH)).isEmpty();
        assertThat(melde(neue, Instant.EPOCH)).isPresent();
        assertThat(melde(neue, uhr.instant().plusSeconds(1))).isEmpty();

        // Die Nummer jedes Dokuments der Reihe geht.
        assertThat(erinnere(auszuege.getFirst(), true)).isEqualTo(204);
        assertThat(JsonPath.<List<String>>read(lies(erika), "$[*].zustand")).containsExactly("ERWARTET");
        assertThat(melde(neue, Instant.EPOCH)).isEmpty();
        assertThat(melde(fehlende, Instant.EPOCH))
                .hasValueSatisfying(
                        meldung -> assertThat(meldung.text().werte()).containsEntry("anzahl", 1L));
        assertThat(melde(fehlende, uhr.instant())).isEmpty();

        assertThat(entfallen(auszuege.getFirst(), tag, true)).isEqualTo(204);
        liste = lies(erika);
        assertThat(JsonPath.<List<String>>read(liste, "$[0].fehlt")).isEmpty();
        assertThat(JsonPath.<List<String>>read(liste, "$[0].entfallen")).containsExactly(tag);
        assertThat(entfallen(auszuege.getFirst(), heute.toString(), true)).isEqualTo(409);
        assertThat(entfallen(auszuege.getFirst(), tag, false)).isEqualTo(204);
        assertThat(JsonPath.<List<String>>read(lies(erika), "$[0].fehlt")).containsExactly(tag);

        // Trifft es doch noch ein, fehlt nichts mehr.
        auszug(erika, luecke);
        assertThat(JsonPath.<List<String>>read(lies(erika), "$[0].fehlt")).isEmpty();
        assertThat(JsonPath.<List<Integer>>read(
                        json(text(erika, "/api/ueberblick")), "$.bereiche[?(@.art == 'REGELMAESSIG')].anzahl"))
                .containsExactly(1);

        assertThat(erinnere(auszuege.getLast(), false)).isEqualTo(204);
        liste = lies(erika);
        assertThat(JsonPath.<List<String>>read(liste, "$[*].zustand")).containsExactly("AUS");
        assertThat(JsonPath.<Map<String, Object>>read(liste, "$[0]")).doesNotContainKey("naechstes");
        assertThat(JsonPath.<List<Integer>>read(
                        json(text(erika, "/api/ueberblick")), "$.bereiche[?(@.art == 'REGELMAESSIG')].anzahl"))
                .isEmpty();
    }

    @Test
    void dieErwartungBleibtAuchWennLangeNichtsMehrKommt() {
        List<UUID> auszuege = auszuege(erika, 13, 12, 11, 10, 9);
        assertThat(JsonPath.<List<Object>>read(lies(erika), "$")).isEmpty();
        assertThat(erinnere(auszuege.getFirst(), true)).isEqualTo(404);

        aendere(
                "insert into erwartung (dokument_id, wunsch, rhythmus) values (?, 'erinnern', 'monat')",
                auszuege.getFirst());
        assertThat(JsonPath.<List<String>>read(lies(erika), "$[0].fehlt")).hasSizeBetween(7, 8);
    }

    @Test
    void zweiKontenBeiDerselbenBankSindZweiReihen() {
        List<UUID> giro = auszuege(erika, 5, 4, 3, 2, 1);
        List<UUID> sparen = auszuege(erika, 5, 4, 2, 1);
        giro.forEach(dokument -> iban(dokument, "DE02120300000000202051"));
        sparen.forEach(dokument -> iban(dokument, "DE89370400440532013000"));
        // Von Max gibt es bei derselben Bank auch einen, und einer gehört noch niemandem.
        auszuege(max, 4, 3, 2, 1);

        Object liste = lies(erika);
        assertThat(JsonPath.<List<String>>read(liste, "$[*].nummer")).containsExactlyInAnyOrder("2051", "3000");
        assertThat(JsonPath.<List<List<String>>>read(liste, "$[?(@.nummer == '2051')].fehlt"))
                .containsExactly(List.of());
        assertThat(JsonPath.<List<String>>read(liste, "$[?(@.nummer == '3000')].fehlt[*]"))
                .hasSize(1);

        // Kommt zur fehlenden Zeit einer, auf dem sich die Nummer nicht lesen ließ, könnte er es sein.
        auszug(erika, tag(3).plusDays(1));
        assertThat(JsonPath.<List<String>>read(lies(erika), "$[*].fehlt[*]")).isEmpty();
    }

    @Test
    void eineNeueNummerSetztDieReiheFort() {
        List<UUID> auszuege = auszuege(erika, 6, 5, 4, 3, 2, 1);
        auszuege.subList(0, 3).forEach(dokument -> iban(dokument, "DE02120300000000202051"));
        auszuege.subList(3, 6).forEach(dokument -> iban(dokument, "DE89370400440532013000"));

        Object liste = lies(erika);
        assertThat(JsonPath.<List<Integer>>read(liste, "$[*].dokumente")).containsExactly(6);
        assertThat(JsonPath.<Map<String, Object>>read(liste, "$[0]")).doesNotContainKey("nummer");
    }

    @Test
    void jedeRechnetNurMitDemWasSieSieht() {
        List<UUID> auszuege = auszuege(null, 5, 4, 3, 2, 1);
        assertThat(erinnere(auszuege.getFirst(), true)).isEqualTo(204);
        assertThat(JsonPath.<List<String>>read(lies(max), "$[*].zustand")).containsExactly("ERWARTET");

        daten.beschraenkeDokument(auszuege.getFirst(), erika);
        // Die Entscheidung hängt am neuesten Dokument, das sieht Max noch.
        assertThat(JsonPath.<List<Integer>>read(lies(max), "$[*].dokumente")).containsExactly(4);
        daten.beschraenkeDokument(auszuege.getLast(), erika);
        assertThat(JsonPath.<List<Object>>read(lies(max), "$")).isEmpty();
        assertThat(JsonPath.<List<String>>read(lies(erika), "$[*].zustand")).containsExactly("ERWARTET");
    }

    @Test
    void eRechnungenZaehlenAuchBevorSieEingeordnetSind() {
        for (int monate : new int[] {4, 3, 2, 1}) {
            UUID dokument = daten.dokument(null, erika);
            angelegt.add(dokument);
            aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'struktur')", dokument);
            aendere("""
                    insert into erechnung (dokument_id, seite, format, gutschrift, angaben)
                    values (?, 1, 'x', false, jsonb_build_array(
                      jsonb_build_object('feld', 'AUSSTELLER', 'wert', ?::text, 'vergleichswert', 'X'),
                      jsonb_build_object('feld', 'RECHNUNGSDATUM', 'wert', 'x', 'vergleichswert', ?::text)))
                    """, dokument, bank + " GmbH", tag(monate).toString());
        }
        Object liste = lies(erika);
        assertThat(JsonPath.<List<String>>read(liste, "$[*].art")).containsExactly("Rechnung");
        assertThat(JsonPath.<String>read(liste, "$[0].absender")).isEqualTo(bank + " GmbH");
        aendere("delete from erechnung where dokument_id = any (?)", (Object) angelegt.toArray(UUID[]::new));
    }

    @Test
    void entscheidungenLassenSichZuruecknehmen() {
        List<UUID> auszuege = auszuege(erika, 5, 4, 3, 2, 1);
        assertThat(erinnere(auszuege.getLast(), true)).isEqualTo(204);
        assertThat(erinnere(auszuege.getLast(), false)).isEqualTo(204);
        for (String danach : List.of("ERWARTET", "VORSCHLAG")) {
            int nummer = nummer(auszuege.getLast());
            List<String> eintrag = JsonPath.read(
                    json(text(erika, "/api/verlauf?dokument=" + nummer)),
                    "$.eintraege[?(@.ruecknahme == 'MOEGLICH')].id");
            assertThat(sende(
                            HttpMethod.POST,
                            "/api/dokumente/" + nummer + "/verlauf/" + eintrag.getLast() + "/ruecknahme",
                            "{}"))
                    .isEqualTo(204);
            assertThat(JsonPath.<List<String>>read(lies(erika), "$[*].zustand")).containsExactly(danach);
        }
    }

    /** Beim Öffnen der App rechnet sie alles neu. Das darf auch bei einem großen Bestand niemand merken. */
    private Optional<Meldung> melde(Neuigkeitenquelle quelle, Instant seit) {
        return Zugriff.alsPerson(erika, () -> quelle.meldung(erika, seit));
    }

    private LocalDate tag(int vorMonaten) {
        return heute.minusMonths(vorMonaten).plusDays(10);
    }

    /** Der neueste ist gut drei Wochen her, der nächste also noch nicht überfällig. */
    private List<UUID> auszuege(@Nullable UUID besitzer, int... vorMonaten) {
        List<UUID> auszuege = new ArrayList<>();
        for (int monate : vorMonaten) {
            auszuege.add(auszug(besitzer, tag(monate)));
        }
        return auszuege;
    }

    /** @param besitzer {@code null} für ein gemeinsames */
    private UUID auszug(@Nullable UUID besitzer, LocalDate tag) {
        UUID dokument = daten.dokument(daten.ordner(null), null);
        angelegt.add(dokument);
        if (besitzer == null) {
            aendere("update dokument set gemeinsam = true where id = ?", dokument);
        } else {
            aendere("insert into dokument_besitzer (dokument_id, person_id) values (?, ?)", dokument, besitzer);
        }
        aendere("""
                update dokument set dokumenttyp_id = (select id from dokumenttyp where name = 'Kontoauszug'),
                                    absender_id = (select id from absender where name = ?), datum = ?
                 where id = ?
                """, legeAbsenderAn(), tag, dokument);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'x', 'struktur')", dokument);
        return dokument;
    }

    private String legeAbsenderAn() {
        aendere("insert into absender (name) values (?) on conflict do nothing", bank);
        return bank;
    }

    private void iban(UUID dokument, String iban) {
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung, fremd)
                values (?, 1, 0, 1, 'iban', 'x', ?, 'pruefziffer', false)
                """, dokument, iban);
    }

    private int erinnere(UUID dokument, boolean erinnern) {
        return sende(HttpMethod.PUT, "/api/erwartungen/" + nummer(dokument), "{\"erinnern\": " + erinnern + "}");
    }

    private int entfallen(UUID dokument, String tag, boolean entfallen) {
        return sende(
                HttpMethod.PUT,
                "/api/erwartungen/" + nummer(dokument) + "/entfallen",
                "{\"tag\": \"" + tag + "\", \"entfallen\": " + entfallen + "}");
    }

    private int sende(HttpMethod methode, String adresse, String inhalt) {
        return mockMvc.method(methode)
                .uri(adresse)
                .contentType(MediaType.APPLICATION_JSON)
                .content(inhalt)
                .with(angemeldet(erika, Rolle.NUTZER))
                .with(csrf())
                .exchange()
                .getResponse()
                .getStatus();
    }

    /** Nur die Reihen dieses Tests. */
    private Object lies(UUID wer) {
        List<Map<String, Object>> alle = JsonPath.read(text(wer, "/api/erwartungen"), "$");
        return alle.stream()
                .filter(eine -> eine.get("absender").toString().startsWith(bank))
                .toList();
    }

    private static Object json(String text) {
        return JsonPath.parse(text).json();
    }

    private String text(UUID wer, String adresse) {
        return new String(
                mockMvc.get()
                        .uri(adresse)
                        .with(angemeldet(wer, Rolle.NUTZER))
                        .exchange()
                        .getResponse()
                        .getContentAsByteArray(),
                StandardCharsets.UTF_8);
    }

    private int nummer(UUID dokument) {
        return Math.toIntExact(daten.nummer(dokument));
    }

    private void aendere(String befehl, @Nullable Object... werte) {
        Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }
}
