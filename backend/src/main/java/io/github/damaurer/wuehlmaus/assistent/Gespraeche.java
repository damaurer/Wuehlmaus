package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.assistent.Antwortlauf.Stand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.suche.Suche;
import io.github.damaurer.wuehlmaus.suche.Suche.Filter;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gespräche einer Person mit dem Assistenten. Für alle anderen gibt es sie nicht, auch nicht für den
 * Verwalter. Jede Abfrage prüft das selbst, der Zeilenschutz der Datenbank ist das zweite Netz.
 */
@Component
public class Gespraeche {

    private static final Logger LOG = LoggerFactory.getLogger(Gespraeche.class);

    private static final int FRAGE_HOECHSTENS = 4000;
    private static final int TITEL_HOECHSTENS = 80;

    /** So viel vom bisherigen Gespräch bekommt das LLM mit, in Zeichen. Das sind rund 3.000 Token. */
    private static final int VERLAUF_HOECHSTENS = 10_000;

    /** Mehr stehen in der Suche. Am Handy füllen schon drei den Bildschirm. */
    private static final int KARTEN_HOECHSTENS = 3;

    /** Hier ist nichts zu suchen, auch wenn „Danke“ in manchem Brief steht. */
    private static final Pattern NUR_HOEFLICH = Pattern.compile(
            "((hallo|hi|hey|moin|guten|morgen|tag|abend|danke|dank|vielen|schön|sehr|ok|okay|super|prima|ja|nein"
                    + "|bitte|tschüss)[^\\p{L}\\p{N}]*)+",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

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

    public record Gespraechszeile(UUID id, String titel, Instant geaendertAm) {}

    /**
     * Ein Dokument, das zur Frage passt. Alles daran kommt aus der Datenbank, nie vom LLM.
     *
     * @param seite mit der Fundstelle
     */
    public record Karte(Dokument dokument, int seite) {}

    /**
     * @param text bei einer laufenden Antwort noch leer, sie kommt über {@link #verfolge}
     * @param hinweis warum die Antwort fehlt oder unvollständig ist. Fehlt, wenn die Person selbst
     *     abgebrochen hat
     * @param karten das beste zuerst, nur bei Antworten und nur, was die Person jetzt sehen darf
     */
    public record Nachricht(
            UUID id,
            Rolle rolle,
            String text,
            Zustand zustand,
            @Nullable String hinweis,
            Instant erstelltAm,
            List<Karte> karten) {}

    /** @param nachrichten die älteste zuerst, auf jede Frage folgt eine Antwort */
    public record Gespraech(UUID id, String titel, List<Nachricht> nachrichten) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Antworten antworten;
    private final Suche suche;
    private final Dokumente dokumente;

    Gespraeche(
            JdbcClient jdbc, TransactionTemplate transaktion, Antworten antworten, Suche suche, Dokumente dokumente) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.antworten = antworten;
        this.suche = suche;
        this.dokumente = dokumente;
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
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST, "Nachricht passt nicht", "Eine Nachricht braucht 1 bis 4.000 Zeichen.");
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
        List<Message> verlauf = verlauf(ergebnis.nachrichten());
        Nachricht antwort = ergebnis.nachrichten().getLast();
        Thread.ofVirtual()
                .name("antwort")
                .start(() -> Zugriff.alsPerson(ich, () -> {
                    lauf[0].zeige(sucheKarten(ich, frage, antwort.id()));
                    antworten.antworte(
                            lauf[0],
                            verlauf,
                            (inhalt, zustand, hinweis) ->
                                    speichere(antwort, inhalt, zustand, hinweis, lauf[0].karten()));
                    return null;
                }));
        return ergebnis;
    }

    /** Die Dokumente zur Frage, noch bevor das LLM etwas schreibt. Wirft nichts, ohne sie geht es auch weiter. */
    private List<Karte> sucheKarten(UUID ich, String frage, UUID antwort) {
        String gesucht = Passwortfilter.ohneErsatz(frage).strip();
        if (gesucht.length() > Suche.ZEICHEN_HOECHSTENS) {
            gesucht = gesucht.substring(0, Suche.ZEICHEN_HOECHSTENS);
        }
        if (gesucht.isEmpty() || NUR_HOEFLICH.matcher(gesucht).matches()) {
            return List.of();
        }
        try {
            List<Karte> karten =
                    suche.passende(ich, gesucht, new Filter(ich, null, null, null), KARTEN_HOECHSTENS).stream()
                            .map(treffer -> new Karte(
                                    treffer.dokument(),
                                    treffer.stellen().getFirst().seite()))
                            .toList();
            for (int i = 0; i < karten.size(); i++) {
                jdbc.sql("insert into nachricht_dokument (nachricht_id, nr, dokument_id, seite) values (?, ?, ?, ?)")
                        .params(
                                antwort,
                                i + 1,
                                karten.get(i).dokument().id(),
                                karten.get(i).seite())
                        .update();
            }
            return karten;
        } catch (RuntimeException e) {
            LOG.warn("Zu einer Frage ließen sich keine Dokumente suchen", e);
            return List.of();
        }
    }

    /** Was eine Antwort bisher ergeben hat. Das Warten übernimmt der Aufrufer mit dem Ergebnis. */
    interface Zuschauer {

        /** Wartet auf Karten und auf Neues nach den ersten {@code ab} Zeichen, höchstens für die Dauer des Takts. */
        Stand warte(boolean mitKarten, int ab) throws InterruptedException;
    }

    /** Sieht einer Antwort zu, egal ob sie noch entsteht oder schon fertig ist. */
    Zuschauer verfolge(UUID ich, UUID gespraech, UUID nachricht, Duration takt) {
        // Zuerst der Lauf: Endet er danach, steht das Ergebnis noch in ihm.
        Optional<Antwortlauf> lauf = antworten.zu(nachricht);
        Nachricht bisher = finde(ich, gespraech, nachricht);
        return lauf.<Zuschauer>map(l -> (mitKarten, ab) -> l.warte(mitKarten, ab, takt))
                .orElse((mitKarten, ab) -> new Stand(null, "", bisher));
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
            throw new Abgelehnt(
                    HttpStatus.CONFLICT,
                    "Antwort läuft noch",
                    "Die Wühlmaus antwortet noch. Warte auf das Ende oder brich die Antwort ab.");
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

    private Nachricht speichere(
            Nachricht antwort, String text, Zustand zustand, @Nullable String hinweis, List<Karte> karten) {
        String inhalt = text.replace("\0", "");
        try {
            jdbc.sql("update nachricht set text = :text, zustand = :zustand, hinweis = :hinweis where id = :id")
                    .param("text", inhalt)
                    .param("zustand", klein(zustand))
                    .param("hinweis", hinweis)
                    .param("id", antwort.id())
                    .update();
        } catch (RuntimeException e) {
            LOG.error("Eine Antwort ließ sich nicht speichern", e);
            return new Nachricht(
                    antwort.id(),
                    antwort.rolle(),
                    inhalt,
                    Zustand.ABGEBROCHEN,
                    "Die Antwort ließ sich nicht speichern.",
                    antwort.erstelltAm(),
                    karten);
        }
        return new Nachricht(antwort.id(), antwort.rolle(), inhalt, zustand, hinweis, antwort.erstelltAm(), karten);
    }

    private Nachricht finde(UUID ich, UUID gespraech, UUID nachricht) {
        return nachrichten(ich, gespraech).stream()
                .filter(n -> n.id().equals(nachricht) && n.rolle() == Rolle.WUEHLMAUS)
                .findFirst()
                .orElseThrow(NichtGefunden::new);
    }

    private List<Nachricht> nachrichten(UUID ich, UUID gespraech) {
        Map<UUID, List<Karte>> karten = karten(ich, gespraech);
        Supplier<List<Nachricht>> ausDatenbank = () -> jdbc.sql("""
                        select n.* from nachricht n join gespraech g on g.id = n.gespraech_id
                         where g.id = ? and g.person_id = ? order by n.id
                        """)
                .params(gespraech, ich)
                .query((zeile, nr) -> lies(zeile, karten))
                .list();
        List<Nachricht> nachrichten = ausDatenbank.get();
        if (nachrichten.stream().noneMatch(this::verwaist)) {
            return nachrichten;
        }
        // Vielleicht endete die Antwort genau zwischen Datenbank und Nachsehen, dann steht sie jetzt da.
        return ausDatenbank.get().stream()
                .map(n -> verwaist(n)
                        ? new Nachricht(
                                n.id(), n.rolle(), n.text(), Zustand.ABGEBROCHEN, null, n.erstelltAm(), n.karten())
                        : n)
                .toList();
    }

    /** Je Antwort die gespeicherten Karten, soweit die Person die Dokumente noch sehen darf. */
    private Map<UUID, List<Karte>> karten(UUID ich, UUID gespraech) {
        record Zeile(UUID nachrichtId, UUID dokumentId, int seite) {}
        List<Zeile> zeilen =
                jdbc.sql("""
                        select k.nachricht_id, k.dokument_id, k.seite
                          from nachricht_dokument k join nachricht n on n.id = k.nachricht_id
                          join gespraech g on g.id = n.gespraech_id
                         where g.id = ? and g.person_id = ? order by k.nachricht_id, k.nr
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
                        mapping(zeile -> new Karte(sichtbar.get(zeile.dokumentId()), zeile.seite()), toList())));
    }

    /** Das Backend wurde beendet, während diese Antwort entstand. */
    private boolean verwaist(Nachricht nachricht) {
        return nachricht.zustand() == Zustand.LAEUFT && !antworten.laeuft(nachricht.id());
    }

    /**
     * Die letzten Fragen samt ihren Antworten und die neue Frage. Fragen ohne Antwort fehlen, denn viele
     * Modelle verlangen, dass sich beide abwechseln.
     */
    static List<Message> verlauf(List<Nachricht> nachrichten) {
        List<Message> ergebnis = new ArrayList<>();
        int neue = nachrichten.size() - 2;
        ergebnis.add(new UserMessage(nachrichten.get(neue).text()));
        int laenge = 0;
        for (int i = neue - 2; i >= 0; i -= 2) {
            String frage = nachrichten.get(i).text();
            String antwort = nachrichten.get(i + 1).text();
            if (antwort.isBlank()) {
                continue;
            }
            laenge += frage.length() + antwort.length();
            if (laenge > VERLAUF_HOECHSTENS) {
                break;
            }
            ergebnis.addFirst(new AssistantMessage(antwort));
            ergebnis.addFirst(new UserMessage(frage));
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

    private static Nachricht lies(ResultSet zeile, Map<UUID, List<Karte>> karten) throws SQLException {
        UUID id = zeile.getObject("id", UUID.class);
        return new Nachricht(
                id,
                Rolle.valueOf(zeile.getString("rolle").toUpperCase(Locale.ROOT)),
                zeile.getString("text"),
                Zustand.valueOf(zeile.getString("zustand").toUpperCase(Locale.ROOT)),
                zeile.getString("hinweis"),
                zeit(zeile, "erstellt_am"),
                karten.getOrDefault(id, List.of()));
    }

    private static Instant zeit(ResultSet zeile, String spalte) throws SQLException {
        return zeile.getObject(spalte, OffsetDateTime.class).toInstant();
    }

    private static String klein(Enum<?> wert) {
        return wert.name().toLowerCase(Locale.ROOT);
    }
}
