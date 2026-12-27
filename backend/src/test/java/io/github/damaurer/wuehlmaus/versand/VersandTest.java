package io.github.damaurer.wuehlmaus.versand;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.user.GreenMailUser;
import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Testdokumente;
import io.github.damaurer.wuehlmaus.personen.Person.Rolle;
import io.github.damaurer.wuehlmaus.postfaecher.Testmailserver;
import io.github.damaurer.wuehlmaus.versand.Testsendeserver.Stelle;
import io.github.damaurer.wuehlmaus.versand.VersandController.Versandbestaetigung;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Versandangaben;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Versandeintrag;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Versandkarte;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Zustand;
import jakarta.mail.Flags;
import jakarta.mail.Multipart;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Von der Karte bis zum Mailserver, über den Abholer und den Ausgang. Der Mailserver bricht ab, wo der Test es will. */
@SpringBootTest(properties = {"wuehlmaus.versand.takt=100ms", "wuehlmaus.abholer.takt=100ms"})
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class VersandTest {

    private static final String EMPFAENGER = "amt@example.com";

    @TempDir
    private static Path ablage;

    private static Testmailserver mailserver;
    private static Testsendeserver sendeserver;

    @BeforeAll
    static void starte() throws Exception {
        mailserver = new Testmailserver();
        sendeserver = new Testsendeserver(mailserver.zertifikat(), false);
    }

    @AfterAll
    static void beende() throws Exception {
        sendeserver.close();
        mailserver.close();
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
    private Zustellung zustellung;

    @Autowired
    private PostgreSQLContainer datenbank;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;
    private String marke;
    private MailFolder gesendet;
    private UUID postfach;

    @BeforeEach
    void beginne() throws Exception {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika");
        max = daten.person("Max");
        marke = UUID.randomUUID().toString().substring(0, 8);
        GreenMailUser konto = mailserver.konto(adresse());
        gesendet = mailserver.ordner(konto, "Gesendet");
        sendeserver.angenommen.clear();
        sendeserver.befehle.clear();
        sendeserver.abbruch = null;
        sendeserver.absage = null;
        sendeserver.absagetext = "550 5.7.1 Nein";
        sendeserver.danach = nachricht -> {};
        postfach = verbinde(erika, adresse());
        erlaube(erika, postfach, sendeserver.port(), 204);
    }

    @Test
    void eineBestaetigteEmailGehtGenauSoHinausUndLiegtUnterGesendetUndBeimDokument() throws Exception {
        UUID dokument = dokument("Bescheid Müll.pdf", "Inhalt " + marke);
        UUID id = lege(angaben("Grüße " + marke, "Hallo,\n.\nanbei der Bescheid.", dokument));

        Versandkarte karte = karte(id);
        assertThat(karte.absender()).isEqualTo(adresse());
        assertThat(karte.empfaenger()).isEqualTo(EMPFAENGER);
        assertThat(karte.anhaenge()).singleElement().satisfies(anhang -> {
            assertThat(anhang.name()).isEqualTo("Bescheid Müll.pdf");
            assertThat(anhang.dokument()).isEqualTo(daten.nummer(dokument));
        });
        assertThat(karte.zustand()).isEqualTo(Zustand.OFFEN);
        Thread.sleep(300);
        assertThat(sendeserver.angenommen).isEmpty();

        bestaetige(id, karte.pruefwert(), 204);
        warteBis(() -> assertThat(karte(id).kopie()).isTrue());

        assertThat(karte(id).zustand()).isEqualTo(Zustand.GESENDET);
        assertThat(sendeserver.angenommen).hasSize(1);
        assertThat(sendeserver.befehle).contains("MAIL FROM:<" + adresse() + ">", "RCPT TO:<" + EMPFAENGER + ">");
        var hinaus = Testmailserver.nachricht(sendeserver.angenommen.getFirst());
        assertThat(hinaus.getSubject()).isEqualTo("Grüße " + marke);
        var teile = (Multipart) hinaus.getContent();
        assertThat(teile.getBodyPart(0).getContent().toString().replace("\r\n", "\n"))
                .isEqualTo("Hallo,\n.\nanbei der Bescheid.\n");
        assertThat(teile.getBodyPart(1).getFileName()).isEqualTo("Bescheid Müll.pdf");
        assertThat(new String(teile.getBodyPart(1).getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                .isEqualTo("Inhalt " + marke);

        assertThat(gesendet.getMessages()).singleElement().satisfies(kopie -> {
            assertThat(kopie.getMimeMessage().getMessageID()).isEqualTo(hinaus.getMessageID());
            assertThat(kopie.isSet(Flags.Flag.SEEN)).isTrue();
        });
        String datei = new String(
                mockMvc.perform(get("/api/versand/{id}/datei", id).with(angemeldet(erika, Rolle.NUTZER)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray(),
                StandardCharsets.UTF_8);
        assertThat(datei.replace("\r\n", "\n")).isEqualTo(sendeserver.angenommen.getFirst());
        assertThat(zuDokument(erika, dokument)).extracting(Versandeintrag::id).containsExactly(id);
        daten.beschraenkeDokument(dokument, erika, max);
        assertThat(zuDokument(max, dokument)).isEmpty();

        // Ihre eigene Kopie liest die Wühlmaus nicht wieder als Beleg ein.
        sende(post("/api/postfaecher/{id}/abruf", postfach), null, 204);
        warteBis(() -> assertThat(
                        anzahl("select count(*) from postfach where id = ? and naechster_abruf_am > now()", postfach))
                .isOne());
        assertThat(anzahl("select count(*) from email where person_id = ?", erika))
                .isZero();
        sende(put("/api/versand/{id}", id), angaben("Anders", "Text"), 409);
        sende(delete("/api/versand/{id}", id), null, 409);
        bestaetige(id, karte.pruefwert(), 409);
    }

    @Test
    void ohneGueltigeBestaetigungLaesstSichNichtsSpeichern() throws Exception {
        UUID id = lege(angaben("Probe", "Text"));
        String pruefwert = karte(id).pruefwert();
        String einfuegen = """
                insert into sendung (id, karte_id, person_id, pruefwert, nachricht_id)
                values (gen_random_uuid(), ?, ?, ?, gen_random_uuid()::text)
                """;
        assertThatThrownBy(() -> alsDienst(
                        () -> jdbc.sql(einfuegen).params(id, erika, pruefwert).update()))
                .isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> Zugriff.alsPerson(
                        erika,
                        () -> jdbc.sql(einfuegen).params(id, erika, pruefwert).update()))
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> alsDienst(() -> bestaetigeSofort(id, pruefwert)))
                .hasStackTraceContaining("permission denied");

        assertThat(Zugriff.alsPerson(erika, () -> bestaetigeSofort(id, "falsch")))
                .isFalse();
        assertThat(Zugriff.alsPerson(erika, () -> bestaetigeSofort(id, null))).isFalse();
        assertThat(Zugriff.alsPerson(max, () -> bestaetigeSofort(id, pruefwert)))
                .isFalse();
        erlaube(erika, postfach, null, 204);
        assertThat(Zugriff.alsPerson(erika, () -> bestaetigeSofort(id, pruefwert)))
                .isFalse();
        assertThat(anzahl("select count(*) from sendung where karte_id = ?", id))
                .isZero();
        assertThat(sendeserver.angenommen).isEmpty();
    }

    @Test
    void eineGeaenderteKarteMussNeuBestaetigtWerden() throws Exception {
        UUID dokument = dokument("Brief.pdf", "Brief " + marke);
        UUID id = lege(angaben("Probe", "Text", dokument));
        List<Versandangaben> aenderungen = List.of(
                angaben("Andere", "Text", dokument),
                angaben("Andere", "Anderer Text", dokument),
                angaben("Andere", "Anderer Text"),
                new Versandangaben(postfach, null, "neu@example.com", "Andere", "Anderer Text", List.of(), null, null));
        for (Versandangaben aenderung : aenderungen) {
            String alt = karte(id).pruefwert();
            sende(put("/api/versand/{id}", id), aenderung, 204);
            assertThat(karte(id).pruefwert()).isNotEqualTo(alt);
            assertThat(Deutsch.ausFehler(bestaetige(id, alt, 409))).startsWith("An der E-Mail hat sich etwas");
        }
        bestaetige(id, null, 409);
        assertThat(anzahl("select count(*) from sendung where karte_id = ?", id))
                .isZero();
        assertThat(sendeserver.angenommen).isEmpty();
    }

    @Test
    void auchNeueWarnungenUndNeueAnhaengeVerlangenEineNeueBestaetigung() throws Exception {
        UUID dokument = dokument("Vertrag.pdf", "Vertrag " + marke);
        UUID id = lege(angaben("Probe", "Text", dokument));
        String alt = karte(id).pruefwert();
        assertThat(warnungen(id)).singleElement().asString().startsWith("Mit amt@example.com hattest du");
        daten.beschraenkeDokument(dokument, erika);
        bestaetige(id, alt, 409);
        assertThat(warnungen(id)).hasSize(2).last().asString().contains("nicht für alle sichtbar");

        String neu = karte(id).pruefwert();
        aendere("update datei set sha256 = sha256('anders') where dokument_id = ?", dokument);
        bestaetige(id, neu, 409);
        // Den Inhalt mit dieser Prüfsumme gibt es nicht, also geht auch danach nichts hinaus.
        bestaetige(id, karte(id).pruefwert(), 409);
        assertThat(sendeserver.angenommen).isEmpty();
    }

    @Test
    void warntVorAndererAdresseUndVorGespeichertenAngaben() throws Exception {
        aendere("""
                insert into email (postfach_id, schluessel, ergebnis, person_id, nur_fuer_mich, adresse, betreff, pfad, sha256,
                                   groesse)
                values (?, ?, 'aufgenommen', ?, true, 'service@example.com', 'AW: Antwort', 'x.eml', sha256('x'), 1)
                """, postfach, marke, erika);
        aendere(
                "insert into email_inhalt (email_id, nachricht_id) select id, '<x@y>' from email where schluessel = ?",
                marke);
        UUID email = alsDienst(() -> jdbc.sql("select id from email where schluessel = ?")
                .param(marke)
                .query(UUID.class)
                .single());
        UUID bekannt =
                lege(new Versandangaben(postfach, email, "Service@example.com", "Antwort", "Danke", null, null, null));
        assertThat(warnungen(bekannt)).isEmpty();

        UUID fremd = lege(new Versandangaben(
                postfach,
                email,
                "service@example.net",
                "Antwort",
                "Meine IBAN: DE02 1203 0000 0000 2020 51, Kunde KD-" + marke,
                null,
                null,
                null));
        assertThat(warnungen(fremd)).hasSize(3).first().asString().contains("kam von service@example.com");
        assertThat(warnungen(fremd).getLast()).contains("IBAN DE02 1203 0000 0000 2020 51");

        UUID dokument = daten.dokument(daten.ordner(null), erika);
        aendere("insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'textebene')", dokument, marke);
        aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, 1, 0, 8, 'nummer', 'Kundennummer', ?, ?, 'text')
                """, dokument, "KD-" + marke, "KD" + marke.toUpperCase());
        sende(
                put("/api/versand/{id}", fremd),
                new Versandangaben(
                        postfach, null, "service@example.com", "Antwort", "Kunde kd " + marke, null, null, null),
                204);
        assertThat(warnungen(fremd)).singleElement().asString().contains("Kundennummer KD-" + marke);

        // Ist sie einmal verschickt, gilt die Adresse als bekannt.
        UUID erste = lege(angaben("Eins", "Text"));
        assertThat(warnungen(erste)).hasSize(1);
        bestaetige(erste, karte(erste).pruefwert(), 204);
        warteBis(() -> assertThat(karte(erste).zustand()).isEqualTo(Zustand.GESENDET));
        assertThat(warnungen(lege(angaben("Zwei", "Text")))).isEmpty();
    }

    /** Bricht die Verbindung vor der Übergabe ab, ging sicher nichts hinaus. Danach ist nichts mehr sicher. */
    @ParameterizedTest
    @EnumSource(Stelle.class)
    void einAbbruchAnJederStelleFuehrtNieZuDoppeltemVersand(Stelle stelle) throws Exception {
        // Etwas Kleines läge schon ganz im Netz, bevor es der Abbruch mitten im Inhalt aufhält.
        UUID[] anhaenge =
                stelle == Stelle.INHALT ? new UUID[] {dokument("Gross.pdf", "x".repeat(20_000_000))} : new UUID[0];
        UUID id = lege(angaben("Probe " + marke, "Text", anhaenge));
        sendeserver.abbruch = stelle;
        bestaetige(id, karte(id).pruefwert(), 204);
        warteBis(() -> assertThat(karte(id).zustand()).isIn(Zustand.OFFEN, Zustand.UNKLAR));
        sendeserver.abbruch = null;

        if (stelle == Stelle.ANTWORT) {
            warteBis(() -> assertThat(versuche(id)).isPositive());
            assertThat(karte(id).zustand()).isEqualTo(Zustand.UNKLAR);
            nocheinmal();
            Thread.sleep(300);
            assertThat(sendeserver.angenommen).hasSize(1);
            bestaetige(id, karte(id).pruefwert(), 409);

            // Taucht sie doch noch im Postfach auf, ist es klar.
            Testmailserver.lege(gesendet, sendeserver.angenommen.getFirst());
            sende(post("/api/versand/{id}/suche", id), null, 204);
            warteBis(() -> assertThat(karte(id).zustand()).isEqualTo(Zustand.GESENDET));
            assertThat(sendeserver.angenommen).hasSize(1);
            assertThat(gesendet.getMessages()).hasSize(1);
        } else {
            assertThat(karte(id).zustand()).isEqualTo(Zustand.OFFEN);
            assertThat(karte(id).fehler()).isNotNull();
            nocheinmal();
            Thread.sleep(300);
            assertThat(sendeserver.angenommen).isEmpty();
            assertThat(
                            Files.exists(ablage.resolve("Intern/Verschickt"))
                                    ? Files.list(ablage.resolve("Intern/Verschickt"))
                                            .toList()
                                    : List.of())
                    .noneMatch(datei -> pfade(id).contains(datei.getFileName().toString()));
            bestaetige(id, karte(id).pruefwert(), 204);
            warteBis(() -> assertThat(karte(id).kopie()).isTrue());
            assertThat(sendeserver.angenommen).hasSize(1);
        }
    }

    /** Die Anwendung endet und beginnt neu, wo auch immer die Sendung gerade steht. */
    @Test
    void einAbsturzDerAnwendungFuehrtNieZuDoppeltemVersand() throws Exception {
        UUID nochNicht = halbFertig(false);
        zustellung.start();
        warteBis(() -> assertThat(karte(nochNicht).zustand()).isEqualTo(Zustand.OFFEN));
        assertThat(sendeserver.angenommen).isEmpty();

        UUID vielleicht = halbFertig(true);
        zustellung.start();
        warteBis(() -> assertThat(versuche(vielleicht)).isPositive());
        assertThat(karte(vielleicht).zustand()).isEqualTo(Zustand.UNKLAR);
        assertThat(sendeserver.angenommen).isEmpty();

        // Der Mailserver hatte sie schon und hat sie auch abgelegt.
        UUID doch = halbFertig(true);
        String id = alsDienst(() -> jdbc.sql("select nachricht_id from sendung where karte_id = ?")
                .param(doch)
                .query(String.class)
                .single());
        Testmailserver.lege(gesendet, "From: a@example.org\nMessage-ID: " + id + "\nSubject: Da\n\nText\n");
        zustellung.start();
        warteBis(() -> assertThat(karte(doch).zustand()).isEqualTo(Zustand.GESENDET));
        assertThat(sendeserver.angenommen).isEmpty();
        assertThat(gesendet.getMessages()).hasSize(1);

        // Bestätigt, aber noch nicht begonnen: Das geht nach dem Neustart hinaus, nach langer Zeit nicht mehr.
        zustellung.stop();
        UUID wartet = lege(angaben("Wartet", "Text"));
        bestaetige(wartet, karte(wartet).pruefwert(), 204);
        UUID alt = lege(angaben("Alt", "Text"));
        bestaetige(alt, karte(alt).pruefwert(), 204);
        alsBesitzer("update sendung set bestaetigt_am = now() - interval '2 hours' where karte_id = '" + alt + "'");
        zustellung.start();
        warteBis(() -> assertThat(karte(wartet).zustand()).isEqualTo(Zustand.GESENDET));
        warteBis(() -> assertThat(karte(alt).fehler()).isNotNull());
        assertThat(Deutsch.von(karte(alt).fehler())).startsWith("Seit deiner Bestätigung");
        assertThat(sendeserver.angenommen).hasSize(1);
    }

    @Test
    void keinZustandFuehrtZurueckUndUebergebenWirdNurEinmal() throws Exception {
        UUID id = halbFertig(true);
        assertThatThrownBy(() -> alsDienst(() -> jdbc.sql("update sendung set uebergabe_am = now() where karte_id = ?")
                        .param(id)
                        .update()))
                .hasStackTraceContaining("Von laeuft nach laeuft");
        aendere("update sendung set zustand = 'unklar' where karte_id = ?", id);
        for (String zustand : List.of("wartet", "laeuft", "gescheitert")) {
            assertThatThrownBy(() -> aendere(
                            "update sendung set zustand = '" + zustand + "', fehler = "
                                    + (zustand.equals("gescheitert") ? "'abgelehnt'" : "null") + " where karte_id = ?",
                            id))
                    .hasStackTraceContaining("geht es nicht");
        }
        assertThatThrownBy(() -> aendere("update versandkarte set text = 'Anders' where id = ?", id))
                .hasStackTraceContaining("schon bestätigt");
        zustellung.start();
    }

    @Test
    void eineAbsageDesMailserversMachtDieKarteWiederAuf() throws Exception {
        Map<Stelle, String> gruende = new HashMap<>(Map.of(
                Stelle.ABSENDER, "Der Mailserver lässt dich",
                Stelle.EMPFAENGER, "Der Mailserver nimmt diesen Empfänger",
                Stelle.DATEN, "Der Mailserver hat die E-Mail abgelehnt",
                Stelle.ANTWORT, "Der Mailserver hat die E-Mail abgelehnt"));
        for (var grund : gruende.entrySet()) {
            UUID id = lege(angaben("Probe", "Text"));
            sendeserver.absage = grund.getKey();
            bestaetige(id, karte(id).pruefwert(), 204);
            warteBis(() -> assertThat(karte(id).fehler())
                    .as("%s %s %s", grund.getKey(), karte(id).zustand(), sendeserver.befehle)
                    .isNotNull());
            assertThat(Deutsch.von(karte(id).fehler())).startsWith(grund.getValue());
            assertThat(karte(id).zustand()).isEqualTo(Zustand.OFFEN);
        }
        sendeserver.absage = Stelle.ANTWORT;
        sendeserver.absagetext = "552 5.3.4 Zu gross";
        UUID gross = lege(angaben("Probe", "Text"));
        bestaetige(gross, karte(gross).pruefwert(), 204);
        warteBis(() -> assertThat(karte(gross).fehler()).isNotNull());
        assertThat(Deutsch.von(karte(gross).fehler())).contains("zu groß");
        assertThat(sendeserver.angenommen).isEmpty();
        String neuigkeiten = mockMvc.perform(get("/api/neuigkeiten").with(angemeldet(erika, Rolle.NUTZER)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(neuigkeiten).contains("neuigkeit.versand");
    }

    @Test
    void legtDerServerDieKopieSelbstAbGibtEsKeineZweite() throws Exception {
        sendeserver.danach = nachricht -> {
            try {
                Testmailserver.lege(gesendet, nachricht);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        UUID id = lege(angaben("Probe", "Text"));
        bestaetige(id, karte(id).pruefwert(), 204);
        warteBis(() -> assertThat(karte(id).kopie()).isTrue());
        nocheinmal();
        Thread.sleep(300);
        assertThat(gesendet.getMessages()).hasSize(1);
    }

    @Test
    void sendenIstJePostfachEigensZuErlauben() throws Exception {
        String andere = "zweites-" + adresse();
        mailserver.konto(andere);
        UUID zweites = verbinde(erika, andere);
        var angaben = new Versandangaben(zweites, null, EMPFAENGER, "Probe", "Text", null, null, null);
        assertThat(Deutsch.ausFehler(sende(post("/api/versand"), angaben, 409)))
                .startsWith("Dieses Postfach darf nicht senden");
        erlaube(max, postfach, sendeserver.port(), 404);
        mockMvc.perform(post("/api/versand")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(angaben("Probe", "Text")))
                        .with(angemeldet(max, Rolle.VERWALTER))
                        .with(csrf()))
                .andExpect(status().isNotFound());

        // Der Server muss die Anmeldung annehmen, und verschickt wird dabei nichts.
        sendeserver.absage = Stelle.ANMELDUNG;
        sendeserver.absagetext = "535 5.7.8 Falsch";
        assertThat(Deutsch.ausFehler(erlaube(erika, zweites, sendeserver.port(), 422)))
                .contains("lehnt die Anmeldung ab");
        sendeserver.absage = null;
        erlaube(erika, zweites, sendeserver.port(), 204);
        assertThat(sendeserver.angenommen).isEmpty();
        assertThat(sendeserver.befehle).noneMatch(befehl -> befehl.startsWith("MAIL"));
        sende(post("/api/versand"), angaben, 200);

        try (var offen = new Testsendeserver(mailserver.zertifikat(), true)) {
            var starttls = new HashMap<String, Object>(Map.of(
                    "erlaubt", true, "rechner", "localhost", "port", offen.port(), "verschluesselung", "STARTTLS"));
            sende(put("/api/postfaecher/{id}/senden", zweites), starttls, 204);
            assertThat(offen.befehle).contains("STARTTLS");
            starttls.put("verschluesselung", "TLS");
            sende(put("/api/postfaecher/{id}/senden", zweites), starttls, 422);
        }
        // An einen anderen Rechner geht das hinterlegte Passwort nur, wenn jemand es noch einmal eingibt.
        assertThat(Deutsch.ausFehler(sende(
                        put("/api/postfaecher/{id}/senden", zweites),
                        Map.of("erlaubt", true, "rechner", "boese.example.com"),
                        400)))
                .startsWith("Gib das App-Passwort");

        sende(delete("/api/postfaecher/{id}", postfach), null, 204);
        assertThat(anzahl("select count(*) from postfach where id = ? and senden_erlaubt", postfach))
                .isZero();
    }

    @Test
    void nurEigeneKartenSindSichtbar() throws Exception {
        UUID id = lege(angaben("Probe", "Text"));
        for (var anfrage : List.of(
                get("/api/versand/{id}", id),
                delete("/api/versand/{id}", id),
                get("/api/versand/{id}/datei", id),
                post("/api/versand/{id}/suche", id))) {
            mockMvc.perform(anfrage.with(angemeldet(max, Rolle.VERWALTER)).with(csrf()))
                    .andExpect(status().isNotFound());
        }
        assertThat(alle(erika)).extracting(Versandeintrag::id).contains(id);
        assertThat(alle(max)).isEmpty();
        assertThat(Zugriff.<Long, RuntimeException>alsPerson(
                        max,
                        () -> jdbc.sql("select count(*) from versandkarte")
                                .query(Long.class)
                                .single()))
                .isZero();
        sende(delete("/api/versand/{id}", id), null, 204);
        assertThat(alle(erika)).isEmpty();
    }

    @Test
    void ungueltigeAngabenGehenNicht() throws Exception {
        for (String empfaenger :
                List.of("", "amt", "a@example.com, b@example.com", "Amt <a@example.com>", "a@b.c\nBcc: x@y.de")) {
            sende(
                    post("/api/versand"),
                    new Versandangaben(postfach, null, empfaenger, "Probe", "Text", null, null, null),
                    400);
        }
        sende(post("/api/versand"), angaben(" ", "Text"), 400);
        sende(post("/api/versand"), angaben("Probe", " "), 400);
        UUID umlaut = lege(new Versandangaben(
                postfach, null, "amt@müller.example", "Zeile\r\nBcc: x@example.com", "Text", null, null, null));
        assertThat(karte(umlaut).empfaenger()).isEqualTo("amt@xn--mller-kva.example");
        assertThat(karte(umlaut).betreff()).isEqualTo("Zeile Bcc: x@example.com");
    }

    /** Beim Empfänger entscheiden In-Reply-To, References und Betreff, zu welchem Verlauf sie gehört. */
    @Test
    void eineAntwortGehoertZumVerlaufUndGehtNurAusDemPostfachDerEmailHinaus() throws Exception {
        MailFolder posteingang = mailserver.ordner(mailserver.konto(adresse()), "INBOX");
        Testmailserver.lege(posteingang, """
                From: Amt <amt@example.com>
                Reply-To: Antworten <antwort@example.com>
                To: erika@example.org
                Subject: Re: Bescheid
                Date: Fri, 25 Dec 2026 10:00:00 +0100
                Message-ID: <drei-%1$s@example.com>
                References: <eins-%1$s@example.com>
                 <zwei-%1$s@example.org>
                Content-Type: multipart/mixed; boundary=a

                --a
                Content-Type: text/plain; charset=utf-8

                Bitte schicken Sie uns die Unterlagen.
                --a
                Content-Type: text/plain; name=Bescheid.txt
                Content-Disposition: attachment; filename=Bescheid.txt

                Bescheid %1$s
                --a--
                """.formatted(marke));
        sende(post("/api/postfaecher/{id}/abruf", postfach), null, 204);
        warteBis(() -> assertThat(anzahl("select count(*) from email where postfach_id = ?", postfach))
                .isOne());
        UUID email = alsDienst(() -> jdbc.sql("select id from email where postfach_id = ?")
                .param(postfach)
                .query(UUID.class)
                .single());
        var vorlage = json.readTree(sende(get("/api/emails/{id}/antwort", email), null, 200));
        assertThat(vorlage.get("empfaenger").asString()).isEqualTo("antwort@example.com");
        assertThat(vorlage.get("betreff").asString()).isEqualTo("Re: Bescheid");
        assertThat(vorlage.get("senden").asBoolean()).isTrue();
        assertThat(vorlage.get("text").asString()).contains("Bitte schicken Sie uns die Unterlagen.");

        String zweite = "zweites-" + adresse();
        mailserver.konto(zweite);
        UUID zweites = verbinde(erika, zweite);
        erlaube(erika, zweites, sendeserver.port(), 204);
        var ausAnderem = new Versandangaben(zweites, email, EMPFAENGER, "Re: Bescheid", "Text", null, null, null);
        assertThat(Deutsch.ausFehler(sende(post("/api/versand"), ausAnderem, 400)))
                .startsWith("Eine Antwort geht nur aus dem Postfach");

        UUID id = lege(new Versandangaben(
                postfach,
                email,
                "antwort@example.com",
                "Re: Bescheid",
                "Sie kommen bald. Ich zahle 500 Euro.",
                null,
                List.of("Ich zahle 500 Euro.", "Das steht nicht mehr da."),
                null));
        assertThat(karte(id).ergaenzt()).containsExactly("Ich zahle 500 Euro.");
        assertThat(warnungen(id))
                .hasSize(3)
                .anySatisfy(warnung -> assertThat(warnung).contains("kam von amt@example.com"))
                .last()
                .asString()
                .contains("nicht in deinem Auftrag", "Ich zahle 500 Euro.");
        bestaetige(id, karte(id).pruefwert(), 204);
        warteBis(() -> assertThat(karte(id).zustand()).isEqualTo(Zustand.GESENDET));
        var hinaus = Testmailserver.nachricht(sendeserver.angenommen.getFirst());
        assertThat(hinaus.getHeader("In-Reply-To")).containsExactly("<drei-" + marke + "@example.com>");
        assertThat(hinaus.getHeader("References", null).split("\\s+"))
                .containsExactly(
                        "<eins-" + marke + "@example.com>",
                        "<zwei-" + marke + "@example.org>",
                        "<drei-" + marke + "@example.com>");
        assertThat(hinaus.getSubject()).isEqualTo("Re: Bescheid");

        UUID anders = lege(
                new Versandangaben(postfach, email, "antwort@example.com", "Etwas anderes", "Text", null, null, null));
        assertThat(warnungen(anders)).anySatisfy(warnung -> assertThat(warnung).startsWith("Der Betreff ist ein"));
        sende(delete("/api/postfaecher/{id}", postfach), null, 204);
        sende(get("/api/emails/{id}/antwort", email), null, 404);
    }

    /** Eine bestätigte Sendung, deren Anwendung mittendrin endete. Die Zustellung steht danach still. */
    private UUID halbFertig(boolean uebergeben) throws Exception {
        zustellung.stop();
        UUID id = lege(angaben("Halb", "Text"));
        bestaetige(id, karte(id).pruefwert(), 204);
        aendere("update sendung set zustand = 'laeuft' where karte_id = ?", id);
        if (uebergeben) {
            aendere("update sendung set uebergabe_am = now() where karte_id = ?", id);
        }
        return id;
    }

    private boolean bestaetigeSofort(UUID karte, @Nullable String pruefwert) {
        return jdbc.sql(
                        "select bestaetige_versand(?, ?, gen_random_uuid(), gen_random_uuid()::text, 'x', sha256('x'), 1)")
                .params(karte, pruefwert)
                .query(Boolean.class)
                .single();
    }

    private List<String> pfade(UUID karte) {
        return alsDienst(() -> jdbc.sql("select id || '.eml' from sendung where karte_id = ?")
                .param(karte)
                .query(String.class)
                .list());
    }

    /** Alles, was von selbst wieder geschehen könnte, geschieht sofort. */
    private void nocheinmal() {
        aendere("update sendung set nachsehen_am = now() where person_id = ? and nachsehen_am is not null", erika);
        zustellung.siehNach();
    }

    private String adresse() {
        return "erika-" + marke + "@example.org";
    }

    private Versandangaben angaben(String betreff, String text, UUID... dokumente) {
        return new Versandangaben(
                postfach,
                null,
                EMPFAENGER,
                betreff,
                text,
                Arrays.stream(dokumente).map(daten::nummer).toList(),
                null,
                null);
    }

    private UUID dokument(String name, String inhalt) throws Exception {
        UUID dokument = daten.dokument(daten.ordner(null), erika);
        Path datei = ablage.resolve(marke).resolve(name);
        Files.createDirectories(datei.getParent());
        Files.writeString(datei, inhalt);
        byte[] summe = MessageDigest.getInstance("SHA-256").digest(inhalt.getBytes(StandardCharsets.UTF_8));
        aendere("""
                insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, mime)
                select ?, id, ?, ?, ?, 'application/pdf' from ablage
                """, dokument, marke + "/" + name, summe, inhalt.length());
        return dokument;
    }

    private UUID verbinde(UUID person, String adresse) throws Exception {
        sende(
                person,
                post("/api/postfaecher"),
                Map.of(
                        "adresse",
                        adresse,
                        "passwort",
                        Testmailserver.PASSWORT,
                        "nurFuerMich",
                        true,
                        "rechner",
                        "localhost",
                        "port",
                        mailserver.port(),
                        "verschluesselung",
                        "TLS"),
                204);
        return alsDienst(() -> jdbc.sql("select id from quelle where name = ? and person_id = ?")
                .params(adresse, person)
                .query(UUID.class)
                .single());
    }

    /** @param port {@code null}, um es zu verbieten */
    private String erlaube(UUID person, UUID postfach, @Nullable Integer port, int erwartet) throws Exception {
        return sende(
                person,
                put("/api/postfaecher/{id}/senden", postfach),
                port == null
                        ? Map.of("erlaubt", false)
                        : Map.of("erlaubt", true, "rechner", "localhost", "port", port, "verschluesselung", "TLS"),
                erwartet);
    }

    private UUID lege(Versandangaben angaben) throws Exception {
        return UUID.fromString(json.readTree(sende(post("/api/versand"), angaben, 200))
                .get("id")
                .asString());
    }

    private String bestaetige(UUID id, @Nullable String pruefwert, int erwartet) throws Exception {
        return sende(post("/api/versand/{id}/bestaetigung", id), new Versandbestaetigung(pruefwert), erwartet);
    }

    private Versandkarte karte(UUID id) throws Exception {
        return lies(erika, get("/api/versand/{id}", id), Versandkarte.class);
    }

    private List<String> warnungen(UUID id) throws Exception {
        return karte(id).warnungen().stream().map(Deutsch::von).toList();
    }

    private List<Versandeintrag> alle(UUID person) throws Exception {
        return List.of(lies(person, get("/api/versand"), Versandeintrag[].class));
    }

    private List<Versandeintrag> zuDokument(UUID person, UUID dokument) throws Exception {
        return List.of(lies(person, get("/api/dokumente/{n}/versand", daten.nummer(dokument)), Versandeintrag[].class));
    }

    private <T> T lies(UUID person, MockHttpServletRequestBuilder anfrage, Class<T> art) throws Exception {
        return json.readValue(
                mockMvc.perform(anfrage.with(angemeldet(person, Rolle.NUTZER)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8),
                art);
    }

    private String sende(MockHttpServletRequestBuilder anfrage, @Nullable Object inhalt, int erwartet)
            throws Exception {
        return sende(erika, anfrage, inhalt, erwartet);
    }

    private String sende(UUID person, MockHttpServletRequestBuilder anfrage, @Nullable Object inhalt, int erwartet)
            throws Exception {
        if (inhalt != null) {
            anfrage.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt));
        }
        return mockMvc.perform(anfrage.with(angemeldet(person, Rolle.NUTZER)).with(csrf()))
                .andExpect(status().is(erwartet))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private int versuche(UUID karte) {
        return (int) anzahl("select sum(versuche) from sendung where karte_id = ?", karte);
    }

    private long anzahl(String abfrage, Object... werte) {
        return alsDienst(() -> jdbc.sql(abfrage).params(werte).query(Long.class).single());
    }

    private void aendere(String befehl, Object... werte) {
        alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }

    private void alsBesitzer(String befehl) throws Exception {
        try (var verbindung = DriverManager.getConnection(
                        datenbank.getJdbcUrl(), datenbank.getUsername(), datenbank.getPassword());
                var anweisung = verbindung.createStatement()) {
            anweisung.executeUpdate(befehl);
        }
    }

    private static <T> T alsDienst(Supplier<T> arbeit) {
        return Zugriff.alsDienst(arbeit::get);
    }

    private interface Pruefung {
        void pruefe() throws Exception;
    }

    private static void warteBis(Pruefung pruefung) throws Exception {
        long ende = System.nanoTime() + Duration.ofSeconds(20).toNanos();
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
