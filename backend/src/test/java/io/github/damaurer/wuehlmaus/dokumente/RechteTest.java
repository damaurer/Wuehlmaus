package io.github.damaurer.wuehlmaus.dokumente;

import static io.github.damaurer.wuehlmaus.personen.Testanmeldung.angemeldet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.personen.Person;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Pflichttests: Eine unbefugte Person erfährt über keine Adresse und keine Tabelle etwas von einem
 * Dokument, das sie nicht sehen darf.
 *
 * <p>Jede neue Adresse gehört in eine der beiden Listen, sonst schlägt der Test fehl. Tabellen, die
 * Personen lesen dürfen, findet er selbst.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Datenbankcontainer.class)
class RechteTest {

    /** Antwortet nie mit etwas, das von Dokumenten oder Ordnern abhängt. */
    static final Set<String> OHNE_DOKUMENTE = Set.of(
            // Hier liegt noch keines, siehe PapierkorbTest.
            "GET /api/papierkorb",
            // Die gibt es nur mit einer Ablage, siehe FormulareTest.
            "GET /api/dokumente/{nummer}/formular/fassungen/{id}",
            "DELETE /api/dokumente/{nummer}/formular/fassungen/{id}",
            "GET /api/zustand",
            // Nur für den Verwalter. Dass sie keine Dokumente nennen, zeigt GescheiterteAuftraegeTest.
            "GET /api/auftraege/gescheitert",
            "POST /api/auftraege/gescheitert/versuch",
            "POST /api/auftraege/gescheitert/{id}/versuch",
            "DELETE /api/auftraege/gescheitert/{id}",
            "GET /api/llm/bedarf",
            "GET /api/llm/wecken",
            "PUT /api/llm/wecken",
            "DELETE /api/llm/wecken",
            "POST /api/llm/wecken/test",
            "POST /api/llm/wecken/programm",
            "POST /api/gespraeche/{id}/antworten/{nachricht}/kurz",
            "GET /api/websuche",
            "PUT /api/websuche",
            "DELETE /api/websuche",
            "POST /api/websuche/probe",
            // Vergleichen einen Suchtext mit Dokumenten, siehe SuchtextpruefungTest.
            "POST /api/websuche/pruefung",
            "POST /api/websuche/karten/{id}/suche",
            "GET /api/anmeldung",
            "POST /api/anmeldung",
            "DELETE /api/anmeldung",
            "POST /api/anmeldung/ersteinrichtung",
            "PUT /api/ich/passwort",
            "PUT /api/ich/sprache",
            "POST /api/neuigkeiten/gesehen",
            "GET /api/personen",
            "GET /api/personen/namen",
            "POST /api/personen",
            "PUT /api/personen/{id}/sperre",
            "DELETE /api/personen/{id}/sperre",
            "PUT /api/personen/{id}/rolle",
            "PUT /api/personen/{id}/passwort",
            // Ob an einer Gruppe noch Regeln hängen, erfährt nur der Verwalter, und nicht welche, siehe GruppenTest.
            "GET /api/gruppen",
            "GET /api/gruppen/namen",
            "POST /api/gruppen",
            "PUT /api/gruppen/{id}",
            "DELETE /api/gruppen/{id}",
            // Nur die eigenen. Dass verborgene Dokumente darin fehlen, zeigt StammdatenTest.
            "GET /api/stammdaten",
            "POST /api/stammdaten",
            "POST /api/stammdaten/vorschlaege",
            "DELETE /api/stammdaten/{id}",
            // Nur die eigene. Dass auch der Verwalter keine andere bekommt, zeigt FormulareTest.
            "GET /api/unterschrift",
            "GET /api/unterschrift/bild",
            // Was die Person selbst schreibt.
            "PUT /api/notfallmappe",
            "DELETE /api/notfallmappe",
            "PUT /api/mitteilungen",
            "DELETE /api/mitteilungen",
            "PUT /api/mitteilungen/stand",
            "POST /api/mitteilungen/angaben",
            "PUT /api/unterschrift",
            "DELETE /api/unterschrift",
            // Gilt für alle und hängt an keinem Dokument.
            "GET /api/bundesland",
            "PUT /api/bundesland",
            // Wer sie anlegt, sieht sie auch, siehe NotizenTest.
            "POST /api/notizen",
            "POST /api/vertraege",
            // Dass Ablageorte nichts über verborgene Dokumente verraten, zeigt PapieroriginaleTest.
            "GET /api/orte",
            "POST /api/orte",
            "PUT /api/orte/{id}",
            "POST /api/orte/{id}/entfernung",
            // Dass dort nur sichtbare Dokumente stehen und zählen, zeigt EtikettenTest.
            "GET /api/orte/{nummer}/inhalt",
            "GET /api/orte/etiketten",
            // Nur für den Verwalter. Dass auch er nichts Verborgenes erfährt, zeigt VerantwortlicheTest.
            "PUT /api/verantwortliche/arten/{id}",
            // Hängt von den Regeln aller ab und lässt sich hier nicht vergleichen. Dass verborgene Dokumente nicht
            // auf der Liste stehen, zeigt AbheftenTest.
            "GET /api/abheften",
            // Nennt nur Kategorien, die die Person kennt, siehe AbheftenTest.
            "POST /api/papierregeln",
            // Dass sie nur sichtbare Dokumente zählen, zeigt QuellenTest.
            "GET /api/quellen",
            "GET /api/quellen/ordner",
            "POST /api/quellen",
            "PUT /api/quellen/{id}",
            "PUT /api/quellen/{id}/aktiv",
            // Eigene Postfächer gehen niemanden sonst etwas an, siehe PostfaecherTest.
            "GET /api/postfaecher",
            "POST /api/postfaecher",
            "PUT /api/postfaecher/{id}",
            "DELETE /api/postfaecher/{id}",
            "PUT /api/postfaecher/{id}/aeltere",
            "PUT /api/postfaecher/{id}/senden",
            "POST /api/postfaecher/{id}/abruf",
            "GET /api/postfaecher/{id}/uebersprungen",
            "POST /api/postfaecher/{id}/uebersprungen/{email}/einlesen",
            "GET /api/postfaecher/{id}/absender",
            "PUT /api/postfaecher/{id}/absender",
            "DELETE /api/postfaecher/{id}/absender/{regel}",
            // Jede Person erreicht nur ihre eigenen, und anhängen kann sie nur, was sie sieht, siehe VersandTest und
            // EmailBeantwortenTest.
            "GET /api/versand",
            "GET /api/emails/{id}/antwort",
            "POST /api/emails/{id}/entwurf",
            "GET /api/emails/{id}/entwurf",
            "POST /api/versand",
            "GET /api/versand/{id}",
            "PUT /api/versand/{id}",
            "DELETE /api/versand/{id}",
            "POST /api/versand/{id}/bestaetigung",
            "POST /api/versand/{id}/suche",
            "GET /api/versand/{id}/datei",
            // Jede Person erreicht nur, was sie selbst hochlädt, siehe HochladenTest.
            "POST /api/hochladungen",
            "PUT /api/hochladungen/{id}/inhalt",
            "GET /api/hochladungen/stapel/{stapel}",
            "DELETE /api/hochladungen/stapel/{stapel}",
            "GET /api/llm",
            "PUT /api/llm",
            "DELETE /api/llm",
            "POST /api/llm/test",
            "GET /api/ziele/ausserhalb",
            "GET /api/einrichtung",
            "GET /api/einrichtung/geraet",
            "POST /api/einrichtung/{art}/bestaetigung",
            "POST /api/einrichtung/{art}/ueberspringen",
            "POST /api/einrichtung/abschluss",
            "GET /api/sicherung",
            "POST /api/sicherung",
            "PUT /api/sicherung/ziel",
            // Nur für den Verwalter. Dass auch er nichts zählt, sieht und bewegt, was er nicht sehen darf, zeigt
            // UmsortierungTest.
            "GET /api/umsortierung",
            "GET /api/umsortierung/ordner",
            "GET /api/umsortierung/dateien",
            "GET /api/umsortierung/{durchgang}/gebliebene",
            "POST /api/umsortierung",
            "DELETE /api/umsortierung",
            "PUT /api/umsortierung/auswahl",
            "POST /api/umsortierung/{durchgang}/freigabe",
            "POST /api/umsortierung/anhalten",
            "POST /api/umsortierung/fortsetzen",
            "POST /api/umsortierung/{durchgang}/ruecknahme",
            // Wer fremde Gespräche nicht öffnen kann, zeigt GespraecheTest.
            "GET /api/gespraeche",
            "POST /api/gespraeche",
            "GET /api/gespraeche/{id}",
            "DELETE /api/gespraeche/{id}",
            "POST /api/gespraeche/{id}/fragen",
            "GET /api/gespraeche/{id}/antworten/{nachricht}",
            "POST /api/gespraeche/{id}/antworten/{nachricht}/abbruch",
            // Dass es fremde Karten und solche zu gesperrten Dokumenten nicht gibt, zeigt AenderungImChatTest.
            "POST /api/aktionen/{id}/ausfuehrung",
            "POST /api/aktionen/{id}/ablehnung",
            "POST /api/aktionen/{id}/ruecknahme");

