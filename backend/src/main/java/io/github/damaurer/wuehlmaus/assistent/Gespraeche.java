package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.aktionen.Aktionen;
import io.github.damaurer.wuehlmaus.aktionen.Aktionen.Aktionskarte;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Antwortlauf.Stand;
import io.github.damaurer.wuehlmaus.assistent.Antwortlauf.Weckstand;
import io.github.damaurer.wuehlmaus.assistent.Funktionskatalog.Ergebnis;
import io.github.damaurer.wuehlmaus.assistent.Grundlagen.Grundlage;
import io.github.damaurer.wuehlmaus.assistent.Grundlagen.Lesestoff;
import io.github.damaurer.wuehlmaus.assistent.Grundlagen.Runde;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Sprung;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Faktart;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Faktangabe;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Kennung;
import io.github.damaurer.wuehlmaus.suche.Suche.Marke;
import io.github.damaurer.wuehlmaus.websuche.Websuche;
import io.github.damaurer.wuehlmaus.websuche.Websuche.Websuchkarte;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gespräche einer Person mit dem Assistenten. Für alle anderen gibt es sie nicht, auch nicht für den
 * Verwalter. Jede Abfrage prüft das selbst, der Zeilenschutz der Datenbank ist das zweite Netz.
 */
@Component
public class Gespraeche {

    private static final Logger LOG = LoggerFactory.getLogger(Gespraeche.class);

    private static final int FRAGE_HOECHSTENS = 4000;
    private static final int TITEL_HOECHSTENS = 80;

    private static final Lesestoff LEER = new Lesestoff(Vorlage.LEER, null, List.of(), "");

    private static final Text NICHT_MEHR_VERFUEGBAR = Text.von("chat.hinweis.nichtMehrVerfuegbar");

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Rolle {
        PERSON,
        WUEHLMAUS
    }

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Zustand {
        LAEUFT,
        FERTIG,
        ABGEBROCHEN,
        GESCHEITERT
    }

    /** Woher eine Antwort stammt. Steht kleingeschrieben in der Datenbank. */
    public enum Beleglage {
        /** Sie nennt mindestens ein Dokument. */
        BELEGT,
        /** Es gab passende Textstellen, aber die Antwort nennt keine. */
        OHNE_QUELLE,
        NICHTS_GEFUNDEN
    }

    /** In wessen Dokumenten gesucht wurde. Gemeinsame sind immer dabei. */
    public enum Umfang {
        EIGENE,
        /** Mindestens eine andere Person war gemeint. */
        PERSONEN,
        ALLE
    }

    /**
     * Wonach die App für eine Antwort gesucht hat.
     *
     * @param text die Frage, bei einer Nachfrage ergänzt um das, worauf sie sich bezieht
     * @param personen Namen, leer bei allen
     */
    public record Gesucht(String text, Umfang umfang, List<String> personen) {

        /** @param bei leer für alle */
        static Gesucht aus(UUID ich, String text, Set<UUID> bei, List<String> namen) {
            Umfang umfang = bei.isEmpty() ? Umfang.ALLE : bei.equals(Set.of(ich)) ? Umfang.EIGENE : Umfang.PERSONEN;
            return new Gesucht(text, umfang, namen);
        }
    }

    public record Gespraechszeile(UUID id, String titel, Instant geaendertAm) {}

    /**
     * Ein Dokument, das zur Frage passt. Alles daran kommt aus der Datenbank, nie vom LLM.
     *
     * @param nr so nennt der Text der Antwort dieses Dokument, etwa {@code [2]}
     * @param seite mit der Fundstelle
     * @param quelle die Antwort beruft sich darauf. Steht erst fest, wenn sie fertig ist
     */
    public record Karte(int nr, Dokument dokument, int seite, boolean quelle) {}

    /**
     * @param text Worte der Person oder des LLM. Bei einer laufenden Antwort noch leer, sie kommt über {@link
     *     #verfolge}
     * @param eigenerText was die App selbst antwortet, dann ist {@code text} leer
     * @param hinweis warum die Antwort fehlt oder unvollständig ist. Fehlt, wenn die Person selbst
     *     abgebrochen hat
     * @param karten das beste zuerst, nur bei Antworten und nur, was die Person jetzt sehen darf
     * @param beleglage fehlt, wenn es nichts zu belegen gab
     * @param unbelegt Nummern, Beträge und Daten in {@code text}, die in keiner Textstelle stehen
     * @param gesucht fehlt, wenn es nichts zu suchen gab, etwa nach einem Gruß
     * @param auftrag die App hat selbst geantwortet und nicht das LLM: auf einen Auftrag oder aus gespeicherten Fakten
     * @param aktion die Änderung, über die sie entscheidet
     * @param websuche womit die Person im Web suchen kann. Von selbst geht nichts hinaus
     * @param sprung die Stelle der App, an der es weitergeht
     * @param fakten womit die App eine Frage selbst beantwortet hat. Sie kommen wie die Karten frisch aus der
     *     Datenbank
     * @param umgehaengte Nummern in {@code text}, von denen jemand gesagt hat, dass sie anderen gehören als denen,
     *     nach denen gefragt war
     * @param ersatzmodell das Ersatzmodell hat geantwortet, nicht das eingestellte LLM
     */
    public record Nachricht(
            UUID id,
            Rolle rolle,
            String text,
            @Nullable Text eigenerText,
            Zustand zustand,
            @Nullable Text hinweis,
            Instant erstelltAm,
            List<Karte> karten,
            @Nullable Beleglage beleglage,
            List<Marke> unbelegt,
            @Nullable Gesucht gesucht,
            boolean auftrag,
            @Nullable Aktionskarte aktion,
            @Nullable Websuchkarte websuche,
            @Nullable Sprung sprung,
            List<Faktantwort> fakten,
            List<Faktangabe> umgehaengte,
            boolean ersatzmodell) {}

