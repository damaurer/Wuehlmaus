package io.github.damaurer.wuehlmaus.postfaecher;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.user.GreenMailUser;
import com.sun.net.httpserver.HttpServer;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.auftraege.Chatvorrang;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Eingang;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Quellenart;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Quellenbesitz;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Vorschlag;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import io.github.damaurer.wuehlmaus.einlesen.Quellen;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Quelle;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Verschluesselung;
import io.github.damaurer.wuehlmaus.postfaecher.EmailsController.Email;
import io.github.damaurer.wuehlmaus.postfaecher.Postfaecher.AeltereEmails;
import io.github.damaurer.wuehlmaus.postfaecher.Postfaecher.Postfach;
import io.github.damaurer.wuehlmaus.postfaecher.Postfaecher.Postfachangaben;
import io.github.damaurer.wuehlmaus.postfaecher.Postfaecher.Postfachuebersicht;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Absenderregel;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Grund;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.NeueAbsenderregel;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Uebersprungen;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Uebersprungenseite;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Wunsch;
import jakarta.mail.Flags;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Vom Verbinden bis zum Dokument, mit einem echten Mailserver, dem Abholer und dem Weg über den Ausgang. */
@SpringBootTest(
        properties = {
            "wuehlmaus.abholer.takt=100ms",
            "wuehlmaus.abholer.aeltere-je-tag=1000GB",
            "wuehlmaus.auftraege.nachfrage=50ms"
        })
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class PostfaecherTest {

    @TempDir
    private static Path ablage;

    @TempDir
    private static Path ordner;

    private static Testmailserver server;

    @BeforeAll
    static void starte() throws Exception {
        server = new Testmailserver();
    }

    @AfterAll
    static void beende() {
        server.close();
    }

    @DynamicPropertySource
    static void einstellungen(DynamicPropertyRegistry angaben) throws Exception {
        angaben.add("wuehlmaus.ablage", ablage::toString);
        Path schluessel = Files.createTempFile("hauptschluessel", "");
        Files.writeString(schluessel, "1:" + Base64.getEncoder().encodeToString(new byte[32]));
        angaben.add("wuehlmaus.hauptschluessel", schluessel::toString);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Quellen quellen;

    @Autowired
    private Uebersprungene uebersprungene;

    @Autowired
    private Postfachabruf abruf;

    @Autowired
    private Chatvorrang chatvorrang;

    @Autowired
    private TransactionTemplate transaktion;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;

    /** Steht in jeder Nachricht, damit sich die Tests nicht ins Gehege kommen. */
    private String marke;

    private String adresse;
    private GreenMailUser konto;
    private MailFolder posteingang;

    @BeforeEach
    void beginne() throws Exception {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        max = daten.person("Max");
        marke = UUID.randomUUID().toString().substring(0, 8);
        adresse = "erika-" + marke + "@example.org";
        konto = server.konto(adresse);
        posteingang = server.ordner(konto, "INBOX");
    }

    @Test
    void eineRechnungLiegtOhneZutunImArchivUndDasPostfachBleibtUnveraendert() throws Exception {
        MailFolder archiv = server.ordner(konto, "Belege");
        MailFolder spam = server.ordner(konto, "Spam");
        MailFolder papierkorb = server.ordner(konto, "Papierkorb");
        Testmailserver.lege(posteingang, mitAnhang("Deine Rechnung", "Rechnung.txt", "Strom " + marke));
        Testmailserver.lege(archiv, mitAnhang("Einsortiert", "Brief.txt", "Brief " + marke), Instant.now(), gelesen());
        Testmailserver.lege(posteingang, einfach("Hallo", "Kommst du am Freitag? " + marke));
        Testmailserver.lege(spam, mitAnhang("Gewonnen", "Spam.txt", "Spam " + marke));
        Testmailserver.lege(papierkorb, mitAnhang("Weg", "Weg.txt", "Weg " + marke));
        List<MailFolder> alle = List.of(posteingang, archiv, spam, papierkorb);
        String vorher = Testmailserver.abbild(alle);

        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(eingelesen(id)).isEqualTo(3));

        assertThat(titel(id)).containsExactlyInAnyOrder("Rechnung", "Brief");
        assertThat(Testmailserver.abbild(alle)).isEqualTo(vorher);
        // Von der Nachricht ohne Beleg merkt sich die Wühlmaus nur, was in der Liste steht.
        assertThat(uebersprungene(erika, id))
                .extracting(Uebersprungen::betreff, Uebersprungen::absender, Uebersprungen::grund)
                .containsExactly(tuple("Hallo", "Lina <lina@example.com>", Grund.KEIN_BELEG));
        assertThat(postfach(erika).uebersprungen()).isOne();

        UUID dokument = dokument("Strom " + marke);
        Einzelheiten einzelheiten = einzelheiten(erika, dokument);
        assertThat(einzelheiten.eingeliefertVon()).isEqualTo("Erika");
        assertThat(einzelheiten.eingaenge())
                .singleElement()
                .extracting(Eingang::quelle, Eingang::name)
                .containsExactly(Quellenart.POSTFACH, adresse);
        assertThat(alsDienst(() -> zuordnungen.quellenbesitz(dokument))).contains(new Quellenbesitz(null, erika));

        Email email = emails(erika, dokument, 200).getFirst();
        assertThat(email.absender()).isEqualTo("Stadtwerke Köln <rechnung@example.com>");
        assertThat(email.betreff()).isEqualTo("Deine Rechnung");
        assertThat(email.gesendetAm()).isEqualTo(Instant.parse("2026-12-20T10:00:00Z"));
        byte[] original = mockMvc.perform(
                        get("/api/dokumente/{n}/emails/{id}/datei", daten.nummer(dokument), email.id())
                                .with(angemeldet(erika, Rolle.NUTZER)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(new String(original, StandardCharsets.UTF_8))
                .contains("Subject: Deine Rechnung", "Rechnung.txt")
                .contains(Base64.getEncoder().encodeToString(("Strom " + marke).getBytes(StandardCharsets.UTF_8)));

        // Was später kommt, holt der nächste Abruf, auch in einem neuen Ordner.
        Testmailserver.lege(server.ordner(konto, "Neu"), mitAnhang("Später", "Gas.txt", "Gas " + marke));
        rufeAb(erika, id, 204);
        warteBis(() -> assertThat(titel(id)).contains("Gas"));
    }

    @Test
    void dieselbeNachrichtKommtNieZweimal() throws Exception {
        String nachricht = mitAnhang("Rechnung", "Rechnung.txt", "Einmalig " + marke);
        Testmailserver.lege(posteingang, nachricht);
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(eingelesen(id)).isOne());

        // Verschoben, kopiert, und ein Ordner, den der Server neu zählt
        MailFolder archiv = server.ordner(konto, "Archiv");
        Testmailserver.lege(archiv, nachricht);
        abgerufen(id);
        server.loesche(konto, "Archiv");
        Testmailserver.lege(server.ordner(konto, "Archiv"), nachricht);
        abgerufen(id);

        // Getrennt und wieder verbunden, dann beginnt das Lesen von vorn.
        sende(erika, delete("/api/postfaecher/{id}", id), null, 204);
        assertThat(alle(erika)).isEmpty();
        verbinde(erika, angaben(true), 204);
        assertThat(postfach(erika).id()).isEqualTo(id);
        abgerufen(id);

        assertThat(eingelesen(id)).isOne();
        assertThat(anzahl("select count(*) from herkunft where quelle_id = ?", id))
                .isOne();
        assertThat(anzahl("select count(*) from datei where dokument_id = ?", dokument("Einmalig " + marke)))
                .isOne();
    }

    @Test
    void derselbeAnhangInZweiNachrichtenIstEinDokument() throws Exception {
        Testmailserver.lege(posteingang, mitAnhang("Rechnung", "a.txt", "Gleich " + marke));
        Testmailserver.lege(posteingang, mitAnhang("Erinnerung an die Rechnung", "b.txt", "Gleich " + marke));
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(eingelesen(id)).isEqualTo(2));
        UUID dokument = dokument("Gleich " + marke);
        assertThat(emails(erika, dokument, 200)).hasSize(2);
        assertThat(anzahl("select count(*) from datei where dokument_id = ?", dokument))
                .isOne();
    }

    @Test
    void nichtsWirdNachgeladenGeoeffnetOderAusgefuehrt() throws Exception {
        var aufrufe = new AtomicInteger();
        HttpServer fremder = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        fremder.createContext("/", anfrage -> {
            aufrufe.incrementAndGet();
            anfrage.sendResponseHeaders(204, -1);
            anfrage.close();
        });
        fremder.start();
        try {
            String dort = "http://127.0.0.1:" + fremder.getAddress().getPort();
            Testmailserver.lege(posteingang, """
                    From: Laden <laden@example.com>
                    Subject: Deine Bestellung
                    Message-ID: <%1$s@example.com>
                    Date: Sun, 20 Dec 2026 10:00:00 +0000
                    MIME-Version: 1.0
                    Content-Type: text/html; charset=utf-8

                    <html><head><link rel="stylesheet" href="%2$s/a.css"><script src="%2$s/a.js"></script></head>
                    <body><img src="%2$s/zaehler.png"><iframe src="%2$s/seite"></iframe>
                    <a href="%2$s/rechnung">Rechnung</a> Bestellnummer: 4711-%1$s, Summe 49,90 €</body></html>
                    """.formatted(marke, dort));
            Path zeichen = ordner.resolve("ausgefuehrt-" + marke);
            Testmailserver.lege(posteingang, mitAnhang("Skript", "rechnung.sh", "#!/bin/sh\ntouch " + zeichen));
            verbinde(erika, angaben(true), 204);
            UUID id = postfach(erika).id();
            warteBis(() -> assertThat(eingelesen(id)).isEqualTo(2));

            // Beide Nachrichten sind selbst das Dokument, auch die mit dem Anhang, den niemand lesen kann.
            assertThat(titel(id)).containsExactlyInAnyOrder("Deine Bestellung", "Skript");
            UUID skript = neu(
                    "select dokument_id from email_dokument e join email m on m.id = e.email_id where betreff = 'Skript' and postfach_id = ?",
                    id);
            assertThat(emails(erika, skript, 200))
                    .singleElement()
                    .extracting(Email::ausgelassen)
                    .isEqualTo(1);
            warteBis(() -> assertThat(anzahl(
                            "select count(*) from textstand where dokument_id in (select dokument_id from herkunft where quelle_id = ?)",
                            id))
                    .isEqualTo(2));
            assertThat(aufrufe).hasValue(0);
            assertThat(zeichen).doesNotExist();
        } finally {
            fremder.stop(0);
        }
    }

    @Test
    void werVerbindetSagtWerDieDokumenteSieht() throws Exception {
        assertThat(fehler(verbinde(erika, angaben(null), 400))).contains("wer die Dokumente");
        assertThat(alle(erika)).isEmpty();

        Testmailserver.lege(posteingang, mitAnhang("Nur ich", "Gehalt.txt", "Privat " + marke));
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(eingelesen(id)).isOne());
        UUID privat = dokument("Privat " + marke);
        ordneEin(privat);
        assertThat(sichtbar(erika, privat)).isTrue();
        assertThat(sichtbar(max, privat)).isFalse();
        emails(max, privat, 404);

        // Für alle, aber erst von jetzt an
        sende(
                erika,
                put("/api/postfaecher/{id}", id),
                new Postfachangaben(null, null, false, null, null, null, null),
                204);
        Testmailserver.lege(posteingang, mitAnhang("Für alle", "Strom.txt", "Gemeinsam " + marke));
        abgerufen(id);
        UUID gemeinsam = dokument("Gemeinsam " + marke);
        ordneEin(gemeinsam);
        assertThat(sichtbar(max, gemeinsam)).isTrue();
        assertThat(sichtbar(max, privat)).isFalse();
        // Max erfährt, woher es kommt. Die Adresse und die ganze Nachricht gehen ihn nichts an.
        assertThat(einzelheiten(max, gemeinsam).eingaenge())
                .singleElement()
                .extracting(Eingang::quelle, Eingang::name)
                .containsExactly(Quellenart.POSTFACH, null);
        Email email = emails(max, gemeinsam, 200).getFirst();
        assertThat(email.betreff()).isEqualTo("Für alle");
        assertThat(email.original()).isFalse();
        mockMvc.perform(get("/api/dokumente/{n}/emails/{id}/datei", daten.nummer(gemeinsam), email.id())
                        .with(angemeldet(max, Rolle.NUTZER)))
                .andExpect(status().isNotFound());

        // Max bekommt das private Dokument selbst geschickt. Erikas Nachricht dazu bleibt ihm verborgen.
        String vonMax = "max-" + marke + "@example.org";
        Testmailserver.lege(
                server.ordner(server.konto(vonMax), "INBOX"), mitAnhang("Kopie", "Kopie.txt", "Privat " + marke));
        verbinde(max, angaben(vonMax, Testmailserver.PASSWORT, true, server.port(), Verschluesselung.TLS), 204);
        warteBis(() -> assertThat(eingelesen(postfach(max).id())).isOne());
        assertThat(sichtbar(max, privat)).isTrue();
        assertThat(emails(max, privat, 200)).extracting(Email::betreff).containsExactly("Kopie");
        assertThat(emails(erika, privat, 200)).extracting(Email::betreff).containsExactly("Nur ich");
    }

    @Test
    void einPostfachGehtNurDessenBesitzerEtwasAn() throws Exception {
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        UUID verwalter = neu("""
                insert into person (anmeldename, name, passwort_hash, rolle)
                values (gen_random_uuid()::text, 'Vera', 'hash', 'verwalter') returning id
                """);
        assertThat(quellen(erika)).extracting(Quelle::name).contains(adresse);
        assertThat(quellen(verwalter)).extracting(Quelle::name).doesNotContain(adresse);
        assertThat(alle(verwalter)).isEmpty();

        var schalter = Map.of("aktiv", false);
        Postfachangaben neu = new Postfachangaben(null, null, false, null, null, null, null);
        for (UUID andere : List.of(max, verwalter)) {
            Rolle rolle = andere.equals(verwalter) ? Rolle.VERWALTER : Rolle.NUTZER;
            sende(andere, rolle, put("/api/quellen/{id}/aktiv", id), schalter, 404);
            sende(andere, rolle, put("/api/postfaecher/{id}", id), neu, 404);
            sende(andere, rolle, post("/api/postfaecher/{id}/abruf", id), null, 404);
            sende(andere, rolle, delete("/api/postfaecher/{id}", id), null, 404);
        }
        // Dasselbe Postfach dürfen zwei verbinden, etwa ein gemeinsames. Das verrät nichts über den anderen.
        verbinde(erika, angaben(true), 409);
        verbinde(max, angaben(true), 204);

        // Das Passwort steht nirgends lesbar und nach dem Trennen gar nicht mehr.
        String antwort = mockMvc.perform(get("/api/postfaecher").with(angemeldet(erika, Rolle.NUTZER)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(antwort).contains(adresse).doesNotContain(Testmailserver.PASSWORT);
        assertThat(anzahl("select count(*) from protokoll where vorgang_id = ? and nachher::text like '%example%'", id))
                .isZero();
        UUID zugang = neu("select zugang_id from postfach where id = ?", id);
        sende(erika, delete("/api/postfaecher/{id}", id), null, 204);
        assertThat(anzahl("select count(*) from zugang where id = ?", zugang)).isZero();
        assertThat(quellen(erika)).extracting(Quelle::name).doesNotContain(adresse);
        assertThat(anzahl("select count(*) from protokoll where vorgang_id = ? and art like 'postfach%'", id))
                .isEqualTo(2);
    }

    @Test
    void abgeschaltetWirdNichtsGelesenUndDanachNichtsVergessen() throws Exception {
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(quelle(erika).nachgesehenAm()).isNotNull());
        sende(erika, put("/api/quellen/{id}/aktiv", id), Map.of("aktiv", false), 204);
        Testmailserver.lege(posteingang, mitAnhang("Rechnung", "Pause.txt", "Pause " + marke));
        rufeAb(erika, id, 409);
        aendere("update postfach set naechster_abruf_am = now() where id = ?", id);
        Thread.sleep(500);
        assertThat(eingelesen(id)).isZero();
        sende(erika, put("/api/quellen/{id}/aktiv", id), Map.of("aktiv", true), 204);
        warteBis(() -> assertThat(eingelesen(id)).isOne());
    }

    @Test
    void wasNichtGehtSagtDieAppGleichBeimVerbinden() throws Exception {
        assertThat(fehler(verbinde(erika, angaben(adresse, "falsch", true, server.port(), Verschluesselung.TLS), 422)))
                .contains("App-Passwort");
        // Der offene Port kann kein TLS, und STARTTLS bietet der Testserver nicht an. Das Passwort geht nie offen hin.
        for (Verschluesselung eine : Verschluesselung.values()) {
            assertThat(fehler(verbinde(
                            erika, angaben(adresse, Testmailserver.PASSWORT, true, server.offenerPort(), eine), 422)))
                    .contains("verschlüsselt");
        }
        server.ohneVertrauen(() -> {
            try {
                assertThat(fehler(verbinde(erika, angaben(true), 422))).contains("verschlüsselt");
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        assertThat(fehler(verbinde(erika, angaben(adresse, "x", true, 1, Verschluesselung.TLS), 422)))
                .contains("erreich");
        assertThat(fehler(verbinde(
                        erika, new Postfachangaben("max@outlook.com", "x", true, null, null, null, null), 400)))
                .contains("Microsoft");
        assertThat(fehler(verbinde(erika, new Postfachangaben(adresse, "x", true, null, null, null, null), 400)))
                .contains("Server");
        assertThat(fehler(verbinde(erika, new Postfachangaben("keine", "x", true, null, null, null, null), 400)))
                .contains("E-Mail-Adresse");
        assertThat(alle(erika)).isEmpty();
        assertThat(anzahl("select count(*) from postfach p join quelle q on q.id = p.id where person_id = ?", erika))
                .isZero();
    }

    @Test
    void nachEinemNeuenPasswortBeimAnbieterRuhtDasPostfachUndSagtWarum() throws Exception {
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(quelle(erika).nachgesehenAm()).isNotNull());
        konto.setPassword("neu-" + marke);
        rufeAb(erika, id, 204);
        warteBis(() -> assertThat(quelle(erika).problem()).isNotNull());
        assertThat(Deutsch.von(quelle(erika).problem())).contains("App-Passwort");
        assertThat(anzahl(
                        "select count(*) from postfach where id = ? and naechster_abruf_am > now() + interval '5 hours'",
                        id))
                .isOne();
        assertThat(neuigkeiten(erika)).contains("neuigkeit.postfaecher");
        assertThat(neuigkeiten(max)).doesNotContain("neuigkeit.postfaecher");

        // Für einen anderen Server gilt das hinterlegte Passwort nicht.
        Postfachangaben woanders =
                new Postfachangaben(null, null, true, "mail.example.org", 993, Verschluesselung.TLS, null);
        assertThat(fehler(sende(erika, put("/api/postfaecher/{id}", id), woanders, 400)))
                .contains("Passwort");
        Postfachangaben neu = new Postfachangaben(null, "neu-" + marke, true, null, null, null, null);
        sende(erika, put("/api/postfaecher/{id}", id), neu, 204);
        warteBis(() -> assertThat(quelle(erika).problem()).isNull());
    }

    /** Ihr Anhang soll nie im offenen Archiv liegen, und die Nachricht enthält ihn. */
    @Test
    void eineNotfallmappeImAnhangBleibtDraussen() throws Exception {
        daten.aendere(
                "insert into ausgegebene_mappe (sha256) values (sha256(convert_to(?, 'UTF8')))", "Mappe " + marke);
        Testmailserver.lege(posteingang, mitAnhang("Für den Notfall", "Mappe.txt", "Mappe " + marke));
        Testmailserver.lege(posteingang, mitAnhang("Deine Rechnung", "a.txt", "Strom " + marke));
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(eingelesen(id)).isEqualTo(2));
        assertThat(titel(id)).containsExactly("a");
        assertThat(uebersprungene(erika, id))
                .extracting(Uebersprungen::betreff, Uebersprungen::grund)
                .containsExactly(tuple("Für den Notfall", Grund.NOTFALLMAPPE));
    }

    @Test
    void werbungStehtMitGrundInDerListeUndLaesstSichDochEinlesen() throws Exception {
        String katalog = alsNewsletter(mitAnhang("Unser Katalog", "Katalog.txt", "Katalog " + marke));
        Testmailserver.lege(posteingang, alsNewsletter(einfach("Neues im Herbst", "Bunte Blätter " + marke)));
        long uid = Testmailserver.lege(posteingang, katalog);
        // Auch Rechnungen tragen oft einen Abmeldelink.
        Testmailserver.lege(posteingang, alsNewsletter(mitAnhang("Deine Rechnung", "a.txt", "Strom " + marke)));
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(eingelesen(id)).isEqualTo(3));
        assertThat(titel(id)).containsExactly("a");
        assertThat(uebersprungene(erika, id))
                .extracting(Uebersprungen::betreff, Uebersprungen::adresse, Uebersprungen::grund)
                .containsExactly(
                        tuple("Unser Katalog", "rechnung@example.com", Grund.NEWSLETTER),
                        tuple("Neues im Herbst", "lina@example.com", Grund.NEWSLETTER));

        // Der Katalog liegt inzwischen im Papierkorb. Der Newsletter ist noch dort, wo er war.
        List<Uebersprungen> liste = uebersprungene(erika, id);
        String stand =
                "select string_agg(name || letzte_uid, ',' order by name) from postfach_ordner where postfach_id = ?";
        String vorher = text(stand, id);
        Testmailserver.loesche(posteingang, uid);
        Testmailserver.lege(server.ordner(konto, "Papierkorb"), katalog);
        for (Uebersprungen eine : liste) {
            liesDochEin(erika, id, eine.id(), 204);
        }
        warteBis(() -> assertThat(uebersprungene(erika, id)).isEmpty());
        assertThat(titel(id)).containsExactlyInAnyOrder("a", "Katalog", "Neues im Herbst");
        assertThat(emails(erika, dokument("Katalog " + marke), 200))
                .singleElement()
                .satisfies(email -> {
                    assertThat(email.postfach()).isEqualTo(id);
                    assertThat(email.adresse()).isEqualTo("rechnung@example.com");
                });
        assertThat(text(stand, id)).isEqualTo(vorher);
        liesDochEin(erika, id, liste.getFirst().id(), 404);
        abgerufen(id);
        assertThat(titel(id)).hasSize(3);
    }

    @Test
    void wasNichtMehrImPostfachLiegtSagtDieListe() throws Exception {
        Testmailserver.lege(posteingang, einfach("Hallo", "Bis Freitag " + marke));
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(uebersprungene(erika, id)).hasSize(1));
        warteBis(() -> assertThat(postfach(erika).laeuft()).isFalse());
        posteingang.deleteAllMessages();
        UUID email = uebersprungene(erika, id).getFirst().id();
        sende(erika, put("/api/quellen/{id}/aktiv", id), Map.of("aktiv", false), 204);
        assertThat(fehler(liesDochEin(erika, id, email, 409))).contains("abgeschaltet");
        assertThat(uebersprungene(erika, id).getFirst().wunsch()).isNull();
        sende(erika, put("/api/quellen/{id}/aktiv", id), Map.of("aktiv", true), 204);
        liesDochEin(erika, id, email, 204);
        warteBis(() -> assertThat(uebersprungene(erika, id))
                .singleElement()
                .extracting(Uebersprungen::wunsch)
                .isEqualTo(Wunsch.NICHT_GEFUNDEN));
        assertThat(quelle(erika).problem()).isNull();
    }

    @Test
    void absenderLassenSichDauerhaftZulassenUndUeberspringen() throws Exception {
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        merke(erika, id, "Lina@Example.com", true, 204);
        merke(erika, id, "rechnung@example.com", false, 204);
        Testmailserver.lege(posteingang, alsNewsletter(einfach("Neues", "Vom Hof " + marke)));
        Testmailserver.lege(posteingang, mitAnhang("Rechnung", "Rechnung.txt", "Strom " + marke));
        abgerufen(id);
        assertThat(titel(id)).containsExactly("Neues");
        assertThat(uebersprungene(erika, id))
                .extracting(Uebersprungen::betreff, Uebersprungen::grund)
                .containsExactly(tuple("Rechnung", Grund.ABSENDER));

        // Ein Wunsch zählt mehr als die Regel. Vergessen gilt für alles, was danach kommt.
        liesDochEin(erika, id, uebersprungene(erika, id).getFirst().id(), 204);
        warteBis(() -> assertThat(titel(id)).contains("Rechnung"));
        assertThat(emails(erika, dokument("Strom " + marke), 200))
                .singleElement()
                .extracting(Email::absenderEinlesen)
                .isEqualTo(false);
        Absenderregel regel = absender(erika, id).getLast();
        assertThat(regel.adresse()).isEqualTo("rechnung@example.com");
        sende(erika, delete("/api/postfaecher/{id}/absender/{regel}", id, regel.id()), null, 204);
        Testmailserver.lege(posteingang, mitAnhang("Rechnung", "Gas.txt", "Gas " + marke));
        abgerufen(id);
        assertThat(titel(id)).contains("Gas");
        merke(erika, id, "keine Adresse", true, 400);
        assertThat(anzahl("select count(*) from protokoll where vorgang_id = ? and nachher::text like '%example%'", id))
                .isZero();
    }

    @Test
    void dieListeSiehtNurWemDasPostfachGehoert() throws Exception {
        Testmailserver.lege(posteingang, einfach("Vertraulich", "Bis Freitag " + marke));
        // Auch wenn alle die Dokumente sehen
        verbinde(erika, angaben(false), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(uebersprungene(erika, id)).hasSize(1));
        merke(erika, id, "lina@example.com", false, 204);
        UUID email = uebersprungene(erika, id).getFirst().id();
        UUID regel = absender(erika, id).getFirst().id();
        for (Rolle rolle : Rolle.values()) {
            sende(max, rolle, get("/api/postfaecher/{id}/uebersprungen", id), null, 404);
            sende(max, rolle, post("/api/postfaecher/{id}/uebersprungen/{email}/einlesen", id, email), null, 404);
            sende(max, rolle, get("/api/postfaecher/{id}/absender", id), null, 404);
            sende(
                    max,
                    rolle,
                    put("/api/postfaecher/{id}/absender", id),
                    new NeueAbsenderregel("x@example.com", true),
                    404);
            sende(max, rolle, delete("/api/postfaecher/{id}/absender/{regel}", id, regel), null, 404);
        }
        for (String abfrage : List.of(
                "select count(*) from email where postfach_id = ?",
                "select count(*) from absenderregel where postfach_id = ?")) {
            assertThat(Zugriff.alsPerson(
                            max,
                            () -> jdbc.sql(abfrage).param(id).query(Long.class).single()))
                    .isZero();
        }

        // Ein eigenes Postfach öffnet kein fremdes.
        String vonMax = "max-" + marke + "@example.org";
        server.konto(vonMax);
        verbinde(max, angaben(vonMax, Testmailserver.PASSWORT, true, server.port(), Verschluesselung.TLS), 204);
        UUID seins = postfach(max).id();
        liesDochEin(max, seins, email, 404);
        sende(max, delete("/api/postfaecher/{id}/absender/{regel}", seins, regel), null, 404);
        assertThat(uebersprungene(erika, id).getFirst().wunsch()).isNull();
        assertThat(absender(erika, id)).hasSize(1);
    }

    @Test
    void nachNeunzigTagenUndNachDemTrennenBleibtNurDerSchluessel() throws Exception {
        for (int nr = 0; nr < 52; nr++) {
            Testmailserver.lege(posteingang, einfach("Nr. " + nr, "Hallo " + marke));
        }
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(postfach(erika).uebersprungen()).isEqualTo(52));
        List<Uebersprungen> neueste = uebersprungene(erika, id);
        assertThat(neueste)
                .hasSize(50)
                .first()
                .extracting(Uebersprungen::betreff)
                .isEqualTo("Nr. 51");
        Uebersprungenseite aeltere = json.readValue(
                sende(
                        erika,
                        get("/api/postfaecher/{id}/uebersprungen", id)
                                .param("vor", neueste.getLast().id().toString()),
                        null,
                        200),
                Uebersprungenseite.class);
        assertThat(aeltere.weitere()).isFalse();
        assertThat(aeltere.emails()).extracting(Uebersprungen::betreff).containsExactly("Nr. 1", "Nr. 0");

        aendere(
                "update email set gelesen_am = now() - interval '91 days' where postfach_id = ? and betreff <> 'Nr. 7'",
                id);
        alsDienst(() -> {
            uebersprungene.fuehreAus(null).speichere();
            return null;
        });
        assertThat(uebersprungene(erika, id)).extracting(Uebersprungen::betreff).containsExactly("Nr. 7");
        abgerufen(id);
        assertThat(postfach(erika).uebersprungen()).isOne();

        sende(erika, delete("/api/postfaecher/{id}", id), null, 204);
        assertThat(anzahl("select count(*) from email where postfach_id = ?", id))
                .isEqualTo(52);
        assertThat(anzahl("""
                        select count(*) from email where postfach_id = ?
                           and num_nonnulls(absender, adresse, betreff, gesendet_am, nachricht_id, ordner, uid) > 0
                        """, id)).isZero();
    }

    @Test
    void zehntausendAeltereWerdenTrotzUnterbrechungenOhneLueckenFertig() throws Exception {
        int anzahl = 10_000;
        // Viele Ordner, denn der Testserver braucht für jede Abfrage quadratisch so lange, wie ein Ordner groß ist.
        List<MailFolder> alle = new ArrayList<>(List.of(posteingang));
        for (int nr = 1; nr < 25; nr++) {
            alle.add(server.ordner(konto, "Ordner " + nr));
        }
        Instant jetzt = Instant.now();
        for (int nr = 0; nr < anzahl; nr++) {
            // Quer durch alle Ordner und nicht in der Reihenfolge, in der sie dort liegen. Je zehn kamen gleichzeitig
            // an.
            int alter = (int) (nr * 7919L % anzahl);
            Instant ankunft = jetzt.minus(Duration.ofHours(1 + alter / 10));
            String nachricht = alter % 500 == 0
                    ? mitAnhang("Rechnung " + alter, alter + ".txt", "Rechnung " + alter + " " + marke)
                    : einfach("Nr. " + alter, "Hallo");
            Testmailserver.lege(alle.get(nr % alle.size()), nachricht, ankunft, gelesen());
        }
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        for (long bis : List.of(150L, 1_030L, 5_555L)) {
            warteBis(Duration.ofMinutes(1), () -> assertThat(eingelesen(id)).isGreaterThan(bis));
            abruf.stop();
            warteBis(() -> assertThat(abruf.laeuft(id)).isFalse());
            server.trenneAlle();
            abruf.start();
            rufeAb(erika, id, 204);
        }
        warteBis(Duration.ofMinutes(3), () -> assertThat(aeltere(id).fertig()).isTrue());

        assertThat(eingelesen(id)).isEqualTo(anzahl);
        assertThat(aeltere(id).gesamt()).isEqualTo(anzahl);
        assertThat(aeltere(id).gesehen()).isBetween(anzahl - 1_000L, (long) anzahl);
        assertThat(aeltere(id).dokumente()).isEqualTo(20);
        assertThat(texte(
                        "select betreff from email where postfach_id = ? and ergebnis = 'aufgenommen' order by gelesen_am, id",
                        id))
                .containsExactlyElementsOf(IntStream.range(0, 20)
                        .mapToObj(nr -> "Rechnung " + 500 * nr)
                        .toList());
    }

    @Test
    void aeltereKommenNachDenNeuenUndRuhenBeiEinerFrageUndWennJemandSieAnhaelt() throws Exception {
        for (int jahre = 1; jahre <= 3; jahre++) {
            alt("Rechnung " + jahre, jahre + ".txt", Duration.ofDays(365L * jahre));
        }
        Testmailserver.lege(posteingang, mitAnhang("Neu", "Neu.txt", "Neu " + marke));
        chatvorrang.beginne();
        UUID id;
        try {
            verbinde(erika, angaben(true), 204);
            id = postfach(erika).id();
            warteBis(() -> assertThat(titel(id)).containsExactly("Neu"));
            Thread.sleep(500);
            assertThat(titel(id)).containsExactly("Neu");
            assertThat(aeltere(id).fertig()).isFalse();
            halteAn(erika, id, true, 204);
        } finally {
            chatvorrang.beende();
        }
        warteBis(() -> assertThat(postfach(erika).laeuft()).isFalse());
        long bisher = eingelesen(id);
        // Neues kommt trotzdem.
        Testmailserver.lege(posteingang, mitAnhang("Neuer", "Neuer.txt", "Neuer " + marke));
        abgerufen(id);
        assertThat(titel(id)).contains("Neuer");
        assertThat(eingelesen(id)).isEqualTo(bisher + 1);
        assertThat(aeltere(id).angehalten()).isTrue();

        halteAn(max, id, false, 404);
        halteAn(erika, id, false, 204);
        warteBis(() -> assertThat(aeltere(id).fertig()).isTrue());
        assertThat(titel(id)).containsExactlyInAnyOrder("Neu", "Neuer", "1", "2", "3");
        assertThat(texte(
                        "select d.titel from herkunft h join dokument d on d.id = h.dokument_id where h.quelle_id = ? and d.altbestand",
                        id))
                .containsExactlyInAnyOrder("1", "2", "3");
    }

    @Test
    void wasJemandInzwischenVerschiebtGehtNichtVerloren() throws Exception {
        String eine = mitAnhang("Eine", "Eine.txt", "Eine " + marke);
        long uid = Testmailserver.lege(posteingang, eine, vor(Duration.ofDays(700)), gelesen());
        chatvorrang.beginne();
        UUID id;
        try {
            verbinde(erika, angaben(true), 204);
            id = postfach(erika).id();
            warteBis(() -> assertThat(anzahl("select count(*) from postfach_ordner where postfach_id = ?", id))
                    .isOne());
            halteAn(erika, id, true, 204);
        } finally {
            chatvorrang.beende();
        }
        warteBis(() -> assertThat(postfach(erika).laeuft()).isFalse());
        aendere("delete from email where postfach_id = ? and ergebnis <> 'aufgenommen'", id);
        Testmailserver.loesche(posteingang, uid);
        MailFolder archiv = server.ordner(konto, "Archiv");
        Testmailserver.lege(archiv, eine, vor(Duration.ofDays(700)), gelesen());
        abgerufen(id);
        halteAn(erika, id, false, 204);
        warteBis(() -> assertThat(aeltere(id).fertig()).isTrue());
        assertThat(titel(id)).containsExactly("Eine");

        // Aus dem Papierkorb zurückgeholt, nachdem alle älteren gelesen sind
        Testmailserver.lege(
                archiv, mitAnhang("Zurück", "Zurück.txt", "Zurück " + marke), vor(Duration.ofDays(900)), gelesen());
        abgerufen(id);
        assertThat(eingelesen(id)).isEqualTo(2);
    }

    @Test
    void zuDenAelterenGibtEsEineMeldungUndJederVorschlagHatSiebenTage() throws Exception {
        for (int nr = 1; nr <= 3; nr++) {
            alt("Rechnung", nr + ".txt", Duration.ofDays(400L * nr));
        }
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(aeltere(id).fertig()).isTrue());
        // Verbunden ist es schon lange, eingeordnet wird erst jetzt.
        aendere("update postfach set verbunden_am = now() - interval '30 days' where id = ?", id);
        UUID dokument = dokument("1.txt " + marke);
        ordneZu(dokument);
        assertThat(anzahl(
                        "select count(*) from zuordnung where dokument_id = ? and frist_bis > now() + interval '167 hours'",
                        dokument))
                .isOne();
        aendere("update zuordnung set frist_bis = now() + interval '1 day' where dokument_id = ?", dokument);

        assertThat(neuigkeiten(erika))
                .contains("neuigkeit.aeltereEmails", adresse, "\"anzahl\":3")
                .doesNotContain("neuigkeit.dokumente", "neuigkeit.vorschlagsfrist");
        assertThat(neuigkeiten(max)).doesNotContain("neuigkeit.aeltereEmails");
        sende(
                erika,
                post("/api/neuigkeiten/gesehen"),
                List.of(Map.of("art", "aeltere_emails", "bis", Instant.now().toString())),
                204);
        assertThat(neuigkeiten(erika)).doesNotContain("neuigkeit.aeltereEmails");
    }

    @Test
    void uebersprungeneAeltereStehenHinterDenNeuen() throws Exception {
        Testmailserver.lege(
                posteingang,
                einfach("Damals", "Hallo").replace("20 Dec 2026", "20 Dec 2020"),
                vor(Duration.ofDays(2000)),
                gelesen());
        Testmailserver.lege(posteingang, einfach("Heute", "Hallo"));
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(aeltere(id).fertig()).isTrue());
        assertThat(uebersprungene(erika, id)).extracting(Uebersprungen::betreff).containsExactly("Heute", "Damals");
    }

    @Test
    void eineNachrichtDieDerServerNichtHerausgibtHaeltDieUebrigenNichtAuf() throws Exception {
        Testmailserver.legeKaputte(posteingang, einfach("Kaputt", "Hallo"), vor(Duration.ofDays(20)));
        alt("Rechnung", "a.txt", Duration.ofDays(30));
        verbinde(erika, angaben(true), 204);
        UUID id = postfach(erika).id();
        warteBis(() -> assertThat(aeltere(id).fertig()).isTrue());
        assertThat(titel(id)).containsExactly("a");
        assertThat(uebersprungene(erika, id))
                .extracting(Uebersprungen::betreff, Uebersprungen::grund)
                .containsExactly(tuple("Kaputt", Grund.UNLESBAR));
        assertThat(quelle(erika).problem()).isNull();
    }

    /** Liegt schon so lange im Posteingang. */
    private void alt(String betreff, String name, Duration alter) throws Exception {
        Testmailserver.lege(posteingang, mitAnhang(betreff, name, name + " " + marke), vor(alter), gelesen());
    }

    private AeltereEmails aeltere(UUID postfach) throws Exception {
        assertThat(postfach(erika).id()).isEqualTo(postfach);
        return postfach(erika).aeltere();
    }

    private void halteAn(UUID person, UUID postfach, boolean angehalten, int erwartet) throws Exception {
        sende(person, put("/api/postfaecher/{id}/aeltere", postfach), Map.of("angehalten", angehalten), erwartet);
    }

    /** Wie die Einordnung es tut. */
    private void ordneZu(UUID dokument) {
        UUID kategorie = neu("select id from kategorie order by name limit 1");
        alsDienst(() -> transaktion.execute(status -> {
            zuordnungen.ordneZu(
                    dokument,
                    new Vorschlag(
                            null,
                            null,
                            null,
                            null,
                            null,
                            new Ziel(erika, kategorie),
                            List.of(),
                            false,
                            false,
                            List.of()));
            return null;
        }));
    }

    private List<Uebersprungen> uebersprungene(UUID person, UUID postfach) throws Exception {
        String antwort = sende(person, get("/api/postfaecher/{id}/uebersprungen", postfach), null, 200);
        return json.readValue(antwort, Uebersprungenseite.class).emails();
    }

    private String liesDochEin(UUID person, UUID postfach, UUID email, int erwartet) throws Exception {
        return sende(
                person, post("/api/postfaecher/{id}/uebersprungen/{email}/einlesen", postfach, email), null, erwartet);
    }

    private List<Absenderregel> absender(UUID person, UUID postfach) throws Exception {
        String antwort = sende(person, get("/api/postfaecher/{id}/absender", postfach), null, 200);
        return List.of(json.readValue(antwort, Absenderregel[].class));
    }

    private void merke(UUID person, UUID postfach, String adresse, boolean einlesen, int erwartet) throws Exception {
        sende(
                person,
                put("/api/postfaecher/{id}/absender", postfach),
                new NeueAbsenderregel(adresse, einlesen),
                erwartet);
    }

    private static String alsNewsletter(String nachricht) {
        return "List-Unsubscribe: <https://example.com/abmelden>\n" + nachricht;
    }

    private String neuigkeiten(UUID person) throws Exception {
        return mockMvc.perform(get("/api/neuigkeiten").with(angemeldet(person, Rolle.NUTZER)))
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private Postfachangaben angaben(@Nullable Boolean nurFuerMich) {
        return angaben(adresse, Testmailserver.PASSWORT, nurFuerMich, server.port(), Verschluesselung.TLS);
    }

    private static Postfachangaben angaben(
            String adresse, String passwort, @Nullable Boolean nurFuerMich, int port, Verschluesselung art) {
        return new Postfachangaben(adresse, passwort, nurFuerMich, "localhost", port, art, null);
    }

    private String verbinde(UUID person, Postfachangaben angaben, int erwartet) throws Exception {
        return sende(person, post("/api/postfaecher"), angaben, erwartet);
    }

    private void rufeAb(UUID person, UUID id, int erwartet) throws Exception {
        sende(person, post("/api/postfaecher/{id}/abruf", id), null, erwartet);
    }

    /** Wartet einen ganzen Abruf ab, der erst jetzt beginnt. */
    private void abgerufen(UUID id) throws Exception {
        warteBis(() -> assertThat(postfach(erika).laeuft()).isFalse());
        aendere("update quelle set nachgesehen_am = null where id = ?", id);
        rufeAb(erika, id, 204);
        warteBis(() -> assertThat(quelle(erika).nachgesehenAm()).isNotNull());
    }

    private String sende(UUID person, MockHttpServletRequestBuilder anfrage, @Nullable Object inhalt, int erwartet)
            throws Exception {
        return sende(person, Rolle.NUTZER, anfrage, inhalt, erwartet);
    }

    private String sende(
            UUID person, Rolle rolle, MockHttpServletRequestBuilder anfrage, @Nullable Object inhalt, int erwartet)
            throws Exception {
        if (inhalt != null) {
            anfrage.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt));
        }
        return mockMvc.perform(anfrage.with(angemeldet(person, rolle)).with(csrf()))
                .andExpect(status().is(erwartet))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private static String fehler(String antwort) {
        return Deutsch.ausFehler(antwort);
    }

    private List<Postfach> alle(UUID person) throws Exception {
        return json.readValue(
                        mockMvc.perform(get("/api/postfaecher").with(angemeldet(person, Rolle.NUTZER)))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString(StandardCharsets.UTF_8),
                        Postfachuebersicht.class)
                .postfaecher();
    }

    private Postfach postfach(UUID person) throws Exception {
        assertThat(alle(person)).hasSize(1);
        return alle(person).getFirst();
    }

    private List<Quelle> quellen(UUID person) {
        return Zugriff.alsPerson(person, () -> quellen.alle(person));
    }

    private Quelle quelle(UUID person) {
        return quellen(person).stream()
                .filter(quelle -> quelle.art() == Quellenart.POSTFACH)
                .findFirst()
                .orElseThrow();
    }

    private List<Email> emails(UUID person, UUID dokument, int erwartet) throws Exception {
        String antwort = mockMvc.perform(
                        get("/api/dokumente/{n}/emails", daten.nummer(dokument)).with(angemeldet(person, Rolle.NUTZER)))
                .andExpect(status().is(erwartet))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        return erwartet == 200 ? List.of(json.readValue(antwort, Email[].class)) : List.of();
    }

    private Einzelheiten einzelheiten(UUID person, UUID dokument) {
        long nummer = daten.nummer(dokument);
        return Zugriff.alsPerson(person, () -> dokumente.einzelheiten(person, nummer));
    }

    private boolean sichtbar(UUID person, UUID dokument) {
        return Zugriff.alsPerson(
                person,
                () -> jdbc.sql("select exists (select from dokument where id = ?)")
                        .param(dokument)
                        .query(Boolean.class)
                        .single());
    }

    /** Bis dahin sähe es ohnehin nur, wer es eingeliefert hat. */
    private void ordneEin(UUID dokument) {
        aendere("update dokument set ordner_id = ? where id = ?", daten.ordner(null), dokument);
    }

    private long eingelesen(UUID postfach) {
        return anzahl("select count(*) from email where postfach_id = ?", postfach);
    }

    private List<String> titel(UUID postfach) {
        return alsDienst(() -> jdbc.sql(
                        "select d.titel from herkunft h join dokument d on d.id = h.dokument_id where h.quelle_id = ?")
                .param(postfach)
                .query(String.class)
                .list());
    }

    private UUID dokument(String inhalt) {
        return neu("select dokument_id from datei where sha256 = sha256(convert_to(?, 'UTF8')) limit 1", inhalt);
    }

    private List<String> texte(String abfrage, Object... werte) {
        return alsDienst(
                () -> jdbc.sql(abfrage).params(werte).query(String.class).list());
    }

    private long anzahl(String abfrage, Object... werte) {
        return alsDienst(() -> jdbc.sql(abfrage).params(werte).query(Long.class).single());
    }

    private String text(String abfrage, Object... werte) {
        return alsDienst(
                () -> jdbc.sql(abfrage).params(werte).query(String.class).single());
    }

    private void aendere(String befehl, Object... werte) {
        alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }

    /** @return die Id, die der Befehl nennt */
    private UUID neu(String befehl, Object... werte) {
        return alsDienst(() -> jdbc.sql(befehl).params(werte).query(UUID.class).single());
    }

    private static <T> T alsDienst(Supplier<T> arbeit) {
        return Zugriff.alsDienst(arbeit::get);
    }

    private static Flags gelesen() {
        return new Flags(Flags.Flag.SEEN);
    }

    private static Instant vor(Duration dauer) {
        return Instant.now().minus(dauer);
    }

    private static String einfach(String betreff, String text) {
        return """
                From: Lina <lina@example.com>
                Subject: %s
                Message-ID: <%s@example.com>
                Date: Sun, 20 Dec 2026 10:00:00 +0000
                Content-Type: text/plain; charset=utf-8

                %s
                """.formatted(betreff, UUID.randomUUID(), text);
    }

    private static String mitAnhang(String betreff, String name, String inhalt) {
        return """
                From: =?utf-8?q?Stadtwerke_K=C3=B6ln?= <rechnung@example.com>
                Subject: %s
                Message-ID: <%s@example.com>
                Date: Sun, 20 Dec 2026 10:00:00 +0000
                MIME-Version: 1.0
                Content-Type: multipart/mixed; boundary="grenze"

                --grenze
                Content-Type: text/plain; charset=utf-8

                Im Anhang findest du alles.
                --grenze
                Content-Type: application/octet-stream; name="%s"
                Content-Disposition: attachment; filename="%s"
                Content-Transfer-Encoding: base64

                %s
                --grenze--
                """.formatted(
                        kodiert(betreff),
                        UUID.randomUUID(),
                        name,
                        name,
                        Base64.getEncoder().encodeToString(inhalt.getBytes(StandardCharsets.UTF_8)));
    }

    private static String kodiert(String betreff) {
        return betreff.chars().allMatch(zeichen -> zeichen < 128)
                ? betreff
                : "=?utf-8?b?" + Base64.getEncoder().encodeToString(betreff.getBytes(StandardCharsets.UTF_8)) + "?=";
    }

    private interface Pruefung {
        void pruefe() throws Exception;
    }

    private static void warteBis(Pruefung pruefung) throws Exception {
        warteBis(Duration.ofSeconds(20), pruefung);
    }

    private static void warteBis(Duration hoechstens, Pruefung pruefung) throws Exception {
        long ende = System.nanoTime() + hoechstens.toNanos();
        while (true) {
            try {
                pruefung.pruefe();
                return;
            } catch (AssertionError e) {
                if (System.nanoTime() > ende) {
                    throw e;
                }
                Thread.sleep(50);
            }
        }
    }
}