    /** Dieses Wort und dieses Jahr gibt es nur beim geheimen Dokument. */
    private static final String INHALT = "Zaunkönigsteuer";

    private static final int JAHR = 1923;

    /** An diesem Tag wäre das nächste Dokument zu erwarten gewesen. Ohne den 29. bis 31., sonst wäre es nicht genau ein Monat. */
    private static final String DEMNAECHST =
            "von=" + LocalDate.now().minusDays(1) + "&bis=" + LocalDate.now().plusDays(14);

    private static final LocalDate ERWARTET = LocalDate.now().minusMonths(1).withDayOfMonth(5);

    /** Das geheime Dokument samt Besitzerin. Vor dem Anlegen stehen hier Werte, die es nicht gibt. */
    private record Geheim(
            UUID besitzerin,
            UUID id,
            long nummer,
            UUID art,
            UUID absender,
            @Nullable UUID ordner) {

        /** Im Eingang gibt es keinen Ordner. */
        UUID ordnerId() {
            return ordner == null ? new UUID(0, 0) : ordner;
        }
    }

    /**
     * Je Adresse alle Aufrufe, über die das Dokument zu finden sein könnte, auch Filter und Zähler. Sortiert,
     * damit GET vor den Aufrufen kommt, die etwas ändern.
     */
    private static final Map<String, List<Function<Geheim, MockHttpServletRequestBuilder>>> MIT_DOKUMENTEN =
            new TreeMap<>(Map.ofEntries(
                    Map.entry(
                            "GET /api/dokumente",
                            List.of(
                                    geheim -> get("/api/dokumente?alle=true"),
                                    geheim -> get("/api/dokumente?alle=true&verzeichnis=" + INHALT),
                                    geheim -> get("/api/dokumente?alle=true&neuSeit=2020-01-01T00:00:00Z"),
                                    geheim -> get("/api/dokumente?besitzer=" + geheim.besitzerin()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}", List.of(geheim -> get("/api/dokumente/" + geheim.nummer()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/beschraenkung",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/beschraenkung"))),
                    // Eingestellt ist etwas anderes. Das erfährt nur die Besitzerin.
                    Map.entry(
                            "POST /api/dokumente/{nummer}/beschraenkung/vorschau",
                            List.of(geheim -> beschraenke(
                                    post("/api/dokumente/" + geheim.nummer() + "/beschraenkung/vorschau")))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/beschraenkung",
                            List.of(geheim ->
                                    beschraenke(put("/api/dokumente/" + geheim.nummer() + "/beschraenkung")))),
                    Map.entry("GET /api/verantwortliche", List.of(geheim -> get("/api/verantwortliche"))),
                    // Eingestellt ist nichts. Das erfährt nur die Besitzerin.
                    Map.entry(
                            "PUT /api/verantwortliche/ordner/{id}",
                            List.of(geheim -> put("/api/verantwortliche/ordner/" + geheim.ordnerId())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"vorher\": {\"personen\": [], \"gruppen\": []},"
                                            + " \"nachher\": {\"personen\": [], \"gruppen\": []}}")
                                    .with(csrf()))),
                    Map.entry("GET /api/ordner", List.of(geheim -> get("/api/ordner"))),
                    Map.entry(
                            "POST /api/ordner/{id}/beschraenkung/vorschau",
                            List.of(geheim ->
                                    beschraenke(post("/api/ordner/" + geheim.ordnerId() + "/beschraenkung/vorschau")))),
                    Map.entry(
                            "PUT /api/ordner/{id}/beschraenkung",
                            List.of(geheim -> beschraenke(put("/api/ordner/" + geheim.ordnerId() + "/beschraenkung")))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/datei",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/datei"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/inhalt",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/inhalt"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/vorschau",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/vorschau"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/seiten/{nr}",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/seiten/1"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/seiten/{nr}/bild",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/seiten/1/bild"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/fakten",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/fakten"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/versand",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/versand"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/emails",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/emails"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/emails/{id}/datei",
                            // Die E-Mail hat die Id des Dokuments.
                            List.of(geheim ->
                                    get("/api/dokumente/" + geheim.nummer() + "/emails/" + geheim.id() + "/datei"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/widersprueche",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/widersprueche"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/fakten/{id}/pruefung",
                            // Der Fakt hat die Id des Dokuments.
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/fakten/" + geheim.id()
                                            + "/pruefung")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"wert\": \"Zaunk\"}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/fakten/{id}/gleiche",
                            List.of(geheim ->
                                    get("/api/dokumente/" + geheim.nummer() + "/fakten/" + geheim.id() + "/gleiche"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/fakten/{id}/inhaber",
                            // Ein Tier gehört niemandem. Das erfährt aber nur die Besitzerin.
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/fakten/" + geheim.id()
                                            + "/inhaber")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"wem\": \"NIEMAND\"}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/suche/{nummer}",
                            List.of(geheim -> get("/api/suche/" + geheim.nummer() + "?frage=" + INHALT))),
                    Map.entry(
                            "GET /api/suche",
                            List.of(
                                    geheim -> get("/api/suche?alle=true&frage=" + INHALT),
                                    geheim -> get("/api/suche?frage=" + INHALT + "&besitzer=" + geheim.besitzerin()),
                                    geheim -> get("/api/suche?alle=true&frage=" + INHALT + "&jahr=" + JAHR),
                                    geheim -> get("/api/suche?alle=true&frage=" + INHALT + "&art=" + geheim.art()),
                                    geheim -> get("/api/suche?alle=true&frage=" + INHALT + "&absender="
                                            + geheim.absender()))),
                    Map.entry("GET /api/kategorien", List.of(geheim -> get("/api/kategorien"))),
                    Map.entry("GET /api/einlesen/stand", List.of(geheim -> get("/api/einlesen/stand"))),
                    Map.entry("GET /api/einlesen/gescheitert", List.of(geheim -> get("/api/einlesen/gescheitert"))),
                    Map.entry(
                            "POST /api/einlesen/gescheitert/{id}/versuch",
                            List.of(geheim -> post("/api/einlesen/gescheitert/" + geheim.id() + "/versuch")
                                    .with(csrf()))),
                    Map.entry(
                            "POST /api/dokumente/{nummer}/bewegungen/{bewegung}/ruecknahme",
                            List.of(geheim -> post("/api/dokumente/" + geheim.nummer() + "/bewegungen/" + geheim.id()
                                            + "/ruecknahme")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/vorschlaege",
                            List.of(
                                    geheim -> get("/api/vorschlaege?alle=true"),
                                    geheim -> get("/api/vorschlaege?besitzer=" + geheim.besitzerin()))),
                    Map.entry(
                            "GET /api/verlauf",
                            List.of(
                                    geheim -> get("/api/verlauf?alle=true"),
                                    geheim -> get("/api/verlauf?besitzer=" + geheim.besitzerin()),
                                    geheim -> get("/api/verlauf?dokument=" + geheim.nummer()))),
                    // Der Eintrag hat die Id des Dokuments. Zurücknehmen geht nicht, das erfährt nur die Besitzerin.
                    Map.entry(
                            "POST /api/dokumente/{nummer}/verlauf/{eintrag}/ruecknahme",
                            List.of(geheim -> post("/api/dokumente/" + geheim.nummer() + "/verlauf/" + geheim.id()
                                            + "/ruecknahme")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{}")
                                    .with(csrf()))),
                    // Die Regel hat die Id des Dokuments und nennt seinen Absender.
                    Map.entry("GET /api/regeln", List.of(geheim -> get("/api/regeln"))),
                    Map.entry(
                            "PUT /api/regeln/{id}",
                            List.of(geheim -> put("/api/regeln/" + geheim.id())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"kategorie\": \"Bank\"}")
                                    .with(csrf()))),
                    Map.entry(
                            "PUT /api/regeln/{id}/aktiv",
                            List.of(geheim -> put("/api/regeln/" + geheim.id() + "/aktiv")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"aktiv\": false}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/kalender",
                            List.of(
                                    geheim -> get("/api/kalender?alle=true&" + DEMNAECHST),
                                    geheim -> get("/api/kalender?verantwortlich=true&" + DEMNAECHST))),
                    Map.entry(
                            "GET /api/fristen",
                            List.of(
                                    geheim -> get("/api/fristen?alle=true"),
                                    geheim -> get("/api/fristen?verantwortlich=true"),
                                    geheim -> get("/api/fristen?besitzer=" + geheim.besitzerin()),
                                    geheim -> get("/api/fristen?alle=true&erledigt=true"),
                                    geheim -> get("/api/fristen?alle=true&neuSeit=1970-01-01T00:00:00Z"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/fristen/{angabe}/erledigt",
                            // Die Frist hat die Id des Absenders. Offen ist sie schon, so ändert sich für die anderen
                            // Aufrufe nichts.
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/fristen/" + geheim.absender()
                                            + "/erledigt")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"erledigt\": false}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/fristen/{angabe}/kalender",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/fristen/" + geheim.absender()
                                    + "/kalender"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/bereitstellung",
                            // Angegeben ist noch kein Tag, so ändert sich für die anderen Aufrufe nichts.
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/bereitstellung")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/vertraege",
                            List.of(
                                    geheim -> get("/api/vertraege?alle=true"),
                                    geheim -> get("/api/vertraege?verantwortlich=true"),
                                    geheim -> get("/api/vertraege?besitzer=" + geheim.besitzerin()))),
                    Map.entry(
                            "GET /api/vertraege/{nummer}", List.of(geheim -> get("/api/vertraege/" + geheim.nummer()))),
                    // Alles, was hier gesetzt wird, gilt schon. So ändert sich für die anderen Aufrufe nichts.
                    Map.entry(
                            "PUT /api/vertraege/{nummer}/angaben",
                            List.of(geheim -> put("/api/vertraege/" + geheim.nummer() + "/angaben")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"name\": \"" + INHALT + "\"}")
                                    .with(csrf()))),
                    Map.entry(
                            "PUT /api/vertraege/{nummer}/frist",
                            List.of(geheim -> put("/api/vertraege/" + geheim.nummer() + "/frist")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"alsFrist\": true}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/erwartungen",
                            List.of(
                                    geheim -> get("/api/erwartungen?alle=true"),
                                    geheim -> get("/api/erwartungen?verantwortlich=true"),
                                    geheim -> get("/api/erwartungen?besitzer=" + geheim.besitzerin()))),
                    Map.entry(
                            "GET /api/vergleiche",
                            List.of(
                                    geheim -> get("/api/vergleiche?alle=true"),
                                    geheim -> get("/api/vergleiche?verantwortlich=true"),
                                    geheim -> get("/api/vergleiche?besitzer=" + geheim.besitzerin()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/vergleich",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/vergleich"))),
                    Map.entry(
                            "PUT /api/erwartungen/{nummer}",
                            List.of(geheim -> put("/api/erwartungen/" + geheim.nummer())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"erinnern\": true}")
                                    .with(csrf()))),
                    Map.entry(
                            "PUT /api/erwartungen/{nummer}/entfallen",
                            List.of(geheim -> put("/api/erwartungen/" + geheim.nummer() + "/entfallen")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"tag\": \"" + ERWARTET + "\", \"entfallen\": false}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/kaeufe",
                            List.of(
                                    geheim -> get("/api/kaeufe?alle=true"),
                                    geheim -> get("/api/kaeufe?verantwortlich=true"),
                                    geheim -> get("/api/kaeufe?besitzer=" + geheim.besitzerin()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/kauf",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/kauf"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/kauf",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/kauf")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"wunsch\": \"AUFNEHMEN\"}")
                                    .with(csrf()))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/kauf/unterlagen/{unterlage}",
                            // Der Besitzerin sagt es, dass ein Beleg nicht zu sich selbst gehört.
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/kauf/unterlagen/"
                                            + geheim.nummer())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"passt\": true}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/steuermappe",
                            List.of(
                                    geheim -> get("/api/steuermappe?alle=true"),
                                    geheim -> get("/api/steuermappe?jahr=2025&alle=true"),
                                    geheim -> get("/api/steuermappe?verantwortlich=true"),
                                    geheim -> get("/api/steuermappe?besitzer=" + geheim.besitzerin()))),
                    Map.entry(
                            "GET /api/steuermappe/{jahr}/paket",
                            List.of(geheim -> get("/api/steuermappe/2025/paket?alle=true"))),
                    Map.entry("GET /api/mitteilungen", List.of(geheim -> get("/api/mitteilungen"))),
                    Map.entry("GET /api/notfallmappe", List.of(geheim -> get("/api/notfallmappe"))),
                    // Im Haushalt steht, was die Besitzerin dafür eigens einschaltet, siehe NotfallmappenTest.
                    Map.entry("GET /api/notfallmappe/pdf", List.of(geheim -> get("/api/notfallmappe/pdf"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/notfallmappe",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/notfallmappe"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/notfallmappe",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/notfallmappe")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"wunsch\": \"AUFNEHMEN\", \"thema\": \"WICHTIGES\","
                                            + " \"kopie\": true, \"beschraenktes\": true}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/steuerbeleg",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/steuerbeleg"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/steuerbeleg",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/steuerbeleg")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"wunsch\": \"AUFNEHMEN\", \"jahr\": 2025}")
                                    .with(csrf()))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/steuerbeleg/nachfolger",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/steuerbeleg/nachfolger")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"erwartet\": false}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/vertrag",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/vertrag"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/vertrag",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/vertrag")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"zuordnung\": \"AUTOMATISCH\"}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/zahlung",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/zahlung"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/zahlung",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/zahlung")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"empfaenger\": \"" + INHALT
                                            + "\", \"iban\": \"DE02120300000000202051\", \"betrag\": 1}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/kontobewegungen",
                            List.of(geheim -> get("/api/kontobewegungen?alle=true&suche=" + INHALT))),
                    Map.entry(
                            "GET /api/kontobewegungen/vorschlaege",
                            List.of(geheim -> get("/api/kontobewegungen/vorschlaege?alle=true"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/buchungen",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/buchungen"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/buchungen/{vorgang}",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/buchungen/" + geheim.id())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"passt\": true}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/formular",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/formular?trotzdem=true"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/formular/datei",
                            List.of(geheim ->
                                    get("/api/dokumente/" + geheim.nummer() + "/formular/datei?trotzdem=true"))),
                    Map.entry("GET /api/formulare", List.of(geheim -> get("/api/formulare?alle=true"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/formular",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/formular")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"erledigt\": false, \"fassung\": false, \"trotzdem\": true}")
                                    .with(csrf()))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/formular/felder/{nr}",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/formular/felder/1")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"wert\": \"x\"}")
                                    .with(csrf()))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/formular/felder/{nr}/lage",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/formular/felder/1/lage")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"seite\": 1, \"lage\": [0, 0, 1000, 1000]}")
                                    .with(csrf()))),
                    Map.entry(
                            "DELETE /api/dokumente/{nummer}/formular/felder/{nr}/lage",
                            List.of(geheim -> delete("/api/dokumente/" + geheim.nummer() + "/formular/felder/1/lage")
                                    .with(csrf()))),
                    Map.entry(
                            "POST /api/dokumente/{nummer}/formular/felder",
                            List.of(geheim -> post("/api/dokumente/" + geheim.nummer() + "/formular/felder")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"seite\": 1, \"lage\": [0, 0, 1000, 1000], \"unterschrift\": false}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/formular/versand",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/formular/versand"))),
                    Map.entry(
                            "POST /api/dokumente/{nummer}/formular/versand",
                            List.of(geheim -> post("/api/dokumente/" + geheim.nummer() + "/formular/versand")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/formular/seiten/{nr}/bild",
                            List.of(geheim -> get(
                                    "/api/dokumente/" + geheim.nummer() + "/formular/seiten/1/bild?trotzdem=true"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/schreiben",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/schreiben"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/schreiben/{art}",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/schreiben/KUENDIGUNG"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/schreiben/{art}/felder/{feld}",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer()
                                            + "/schreiben/KUENDIGUNG/felder/BETREFF")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"wert\": \"x\"}")
                                    .with(csrf()))),
                    Map.entry(
                            "DELETE /api/dokumente/{nummer}/schreiben/{art}/felder",
                            List.of(geheim -> delete(
                                            "/api/dokumente/" + geheim.nummer() + "/schreiben/KUENDIGUNG/felder")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/schreiben/{art}/datei",
                            List.of(geheim ->
                                    get("/api/dokumente/" + geheim.nummer() + "/schreiben/KUENDIGUNG/datei"))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/schreiben/{art}/seiten/{nr}/bild",
                            List.of(geheim ->
                                    get("/api/dokumente/" + geheim.nummer() + "/schreiben/KUENDIGUNG/seiten/1/bild"))),
                    Map.entry(
                            "POST /api/dokumente/{nummer}/schreiben/{art}/ablage",
                            List.of(geheim -> post("/api/dokumente/" + geheim.nummer() + "/schreiben/KUENDIGUNG/ablage")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/schreiben/{art}/versand",
                            List.of(geheim ->
                                    get("/api/dokumente/" + geheim.nummer() + "/schreiben/KUENDIGUNG/versand"))),
                    Map.entry(
                            "POST /api/dokumente/{nummer}/schreiben/{art}/versand",
                            List.of(geheim -> post("/api/dokumente/" + geheim.nummer()
                                            + "/schreiben/KUENDIGUNG/versand")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/dokumente/{nummer}/kontoexport",
                            List.of(geheim -> get("/api/dokumente/" + geheim.nummer() + "/kontoexport"))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/kontoexport",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/kontoexport")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"kontoexport\": true}")
                                    .with(csrf()))),
                    Map.entry(
                            "POST /api/dokumente/{nummer}/kontoexport/vorschau",
                            List.of(geheim -> post("/api/dokumente/" + geheim.nummer() + "/kontoexport/vorschau")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"tag\": 0, \"betrag\": 1}")
                                    .with(csrf()))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/kontoexport/spalten",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/kontoexport/spalten")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"tag\": 0, \"betrag\": 1}")
                                    .with(csrf()))),
                    Map.entry(
                            "GET /api/ueberblick",
                            List.of(
                                    geheim -> get("/api/ueberblick?alle=true"),
                                    geheim -> get("/api/ueberblick?verantwortlich=true"),
                                    geheim -> get("/api/ueberblick?besitzer=" + geheim.besitzerin()))),
                    Map.entry("GET /api/neuigkeiten", List.of(geheim -> get("/api/neuigkeiten"))),
                    Map.entry("GET /api/vorschlaege/anzahl", List.of(geheim -> get("/api/vorschlaege/anzahl"))),
                    // Die Einordnung gibt es nicht. Dass es eine andere gibt, erfährt nur die Besitzerin.
                    Map.entry(
                            "POST /api/vorschlaege/bestaetigung",
                            List.of(geheim -> post("/api/vorschlaege/bestaetigung")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"dokumente\": [" + auswahl(geheim) + "]}")
                                    .with(csrf()))),
                    Map.entry(
                            "POST /api/dokumente/verschiebung",
                            List.of(geheim -> post("/api/dokumente/verschiebung")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"dokumente\": [" + auswahl(geheim) + "], \"gemeinsam\": true}")
                                    .with(csrf()))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/original",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/original")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"zustand\": \"NUR_DIGITAL\"}")
                                    .with(csrf()))),
                    // Es liegt schon bestätigt an einem anderen Ort. Das erfährt nur die Besitzerin.
                    Map.entry(
                            "POST /api/abheften",
                            List.of(geheim -> post("/api/abheften")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"zustand\": \"VERNICHTET\", \"dokumente\": [{\"nummer\": "
                                            + geheim.nummer() + "}]}")
                                    .with(csrf()))),
                    // Die Regel hat die Id des Dokuments und nennt seine Kategorie.
                    Map.entry("GET /api/papierregeln", List.of(geheim -> get("/api/papierregeln"))),
                    Map.entry(
                            "POST /api/papierregeln/{id}/entfernung",
                            List.of(geheim -> post("/api/papierregeln/" + geheim.id() + "/entfernung")
                                    .with(csrf()))),
                    // Es ist keine Notiz und liegt nicht im Papierkorb. Das erfährt nur die Besitzerin.
                    Map.entry(
                            "PUT /api/notizen/{nummer}",
                            List.of(geheim -> put("/api/notizen/" + geheim.nummer())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"bisher\": \"a\", \"text\": \"b\"}")
                                    .with(csrf()))),
                    Map.entry(
                            "DELETE /api/dokumente/{nummer}",
                            List.of(geheim ->
                                    delete("/api/dokumente/" + geheim.nummer()).with(csrf()))),
                    Map.entry(
                            "POST /api/papierkorb/{nummer}/wiederherstellung",
                            List.of(geheim -> post("/api/papierkorb/" + geheim.nummer() + "/wiederherstellung")
                                    .with(csrf()))),
                    Map.entry(
                            "DELETE /api/papierkorb/{nummer}",
                            List.of(geheim ->
                                    delete("/api/papierkorb/" + geheim.nummer()).with(csrf()))),
                    Map.entry(
                            "PUT /api/dokumente/{nummer}/angaben",
                            List.of(geheim -> put("/api/dokumente/" + geheim.nummer() + "/angaben")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"titel\": \"Neu\"}")
                                    .with(csrf())))));

    private static MockHttpServletRequestBuilder beschraenke(MockHttpServletRequestBuilder aufruf) {
        String niemand = "{\"beschraenkt\": true, \"personen\": [], \"gruppen\": []}";
        return aufruf.contentType(MediaType.APPLICATION_JSON)
                .content("{\"vorher\": " + niemand + ", \"nachher\": " + niemand + "}")
                .with(csrf());
    }

    private static String auswahl(Geheim geheim) {
        return "{\"nummer\": " + geheim.nummer() + ", \"einordnung\": \"" + UUID.randomUUID() + "\"}";
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping adressen;

    private Testdokumente daten;
    private UUID besitzerin;
    private UUID unbefugt;

    @BeforeEach
    void legePersonenAn() {
        daten = new Testdokumente(jdbc);
        besitzerin = daten.person("Erika");
        unbefugt = daten.person("Max");
    }

    @Test
    void jedeAdresseIstAufgenommen() {
        Set<String> alle = new TreeSet<>();
        adressen.getHandlerMethods()
                .keySet()
                .forEach(zuordnung -> zuordnung.getPatternValues().stream()
                        .filter(pfad -> pfad.startsWith("/api"))
                        .forEach(pfad -> zuordnung
                                .getMethodsCondition()
                                .getMethods()
                                .forEach(methode -> alle.add(methode + " " + pfad))));
        Set<String> aufgenommen = new TreeSet<>(OHNE_DOKUMENTE);
        aufgenommen.addAll(MIT_DOKUMENTEN.keySet());
        assertThat(aufgenommen).isEqualTo(alle);
    }

    @Test
    void fuerUnbefugteAntwortetJedeAdresseAlsGaebeEsDasDokumentNicht() throws Exception {
        Geheim ohne = new Geheim(
                besitzerin, UUID.randomUUID(), 999_999_999, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        offeneRechnung();
        richteNotfallmappenEin();
        beginneUmzuege();
        Map<String, String> unbefugtVorher = antworten(unbefugt, ohne);
        Map<String, String> besitzerinVorher = antworten(besitzerin, ohne);

        for (Geheim geheim : List.of(imEingang(), imBeschraenktenOrdner(), selbstBeschraenkt())) {
            assertThat(antworten(unbefugt, geheim)).isEqualTo(unbefugtVorher);
            // Gegenprobe: Bei der Besitzerin macht das Dokument in jeder Antwort einen Unterschied.
            antworten(besitzerin, geheim).forEach((aufruf, antwort) -> {
                if (geheim.ordner() != null
                        || !aufruf.contains("/api/ordner") && !aufruf.contains("/api/verantwortliche/ordner")) {
                    assertThat(antwort).as(aufruf).isNotEqualTo(besitzerinVorher.get(aufruf));
                }
            });
        }
    }

    @Test
    void inKeinerLesbarenTabelleStehtEtwasFuerUnbefugte() {
        Geheim geheim = imBeschraenktenOrdner();
        UUID ordner = daten.neu("select ordner_id from dokument where id = ?", geheim.id());
        UUID quelle = daten.neu(
                "insert into quelle (art, name, pfad) select 'ordner', id, id from gen_random_uuid() id returning id");
        daten.aendere(
                "insert into herkunft (dokument_id, quelle_id, externer_schluessel) values (?, ?, 'a.pdf')",
                geheim.id(),
                quelle);
        daten.aendere("""
                insert into datei (dokument_id, quelle_id, pfad, sha256, groesse, mime)
                values (?, ?, 'a.pdf', sha256('a'), 1, 'application/pdf')
                """, geheim.id(), quelle);
        daten.aendere(
                "insert into textstand (dokument_id, sha256, ergebnis, unvollstaendig) values (?, sha256('a'), 'gelesen', false)",
                geheim.id());

        daten.aendere("insert into notiz (dokument_id, text) values (?, ?)", geheim.id(), INHALT);
        daten.aendere("insert into bescheid_bereitstellung (dokument_id, tag) values (?, current_date)", geheim.id());

        UUID gespraech = Zugriff.alsPerson(
                besitzerin,
                () -> jdbc.sql("insert into gespraech (person_id, titel) values (?, 'x') returning id")
                        .param(besitzerin)
                        .query(UUID.class)
                        .single());
        UUID antwort = Zugriff.alsPerson(
                besitzerin,
                () -> jdbc.sql("insert into nachricht (gespraech_id, rolle, text, zustand)"
                                + " values (?, 'wuehlmaus', '', 'fertig') returning id")
                        .param(gespraech)
                        .query(UUID.class)
                        .single());
        Zugriff.alsPerson(
                besitzerin,
                () -> jdbc.sql("insert into nachricht_dokument values (?, 1, ?, 1)")
                        .params(antwort, geheim.id())
                        .update());
        Zugriff.alsPerson(
                besitzerin,
                () -> jdbc.sql("insert into nachricht_fakt values (?, 1, ?, 'sonstiges', 'ZAUNK', false)")
                        .params(antwort, geheim.id())
                        .update());

        Zugriff.alsPerson(
                besitzerin,
                () -> jdbc.sql("update nachricht set auftrag = true where id = ?")
                        .param(antwort)
                        .update());
        Zugriff.alsPerson(
                besitzerin,
                () -> jdbc.sql("""
                                insert into aktion (person_id, nachricht_id, art, angaben, vorschau, dokumente, gueltig_bis)
                                values (?, ?, 'x', '{}', '{}', array[?], now())
                                """).params(besitzerin, antwort, geheim.id()).update());

        daten.aendere("""
                insert into stammdatum (person_id, art, wert, vergleichswert, herkunft, dokument_id)
                values (?, 'iban', 'DE02', 'DE02', 'dokument', ?)
                """, besitzerin, geheim.id());
        daten.aendere(
                "insert into stammdatum_abgelehnt (person_id, art, vergleichswert, dokument_id) values (?, 'iban', 'DE03', ?)",
                besitzerin,
                geheim.id());

        // Eine Tabelle betrifft Dokumente, wenn sie so heißt oder auf Dokument oder Ordner verweist.
        List<String> tabellen =
                Zugriff.alsDienst(() -> jdbc.sql("""
                        select c.relname from pg_class c
                         where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'p', 'v', 'm')
                           and has_any_column_privilege('wm_person', c.oid, 'select')
                           and (c.relname in ('dokument', 'ordner') or exists (
                             select from pg_attribute a
                              where a.attrelid = c.oid and a.attname in ('dokument_id', 'ordner_id', 'dokumente')))
                        """).query(String.class).list());
        assertThat(tabellen)
                .contains(
                        "dokument",
                        "ordner",
                        "datei",
                        "herkunft",
                        "dokument_sichtbar",
                        "aktion",
                        "fakt",
                        "fakt_geltung",
                        "faktpruefung",
                        "faktinhaber",
                        "nachricht_fakt",
                        "original",
                        "original_geltung",
                        "notiz",
                        "protokoll");
        for (String tabelle : tabellen) {
            if (tabelle.equals("vorbild")) {
                continue; // enthält nur, was alle sehen dürfen, siehe RegelnTest
            }
            String abfrage = "select count(*) from " + tabelle + " t where t::text like any (array[?, ?])";
            Object[] gesucht = {"%" + geheim.id() + "%", "%" + ordner + "%"};
            assertThat(Zugriff.alsPerson(besitzerin, () -> anzahl(abfrage, gesucht)))
                    .as("Testdaten für %s fehlen, die Prüfung wäre wirkungslos", tabelle)
                    .isPositive();
            assertThat(Zugriff.alsPerson(unbefugt, () -> anzahl(abfrage, gesucht)))
                    .as(tabelle)
                    .isZero();
        }

        // Ebenso, wo eine Datei lag und liegt.
        String bewegungen = "select count(*) from dateibewegung where id = ?";
        assertThat(Zugriff.alsPerson(besitzerin, () -> anzahl(bewegungen, geheim.id())))
                .isOne();
        assertThat(Zugriff.alsPerson(unbefugt, () -> anzahl(bewegungen, geheim.id())))
                .isZero();

        // Ebenso, dass jemand dazu eine E-Mail bekommen hat.
        String emails = "select count(*) from email where id = ?";
        assertThat(Zugriff.alsPerson(besitzerin, () -> anzahl(emails, geheim.id())))
                .isOne();
        assertThat(Zugriff.alsPerson(unbefugt, () -> anzahl(emails, geheim.id())))
                .isZero();

        // Auch dass es diese Quelle gibt, wäre schon zu viel.
        String quellen = "select count(*) from quelle where id = ?";
        assertThat(Zugriff.alsPerson(besitzerin, () -> anzahl(quellen, quelle))).isOne();
        assertThat(Zugriff.alsPerson(unbefugt, () -> anzahl(quellen, quelle))).isZero();

        // Ebenso, dass jemand etwas geschickt hat, welche Art es ist und wohin es auch gepasst hätte.
        Map.of(
                        "select count(*) from absender where id = ?", geheim.absender(),
                        "select count(*) from dokumenttyp where id = ?", geheim.art(),
                        "select count(*) from zuordnung_alternative where person_id = ?", besitzerin)
                .forEach((abfrage, wert) -> {
                    assertThat(Zugriff.alsPerson(besitzerin, () -> anzahl(abfrage, wert)))
                            .as(abfrage)
                            .isOne();
                    assertThat(Zugriff.alsPerson(unbefugt, () -> anzahl(abfrage, wert)))
                            .as(abfrage)
                            .isZero();
                });
    }

    /** Solche Funktionen umgehen den Zeilenschutz und müssen die Rechte selbst prüfen. Das zeigen SucheTest, EinlesestandTest, GespraecheTest, NotizenImChatTest, PostfaecherTest, SuchtextpruefungTest und VerantwortlicheTest. Nur bundesland() liest nichts, was jemand nicht sehen dürfte. */
    @Test
    void funktionenOhneZeilenschutzSindAufgenommen() {
        Set<String> geprueft = Set.of(
                "suche_wortlaut",
                "namen_in_dokumenten",
                "nummern_in_dokumenten",
                "suche_bedeutung",
                "einlesestand",
                "merke_belege",
                "nachrichtentext",
                "selbst_geloescht",
                "gestoerte_postfaecher",
                "nachgeholte_postfaecher",
                "bestaetige_versand",
                "ordner_verantwortliche",
                "typ_verantwortliche",
                "beschraenkte_mit_verantwortlichen",
                "bundesland");
        assertThat(Zugriff.alsDienst(() -> jdbc.sql("""
                                select p.proname from pg_proc p
                                 where p.pronamespace = 'public'::regnamespace and p.prosecdef
                                   and has_function_privilege('wm_person', p.oid, 'execute')
                                """).query(String.class).set()))
                .isEqualTo(geprueft);
    }

    /** Die Besitzerin sieht sie immer, die Buchung dazu steht im geheimen Export. */
    private void offeneRechnung() {
        UUID dokument = daten.dokument(null, besitzerin);
        daten.aendere("insert into dokument_besitzer values (?, ?)", dokument, besitzerin);
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, 'Zaunk', 'struktur')", dokument);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                select ?, 1, 0, 5, 'frist', 'Zahlbar bis', 'Zaunk', (current_date + 2)::text, 'text'
                """, dokument);
        daten.aendere("""
                insert into zahlungsangabe (dokument_id, empfaenger, iban, betrag, zweck)
                values (?, 'Beispiel', 'DE02120300000000202051', 1, '')
                """, dokument);
    }

    /** Ohne einen bliebe die Liste leer. */
    private void beginneUmzuege() {
        for (UUID person : List.of(unbefugt, besitzerin)) {
            Zugriff.alsPerson(person, () -> jdbc.sql("""
                            insert into angabenwechsel (person_id, anschrift, gueltig_ab)
                            values (?, 'Ahornweg 7, 12345 Musterstadt', date '2027-01-01') on conflict do nothing
                            """).param(person).update());
        }
    }

    /** Auch die Unbefugte hat eine, sonst unterschiede sich ihre Antwort nie. */
    private void richteNotfallmappenEin() {
        for (UUID person : List.of(unbefugt, besitzerin)) {
            Zugriff.alsPerson(
                    person,
                    () -> jdbc.sql("insert into notfallmappe (person_id) values (?) on conflict do nothing")
                            .param(person)
                            .update());
        }
    }

    private Geheim imEingang() {
        return geheim(daten.dokument(null, besitzerin));
    }

    private Geheim imBeschraenktenOrdner() {
        UUID ordner = daten.ordner(null);
        daten.beschraenkeOrdner(ordner, besitzerin);
        return geheim(daten.dokument(ordner, null));
    }

    private Geheim selbstBeschraenkt() {
        UUID ordner = daten.ordner(null);
        daten.beschraenkeOrdner(ordner, besitzerin);
        UUID dokument = daten.dokument(ordner, null);
        daten.beschraenkeDokument(dokument, besitzerin);
        daten.aendere("update ordner set beschraenkt_selbst = false where id = ?", ordner);
        return geheim(dokument);
    }

    private Geheim geheim(UUID dokument) {
        daten.aendere("insert into dokument_besitzer values (?, ?)", dokument, besitzerin);
        // Auch für die Unbefugte war es einmal neu, inzwischen darf sie es nicht mehr sehen.
        daten.aendere(
                "insert into dokument_neu (dokument_id, person_id) values (?, ?), (?, ?) on conflict do nothing",
                dokument,
                besitzerin,
                dokument,
                unbefugt);
        UUID art = daten.neu("insert into dokumenttyp (name) values (gen_random_uuid()::text) returning id");
        UUID absender = daten.neu("insert into absender (name) values (gen_random_uuid()::text) returning id");
        daten.aendere(
                "update dokument set jahr = ?, dokumenttyp_id = ?, absender_id = ? where id = ?",
                JAHR,
                art,
                absender,
                dokument);
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 1, ?, 'struktur')", dokument, INHALT);
        daten.aendere("insert into abschnitt (dokument_id, seite, nr, text) values (?, 1, 1, ?)", dokument, INHALT);
        // Auf der ersten Seite gäbe es sonst kein Bild mehr.
        daten.aendere(
                "insert into seite (dokument_id, nr, text, gewinnung) values (?, 2, ?, 'struktur')",
                dokument,
                "Der Preis steigt von 9,00 EUR auf 10,00 EUR.");
        daten.aendere(
                "insert into erechnung (dokument_id, seite, format, gutschrift, angaben) values (?, 2, 'x', false, '[]')",
                dokument);
        daten.aendere("""
                insert into fakt (id, dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                values (?, ?, 1, 0, 5, 'sonstiges', 'Tier', 'Zaunk', 'ZAUNK', 'text')
                """, dokument, dokument);
        daten.aendere("""
                insert into fakt (id, dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                select ?, ?, 1, 0, 5, 'frist', 'Zahlbar bis', 'Zaunk', (current_date + 2)::text, 'text'
                """, absender, dokument);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, bezeichnung, wert, vergleichswert, pruefung)
                select ?, 1, 0, 5, 'frist', 'Antwort bis', 'Zaunk', (current_date + tage)::text, 'text'
                  from unnest(array[30, 40]) tage
                """, dokument);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                select ?, 1, 0, 5, 'bescheiddatum', 'Zaunk', current_date::text, 'text'
                """, dokument);
        daten.aendere("""
                insert into fakt (dokument_id, seite, anfang, ende, art, wert, vergleichswert, pruefung)
                select ?, 1, nr, 5, 'vertrag', 'Zaunk', wert, 'text'
                  from unnest(array['NUMMER 5', 'KOSTEN 10.00 MONAT', 'FRIST 1 MONATE JAHRESENDE'])
                       with ordinality angabe (wert, nr)
                """, dokument);
        daten.aendere("""
                insert into vertragsdokument (dokument_id, angaben, angaben_am, als_frist)
                values (?, jsonb_build_object('name', ?::text), current_date, true)
                """, dokument, INHALT);
        // Seit zwei Monaten kam nichts mehr. Wer es nicht sehen darf, erfährt auch das nicht.
        daten.aendere("update dokument set datum = ? where id = ?", ERWARTET.minusMonths(1), dokument);
        daten.aendere(
                "insert into erwartung (dokument_id, wunsch, rhythmus) values (?, 'erinnern', 'monat')", dokument);
        daten.aendere("insert into steuerbeleg (dokument_id, wunsch, jahr) values (?, 'aufnehmen', 2025)", dokument);
        daten.aendere("insert into kauf (dokument_id, wunsch, name) values (?, 'aufnehmen', ?)", dokument, INHALT);
        UUID beleg = daten.dokument(null, besitzerin);
        daten.beschraenkeDokument(beleg, besitzerin);
        daten.aendere("insert into kaufunterlage (kauf_id, dokument_id, passt) values (?, ?, true)", beleg, dokument);
        richteNotfallmappenEin();
        Zugriff.alsPerson(
                besitzerin, () -> jdbc.sql("""
                        insert into notfalleintrag (person_id, dokument_id, wunsch, thema, kopie, beschraenkt)
                        values (?, ?, 'aufnehmen', 'wichtiges', true, true)
                        """).params(besitzerin, dokument).update());
        daten.aendere("""
                insert into formular (dokument_id, sha256, gesperrt, unvollstaendig, ohne_felder, text, zugeordnet,
                                      zugeordnet_am)
                values (?, sha256('x'), false, false, true, ?, true, now())
                """, dokument, INHALT);
        daten.aendere("""
                insert into formularfeld (dokument_id, nr, seite, art, beschriftung) values (?, 1, 1, 'text', ?)
                """, dokument, INHALT);
        daten.aendere(
                "insert into formulareintrag (dokument_id, person_id, sha256, nr, wert) values (?, ?, sha256('x'), 1, 'y')",
                dokument,
                besitzerin);
        daten.aendere("""
                insert into formularstelle (dokument_id, person_id, sha256, nr, seite, lage)
                values (?, ?, sha256('x'), 1, 1, '{0,0,1000,1000}')
                """, dokument, besitzerin);
        daten.aendere(
                "insert into schreibeneintrag (dokument_id, person_id, art, feld, wert) values (?, ?, 'kuendigung', 'TEXT', ?)",
                dokument,
                besitzerin,
                INHALT);
        // Zu einer anderen Datei, sonst wäre das Formular nicht mehr offen.
        daten.aendere("""
                insert into formular_erledigt (dokument_id, sha256, person_id) values (?, sha256('y'), ?)
                """, dokument, besitzerin);
        daten.aendere("""
                insert into kontoexport (dokument_id, art, konto, kopf, zeilen)
                values (?, 'csv', '', ?::text, jsonb_build_array(jsonb_build_array(?::text, 'Betrag'),
                                                                 jsonb_build_array('01.11.2026', '-1,00')))
                """, dokument, INHALT, INHALT);
        daten.aendere("""
                insert into buchung (dokument_id, nr, vorgang, konto, tag, betrag, waehrung, name, iban, zweck, referenz)
                values (?, 1, ?, '', '2026-11-01', -1, 'EUR', ?, '', ?, '')
                """, dokument, dokument, INHALT, INHALT);
        // Passt zu offeneRechnung(), das ergibt einen Vorschlag.
        daten.aendere("""
                insert into buchung (dokument_id, nr, vorgang, konto, tag, betrag, waehrung, name, iban, zweck, referenz)
                values (?, 2, ?, '', current_date, -1, 'EUR', ?, 'DE02120300000000202051', '', '')
                """, dokument, absender, INHALT);
        daten.aendere(
                "insert into zahlungszuordnung (dokument_id, vorgang, passt) values (?, ?, true)", dokument, dokument);
        daten.aendere("""
                insert into zahlungsangabe (dokument_id, empfaenger, iban, betrag, zweck)
                values (?, ?, 'DE02120300000000202051', 1, '')
                """, dokument, INHALT);
        daten.aendere("""
                insert into frist_erledigt (dokument_id, art, gelesen) select ?, 'sonstige', (current_date + 40)::text
                """, dokument);
        daten.aendere("""
                insert into faktpruefung (dokument_id, art, gelesen, wert, vergleichswert)
                values (?, 'sonstiges', 'ZAUNK', 'Zaunk', 'ZAUNK')
                """, dokument);
        daten.aendere(
                "insert into faktinhaber (dokument_id, art, gelesen, wem) values (?, 'sonstiges', 'ZAUNK', 'besitzer')",
                dokument);
        UUID postfach = daten.neu(
                "insert into quelle (art, name, besitz, person_id) values ('postfach', 'x@example.org', 'person', ?) returning id",
                besitzerin);
        daten.aendere(
                "insert into postfach (id, rechner, port, verschluesselung, benutzer, nur_fuer_mich) values (?, 'x', 993, 'tls', 'x', false)",
                postfach);
        daten.aendere("""
                insert into email (id, postfach_id, schluessel, ergebnis, person_id, nur_fuer_mich, betreff, pfad, sha256,
                                   groesse)
                values (?, ?, 'x', 'aufgenommen', ?, false, ?, 'x.eml', sha256('x'), 1)
                """, dokument, postfach, besitzerin, INHALT);
        daten.aendere("insert into email_dokument (email_id, dokument_id) values (?, ?)", dokument, dokument);
        daten.aendere("insert into email_inhalt (email_id, text) values (?, ?)", dokument, INHALT);
        daten.aendere("""
                insert into versandkarte (id, person_id, postfach_id, empfaenger, betreff, text)
                values (?, ?, ?, 'x@example.org', ?, ?)
                """, dokument, besitzerin, postfach, INHALT, INHALT);
        daten.aendere("""
                insert into versandanhang (karte_id, dokument_id, nr, name, sha256, groesse)
                values (?, ?, 1, ?, sha256('x'), 1)
                """, dokument, dokument, INHALT);
        UUID quelle = daten.neu(
                "insert into quelle (art, name, pfad) select 'ordner', id, id from gen_random_uuid() id returning id");
        daten.aendere("""
                insert into datei (dokument_id, quelle_id, pfad, sha256, groesse, mime)
                values (?, ?, ?, sha256('x'), 1, 'application/pdf')
                """, dokument, quelle, INHALT + "/x.pdf");
        // Mit der Nummer des Dokuments. Zurücknehmen geht nicht, das erfährt aber nur die Besitzerin.
        daten.aendere("""
                insert into dateibewegung (id, datei_id, von_pfad, nach_pfad, sha256, zustand, ausgefuehrt_am)
                select dokument_id, id, pfad, 'anderswo.pdf', sha256, 'ausgefuehrt', now()
                  from datei where dokument_id = ?
                """, dokument);
        // Die Änderung stammt sogar von der Unbefugten, als sie das Dokument noch sehen durfte.
        daten.aendere("""
                insert into protokoll (id, person_id, art, dokument_id, nachher)
                values (?, ?, 'dokument_umbenannt', ?, jsonb_build_object('titel', ?::text))
                """, dokument, unbefugt, dokument, INHALT);
        daten.aendere("""
                with neu as (insert into ort (name, art) values (gen_random_uuid()::text, 'ordner') returning id)
                insert into original (dokument_id, zustand, ort_id, bestaetigt_von, bestaetigt_am)
                select ?, 'bestaetigt', id, ?, now() from neu
                """, dokument, besitzerin);
        daten.aendere("insert into vorschau (dokument_id, jpeg) values (?, 'x')", dokument);
        UUID kategorie = daten.neu("insert into kategorie (name) values (gen_random_uuid()::text) returning id");
        daten.aendere("update dokument set kategorie_id = ? where id = ?", kategorie, dokument);
        daten.aendere(
                "insert into papierregel (id, ort_id, kategorie_id, besitz) select ?, ort_id, ?, 'alle' from original where dokument_id = ?",
                dokument,
                kategorie,
                dokument);
        daten.aendere("""
                with neu as (
                  insert into zuordnung (dokument_id, ordner_id, zustand, unsicher, teilweise_gelesen, gruende)
                  select id, coalesce(ordner_id, ?), 'vorgeschlagen', false, false, '[]'
                    from dokument where id = ? returning id)
                insert into zuordnung_alternative select id, 1, ?, ? from neu
                """, daten.ordner(null), dokument, besitzerin, kategorie);
        daten.aendere("""
                insert into einordnungsregel (id, absender_id, dokumenttyp_id, wirkung, kategorie_id, von_hand)
                values (?, ?, ?, 'kategorie', (select id from kategorie where name = 'Energie'), true)
                """, dokument, absender, art);
        daten.aendere("""
                insert into einordnungsregel (absender_id, dokumenttyp_id, wirkung, person_id, dokument_id)
                values (?, ?, 'besitz', ?, ?)
                """, absender, art, besitzerin, dokument);
        daten.aendere("""
                insert into auftrag (art, vorrang, braucht_llm, zustand, versuche, fruehestens_am, beendet_am, angaben)
                values ('text_gewinnen', 100, false, 'gescheitert', 5, now(), now(),
                        jsonb_build_object('dokument', ?::uuid))
                """, dokument);
        UUID ordner = Zugriff.alsDienst(() -> jdbc.sql("select ordner_id from dokument where id = ?")
                .param(dokument)
                .query((satz, nr) -> Optional.ofNullable(satz.getObject("ordner_id", UUID.class)))
                .single()
                .orElse(null));
        return new Geheim(besitzerin, dokument, daten.nummer(dokument), art, absender, ordner);
    }

    /** Im ZIP und in jedem neuen PDF steht auch, wann es entstanden ist. */
    private static String inhalt(MockHttpServletResponse antwort) throws IOException {
        byte[] inhalt = antwort.getContentAsByteArray();
        return switch (antwort.getStatus() == 200 ? String.valueOf(antwort.getContentType()) : "") {
            case "application/zip" -> zipInhalt(inhalt);
            case "application/pdf" -> pdfText(inhalt);
            default -> antwort.getContentAsString(StandardCharsets.UTF_8);
        };
    }

    private static String pdfText(byte[] inhalt) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(inhalt)) {
            return new PDFTextStripper().getText(pdf);
        }
    }

    private static String zipInhalt(byte[] paket) throws IOException {
        StringBuilder inhalt = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(paket))) {
            for (ZipEntry eintrag; (eintrag = zip.getNextEntry()) != null; ) {
                inhalt.append(eintrag.getName()).append('\n');
                if (eintrag.getName().endsWith(".pdf")) {
                    inhalt.append(pdfText(zip.readAllBytes()));
                }
            }
        }
        return inhalt.toString();
    }

    private Map<String, String> antworten(UUID person, Geheim geheim) throws Exception {
        Map<String, String> ergebnis = new LinkedHashMap<>();
        // Zuletzt das Löschen, danach gäbe es für die anderen Adressen kein Dokument mehr.
        var adressen = MIT_DOKUMENTEN.entrySet().stream()
                .sorted(Comparator.comparing(adresse -> adresse.getKey().equals("DELETE /api/dokumente/{nummer}")))
                .toList();
        for (var adresse : adressen) {
            for (int i = 0; i < adresse.getValue().size(); i++) {
                MockHttpServletResponse antwort = mockMvc.perform(
                                adresse.getValue().get(i).apply(geheim).with(angemeldet(person, Person.Rolle.NUTZER)))
                        .andReturn()
                        .getResponse();
                // Was die Person selbst in die Adresse geschrieben hat, darf in der Antwort stehen.
                String inhalt = inhalt(antwort)
                        .replace("/api/dokumente/" + geheim.nummer(), "/api/dokumente/…")
                        .replace("/api/notizen/" + geheim.nummer(), "/api/notizen/…")
                        .replace("/api/vertraege/" + geheim.nummer(), "/api/vertraege/…")
                        .replace("/api/erwartungen/" + geheim.nummer(), "/api/erwartungen/…")
                        .replace("/api/papierkorb/" + geheim.nummer(), "/api/papierkorb/…")
                        .replace("/api/suche/" + geheim.nummer(), "/api/suche/…")
                        .replace("/api/ordner/" + geheim.ordnerId(), "/api/ordner/…")
                        .replace("/api/verantwortliche/ordner/" + geheim.ordnerId(), "/api/verantwortliche/ordner/…")
                        .replace("/api/regeln/" + geheim.id(), "/api/regeln/…")
                        .replace("/api/papierregeln/" + geheim.id(), "/api/papierregeln/…")
                        .replace("/gescheitert/" + geheim.id(), "/gescheitert/…")
                        .replace("/verlauf/" + geheim.id(), "/verlauf/…")
                        .replace("/bewegungen/" + geheim.id(), "/bewegungen/…");
                ergebnis.put(adresse.getKey() + " " + i, antwort.getStatus() + " " + inhalt);
            }
        }
        return ergebnis;
    }

    private long anzahl(String abfrage, Object... werte) {
        return jdbc.sql(abfrage).params(werte).query(Long.class).single();
    }
}