    /**
     * @param weiterer nicht die Antwort selbst, etwa ein älterer Wert
     * @param andererPerson gehört inzwischen nicht mehr zu denen, nach denen gefragt war
     */
    public record Faktantwort(Faktangabe angabe, boolean weiterer, boolean andererPerson) {}

    /** @param nachrichten die älteste zuerst, auf jede Frage folgt eine Antwort */
    public record Gespraech(UUID id, String titel, List<Nachricht> nachrichten) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Antworten antworten;
    private final Grundlagen grundlagen;
    private final Dokumente dokumente;
    private final Funktionskatalog funktionskatalog;
    private final Aktionen aktionen;
    private final Websuche websuche;
    private final Sofortantwort sofortantwort;
    private final Faktenauskunft faktenauskunft;
    private final JsonMapper json;

    Gespraeche(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Antworten antworten,
            Grundlagen grundlagen,
            Dokumente dokumente,
            Funktionskatalog funktionskatalog,
            Aktionen aktionen,
            Websuche websuche,
            Sofortantwort sofortantwort,
            Faktenauskunft faktenauskunft,
            JsonMapper json) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.antworten = antworten;
        this.grundlagen = grundlagen;
        this.dokumente = dokumente;
        this.funktionskatalog = funktionskatalog;
        this.aktionen = aktionen;
        this.websuche = websuche;
        this.sofortantwort = sofortantwort;
        this.faktenauskunft = faktenauskunft;
        this.json = json;
    }

    /** Das mit der neuesten Frage zuerst. */
    public List<Gespraechszeile> liste(UUID ich) {
        return jdbc.sql("""
                        select id, titel, geaendert_am from gespraech where person_id = ?
                         order by geaendert_am desc, id desc
                        """)
                .param(ich)
                .query((zeile, nr) -> new Gespraechszeile(
                        zeile.getObject("id", UUID.class), zeile.getString("titel"), zeit(zeile, "geaendert_am")))
                .list();
    }

    public Gespraech lies(UUID ich, UUID id) {
        String titel = titel(ich, id);
        return new Gespraech(id, titel, nachrichten(ich, id));
    }

    /**
     * Stellt eine Frage. Die Antwort entsteht danach im Hintergrund, zu sehen ist sie über {@link
     * #verfolge}.
     *
     * @param id {@code null} beginnt ein neues Gespräch
     */
    public Gespraech frage(UUID ich, @Nullable UUID id, @Nullable String eingabe) {
        String text = eingabe == null ? "" : eingabe.strip();
        if (text.isEmpty() || text.length() > FRAGE_HOECHSTENS) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("chat.fehler.laenge", "hoechstens", FRAGE_HOECHSTENS));
        }
        String frage = Passwortfilter.bereinige(text.replace("\0", ""));
        Antwortlauf[] lauf = new Antwortlauf[1];
        Gespraech ergebnis;
        try {
            ergebnis = transaktion.execute(status -> {
                UUID gespraech = id == null ? beginne(ich, frage) : setzeFort(ich, id);
                fuegeHinzu(gespraech, Rolle.PERSON, frage, Zustand.FERTIG);
                lauf[0] = antworten.melde(gespraech, fuegeHinzu(gespraech, Rolle.WUEHLMAUS, "", Zustand.LAEUFT));
                return lies(ich, gespraech);
            });
        } catch (RuntimeException e) {
            if (lauf[0] != null) {
                antworten.vergiss(lauf[0]);
            }
            throw e;
        }
        List<Runde> frueher = frueher(ergebnis.nachrichten());
        UUID vorige = ergebnis.nachrichten().reversed().stream()
                .filter(n -> n.gesucht() != null)
                .map(Nachricht::id)
                .findFirst()
                .orElse(null);
        Nachricht antwort = ergebnis.nachrichten().getLast();
        // Mit der Anmeldung der Person, damit auch Methoden nur für den Verwalter richtig entscheiden.
        Thread.ofVirtual().name("antwort").start(new DelegatingSecurityContextRunnable(() -> {
            try {
                Zugriff.alsPerson(ich, () -> {
                    if (erledige(ich, ergebnis, frage, lauf[0])
                            || schlageNach(ich, ergebnis.id(), antwort.id(), frage, vorige, lauf[0])) {
                        return null;
                    }
                    Grundlage grundlage = grundlagen.ermittle(ich, antwort.id(), frage, frueher, vorige);
                    lauf[0].zeige(grundlage.karten());
                    antworten.antworte(
                            lauf[0],
                            grundlage,
                            fertig -> fertig.eigenerText() == null
                                    ? mitUmgehaengten(ich, ergebnis.id(), speichere(antwort, fertig, grundlage))
                                    : frageZurueck(ich, ergebnis.id(), antwort.id(), fertig.eigenerText()));
                    return null;
                });
            } finally {
                // Auch nach einem unerwarteten Fehler, sonst ruhte die Hintergrundarbeit bis zum Neustart.
                antworten.vergiss(lauf[0]);
            }
        }));
        return ergebnis;
    }

    /**
     * Beantwortet einen Auftrag gleich selbst. Dokumenttext spielt dabei keine Rolle, und das LLM erfährt
     * auch später nichts davon.
     *
     * @return ob die Nachricht einer war
     */
    private boolean erledige(UUID ich, Gespraech gespraech, String frage, Antwortlauf lauf) {
        List<Nachricht> nachrichten = gespraech.nachrichten();
        Nachricht antwort = nachrichten.getLast();
        Nachricht vorige = nachrichten.size() < 4 ? null : nachrichten.get(nachrichten.size() - 3);
        String vorigeFrage =
                vorige == null ? null : nachrichten.get(nachrichten.size() - 4).text();
        try {
            Ergebnis ergebnis =
                    funktionskatalog.nimmAn(Auftrag.aus(ich, frage, vorige, zuletztGenannte(nachrichten), vorigeFrage));
            if (ergebnis == null) {
                return false;
            }
            transaktion.executeWithoutResult(status -> {
                // Der Text nennt Titel. Sind die Dokumente später beschränkt, verschwindet er.
                jdbc.sql("select merke_belege(?, ?, '{}')")
                        .params(
                                antwort.id(),
                                ergebnis.genannt().stream().map(Dokument::id).toArray(UUID[]::new))
                        .query((zeile, nr) -> true)
                        .list();
                // Auch hier Schlüssel und Werte. nachrichtentext() schützt sie wie die Worte des LLM.
                jdbc.sql("update nachricht set text = ?, zustand = 'fertig', auftrag = true, sprung = ?,"
                                + " sprung_angaben = ?::jsonb where id = ?")
                        .params(
                                json.writeValueAsString(ergebnis.text()),
                                ergebnis.sprung() == null
                                        ? null
                                        : ergebnis.sprung().gespeichert(),
                                ergebnis.angaben() == null ? null : json.writeValueAsString(ergebnis.angaben()),
                                antwort.id())
                        .update();
                int nr = 1;
                for (Dokument dokument : ergebnis.gezeigt()) {
                    jdbc.sql("insert into nachricht_dokument (nachricht_id, nr, dokument_id, seite)"
                                    + " values (?, ?, ?, 1)")
                            .params(antwort.id(), nr++, dokument.id())
                            .update();
                }
                if (ergebnis.plan() != null) {
                    aktionen.plane(ich, antwort.id(), ergebnis.plan());
                }
                if (ergebnis.suchtext() != null) {
                    websuche.schlageVor(ich, antwort.id(), ergebnis.suchtext());
                }
            });
            lauf.beende(finde(ich, gespraech.id(), antwort.id()));
        } catch (RuntimeException e) {
            LOG.error("Ein Auftrag aus dem Chat ist gescheitert", e);
            lauf.beende(speichere(
                    antwort,
                    new Antworten.Ergebnis(
                            "", null, Zustand.GESCHEITERT, Text.von("fehler.unbekannt"), false, Vorlage.LEER, ""),
                    new Grundlage(List.of(), LEER, LEER, null)));
        }
        return true;
    }

    /**
     * Beantwortet eine Frage nach einer Nummer gleich aus den gespeicherten Fakten. Geht dabei etwas schief,
     * bleibt der übliche Weg über die Suche und das LLM.
     *
     * @return ob das ging
     */
    private boolean schlageNach(
            UUID ich, UUID gespraech, UUID antwort, String frage, @Nullable UUID vorige, Antwortlauf lauf) {
        try {
            Sofortantwort.Ergebnis ergebnis = sofortantwort.zu(ich, frage, vorige);
            if (ergebnis == null) {
                return false;
            }
            transaktion.executeWithoutResult(status -> speichere(ich, antwort, ergebnis));
            lauf.beende(finde(ich, gespraech, antwort));
            return true;
        } catch (RuntimeException e) {
            LOG.warn("Eine Frage ließ sich nicht aus den Fakten beantworten", e);
            return false;
        }
    }

    private void speichere(UUID ich, UUID antwort, Sofortantwort.Ergebnis ergebnis) {
        grundlagen.merke(ich, antwort, ergebnis.auftrag());
        // Darf die Person eines der Dokumente später nicht mehr sehen, verschwindet die ganze Antwort.
        jdbc.sql("select merke_belege(?, ?, '{}')")
                .params(
                        antwort,
                        Stream.of(ergebnis.antwort(), ergebnis.weitere(), ergebnis.dahinter())
                                .flatMap(List::stream)
                                .map(fund -> fund.dokument().id())
                                .distinct()
                                .toArray(UUID[]::new))
                .query((zeile, nr) -> true)
                .list();
        // Wie nach einem Auftrag, denn auch hier antwortet die App. Das LLM erfährt die Werte nicht.
        jdbc.sql("update nachricht set text = ?, zustand = 'fertig', auftrag = true where id = ?")
                .params(json.writeValueAsString(ergebnis.text()), antwort)
                .update();
        Map<UUID, Integer> seiten = new LinkedHashMap<>();
        int nr = 1;
        for (Fund fund : ergebnis.antwort()) {
            seiten.putIfAbsent(fund.dokument().id(), fund.angabe().seite());
            speichere(antwort, nr++, fund, false);
        }
        for (Fund fund : ergebnis.weitere()) {
            speichere(antwort, nr++, fund, true);
        }
        int karte = 1;
        for (var dokument : seiten.entrySet()) {
            jdbc.sql("insert into nachricht_dokument (nachricht_id, nr, dokument_id, seite, quelle)"
                            + " values (?, ?, ?, ?, true)")
                    .params(antwort, karte++, dokument.getKey(), dokument.getValue())
                    .update();
        }
    }

    private void speichere(UUID antwort, int nr, Fund fund, boolean weiterer) {
        Kennung kennung = fund.kennung();
        jdbc.sql("insert into nachricht_fakt (nachricht_id, nr, dokument_id, art, gelesen, weiterer)"
                        + " values (?, ?, ?, ?, ?, ?)")
                .params(antwort, nr, kennung.dokument(), kennung.art().gespeichert(), kennung.gelesen(), weiterer)
                .update();
    }

    /** Was eine Antwort bisher ergeben hat. Das Warten übernimmt der Aufrufer mit dem Ergebnis. */
    interface Zuschauer {

        /** Wie {@link Antwortlauf#warte}, höchstens für die Dauer des Takts. */
        Stand warte(boolean mitKarten, int ab, Weckstand bekannt) throws InterruptedException;
    }

    /** Sieht einer Antwort zu, egal ob sie noch entsteht oder schon fertig ist. */
    Zuschauer verfolge(UUID ich, UUID gespraech, UUID nachricht, Duration takt) {
        // Zuerst der Lauf: Endet er danach, steht das Ergebnis noch in ihm.
        Optional<Antwortlauf> lauf = antworten.zu(nachricht);
        Nachricht bisher = finde(ich, gespraech, nachricht);
        return lauf.<Zuschauer>map(l -> (mitKarten, ab, bekannt) -> l.warte(mitKarten, ab, bekannt, takt))
                .orElse((mitKarten, ab, bekannt) -> new Stand(null, "", null, bisher));
    }

    /** Wartet die Antwort gerade auf den PC mit dem LLM, übernimmt das Ersatzmodell sie. Sonst geschieht nichts. */
    public void antworteKurz(UUID ich, UUID gespraech, UUID nachricht) {
        finde(ich, gespraech, nachricht);
        antworten.zu(nachricht).ifPresent(Antwortlauf::antworteKurz);
    }

    /** Behält, was schon da ist. Ist die Antwort schon fertig, geschieht nichts. */
    public void brichAb(UUID ich, UUID gespraech, UUID nachricht) {
        finde(ich, gespraech, nachricht);
        antworten.zu(nachricht).ifPresent(lauf -> lauf.brichAb(null));
    }

    /** Endgültig, samt allen Nachrichten. */
    public void loesche(UUID ich, UUID id) {
        titel(ich, id);
        antworten.brichAbIn(id);
        jdbc.sql("delete from gespraech where id = ? and person_id = ?")
                .params(id, ich)
                .update();
    }

    private String titel(UUID ich, UUID id) {
        return jdbc.sql("select titel from gespraech where id = ? and person_id = ?")
                .params(id, ich)
                .query(String.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    private UUID beginne(UUID ich, String frage) {
        return jdbc.sql("insert into gespraech (person_id, titel) values (?, ?) returning id")
                .params(ich, kurz(frage))
                .query(UUID.class)
                .single();
    }

    /** Bis zum Ende der Transaktion stellt hier niemand sonst eine Frage. */
    private UUID setzeFort(UUID ich, UUID id) {
        int geaendert = jdbc.sql("update gespraech set geaendert_am = now() where id = ? and person_id = ?")
                .params(id, ich)
                .update();
        if (geaendert == 0) {
            throw new NichtGefunden();
        }
        // Was hier noch läuft, ohne dass jemand daran arbeitet, blieb nach einem Absturz stehen.
        boolean laeuftNoch = jdbc
                .sql("select id from nachricht where gespraech_id = ? and zustand = 'laeuft'")
                .param(id)
                .query(UUID.class)
                .list()
                .stream()
                .anyMatch(antworten::laeuft);
        if (laeuftNoch) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("chat.fehler.laeuftNoch"));
        }
        jdbc.sql("update nachricht set zustand = 'abgebrochen' where gespraech_id = ? and zustand = 'laeuft'")
                .param(id)
                .update();
        return id;
    }

    private UUID fuegeHinzu(UUID gespraech, Rolle rolle, String text, Zustand zustand) {
        return jdbc.sql("insert into nachricht (gespraech_id, rolle, text, zustand) values (?, ?, ?, ?) returning id")
                .params(gespraech, klein(rolle), text, klein(zustand))
                .query(UUID.class)
                .single();
    }

    /** Vergleicht die Antwort vorher mit den Textstellen, auch wenn sie nicht vollständig ist. */
    private Nachricht speichere(Nachricht antwort, Antworten.Ergebnis ergebnis, Grundlage grundlage) {
        Antwortpruefung pruefung =
                Antwortpruefung.pruefe(ergebnis.text().replace("\0", ""), ergebnis.belege(), ergebnis.bekannt());
        Zustand zustand = ergebnis.zustand();
        Text hinweis = ergebnis.hinweis();
        Nachricht fertig = new Nachricht(
                antwort.id(),
                antwort.rolle(),
                pruefung.text(),
                null,
                zustand,
                hinweis,
                antwort.erstelltAm(),
                grundlage.karten().stream()
                        .map(k -> new Karte(
                                k.nr(),
                                k.dokument(),
                                k.seite(),
                                pruefung.quellen().contains(k.nr())))
                        .toList(),
                pruefung.beleglage(),
                pruefung.unbelegt(),
                grundlage.gesucht(),
                false,
                null,
                null,
                null,
                List.of(),
                List.of(),
                ergebnis.ersatzmodell());
        try {
            transaktion.executeWithoutResult(status -> {
                jdbc.sql("""
                                update nachricht set text = :text, zustand = :zustand, hinweis = :hinweis::jsonb,
                                       beleglage = :beleglage, unbelegt = :unbelegt, ersatzmodell = :ersatzmodell
                                 where id = :id
                                """)
                        .param("text", fertig.text())
                        .param("zustand", klein(zustand))
                        .param("hinweis", hinweis == null ? null : json.writeValueAsString(hinweis))
                        .param("beleglage", fertig.beleglage() == null ? null : klein(fertig.beleglage()))
                        .param(
                                "unbelegt",
                                fertig.unbelegt().stream()
                                        .flatMap(marke -> Stream.of(marke.anfang(), marke.ende()))
                                        .toArray(Integer[]::new))
                        .param("ersatzmodell", fertig.ersatzmodell())
                        .param("id", antwort.id())
                        .update();
                jdbc.sql("update nachricht_dokument set quelle = true where nachricht_id = ? and nr = any (?)")
                        .params(antwort.id(), pruefung.quellen().toArray(Integer[]::new))
                        .update();
            });
            return fertig;
        } catch (RuntimeException e) {
            LOG.error("Eine Antwort ließ sich nicht speichern", e);
            return new Nachricht(
                    fertig.id(),
                    fertig.rolle(),
                    fertig.text(),
                    null,
                    Zustand.ABGEBROCHEN,
                    Text.von("chat.hinweis.nichtGespeichert"),
                    fertig.erstelltAm(),
                    fertig.karten(),
                    fertig.beleglage(),
                    fertig.unbelegt(),
                    fertig.gesucht(),
                    false,
                    null,
                    null,
                    null,
                    List.of(),
                    List.of(),
                    fertig.ersatzmodell());
        }
    }

    /** Statt einer Antwort. Was die App vorher gesucht hat, gehört dann nicht dazu. */
    private Nachricht frageZurueck(UUID ich, UUID gespraech, UUID antwort, Text rueckfrage) {
        transaktion.executeWithoutResult(status -> {
            jdbc.sql("delete from nachricht_dokument where nachricht_id = ?")
                    .param(antwort)
                    .update();
            jdbc.sql("""
                            update nachricht set text = ?, zustand = 'fertig', auftrag = true, ersatzmodell = true,
                                   gesucht = null, gesucht_bei = null
                             where id = ?
                            """).params(json.writeValueAsString(rueckfrage), antwort).update();
        });
        return finde(ich, gespraech, antwort);
    }

    private Nachricht finde(UUID ich, UUID gespraech, UUID nachricht) {
        return nachrichten(ich, gespraech).stream()
                .filter(n -> n.id().equals(nachricht) && n.rolle() == Rolle.WUEHLMAUS)
                .findFirst()
                .orElseThrow(NichtGefunden::new);
    }

    private List<Nachricht> nachrichten(UUID ich, UUID gespraech) {
        List<Nachricht> nachrichten = ausDatenbank(ich, gespraech);
        if (nachrichten.stream().noneMatch(this::verwaist)) {
            return nachrichten;
        }
        // Vielleicht endete die Antwort genau zwischen Datenbank und Nachsehen, dann steht sie jetzt da.
        return ausDatenbank(ich, gespraech).stream()
                .map(n -> verwaist(n)
                        ? new Nachricht(
                                n.id(),
                                n.rolle(),
                                n.text(),
                                n.eigenerText(),
                                Zustand.ABGEBROCHEN,
                                null,
                                n.erstelltAm(),
                                n.karten(),
                                n.beleglage(),
                                n.unbelegt(),
                                n.gesucht(),
                                n.auftrag(),
                                n.aktion(),
                                n.websuche(),
                                n.sprung(),
                                n.fakten(),
                                n.umgehaengte(),
                                n.ersatzmodell())
                        : n)
                .toList();
    }

    private List<Nachricht> ausDatenbank(UUID ich, UUID gespraech) {
        List<Nachricht> nachrichten = jdbc.sql("""
                        select n.id, n.rolle, n.zustand, n.hinweis, n.erstellt_am, n.beleglage, n.unbelegt, n.auftrag,
                               n.ersatzmodell,
                               n.sprung, n.sprung_angaben,
                               nachrichtentext(n.id) as text, n.gesucht, coalesce(n.gesucht_bei, '{}') as gesucht_bei,
                               array(select p.name from person p where p.id = any (n.gesucht_bei)
                                      order by lower(p.name)) as gesucht_namen
                          from nachricht n join gespraech g on g.id = n.gespraech_id
                         where g.id = ? and g.person_id = ? order by n.id
                        """)
                .params(gespraech, ich)
                .query((zeile, nr) -> lies(ich, zeile))
                .list();
        // Erst danach: Sonst fehlten einer Antwort, die gerade fertig wird, ihre Quellen.
        Map<UUID, List<Karte>> karten = karten(ich, gespraech);
        Map<UUID, List<Faktantwort>> fakten = fakten(ich, gespraech);
        List<UUID> auftraege = nachrichten.stream()
                .filter(Nachricht::auftrag)
                .map(Nachricht::id)
                .toList();
        Map<UUID, Aktionskarte> zurAktion = aktionen.zu(ich, auftraege);
        Map<UUID, Websuchkarte> zurWebsuche = websuche.zu(ich, auftraege);
        List<UUID> gezeigte = karten.values().stream()
                .flatMap(List::stream)
                .map(karte -> karte.dokument().id())
                .distinct()
                .toList();
        Map<UUID, List<Faktangabe>> umgehaengte = umgehaengte(ich, gespraech, nachrichten, gezeigte);
        return nachrichten.stream()
                .map(n -> new Nachricht(
                        n.id(),
                        n.rolle(),
                        n.text(),
                        n.eigenerText(),
                        n.zustand(),
                        n.hinweis(),
                        n.erstelltAm(),
                        karten.getOrDefault(n.id(), List.of()),
                        n.beleglage(),
                        n.unbelegt(),
                        n.gesucht(),
                        n.auftrag(),
                        zurAktion.get(n.id()),
                        zurWebsuche.get(n.id()),
                        n.sprung(),
                        fakten.getOrDefault(n.id(), List.of()),
                        umgehaengte.getOrDefault(n.id(), List.of()),
                        n.ersatzmodell()))
                .toList();
    }

    /** Je Antwort, die es noch gibt, die gespeicherten Karten, soweit die Person die Dokumente noch sehen darf. */
    private Map<UUID, List<Karte>> karten(UUID ich, UUID gespraech) {
        record Zeile(UUID nachrichtId, int nr, UUID dokumentId, int seite, boolean quelle) {}
        List<Zeile> zeilen =
                jdbc.sql("""
                        select k.nachricht_id, k.nr, k.dokument_id, k.seite, k.quelle
                          from nachricht_dokument k join nachricht n on n.id = k.nachricht_id
                          join gespraech g on g.id = n.gespraech_id
                         where g.id = ? and g.person_id = ? and nachrichtentext(n.id) is not null
                         order by k.nachricht_id, k.nr
                        """).params(gespraech, ich).query(Zeile.class).list();
        if (zeilen.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Dokument> sichtbar =
                dokumente.finde(ich, zeilen.stream().map(Zeile::dokumentId).collect(toSet())).stream()
                        .collect(toMap(Dokument::id, Function.identity()));
        return zeilen.stream()
                .filter(zeile -> sichtbar.containsKey(zeile.dokumentId()))
                .collect(groupingBy(
                        Zeile::nachrichtId,
                        mapping(
                                zeile -> new Karte(
                                        zeile.nr(), sichtbar.get(zeile.dokumentId()), zeile.seite(), zeile.quelle()),
                                toList())));
    }

    /** Je Antwort, die es noch gibt, die Fakten darin, soweit sie noch im Dokument stehen. */
    private Map<UUID, List<Faktantwort>> fakten(UUID ich, UUID gespraech) {
        record Zeile(UUID nachricht, Set<UUID> bei, Kennung kennung, boolean weiterer) {}
        List<Zeile> zeilen = jdbc.sql("""
                        select f.nachricht_id, f.dokument_id, f.art, f.gelesen, f.weiterer,
                               coalesce(n.gesucht_bei, '{}') as bei
                          from nachricht_fakt f join nachricht n on n.id = f.nachricht_id
                          join gespraech g on g.id = n.gespraech_id
                         where g.id = ? and g.person_id = ? and nachrichtentext(n.id) is not null
                         order by f.nachricht_id, f.nr
                        """)
                .params(gespraech, ich)
                .query((satz, nr) -> new Zeile(
                        satz.getObject("nachricht_id", UUID.class),
                        Set.of((UUID[]) satz.getArray("bei").getArray()),
                        new Kennung(
                                satz.getObject("dokument_id", UUID.class),
                                Faktart.aus(satz.getString("art")),
                                satz.getString("gelesen")),
                        satz.getBoolean("weiterer")))
                .list();
        Map<Kennung, Fund> funde =
                faktenauskunft.finde(ich, zeilen.stream().map(Zeile::kennung).toList());
        return zeilen.stream()
                .filter(zeile -> funde.containsKey(zeile.kennung()))
                .collect(groupingBy(
                        Zeile::nachricht,
                        mapping(
                                zeile -> {
                                    Fund fund = funde.get(zeile.kennung());
                                    return new Faktantwort(
                                            fund.angabe(), zeile.weiterer(), !fund.betrifft(zeile.bei()));
                                },
                                toList())));
    }

    /**
     * Je Antwort des LLM die Nummern darin, die nach Auskunft eines Menschen anderen gehören als denen, nach
     * denen gefragt war. Der Text selbst bleibt, wie er ist.
     *
     * @param dokumente aus denen das LLM sie haben kann
     */
    private Map<UUID, List<Faktangabe>> umgehaengte(
            UUID ich, UUID gespraech, List<Nachricht> nachrichten, List<UUID> dokumente) {
        List<Fund> zugeordnete = faktenauskunft.zugeordnete(ich, dokumente);
        if (zugeordnete.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Set<UUID>> bei = new HashMap<>();
        jdbc.sql("select id, gesucht_bei from nachricht where gespraech_id = ? and gesucht_bei is not null")
                .param(gespraech)
                .query((RowCallbackHandler) satz -> bei.put(satz.getObject("id", UUID.class), Set.of((UUID[])
                        satz.getArray("gesucht_bei").getArray())));
        Map<UUID, List<Faktangabe>> ergebnis = new HashMap<>();
        for (Nachricht nachricht : nachrichten) {
            if (nachricht.rolle() == Rolle.WUEHLMAUS && !nachricht.text().isEmpty()) {
                Map<String, Faktangabe> darin = new LinkedHashMap<>();
                zugeordnete.stream()
                        .filter(fund -> !fund.betrifft(bei.getOrDefault(nachricht.id(), Set.of(ich))))
                        .filter(fund -> nennt(nachricht.text(), fund.angabe().wert())
                                || nennt(nachricht.text(), fund.kennung().gelesen()))
                        .forEach(fund -> darin.putIfAbsent(fund.angabe().wert(), fund.angabe()));
                ergebnis.put(nachricht.id(), List.copyOf(darin.values()));
            }
        }
        return ergebnis;
    }

    /** Ob die Nummer im Text steht, egal wie sie dort gegliedert ist. */
    private static boolean nennt(String text, String nummer) {
        String zeichen = nummer.replaceAll("[^\\p{L}\\d]", "");
        String muster = zeichen.chars()
                .mapToObj(Character::toString)
                .collect(joining("[^\\p{L}\\d]{0,3}", "(?iu)(?<![\\p{L}\\d])", "(?![\\p{L}\\d])"));
        return !zeichen.isEmpty() && Pattern.compile(muster).matcher(text).find();
    }

    private Nachricht mitUmgehaengten(UUID ich, UUID gespraech, Nachricht n) {
        List<UUID> dokumente =
                n.karten().stream().map(karte -> karte.dokument().id()).toList();
        List<Faktangabe> umgehaengte =
                umgehaengte(ich, gespraech, List.of(n), dokumente).getOrDefault(n.id(), List.of());
        return umgehaengte.isEmpty()
                ? n
                : new Nachricht(
                        n.id(),
                        n.rolle(),
                        n.text(),
                        n.eigenerText(),
                        n.zustand(),
                        n.hinweis(),
                        n.erstelltAm(),
                        n.karten(),
                        n.beleglage(),
                        n.unbelegt(),
                        n.gesucht(),
                        n.auftrag(),
                        n.aktion(),
                        n.websuche(),
                        n.sprung(),
                        n.fakten(),
                        umgehaengte,
                        n.ersatzmodell());
    }

    /** Siehe {@link Auftrag#genannte}. Nach einer Antwort des LLM ist nicht mehr klar, was gemeint wäre. */
    private static List<Faktantwort> zuletztGenannte(List<Nachricht> nachrichten) {
        // Die letzten beiden sind die neue Frage und ihre noch leere Antwort.
        for (int i = nachrichten.size() - 3; i > 0; i -= 2) {
            Nachricht antwort = nachrichten.get(i);
            if (!antwort.auftrag()) {
                return List.of();
            }
            if (!antwort.fakten().isEmpty()) {
                return antwort.fakten().stream()
                        .filter(fakt -> !fakt.weiterer())
                        .toList();
            }
        }
        return List.of();
    }

    /** Das Backend wurde beendet, während diese Antwort entstand. */
    private boolean verwaist(Nachricht nachricht) {
        return nachricht.zustand() == Zustand.LAEUFT && !antworten.laeuft(nachricht.id());
    }

    /**
     * Fragen ohne Antwort fehlen, denn viele Modelle verlangen, dass sich beide abwechseln. Aufträge fehlen,
     * sonst schriebe das LLM selbst, es habe etwas vorbereitet. Ebenso Antworten mit einer Nummer, die jemand
     * anderem gehört, sonst wiederholte es sie.
     */
    private static List<Runde> frueher(List<Nachricht> nachrichten) {
        List<Runde> ergebnis = new ArrayList<>();
        for (int i = 0; i < nachrichten.size() - 2; i += 2) {
            Nachricht antwort = nachrichten.get(i + 1);
            if (!antwort.text().isBlank()
                    && !antwort.auftrag()
                    && antwort.umgehaengte().isEmpty()) {
                ergebnis.add(new Runde(antwort.id(), nachrichten.get(i).text(), antwort.text(), antwort.unbelegt()));
            }
        }
        return ergebnis;
    }

    /** Der Anfang der Frage, möglichst bis zum Ende eines Wortes. */
    static String kurz(String frage) {
        String zeile = frage.replaceAll("\\s+", " ");
        if (zeile.length() <= TITEL_HOECHSTENS) {
            return zeile;
        }
        int ende = zeile.lastIndexOf(' ', TITEL_HOECHSTENS);
        if (ende < TITEL_HOECHSTENS / 2) {
            ende = Character.isHighSurrogate(zeile.charAt(TITEL_HOECHSTENS - 1))
                    ? TITEL_HOECHSTENS - 1
                    : TITEL_HOECHSTENS;
        }
        return zeile.substring(0, ende) + " …";
    }

    /** Noch ohne Dokumente und Aktion. */
    private Nachricht lies(UUID ich, ResultSet zeile) throws SQLException {
        UUID id = zeile.getObject("id", UUID.class);
        String text = zeile.getString("text");
        Rolle rolle = Rolle.valueOf(zeile.getString("rolle").toUpperCase(Locale.ROOT));
        Zustand zustand = Zustand.valueOf(zeile.getString("zustand").toUpperCase(Locale.ROOT));
        Gesucht gesucht = zeile.getString("gesucht") == null
                ? null
                : Gesucht.aus(
                        ich,
                        zeile.getString("gesucht"),
                        Set.of((UUID[]) zeile.getArray("gesucht_bei").getArray()),
                        List.of((String[]) zeile.getArray("gesucht_namen").getArray()));
        if (text == null) {
            // Ein Dokument dahinter ist beschränkt oder gelöscht. Was davon, bleibt offen.
            return new Nachricht(
                    id,
                    rolle,
                    "",
                    null,
                    zustand,
                    NICHT_MEHR_VERFUEGBAR,
                    zeit(zeile, "erstellt_am"),
                    List.of(),
                    null,
                    List.of(),
                    null,
                    zeile.getBoolean("auftrag"),
                    null,
                    null,
                    null,
                    List.of(),
                    List.of(),
                    zeile.getBoolean("ersatzmodell"));
        }
        boolean eigener = rolle == Rolle.WUEHLMAUS && zeile.getBoolean("auftrag");
        String lage = zeile.getString("beleglage");
        Integer[] grenzen = (Integer[]) zeile.getArray("unbelegt").getArray();
        return new Nachricht(
                id,
                rolle,
                eigener ? "" : text,
                eigener ? json.readValue(text, Text.class) : null,
                zustand,
                zeile.getString("hinweis") == null ? null : json.readValue(zeile.getString("hinweis"), Text.class),
                zeit(zeile, "erstellt_am"),
                List.of(),
                lage == null ? null : Beleglage.valueOf(lage.toUpperCase(Locale.ROOT)),
                IntStream.range(0, grenzen.length / 2)
                        .mapToObj(i -> new Marke(grenzen[2 * i], grenzen[2 * i + 1]))
                        .toList(),
                gesucht,
                zeile.getBoolean("auftrag"),
                null,
                null,
                Sprungziel.aus(zeile.getString("sprung"), zeile.getString("sprung_angaben"), json),
                List.of(),
                List.of(),
                zeile.getBoolean("ersatzmodell"));
    }

    private static Instant zeit(ResultSet zeile, String spalte) throws SQLException {
        return zeile.getObject(spalte, OffsetDateTime.class).toInstant();
    }

    private static String klein(Enum<?> wert) {
        return wert.name().toLowerCase(Locale.ROOT);
    }
}
