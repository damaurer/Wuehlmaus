package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtregel;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtziel;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Einzelheiten;
import io.github.damaurer.wuehlmaus.dokumente.Einordnungen.Zustand;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Ruecknahme;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufseintrag;
import io.github.damaurer.wuehlmaus.dokumente.Verlauf.Verlaufsseite;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Dateistand;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Titelstand;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import io.github.damaurer.wuehlmaus.fakten.Angabenpruefung;
import io.github.damaurer.wuehlmaus.fakten.Bezahlung;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen.Inhaber;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen.Wem;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufaktion;
import io.github.damaurer.wuehlmaus.personen.Person;
import io.github.damaurer.wuehlmaus.steuern.Belegaktion;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pflichttests: Was sich an einem Dokument ändert, steht im Verlauf, und niemand erfährt daraus etwas über ein
 * Dokument, das er nicht sehen darf. Was die Wühlmaus von selbst tut, prüfen VorschlaegeTest und EingangTest.
 *
 * <p>Eine neue {@link Aktionsart} und eine neue Adresse, die etwas ändert, brauchen hier ein Beispiel, sonst
 * schlägt der Test fehl.
 */
@SpringBootTest(properties = "wuehlmaus.auftraege.nachfrage=50ms")
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class VerlaufTest {

    /** Ändert etwas, aber an keinem Dokument. Dazu kommt, was in {@link RechteTest#OHNE_DOKUMENTE} steht. */
    private static final Set<String> KEIN_DOKUMENT = Set.of(
            "PUT /api/regeln/{id}",
            "PUT /api/regeln/{id}/aktiv",
            "POST /api/papierregeln/{id}/entfernung",
            "POST /api/dokumente/{nummer}/beschraenkung/vorschau",
            "POST /api/dokumente/{nummer}/kontoexport/vorschau",
            // Gilt für alle Exporte einer Bank.
            "PUT /api/dokumente/{nummer}/kontoexport/spalten",
            // Was jemand in ein Formular schreibt, geht andere erst etwas an, wenn es fertig ist, siehe FormulareTest.
            "PUT /api/dokumente/{nummer}/formular/felder/{nr}",
            "PUT /api/dokumente/{nummer}/formular/felder/{nr}/lage",
            "DELETE /api/dokumente/{nummer}/formular/felder/{nr}/lage",
            "POST /api/dokumente/{nummer}/formular/felder",
            // Erst der Versand ändert etwas am Dokument.
            "POST /api/dokumente/{nummer}/formular/versand",
            // Auch was jemand in ein Schreiben einträgt, sieht sonst niemand, siehe SchreibenversandTest.
            "PUT /api/dokumente/{nummer}/schreiben/{art}/felder/{feld}",
            "DELETE /api/dokumente/{nummer}/schreiben/{art}/felder",
            "POST /api/dokumente/{nummer}/schreiben/{art}/versand",
            // Die Notfallmappe geht nur ihre Person etwas an, siehe NotfallmappenTest.
            "PUT /api/dokumente/{nummer}/notfallmappe",
            "POST /api/ordner/{id}/beschraenkung/vorschau",
            // Was für einen Ordner gilt, steht am Dokument, siehe BeschraenkungenTest.
            "PUT /api/ordner/{id}/beschraenkung",
            "PUT /api/verantwortliche/ordner/{id}",
            // Danach gibt es das Dokument und damit seinen Verlauf erst einmal nicht mehr, siehe PapierkorbTest.
            "DELETE /api/dokumente/{nummer}",
            "POST /api/papierkorb/{nummer}/wiederherstellung",
            "DELETE /api/papierkorb/{nummer}",
            // Liest die Datei nur noch einmal. Was dabei herauskommt, hat seine eigenen Einträge.
            "POST /api/einlesen/gescheitert/{id}/versuch");

    @TempDir
    private static Path ablage;

    @DynamicPropertySource
    static void ordner(DynamicPropertyRegistry angaben) {
        angaben.add("wuehlmaus.ablage", ablage::toString);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private TransactionTemplate transaktion;

    @Autowired
    private Dokumente dokumente;

    @Autowired
    private Zuordnungen zuordnungen;

    @Autowired
    private Kategorien kategorien;

    @Autowired
    private Protokoll protokoll;

    @Autowired
    private Faktenauskunft fakten;

    @Autowired
    private Titelaenderung titelaenderung;

    @Autowired
    private Verschieben verschieben;

    @Autowired
    private Zuruecklegen zuruecklegen;

    @Autowired
    private Angabenpruefung angabenpruefung;

    @Autowired
    private Umhaengen umhaengen;

    @Autowired
    private Beschraenkungen beschraenkungen;

    @Autowired
    private Abheften abheften;

    @Autowired
    private Notizen notizen;

    @Autowired
    private Notizaktionen.Aendern notizaenderung;

    @Autowired
    private Fristen fristen;

    @Autowired
    private Bezahlung bezahlung;

    @Autowired
    private Belegaktion belegaktion;

    @Autowired
    private Kaufaktion kaufaktion;

    @Autowired
    private List<Aktionsart<?>> aktionsarten;

    @Autowired
    private List<Verlaufsart<?>> verlaufsarten;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping adressen;

    private Testdokumente daten;
    private UUID erika;
    private UUID max;

    @BeforeEach
    void legeAn() {
        daten = new Testdokumente(jdbc);
        erika = daten.person("Erika " + UUID.randomUUID());
        max = daten.person("Max " + UUID.randomUUID());
    }

    @Test
    void jedeAktionStehtImVerlaufUndIhreRuecknahmeAuch() throws Exception {
        Map<String, Supplier<Plan<?>>> beispiele = new HashMap<>(Map.of(
                "rechnung_bezahlt",
                () -> {
                    UUID rechnung = dokument();
                    daten.aendere("""
                            insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                            values (?, 1, 0, 1, 'frist', 'Zahlbar bis', '09.03.2031', '2031-03-09', 'text')
                            """, rechnung);
                    return bezahlung.plane(
                            erika,
                            fristen.zahlungen(erika, daten.nummer(rechnung)).getFirst());
                },
                "titel_aendern",
                () -> titelaenderung.plane(kopf(dokument()), "Neuer Titel"),
                "dokument_verschieben",
                () -> verschieben.plane(
                        erika, kopf(eingeordnet("Bank")), new Verschieben.Ziel(new Besitz(max), null, null)),
                "datei_zuruecklegen",
                () -> zuruecklegen.plane(erika, kopf(mitUmgezogenerDatei())),
                "notiz_aendern",
                () -> notizaenderung.plane(kopf(notiz()), "Er liegt bei der Bank."),
                "angabe_pruefen",
                () -> angabenpruefung.plane(fakt(dokument()), "K-4712"),
                "nummer_umhaengen",
                () -> umhaengen.plane(
                        erika, fakt(dokument()), new Inhaber(Wem.PERSONEN, List.of(max)), false, "Beispiel"),
                "beschraenkung_aendern",
                () -> beschraenkungen.plane(
                        erika,
                        List.of(Sichtziel.dokument(dokument())),
                        new Sichtregel(true, List.of(erika), List.of()),
                        null),
                "steuerbeleg",
                () -> belegaktion.plane(kopf(dokument()), false),
                "papier_abheften",
                () -> abheften.plane(List.of(kopf(dokument())), Originalzustand.VERNICHTET)));
        beispiele.put("kauf", () -> kaufaktion.planeKauf(kopf(dokument()), true));
        assertThat(aktionsarten)
                .extracting(Aktionsart::name)
                // Betrifft kein Dokument, oder es gibt davor oder danach keines. Siehe NotizenTest, PapierkorbTest und
                // StammdatenTest.
                .filteredOn(art -> !Set.of(
                                "stammdatum_eintragen",
                                "quelle_schalten",
                                "notiz_anlegen",
                                "notiz_loeschen",
                                "dokument_loeschen",
                                // Das weiß nur die Person selbst, siehe FormularAendernTest.
                                "formularfelder_aendern")
                        .contains(art))
                .containsExactlyInAnyOrderElementsOf(beispiele.keySet());

        for (var beispiel : beispiele.entrySet()) {
            Plan<?> plan = alsPerson(erika, beispiel.getValue());
            UUID dokument = plan.dokumente().iterator().next();
            int vorher = verlauf(erika, dokument).size();

            fuehreAus(plan, true);
            warteBis(() -> verlauf(erika, dokument).size() == vorher + 1);
            Verlaufseintrag hin = verlauf(erika, dokument).getFirst();
            assertThat(hin.person()).as(beispiel.getKey()).startsWith("Erika");

            fuehreAus(plan, false);
            warteBis(() -> verlauf(erika, dokument).size() == vorher + 2);
            List<Verlaufseintrag> danach = verlauf(erika, dokument);
            assertThat(danach.get(1).id()).isEqualTo(hin.id());
            if (beispiel.getKey().equals("datei_zuruecklegen")) {
                // Das nimmt selbst schon einen Umzug zurück. Danach liegt die Datei wieder dort.
                assertThat(satz(hin)).startsWith("Rückgängig gemacht: Datei umgezogen");
                assertThat(danach.getFirst().ruecknahme()).isEqualTo(Ruecknahme.MOEGLICH);
                continue;
            }
            assertThat(hin.ruecknahme()).as(beispiel.getKey()).isEqualTo(Ruecknahme.MOEGLICH);
            assertThat(danach.get(1).ruecknahme()).as(beispiel.getKey()).isEqualTo(Ruecknahme.ERLEDIGT);
            assertThat(satz(danach.getFirst())).isEqualTo("Rückgängig gemacht: " + satz(hin));

            // Auch das lässt sich zurücknehmen, und dann ist alles wie nach der Änderung.
            nimmZurueck(erika, dokument, danach.getFirst(), 204);
            danach = verlauf(erika, dokument);
            assertThat(danach).hasSize(vorher + 3);
            assertThat(danach.getFirst().ruecknahme()).as(beispiel.getKey()).isEqualTo(Ruecknahme.MOEGLICH);
        }
    }

    @Test
    void jedeAdresseDieEinDokumentAendertSchreibtEinenEintrag() throws Exception {
        Map<String, Aufruf> beispiele = new HashMap<>(Map.of(
                "PUT /api/dokumente/{nummer}/angaben",
                () -> {
                    UUID dokument = dokument();
                    daten.aendere(
                            "insert into textstand (dokument_id, sha256, ergebnis, unvollstaendig) values (?, sha256('a'), 'beschaedigt', false)",
                            dokument);
                    return new Beispiel(
                            dokument,
                            put("/api/dokumente/" + daten.nummer(dokument) + "/angaben"),
                            Map.of("titel", "Alter Brief", "kategorie", "Bank"));
                },
                "PUT /api/notizen/{nummer}",
                () -> {
                    UUID notiz = notiz();
                    return new Beispiel(
                            notiz,
                            put("/api/notizen/" + daten.nummer(notiz)),
                            Map.of("bisher", kopf(notiz).notiz(), "text", "Er liegt bei der Bank."));
                },
                "PUT /api/dokumente/{nummer}/fakten/{id}/pruefung",
                () -> {
                    UUID dokument = dokument();
                    return new Beispiel(dokument, put(faktadresse(dokument) + "/pruefung"), Map.of("wert", "K-4712"));
                },
                "PUT /api/dokumente/{nummer}/fakten/{id}/inhaber",
                () -> {
                    UUID dokument = dokument();
                    return new Beispiel(dokument, put(faktadresse(dokument) + "/inhaber"), Map.of("wem", "NIEMAND"));
                },
                "PUT /api/dokumente/{nummer}/beschraenkung",
                () -> {
                    UUID dokument = dokument();
                    return new Beispiel(
                            dokument,
                            put("/api/dokumente/" + daten.nummer(dokument) + "/beschraenkung"),
                            Map.of(
                                    "vorher",
                                    Sichtregel.OFFEN,
                                    "nachher",
                                    new Sichtregel(true, List.of(erika), List.of())));
                },
                "PUT /api/dokumente/{nummer}/original",
                () -> {
                    UUID dokument = dokument();
                    return new Beispiel(
                            dokument,
                            put("/api/dokumente/" + daten.nummer(dokument) + "/original"),
                            Map.of("zustand", "VERNICHTET"));
                },
                "POST /api/dokumente/{nummer}/bewegungen/{bewegung}/ruecknahme",
                () -> {
                    UUID dokument = mitUmgezogenerDatei();
                    UUID bewegung = alsPerson(erika, () -> dokumente.bewegungen(erika, dokument))
                            .getFirst()
                            .id();
                    return new Beispiel(
                            dokument,
                            post("/api/dokumente/" + daten.nummer(dokument) + "/bewegungen/" + bewegung
                                    + "/ruecknahme"),
                            Map.of());
                },
                "POST /api/dokumente/{nummer}/verlauf/{eintrag}/ruecknahme",
                () -> {
                    UUID dokument = dokument();
                    benenneUm(dokument, "Neuer Titel");
                    UUID eintrag = verlauf(erika, dokument).getFirst().id();
                    return new Beispiel(
                            dokument,
                            post("/api/dokumente/" + daten.nummer(dokument) + "/verlauf/" + eintrag + "/ruecknahme"),
                            Map.of());
                },
                "POST /api/vorschlaege/bestaetigung",
                () -> {
                    UUID dokument = eingeordnet("Bank");
                    return new Beispiel(
                            dokument,
                            post("/api/vorschlaege/bestaetigung"),
                            Map.of("dokumente", List.of(auswahl(dokument))));
                },
                "POST /api/dokumente/verschiebung",
                () -> {
                    UUID dokument = eingeordnet("Bank");
                    return new Beispiel(
                            dokument,
                            post("/api/dokumente/verschiebung"),
                            Map.of("dokumente", List.of(auswahl(dokument)), "kategorie", "Energie"));
                }));
        beispiele.put("POST /api/abheften", () -> {
            UUID dokument = dokument();
            return new Beispiel(
                    dokument,
                    post("/api/abheften"),
                    Map.of("zustand", "VERNICHTET", "dokumente", List.of(Map.of("nummer", daten.nummer(dokument)))));
        });
        beispiele.put("PUT /api/dokumente/{nummer}/fristen/{angabe}/erledigt", () -> {
            UUID dokument = dokument();
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/fristen/" + frist(dokument) + "/erledigt"),
                    Map.of("erledigt", true));
        });
        beispiele.put("PUT /api/dokumente/{nummer}/bereitstellung", () -> {
            UUID dokument = dokument();
            daten.aendere("""
                    insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                    values (?, 1, 0, 1, 'bescheiddatum', '09.03.2026', '2026-03-09', 'text')
                    """, dokument);
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/bereitstellung"),
                    Map.of("tag", "2026-03-10"));
        });
        beispiele.put("PUT /api/vertraege/{nummer}/angaben", () -> {
            UUID dokument = vertrag();
            return new Beispiel(
                    dokument,
                    put("/api/vertraege/" + daten.nummer(dokument) + "/angaben"),
                    Map.of("kosten", Map.of("betrag", 9.9, "takt", "MONAT")));
        });
        beispiele.put("PUT /api/vertraege/{nummer}/frist", () -> {
            UUID dokument = vertrag();
            return new Beispiel(
                    dokument, put("/api/vertraege/" + daten.nummer(dokument) + "/frist"), Map.of("alsFrist", true));
        });
        beispiele.put("PUT /api/erwartungen/{nummer}", () -> {
            UUID dokument = erwartetes();
            return new Beispiel(dokument, put("/api/erwartungen/" + daten.nummer(dokument)), Map.of("erinnern", false));
        });
        beispiele.put("PUT /api/erwartungen/{nummer}/entfallen", () -> {
            UUID dokument = erwartetes();
            return new Beispiel(
                    dokument,
                    put("/api/erwartungen/" + daten.nummer(dokument) + "/entfallen"),
                    Map.of(
                            "tag",
                            LocalDate.now()
                                    .minusMonths(2)
                                    .withDayOfMonth(5)
                                    .plusMonths(1)
                                    .toString(),
                            "entfallen",
                            true));
        });
        beispiele.put("PUT /api/dokumente/{nummer}/kauf", () -> {
            UUID dokument = dokument();
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/kauf"),
                    Map.of("wunsch", "AUFNEHMEN", "name", "Waschmaschine", "garantieBis", "2027-02-16"));
        });
        // Im Verlauf steht es bei der Unterlage.
        beispiele.put("PUT /api/dokumente/{nummer}/kauf/unterlagen/{unterlage}", () -> {
            UUID beleg = dokument();
            daten.aendere("insert into kauf (dokument_id, wunsch) values (?, 'aufnehmen')", beleg);
            UUID unterlage = dokument();
            return new Beispiel(
                    unterlage,
                    put("/api/dokumente/" + daten.nummer(beleg) + "/kauf/unterlagen/" + daten.nummer(unterlage)),
                    Map.of("passt", true));
        });
        beispiele.put("PUT /api/dokumente/{nummer}/steuerbeleg", () -> {
            UUID dokument = dokument();
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/steuerbeleg"),
                    Map.of("wunsch", "AUFNEHMEN", "thema", "SPENDEN", "jahr", 2025, "betrag", 10));
        });
        beispiele.put("PUT /api/dokumente/{nummer}/steuerbeleg/nachfolger", () -> {
            UUID dokument = dokument();
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/steuerbeleg/nachfolger"),
                    Map.of("erwartet", false));
        });
        beispiele.put("PUT /api/dokumente/{nummer}/vertrag", () -> {
            UUID dokument = dokument();
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/vertrag"),
                    Map.of("zuordnung", "EIGENER"));
        });
        beispiele.put("PUT /api/dokumente/{nummer}/zahlung", () -> {
            UUID dokument = dokument();
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/zahlung"),
                    Map.of("empfaenger", "Blumenladen", "iban", "DE02120300000000202051", "betrag", 89.5));
        });
        beispiele.put("PUT /api/dokumente/{nummer}/buchungen/{vorgang}", () -> {
            UUID dokument = dokument();
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/buchungen/" + kontoexport()),
                    Map.of("passt", true));
        });
        beispiele.put("PUT /api/dokumente/{nummer}/formular", () -> {
            UUID dokument = dokument();
            daten.aendere("""
                    insert into formular (dokument_id, sha256, gesperrt, unvollstaendig, text, zugeordnet, zugeordnet_am)
                    values (?, sha256('x'), false, false, '', true, now())
                    """, dokument);
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/formular"),
                    Map.of("erledigt", true, "fassung", false, "trotzdem", false));
        });
        beispiele.put("POST /api/dokumente/{nummer}/schreiben/{art}/ablage", () -> {
            UUID dokument = dokument();
            daten.aendere("insert into absender (name) values ('Stadtwerke') on conflict do nothing");
            daten.aendere(
                    "update dokument set absender_id = (select id from absender where name = 'Stadtwerke') where id = ?",
                    dokument);
            daten.aendere("""
                    insert into schreibeneintrag (dokument_id, person_id, art, feld, wert)
                    values (?, ?, 'reklamation', 'ANLIEGEN', 'Zu viel berechnet.')
                    """, dokument, erika);
            return new Beispiel(
                    dokument,
                    post("/api/dokumente/" + daten.nummer(dokument) + "/schreiben/REKLAMATION/ablage"),
                    Map.of());
        });
        beispiele.put("PUT /api/dokumente/{nummer}/kontoexport", () -> {
            UUID dokument = kontoexport();
            return new Beispiel(
                    dokument,
                    put("/api/dokumente/" + daten.nummer(dokument) + "/kontoexport"),
                    Map.of("kontoexport", false));
        });
        Set<String> bekannt = new TreeSet<>(beispiele.keySet());
        bekannt.addAll(KEIN_DOKUMENT);
        bekannt.addAll(RechteTest.OHNE_DOKUMENTE);
        assertThat(aenderndeAdressen()).isSubsetOf(bekannt);

        for (var beispiel : beispiele.entrySet()) {
            Beispiel aufruf = beispiel.getValue().bereiteVor();
            int vorher = verlauf(erika, aufruf.dokument()).size();
            sende(erika, aufruf.anfrage(), aufruf.inhalt(), 204);
            warteBis(() -> verlauf(erika, aufruf.dokument()).size() == vorher + 1);
            assertThat(verlauf(erika, aufruf.dokument()).getFirst().person())
                    .as(beispiel.getKey())
                    .startsWith("Erika");
        }
    }

    @Test
    void zurueckGehtEsNurVomNeuestenAn() throws Exception {
        UUID dokument = dokument();
        String anfang = kopf(dokument).titel();
        benenneUm(dokument, "B");
        benenneUm(dokument, "C");
        Verlaufseintrag nachC = verlauf(erika, dokument).getFirst();
        Verlaufseintrag nachB = verlauf(erika, dokument).getLast();
        assertThat(nachB.ruecknahme()).isEqualTo(Ruecknahme.GEHT_NICHT);
        assertThat(Deutsch.von(nachB.grund())).startsWith("Es gibt eine neuere Änderung");
        assertThat(Deutsch.ausFehler(nimmZurueck(erika, dokument, nachB, 412))).startsWith("Es gibt eine neuere");
        assertThat(kopf(dokument).titel()).isEqualTo("C");

        nimmZurueck(erika, dokument, nachC, 204);
        assertThat(kopf(dokument).titel()).isEqualTo("B");
        assertThat(ruecknahmen(dokument))
                .containsExactly(Ruecknahme.MOEGLICH, Ruecknahme.ERLEDIGT, Ruecknahme.MOEGLICH);
        assertThat(Deutsch.ausFehler(nimmZurueck(erika, dokument, nachC, 412))).contains("schon rückgängig gemacht");

        nimmZurueck(erika, dokument, nachB, 204);
        assertThat(kopf(dokument).titel()).isEqualTo(anfang);
        assertThat(ruecknahmen(dokument))
                .containsExactly(Ruecknahme.MOEGLICH, Ruecknahme.NIE, Ruecknahme.ERLEDIGT, Ruecknahme.ERLEDIGT);
        nimmZurueck(erika, dokument, verlauf(erika, dokument).getFirst(), 204);
        assertThat(kopf(dokument).titel()).isEqualTo("B");
    }

    @Test
    void wasInzwischenAndersIstBleibtStehen() throws Exception {
        UUID dokument = dokument();
        benenneUm(dokument, "B");
        daten.aendere("update dokument set titel = 'Neu gelesen' where id = ?", dokument);
        Verlaufseintrag eintrag = verlauf(erika, dokument).getFirst();
        assertThat(Deutsch.von(eintrag.grund())).startsWith("Inzwischen");
        nimmZurueck(erika, dokument, eintrag, 412);
        assertThat(kopf(dokument).titel()).isEqualTo("Neu gelesen");
    }

    @Test
    void ausDerZeitVorDemVerlaufGehtNichtsZurueck() throws Exception {
        UUID dokument = eingeordnet("Bank");
        UUID ordner = daten.neu("select ordner_id from dokument where id = ?", dokument);
        for (String[] alt : new String[][] {
            {"dokument_umbenannt", "{\"dokument\": 1, \"titel\": \"Alt\"}"},
            {"dokument_ergaenzt", "{\"dokument\": 1, \"titel\": \"Alt\"}"},
            {"einordnung_bestaetigt", "{\"dokument\": 1, \"ordner\": \"" + ordner + "\"}"},
            {"dokument_verschoben", "{\"dokument\": 1, \"ordner\": \"" + ordner + "\"}"},
            {"angabe_geprueft", "{\"dokument\": 1, \"art\": \"iban\", \"geprueft\": true}"},
            {"nummer_zugeordnet", "{\"dokument\": 1, \"art\": \"iban\", \"wem\": \"personen\"}"}
        }) {
            daten.aendere(
                    "insert into protokoll (person_id, art, dokument_id, nachher) values (?, ?, ?, ?::jsonb)",
                    erika,
                    alt[0],
                    dokument,
                    alt[1]);
        }
        assertThat(verlauf(erika, dokument)).hasSize(7).allSatisfy(eintrag -> {
            assertThat(satz(eintrag)).isNotBlank();
            assertThat(eintrag.ruecknahme()).isIn(Ruecknahme.GEHT_NICHT, Ruecknahme.NIE);
        });
    }

    @Test
    void ueberVerborgeneDokumenteSchweigtDerVerlaufAuchZuEigenenAenderungen() throws Exception {
        UUID dokument = dokument();
        sende(max, put(faktadresse(dokument) + "/pruefung"), Map.of("wert", "K-1"), 204);
        Verlaufseintrag eintrag = verlauf(max, dokument).getFirst();
        assertThat(gesamt(max, "alle=true").eintraege()).contains(eintrag);

        daten.beschraenkeDokument(dokument, erika);
        assertThat(gesamt(max, "alle=true").eintraege())
                .extracting(Verlaufseintrag::nummer)
                .doesNotContain(daten.nummer(dokument));
        sende(max, get("/api/verlauf?dokument=" + daten.nummer(dokument)), null, 404);
        nimmZurueck(max, dokument, eintrag, 404);
        assertThat(Zugriff.alsPerson(
                        max,
                        () -> jdbc.sql("select count(*) from protokoll where id = ?")
                                .param(eintrag.id())
                                .query(Long.class)
                                .single()))
                .isZero();
        // Wer es noch sieht, sieht auch, wer etwas geändert hat, und darf es zurücknehmen.
        assertThat(verlauf(erika, dokument).getFirst().person()).startsWith("Max");
        nimmZurueck(erika, dokument, eintrag, 204);
    }

    @Test
    void einEintragLaesstSichNurAnSeinemDokumentZuruecknehmen() throws Exception {
        UUID dokument = dokument();
        benenneUm(dokument, "B");
        nimmZurueck(erika, dokument(), verlauf(erika, dokument).getFirst(), 404);
        assertThat(kopf(dokument).titel()).isEqualTo("B");
    }

    @Test
    void sehenEsDanachMehrFragtDieAppNach() throws Exception {
        UUID dokument = eingeordnet("Gesundheit");
        daten.beschraenkeOrdner(daten.neu("select ordner_id from dokument where id = ?", dokument), erika);
        verschiebe(dokument, Map.of("kategorie", "Bank", "sichtBestaetigt", true));
        nimmZurueck(erika, dokument, verlauf(erika, dokument).getFirst(), 204);
        assertThat(einzelheiten(dokument).ordner()).contains("Gesundheit");

        Verlaufseintrag ruecknahme = verlauf(erika, dokument).getFirst();
        assertThat(Deutsch.ausFehler(nimmZurueck(erika, dokument, ruecknahme, 409)))
                .startsWith("Danach können auch ");
        assertThat(einzelheiten(dokument).ordner()).contains("Gesundheit");
        sende(erika, ruecknahme(dokument, ruecknahme), Map.of("sichtBestaetigt", true), 204);
        assertThat(einzelheiten(dokument).ordner()).contains("Bank");
    }

    @Test
    void eineZurueckgenommeneBestaetigungIstWiederEinVorschlag() throws Exception {
        UUID dokument = eingeordnet("Bank");
        var vorher = einzelheiten(dokument).einordnung();
        sende(erika, post("/api/vorschlaege/bestaetigung"), Map.of("dokumente", List.of(auswahl(dokument))), 204);
        nimmZurueck(erika, dokument, verlauf(erika, dokument).getFirst(), 204);
        assertThat(einzelheiten(dokument).einordnung()).isEqualTo(vorher);
        nimmZurueck(erika, dokument, verlauf(erika, dokument).getFirst(), 204);
        assertThat(einzelheiten(dokument).einordnung().zustand()).isEqualTo(Zustand.BESTAETIGT);

        // Danach verschoben: Erst muss das Verschieben zurück.
        verschiebe(dokument, Map.of("kategorie", "Energie"));
        assertThat(ruecknahmen(dokument))
                .containsExactly(
                        Ruecknahme.MOEGLICH, Ruecknahme.NIE, Ruecknahme.NIE, Ruecknahme.GEHT_NICHT, Ruecknahme.NIE);
        nimmZurueck(erika, dokument, verlauf(erika, dokument).getFirst(), 204);
        assertThat(einzelheiten(dokument).einordnung().zustand()).isEqualTo(Zustand.BESTAETIGT);
        assertThat(einzelheiten(dokument).ordner()).contains("Bank");
        // Was die Wühlmaus getan hat, ändert man am Dokument.
        assertThat(verlauf(erika, dokument).getLast().ruecknahme()).isEqualTo(Ruecknahme.NIE);
    }

    @Test
    void dieGesamteListeLaesstSichFilternUndBlaettern() throws Exception {
        UUID eigenes = eingeordnet("Bank");
        UUID fremdes = dokument();
        daten.aendere("insert into dokument_besitzer values (?, ?)", fremdes, max);
        int anzahl = Verlauf.JE_SEITE + 3;
        for (int i = 0; i < anzahl; i++) {
            trageEin(eigenes, Verlaufsarten.UMBENANNT, null, new Titelstand(i + ""), new Titelstand((i + 1) + ""));
        }
        trageEin(fremdes, Verlaufsarten.UMBENANNT, null, new Titelstand("X"), new Titelstand("Y"));

        Verlaufsseite erste = gesamt(erika, "besitzer=" + erika);
        assertThat(erste.eintraege())
                .hasSize(Verlauf.JE_SEITE)
                .allSatisfy(eintrag -> assertThat(eintrag.nummer()).isEqualTo(daten.nummer(eigenes)));
        assertThat(erste.weitere()).isTrue();
        Verlaufsseite zweite = gesamt(erika, "besitzer=" + erika + "&vor=" + erste.letzter());
        assertThat(zweite.weitere()).isFalse();
        assertThat(zweite.eintraege()).hasSize(4).doesNotContainAnyElementsOf(erste.eintraege());
        assertThat(zweite.eintraege().getLast().person()).isNull();
        assertThat(gesamt(erika, "besitzer=" + erika + "&nurPersonen=true&vor=" + erste.letzter())
                        .eintraege())
                .hasSize(3);

        assertThat(gesamt(erika, "").eintraege()).isEqualTo(erste.eintraege());
        assertThat(gesamt(erika, "alle=true").eintraege().getFirst().nummer()).isEqualTo(daten.nummer(fremdes));
    }

    @Test
    void jedeArtHatEinenEigenenNamenInDerDatenbank() {
        assertThat(verlaufsarten).extracting(Verlaufsart::art).doesNotHaveDuplicates();
    }

    private record Beispiel(UUID dokument, MockHttpServletRequestBuilder anfrage, Map<String, ?> inhalt) {}

    private interface Aufruf {
        Beispiel bereiteVor() throws Exception;
    }

    private interface Bedingung {
        boolean gilt() throws Exception;
    }

    private Set<String> aenderndeAdressen() {
        Set<String> alle = new TreeSet<>();
        adressen.getHandlerMethods()
                .keySet()
                .forEach(zuordnung -> zuordnung.getPatternValues().stream()
                        .filter(pfad -> pfad.startsWith("/api"))
                        .forEach(pfad -> zuordnung.getMethodsCondition().getMethods().stream()
                                .filter(methode -> !methode.name().equals("GET"))
                                .forEach(methode -> alle.add(methode + " " + pfad))));
        return alle;
    }

    /** Liegt in einem Ordner, den alle sehen, und nennt eine Kundennummer. */
    private UUID dokument() {
        UUID dokument = daten.dokument(daten.ordner(null), erika);
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'K-4711', 'struktur')", dokument);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, 1, 0, 6, 'nummer', 'Kundennummer', 'K-4711', 'K4711', 'text')
                """, dokument);
        return dokument;
    }

    private UUID notiz() {
        long nummer = alsPerson(erika, () -> notizen.legeAn(erika, "Der Brief liegt im Tresor.", new Besitz(erika)));
        return alsPerson(erika, () -> dokumente.finde(erika, nummer)).id();
    }

    private UUID eingeordnet(String kategorie) {
        UUID dokument = daten.dokument(null, erika);
        Zugriff.alsDienst(() -> {
            transaktion.executeWithoutResult(status -> zuordnungen.ordneZu(
                    dokument,
                    new Zuordnungen.Vorschlag(
                            "Rechnung",
                            "Musterwerke " + dokument,
                            LocalDate.of(2025, 8, 3),
                            null,
                            null,
                            new Zuordnungen.Ziel(
                                    erika, kategorien.finde(kategorie).orElseThrow()),
                            List.of(),
                            false,
                            false,
                            List.of())));
            return true;
        });
        return dokument;
    }

    /** Die Datei liegt wirklich in der Ablage, und der Umzug dorthin steht schon im Verlauf. */
    private UUID mitUmgezogenerDatei() {
        UUID dokument = dokument();
        String name = dokument + ".txt";
        String von = "Intern/" + name;
        String nach = "Archiv/" + name;
        try {
            warteBis(() -> Zugriff.alsDienst(() -> jdbc.sql("select exists (select from ablage)")
                    .query(Boolean.class)
                    .single()));
            Files.createDirectories(ablage.resolve("Archiv"));
            Files.writeString(ablage.resolve(nach), name);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        UUID datei = daten.neu("""
                insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, mime)
                select ?, id, ?, sha256(convert_to(?, 'UTF8')), 40, 'text/plain' from ablage returning id
                """, dokument, nach, name);
        UUID bewegung = daten.neu("""
                insert into dateibewegung (datei_id, von_pfad, nach_pfad, sha256, zustand, ausgefuehrt_am)
                select id, ?, pfad, sha256, 'ausgefuehrt', now() from datei where id = ? returning id
                """, von, datei);
        trageEin(
                dokument,
                Verlaufsarten.DATEI,
                bewegung,
                new Dateistand(datei, von, null),
                new Dateistand(datei, nach, null));
        return dokument;
    }

    private void trageEin(UUID dokument, String art, @Nullable UUID vorgang, Object vorher, Object nachher) {
        Zugriff.alsDienst(() -> {
            protokoll.schreibe(new Aenderung(erika, art, dokument, vorgang, vorher, nachher, null));
            return true;
        });
    }

    private Fund fakt(UUID dokument) {
        return fakten.fund(
                erika, fakten.zuDokument(erika, daten.nummer(dokument)).getFirst());
    }

    /** @return zugleich der Vorgang der einzigen Buchung darin */
    private UUID kontoexport() {
        UUID dokument = dokument();
        daten.aendere("""
                insert into kontoexport (dokument_id, art, konto, kopf, zeilen) values (?, 'camt', '', '', '[]')
                """, dokument);
        daten.aendere("""
                insert into buchung (dokument_id, nr, vorgang, konto, tag, betrag, waehrung, name, iban, zweck, referenz)
                values (?, 1, ?, '', '2026-11-01', -1, 'EUR', '', '', '', '')
                """, dokument, dokument);
        return dokument;
    }

    /** Mit einem Kündigungstag. */
    private UUID vertrag() {
        UUID dokument = dokument();
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                values (?, 1, 0, 1, 'vertrag', 'x', 'FRIST 1 MONATE JAHRESENDE', 'text')
                """, dokument);
        daten.aendere("insert into vertragsdokument (dokument_id, zuordnung) values (?, 'eigener')", dokument);
        return dokument;
    }

    /** Kam zuletzt vor zwei Monaten. */
    private UUID erwartetes() {
        UUID dokument = dokument();
        daten.aendere("insert into absender (name) values (?)", "Bank " + dokument);
        daten.aendere("""
                update dokument set datum = ?, absender_id = (select id from absender where name = ?),
                                    dokumenttyp_id = (select id from dokumenttyp where name = 'Kontoauszug')
                 where id = ?
                """, LocalDate.now().minusMonths(2).withDayOfMonth(5), "Bank " + dokument, dokument);
        daten.aendere(
                "insert into erwartung (dokument_id, wunsch, rhythmus) values (?, 'erinnern', 'monat')", dokument);
        return dokument;
    }

    /** @return Id der Angabe */
    private UUID frist(UUID dokument) {
        return daten.neu("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, 1, 0, 1, 'frist', 'Antwort bis', '09.03.2031', '2031-03-09', 'text') returning id
                """, dokument);
    }

    private String faktadresse(UUID dokument) {
        UUID fakt = alsPerson(erika, () -> fakt(dokument)).angabe().id();
        return "/api/dokumente/" + daten.nummer(dokument) + "/fakten/" + fakt;
    }

    private Dokumente.Dokument kopf(UUID dokument) {
        return alsPerson(erika, () -> dokumente.finde(erika, List.of(dokument))).getFirst();
    }

    private void benenneUm(UUID dokument, String titel) {
        fuehreAus(titelaenderung.plane(kopf(dokument), titel), true);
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

    private void verschiebe(UUID dokument, Map<String, Object> ziel) throws Exception {
        Map<String, Object> inhalt = new HashMap<>(ziel);
        inhalt.put("dokumente", List.of(auswahl(dokument)));
        sende(erika, post("/api/dokumente/verschiebung"), inhalt, 204);
    }

    private Map<String, Object> auswahl(UUID dokument) throws Exception {
        return Map.of(
                "nummer",
                daten.nummer(dokument),
                "einordnung",
                einzelheiten(dokument).einordnung().id());
    }

    private String nimmZurueck(UUID ich, UUID dokument, Verlaufseintrag eintrag, int status) throws Exception {
        return sende(ich, ruecknahme(dokument, eintrag), Map.of(), status);
    }

    private MockHttpServletRequestBuilder ruecknahme(UUID dokument, Verlaufseintrag eintrag) {
        return post("/api/dokumente/" + daten.nummer(dokument) + "/verlauf/" + eintrag.id() + "/ruecknahme");
    }

    private List<Ruecknahme> ruecknahmen(UUID dokument) throws Exception {
        return verlauf(erika, dokument).stream()
                .map(Verlaufseintrag::ruecknahme)
                .toList();
    }

    private List<Verlaufseintrag> verlauf(UUID ich, UUID dokument) throws Exception {
        return gesamt(ich, "dokument=" + daten.nummer(dokument)).eintraege();
    }

    private Verlaufsseite gesamt(UUID ich, String suche) throws Exception {
        return json.readValue(sende(ich, get("/api/verlauf?" + suche), null, 200), Verlaufsseite.class);
    }

    private Einzelheiten einzelheiten(UUID dokument) throws Exception {
        return json.readValue(
                sende(erika, get("/api/dokumente/" + daten.nummer(dokument)), null, 200), Einzelheiten.class);
    }

    private static String satz(Verlaufseintrag eintrag) {
        return Deutsch.von(eintrag.text());
    }

    private String sende(UUID ich, MockHttpServletRequestBuilder anfrage, @Nullable Map<String, ?> inhalt, int status)
            throws Exception {
        if (inhalt != null) {
            anfrage.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inhalt));
        }
        MockHttpServletResponse antwort = mockMvc.perform(
                        anfrage.with(angemeldet(ich, Person.Rolle.NUTZER)).with(csrf()))
                .andReturn()
                .getResponse();
        String text = antwort.getContentAsString(StandardCharsets.UTF_8);
        assertThat(antwort.getStatus()).as(text).isEqualTo(status);
        return text;
    }

    private static <T> T alsPerson(UUID ich, Supplier<T> arbeit) {
        return Zugriff.alsPerson(ich, arbeit::get);
    }

    private static void warteBis(Bedingung bedingung) throws Exception {
        long ende = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!bedingung.gilt()) {
            assertThat(System.nanoTime()).as("Es kam kein Eintrag").isLessThan(ende);
            Thread.sleep(20);
        }
    }
}
