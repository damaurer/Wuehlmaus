package io.github.damaurer.wuehlmaus.assistent;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Aktionen;
import io.github.damaurer.wuehlmaus.aktionen.Aktionen.Aktionskarte;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gespraech;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Zustand;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Sprung;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Kategorien;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Von der Nachricht bis zur ausgeführten Änderung. Ein LLM ist nicht eingestellt und nicht nötig. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class AenderungImChatTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Aktionen aktionen;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private PostgreSQLContainer datenbank;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Kategorien kategorien;

    @Autowired
    private TransactionTemplate transaktion;

    private Testdokumente daten;
    private UUID erika;
    private UUID dokument;
    private long nummer;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        dokument = dokument("Scan 004", erika);
        nummer = daten.nummer(dokument);
    }

    @Test
    void erstNachDerBestaetigungHeisstDasDokumentAndersUndLaesstSichZuruecknehmen() throws Exception {
        Nachricht antwort = schreibe("Benenne Dokument " + nummer + " in „Mietvertrag“ um");
        Aktionskarte karte = antwort.aktion();
        assertThat(antwort.zustand()).isEqualTo(Zustand.FERTIG);
        assertThat(antwort.eigenerText()).isEqualTo(Text.von("chat.vorbereitet"));
        assertThat(antwort.karten())
                .singleElement()
                .satisfies(k -> assertThat(k.dokument().id()).isEqualTo(dokument));
        assertThat(karte.vorschau().aenderungen())
                .containsExactly(new Aenderung(Text.von("dokument.titel"), "Scan 004", "Mietvertrag"));
        assertThat(karte.dokumente()).isOne();
        assertThat(karte.zustand()).isEqualTo(Aktionen.Zustand.OFFEN);
        assertThat(titel()).isEqualTo("Scan 004");

        nimmZurueck(karte, erika, 409);
        fuehreAus(karte, erika, 204);
        assertThat(titel()).isEqualTo("Mietvertrag");
        assertThat(stand(karte)).isEqualTo(Aktionen.Zustand.AUSGEFUEHRT);

        nimmZurueck(karte, erika, 204);
        assertThat(titel()).isEqualTo("Scan 004");
        assertThat(stand(karte)).isEqualTo(Aktionen.Zustand.ZURUECKGENOMMEN);
        assertThat(Deutsch.ausFehler(nimmZurueck(karte, erika, 409))).contains("schon rückgängig gemacht");
        assertThat(Deutsch.ausFehler(fuehreAus(karte, erika, 409))).contains("schon rückgängig gemacht");

        assertThat(protokoll(karte)).containsExactly("aktion_ausgefuehrt", "aktion_zurueckgenommen");
        assertThat(Zugriff.alsPerson(
                        erika,
                        () -> jdbc.sql("select nachher ->> 'titel' from protokoll where dokument_id = ? order by id")
                                .param(dokument)
                                .query(String.class)
                                .list()))
                .containsExactly("Mietvertrag", "Scan 004");
    }

    @Test
    void geloeschtWirdErstNachDerBestaetigungUndDieKarteHoltEsZurueck() throws Exception {
        Nachricht unbekannt = schreibe("Lösche Dokument 999999999");
        assertThat(unbekannt.aktion()).isNull();
        assertThat(Deutsch.von(unbekannt.eigenerText())).startsWith("Ich weiß nicht, welches Dokument du meinst.");

        Gespraech gespraech = beginne("Lösche Dokument " + nummer);
        Aktionskarte karte = gespraech.nachrichten().getLast().aktion();
        assertThat(karte.vorschau().aenderungen())
                .containsExactly(new Aenderung(Text.von("dokument.titel"), "Scan 004", null));
        assertThat(Deutsch.von(karte.vorschau().hinweis())).contains("30 Tage");
        rufe(get("/api/dokumente/" + nummer), erika, 200);

        fuehreAus(karte, erika, 204);
        rufe(get("/api/dokumente/" + nummer), erika, 404);
        assertThat(rufe(get("/api/papierkorb"), erika, 200)).contains("Scan 004");
        // Sonst ließe sich hier nichts mehr zurücknehmen.
        assertThat(lies(gespraech.id()).nachrichten().getLast().aktion().zustand())
                .isEqualTo(Aktionen.Zustand.AUSGEFUEHRT);

        nimmZurueck(karte, erika, 204);
        rufe(get("/api/dokumente/" + nummer), erika, 200);
    }

    @Test
    void fremdesLoeschtAuchDerChatNicht() throws Exception {
        UUID ordner = daten.ordner(null);
        UUID fremd = dokument("Brief von Max", daten.person("Max"));
        Zugriff.alsDienst(() -> jdbc.sql("update dokument set ordner_id = ? where id = ?")
                .params(ordner, fremd)
                .update());
        Nachricht antwort = schreibe("Lösche Dokument " + daten.nummer(fremd));
        assertThat(antwort.aktion()).isNull();
        assertThat(Deutsch.von(antwort.eigenerText())).isEqualTo("Löschen kann ein Dokument nur, wem es gehört.");
    }

    @Test
    void dieDateiKommtErstNachDerBestaetigungZurueck() throws Exception {
        assertThat(Deutsch.von(schreibe("Leg die Datei von Dokument " + nummer + " zurück")
                        .eigenerText()))
                .contains("keinen Umzug");

        Zugriff.alsDienst(() -> jdbc.sql(
                        "insert into ablage (id, art) values (gen_random_uuid(), 'ordner') on conflict do nothing")
                .update());
        Zugriff.alsDienst(() -> jdbc.sql("""
                        with a as (select id from ablage),
                             f as (insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, mime)
                                   select ?, a.id, 'Archiv/neu.pdf', sha256('x'), 1, 'application/pdf' from a
                                   returning id)
                        insert into dateibewegung (datei_id, von_pfad, nach_pfad, sha256, zustand, ausgefuehrt_am)
                        select id, 'Intern/alt.pdf', 'Archiv/neu.pdf', sha256('x'), 'ausgefuehrt', now() from f
                        """).param(dokument).update());
        Aktionskarte karte =
                schreibe("Mach das Verschieben von „Scan 004“ rückgängig").aktion();
        assertThat(karte.vorschau().aenderungen())
                .containsExactly(new Aenderung(Text.von("dokument.ortDerDatei"), "Archiv/neu.pdf", "Intern/alt.pdf"));
        assertThat(rueckwege()).isZero();

        fuehreAus(karte, erika, 204);
        assertThat(rueckwege()).isOne();
        // Verschoben wird im Hintergrund, bis dahin lässt sich das nicht noch einmal umdrehen.
        assertThat(Deutsch.ausFehler(nimmZurueck(karte, erika, 409))).contains("zieht gerade um");
    }

    @Test
    void eineQuelleSchaltetNurDerVerwalterUndErstNachDerBestaetigung() throws Exception {
        String name = "Scanner " + UUID.randomUUID();
        UUID quelle = Zugriff.alsDienst(
                () -> jdbc.sql("insert into quelle (art, name, pfad) values ('ordner', :name, :name) returning id")
                        .param("name", name)
                        .query(UUID.class)
                        .single());
        Nachricht abgelehnt = schreibe("Schalte die Quelle „" + name + "“ ab");
        assertThat(abgelehnt.aktion()).isNull();
        assertThat(Deutsch.von(abgelehnt.eigenerText())).contains("nur der Verwalter");
        assertThat(Deutsch.von(schreibe("Schalte die Quelle Fernschreiber ab").eigenerText()))
                .contains("kenne ich nicht")
                .contains(name);

        setzeRolle("verwalter");
        Aktionskarte karte = schreibe("Schalte " + name + " ab").aktion();
        assertThat(aktiv(quelle)).isTrue();
        fuehreAus(karte, erika, 204);
        assertThat(aktiv(quelle)).isFalse();
        assertThat(Deutsch.von(schreibe("Schalte " + name + " aus").eigenerText()))
                .contains("schon abgeschaltet");
        assertThat(Deutsch.von(schreibe("Welche Quellen gibt es?").eigenerText()))
                .contains("„" + name + "“ ist abgeschaltet.");
        setzeRolle("nutzer");
        nimmZurueck(karte, erika, 404);
        setzeRolle("verwalter");
        nimmZurueck(karte, erika, 204);
        assertThat(aktiv(quelle)).isTrue();
    }

    private void setzeRolle(String rolle) {
        Zugriff.alsDienst(() -> jdbc.sql("update person set rolle = ? where id = ?")
                .params(rolle, erika)
                .update());
    }

    private boolean aktiv(UUID quelle) {
        return Zugriff.alsDienst(() -> jdbc.sql("select aktiv from quelle where id = ?")
                .param(quelle)
                .query(Boolean.class)
                .single());
    }

    private long rueckwege() {
        return Zugriff.alsDienst(() -> jdbc.sql(
                        "select count(*) from dateibewegung where von_pfad = 'Archiv/neu.pdf' and nach_pfad = 'Intern/alt.pdf'")
                .query(Long.class)
                .single());
    }

    @Test
    void eineVeraenderteKarteWirdAbgelehnt() throws Exception {
        Aktionskarte karte = vorbereitet();
        assertThat(Deutsch.ausFehler(bestaetige(karte, "anders", erika, 409))).contains("hat sich geändert");
        bestaetige(karte, null, erika, 409);
        // Selbst wer die Datenbank ändert, bekommt nichts anderes ausgeführt als die Karte zeigte.
        alsBesitzer("update aktion set angaben = jsonb_set(angaben, '{neu}', '\"Anders\"') where id = ?", karte.id());
        fuehreAus(karte, erika, 409);
        assertThat(titel()).isEqualTo("Scan 004");
        assertThat(protokoll(karte)).isEmpty();
    }

    @Test
    void eineAbgelaufeneKarteWirdAbgelehnt() throws Exception {
        Aktionskarte karte = vorbereitet();
        assertThat(Duration.between(Instant.now(), karte.gueltigBis()))
                .isBetween(Duration.ofMinutes(55), Duration.ofMinutes(61));
        alsBesitzer("update aktion set gueltig_bis = now() where id = ?", karte.id());
        assertThat(stand(karte)).isEqualTo(Aktionen.Zustand.ABGELAUFEN);
        // Auch mit dem Prüfwert, der jetzt gilt.
        assertThat(Deutsch.ausFehler(fuehreAus(karte(karte.id()), erika, 409))).contains("abgelaufen");
        lehneAb(karte, erika, 409);
        assertThat(titel()).isEqualTo("Scan 004");
    }

    @Test
    void zuruecknehmenGehtAuchNachDemAblaufen() throws Exception {
        Aktionskarte karte = vorbereitet();
        fuehreAus(karte, erika, 204);
        alsBesitzer("update aktion set gueltig_bis = now() where id = ?", karte.id());
        assertThat(stand(karte)).isEqualTo(Aktionen.Zustand.AUSGEFUEHRT);
        nimmZurueck(karte, erika, 204);
        assertThat(titel()).isEqualTo("Scan 004");
    }

    @Test
    void eineFremdeKarteGibtEsNicht() throws Exception {
        Aktionskarte karte = vorbereitet();
        UUID max = daten.person("Max");
        String wieKeine = fuehreAus(
                new Aktionskarte(UUID.randomUUID(), null, 1, karte.zustand(), karte.gueltigBis(), karte.pruefwert()),
                max,
                404);
        assertThat(ohneAdresse(fuehreAus(karte, max, 404))).isEqualTo(ohneAdresse(wieKeine));
        lehneAb(karte, max, 404);
        fuehreAus(karte, erika, 204);
        nimmZurueck(karte, max, 404);
        assertThat(titel()).isEqualTo("Mietvertrag");
        assertThat(Zugriff.alsPerson(
                        max,
                        () -> jdbc.sql("select count(*) from aktion")
                                .query(Long.class)
                                .single()))
                .isZero();
    }

    @Test
    void eineAbgelehnteKarteLaesstSichNichtMehrAusfuehren() throws Exception {
        Aktionskarte karte = vorbereitet();
        lehneAb(karte, erika, 204);
        assertThat(Deutsch.ausFehler(fuehreAus(karte, erika, 409))).contains("schon verworfen");
        nimmZurueck(karte, erika, 409);
        assertThat(titel()).isEqualTo("Scan 004");
        assertThat(protokoll(karte)).containsExactly("aktion_abgelehnt");
    }

    @Test
    void gleichzeitigesTippenFuehrtDieAktionEinmalAus() throws Exception {
        Aktionskarte karte = vorbereitet();
        int anzahl = 6;
        var los = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(anzahl)) {
            var versuche = IntStream.range(0, anzahl)
                    .mapToObj(i -> threads.submit(() -> {
                        los.await();
                        try {
                            aktionen.fuehreAus(erika, karte.id(), karte.pruefwert());
                            return true;
                        } catch (Abgelehnt e) {
                            return false;
                        }
                    }))
                    .toList();
            los.countDown();
            int erfolge = 0;
            for (var versuch : versuche) {
                erfolge += versuch.get() ? 1 : 0;
            }
            assertThat(erfolge).isOne();
        }
        assertThat(titel()).isEqualTo("Mietvertrag");
        assertThat(protokoll(karte)).containsExactly("aktion_ausgefuehrt");
    }

    @Test
    void werDasDokumentNichtMehrSiehtHatAuchDieKarteNichtMehr() throws Exception {
        Aktionskarte offen = vorbereitet();
        Aktionskarte ausgefuehrt = vorbereitet();
        fuehreAus(ausgefuehrt, erika, 204);

        daten.beschraenkeDokument(dokument);
        fuehreAus(offen, erika, 404);
        nimmZurueck(ausgefuehrt, erika, 404);
        assertThat(titel()).isEqualTo("Mietvertrag");
        List<UUID> gespraeche = Zugriff.alsPerson(
                erika,
                () -> jdbc.sql("select id from gespraech").query(UUID.class).list());
        assertThat(gespraeche).hasSize(2);
        for (UUID gespraech : gespraeche) {
            Nachricht antwort = lies(gespraech).nachrichten().getLast();
            assertThat(antwort.aktion()).isNull();
            assertThat(antwort.karten()).isEmpty();
            assertThat(antwort.text()).isEmpty();
            assertThat(antwort.eigenerText()).isNull();
        }
    }

    @Test
    void hatJemandDenTitelInzwischenGeaendertBleibtErStehen() throws Exception {
        Aktionskarte karte = vorbereitet();
        Aktionskarte andere = vorbereitet("Hausrat");
        fuehreAus(andere, erika, 204);
        assertThat(Deutsch.ausFehler(fuehreAus(karte, erika, 409))).contains("inzwischen geändert");
        assertThat(titel()).isEqualTo("Hausrat");
        // Nichts davon zählt, auch nicht der Zustand der Karte.
        assertThat(stand(karte)).isEqualTo(Aktionen.Zustand.OFFEN);
        assertThat(protokoll(karte)).isEmpty();

        nimmZurueck(andere, erika, 204);
        fuehreAus(karte, erika, 204);
        assertThat(titel()).isEqualTo("Mietvertrag");
    }

    @Test
    void dasDokumentLaesstSichAuchMitTitelOderAusDerVorigenAntwortNennen() throws Exception {
        UUID max = daten.person("Max");
        dokument("Scan 004 von Max", max);
        // Eigene gehen vor, und der genaue Titel vor einem, der ihn nur enthält.
        Gespraech gespraech = beginne("Benenne scan 004 in Mietvertrag um");
        assertThat(gespraech
                        .nachrichten()
                        .getLast()
                        .karten()
                        .getFirst()
                        .dokument()
                        .id())
                .isEqualTo(dokument);
        Nachricht danach = frage(gespraech.id(), "Nenne es bitte in „Miete“ um");
        assertThat(danach.aktion().vorschau().aenderungen())
                .containsExactly(new Aenderung(Text.von("dokument.titel"), "Scan 004", "Miete"));

        Nachricht fremd = schreibe("Benenne „Scan 004 von Max“ in Brief um");
        assertThat(fremd.karten().getFirst().dokument().besitzer()).containsExactly("Max");
    }

    @Test
    void istNichtEindeutigWelchesFragtDieAppNach() throws Exception {
        UUID zweites = dokument("Scan 005", erika);
        UUID geheim = dokument("Scan 006 geheim", erika);
        daten.beschraenkeDokument(geheim);

        Nachricht mehrere = schreibe("Benenne Scan in Brief um");
        assertThat(mehrere.aktion()).isNull();
        assertThat(Deutsch.von(mehrere.eigenerText()))
                .contains("mehrere Dokumente")
                .contains("Dokument " + nummer + ": „Scan 004“")
                .contains("Dokument " + daten.nummer(zweites))
                .doesNotContain("geheim");
        assertThat(Deutsch.von(schreibe("Benenne Dokument " + daten.nummer(geheim) + " in Brief um")
                        .eigenerText()))
                .isEqualTo(Deutsch.von(
                        schreibe("Benenne Dokument 999999999 in Brief um").eigenerText()))
                .contains("welches Dokument");
        assertThat(Deutsch.von(schreibe("Benenne es in Brief um").eigenerText()))
                .contains("welches Dokument");
        assertThat(Deutsch.von(schreibe("Benenne Dokument " + nummer + " um").eigenerText()))
                .contains("Wie soll");
        assertThat(Deutsch.von(schreibe("Benenne Dokument " + nummer + " in Scan 004 um")
                        .eigenerText()))
                .contains("heißt schon so");
        assertThat(Deutsch.von(schreibe("Benenne Dokument " + nummer + " in " + "a".repeat(201) + " um")
                        .eigenerText()))
                .contains("höchstens 200 Zeichen");

        // Auch die Rückfrage nennt Titel und verschwindet mit ihnen.
        daten.beschraenkeDokument(zweites);
        assertThat(Zugriff.alsPerson(
                        erika,
                        () -> jdbc.sql("select count(*) from nachricht where nachrichtentext(id) like '%Scan 005%'")
                                .query(Long.class)
                                .single()))
                .isZero();
    }

    @Test
    void auchZeigenUndSpringenAntwortetDieAppSelbst() throws Exception {
        Gespraech gespraech = beginne("Öffne Dokument " + nummer);
        Nachricht gezeigt = gespraech.nachrichten().getLast();
        assertThat(gezeigt.zustand()).isEqualTo(Zustand.FERTIG);
        assertThat(gezeigt.karten())
                .singleElement()
                .satisfies(k -> assertThat(k.dokument().id()).isEqualTo(dokument));
        assertThat(gezeigt.aktion()).isNull();
        assertThat(gezeigt.sprung()).isNull();
        // „Es“ ist jetzt dieses Dokument.
        assertThat(frage(gespraech.id(), "Nenne es in Miete um").aktion()).isNotNull();

        assertThat(schreibe("Wie weit ist das Einlesen?").sprung())
                .isEqualTo(new Sprung(Text.von("sprung.einlesestand"), "/dokumente/einlesen", null, null));
        Nachricht passwort = schreibe("Ändere mein Passwort auf Zaun7König!");
        assertThat(passwort.sprung()).isEqualTo(new Sprung(Text.von("sprung.konto"), "/einstellungen", "konto", null));
        assertThat(Zugriff.alsPerson(
                        erika,
                        () -> jdbc.sql("select count(*) from nachricht where nachrichtentext(id) like '%Zaun7%'")
                                .query(Long.class)
                                .single()))
                .isZero();
    }

    @Test
    void wasIstNeuNenntDieOffenenVorschlaege() throws Exception {
        Nachricht nichts = schreibe("Was ist neu?");
        ordneEin("Bank", true);
        Nachricht antwort = schreibe("Was ist neu?");
        assertThat(antwort.zustand()).isEqualTo(Zustand.FERTIG);
        assertThat(Deutsch.von(antwort.eigenerText()))
                .isNotEqualTo(Deutsch.von(nichts.eigenerText()))
                .contains(
                        "neu eingeordnet",
                        "nicht sicher",
                        "Dokument " + nummer + ": „Scan 004“ in Erika",
                        " / Bank / 2025");
        assertThat(antwort.karten())
                .anySatisfy(k -> assertThat(k.dokument().id()).isEqualTo(dokument));
        assertThat(antwort.sprung()).isEqualTo(new Sprung(Text.von("sprung.eingang"), "/eingang", null, null));
    }

    @Test
    void verschiebtErstNachDerBestaetigungUndAufWunschZurueck() throws Exception {
        ordneEin("Bank", false);
        List<String> vorher = ordner();
        Gespraech gespraech = beginne("Öffne Dokument " + nummer);
        Aktionskarte karte =
                frage(gespraech.id(), "Verschiebe das zu Versicherung").aktion();
        assertThat(karte.vorschau().aenderungen())
                .containsExactly(new Aenderung(
                        Text.von("vorschlag.ordner"),
                        String.join(" / ", vorher),
                        String.join(" / ", vorher).replace("Bank", "Versicherung")));
        assertThat(karte.vorschau().hinweis()).isNull();
        assertThat(ordner()).isEqualTo(vorher);

        fuehreAus(karte, erika, 204);
        assertThat(ordner()).containsExactly(vorher.getFirst(), "Versicherung", "2025");
        assertThat(zustaende()).containsExactly("ersetzt", "geaendert");
        nimmZurueck(karte, erika, 204);
        assertThat(ordner()).isEqualTo(vorher);
        // Wieder ein Vorschlag, über den man noch entscheiden kann.
        assertThat(zustaende()).containsExactly("ersetzt", "ersetzt", "vorgeschlagen");
        assertThat(Zugriff.alsDienst(() -> jdbc.sql(
                                "select count(distinct frist_bis) from zuordnung where dokument_id = ? and not von_hand")
                        .param(dokument)
                        .query(Long.class)
                        .single()))
                .as("Die Frist läuft weiter")
                .isOne();

        assertThat(Deutsch.von(
                        schreibe("Verschiebe Dokument " + nummer + " zu Bank").eigenerText()))
                .contains("schon in diesem Ordner");
        assertThat(Deutsch.von(schreibe("Verschiebe Dokument " + nummer + " nach Atlantis")
                        .eigenerText()))
                .contains("kenne ich nicht", "Versicherung");
        assertThat(ordner()).isEqualTo(vorher);
    }

    @Test
    void dieKarteSagtWerEsDanachSieht() throws Exception {
        ordneEin("Gesundheit", false);
        UUID max = daten.person("Max Sichtbar");
        UUID gesundheit = Zugriff.alsDienst(
                () -> jdbc.sql("select o.eltern_id from ordner o join dokument d on d.ordner_id = o.id where d.id = ?")
                        .param(dokument)
                        .query(UUID.class)
                        .single());
        daten.beschraenkeOrdner(gesundheit, erika);
        Aktionskarte karte =
                schreibe("Leg Dokument " + nummer + " unter Bank ab").aktion();
        assertThat(Deutsch.von(karte.vorschau().hinweis())).startsWith("Danach").contains("Max Sichtbar", "sehen");

        // Kommt inzwischen jemand dazu, stimmt der Satz auf der Karte nicht mehr.
        daten.person("Nora");
        assertThat(Deutsch.ausFehler(fuehreAus(karte, erika, 409))).contains("andere Personen");
        assertThat(ordner()).contains("Gesundheit");
        fuehreAus(schreibe("Leg Dokument " + nummer + " unter Bank ab").aktion(), erika, 204);
        assertThat(ordner()).contains("Bank");
    }

    @Test
    void hatJemandInzwischenVerschobenGiltDieKarteNicht() throws Exception {
        ordneEin("Bank", false);
        Aktionskarte eine =
                schreibe("Verschiebe Dokument " + nummer + " zu Steuern").aktion();
        Aktionskarte andere =
                schreibe("Verschiebe Dokument " + nummer + " zu Energie").aktion();
        fuehreAus(andere, erika, 204);
        assertThat(Deutsch.ausFehler(fuehreAus(eine, erika, 412))).contains("Inzwischen");
        assertThat(ordner()).contains("Energie");
        fuehreAus(schreibe("Verschiebe Dokument " + nummer + " zu Wohnen").aktion(), erika, 204);
        nimmZurueck(andere, erika, 412);
        assertThat(ordner()).contains("Wohnen");
    }

    private void ordneEin(String kategorie, boolean unsicher) {
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> zuordnungen.ordneZu(
                    dokument,
                    new Zuordnungen.Vorschlag(
                            "Rechnung",
                            null,
                            LocalDate.of(2025, 8, 3),
                            null,
                            null,
                            new Zuordnungen.Ziel(
                                    erika, kategorien.finde(kategorie).orElseThrow()),
                            List.of(),
                            unsicher,
                            false,
                            List.of())));
            return true;
        });
    }

    private List<String> ordner() {
        return Zugriff.alsDienst(() -> jdbc.sql("select unnest(ordnerpfad(ordner_id)) from dokument where id = ?")
                .param(dokument)
                .query(String.class)
                .list());
    }

    private List<String> zustaende() {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select zustand from zuordnung where dokument_id = ? order by erstellt_am, id")
                        .param(dokument)
                        .query(String.class)
                        .list());
    }

    @Test
    void mitDemGespraechVerschwindetDieKarte() throws Exception {
        Aktionskarte karte = vorbereitet();
        UUID gespraech = Zugriff.alsPerson(
                erika,
                () -> jdbc.sql("select id from gespraech").query(UUID.class).single());
        rufe(delete("/api/gespraeche/" + gespraech), erika, 204);
        fuehreAus(karte, erika, 404);
        assertThat(titel()).isEqualTo("Scan 004");
    }

    private Aktionskarte vorbereitet() throws Exception {
        return vorbereitet("Mietvertrag");
    }

    private Aktionskarte vorbereitet(String titel) throws Exception {
        return schreibe("Benenne Dokument " + nummer + " in „" + titel + "“ um").aktion();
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

    /** Die Anwendung selbst hat dafür keine Rechte. */
    private void alsBesitzer(String befehl, Object... werte) {
        JdbcClient.create(new DriverManagerDataSource(
                        datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword()))
                .sql(befehl)
                .params(werte)
                .update();
    }

    private String titel() {
        return Zugriff.alsDienst(() -> jdbc.sql("select titel from dokument where id = ?")
                .param(dokument)
                .query(String.class)
                .single());
    }

    private Aktionskarte karte(UUID id) {
        return Zugriff.alsPerson(erika, () -> {
            UUID nachricht = jdbc.sql("select nachricht_id from aktion where id = ?")
                    .param(id)
                    .query(UUID.class)
                    .single();
            return aktionen.zu(erika, List.of(nachricht)).get(nachricht);
        });
    }

    private Aktionen.Zustand stand(Aktionskarte karte) {
        return karte(karte.id()).zustand();
    }

    private List<String> protokoll(Aktionskarte karte) {
        return Zugriff.alsPerson(
                erika,
                () -> jdbc.sql("select art from protokoll where vorgang_id = ? order by id")
                        .param(karte.id())
                        .query(String.class)
                        .list());
    }

    private String fuehreAus(Aktionskarte karte, UUID person, int status) throws Exception {
        return bestaetige(karte, karte.pruefwert(), person, status);
    }

    private String bestaetige(Aktionskarte karte, String pruefwert, UUID person, int status) throws Exception {
        String inhalt = pruefwert == null ? "{}" : json.writeValueAsString(Map.of("pruefwert", pruefwert));
        return rufe(
                post("/api/aktionen/" + karte.id() + "/ausfuehrung")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(inhalt),
                person,
                status);
    }

    private String lehneAb(Aktionskarte karte, UUID person, int status) throws Exception {
        return rufe(post("/api/aktionen/" + karte.id() + "/ablehnung"), person, status);
    }

    private String nimmZurueck(Aktionskarte karte, UUID person, int status) throws Exception {
        return rufe(post("/api/aktionen/" + karte.id() + "/ruecknahme"), person, status);
    }

    private static String ohneAdresse(String antwort) {
        return antwort.replaceAll("/api/aktionen/[^/]+/", "");
    }

    private Nachricht schreibe(String text) throws Exception {
        return beginne(text).nachrichten().getLast();
    }

    private Gespraech beginne(String text) throws Exception {
        return stelle("/api/gespraeche", text);
    }

    private Nachricht frage(UUID gespraech, String text) throws Exception {
        return stelle("/api/gespraeche/" + gespraech + "/fragen", text)
                .nachrichten()
                .getLast();
    }

    /** Wartet, bis die Antwort da ist. */
    private Gespraech stelle(String adresse, String text) throws Exception {
        String antwort = rufe(
                post(adresse)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("text", text))),
                erika,
                200);
        UUID id = json.readValue(antwort, Gespraech.class).id();
        long bis = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (true) {
            Gespraech jetzt = lies(id);
            if (jetzt.nachrichten().getLast().zustand() != Zustand.LAEUFT) {
                return jetzt;
            }
            assertThat(System.nanoTime()).as("Die Antwort endet nicht").isLessThan(bis);
            Thread.sleep(20);
        }
    }

    private Gespraech lies(UUID gespraech) throws Exception {
        return json.readValue(rufe(get("/api/gespraeche/" + gespraech), erika, 200), Gespraech.class);
    }

    private String rufe(MockHttpServletRequestBuilder anfrage, UUID person, int status) throws Exception {
        MockHttpServletResponse antwort = mockMvc.perform(
                        anfrage.with(angemeldet(person, Person.Rolle.NUTZER)).with(csrf()))
                .andReturn()
                .getResponse();
        assertThat(antwort.getStatus()).isEqualTo(status);
        return antwort.getContentAsString(StandardCharsets.UTF_8);
    }
}
