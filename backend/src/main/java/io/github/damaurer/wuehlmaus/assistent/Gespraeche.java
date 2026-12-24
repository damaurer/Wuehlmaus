package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.assistent.Antwortlauf.Stand;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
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
     * @param text bei einer laufenden Antwort noch leer, sie kommt über {@link #verfolge}
     * @param hinweis warum die Antwort fehlt oder unvollständig ist. Fehlt, wenn die Person selbst
     *     abgebrochen hat
     */
    public record Nachricht(
            UUID id,
            Rolle rolle,
            String text,
            Zustand zustand,
            @Nullable String hinweis,
            Instant erstelltAm) {}

    /** @param nachrichten die älteste zuerst, auf jede Frage folgt eine Antwort */
    public record Gespraech(UUID id, String titel, List<Nachricht> nachrichten) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Antworten antworten;

    Gespraeche(JdbcClient jdbc, TransactionTemplate transaktion, Antworten antworten) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.antworten = antworten;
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
                    antworten.antworte(
                            lauf[0],
                            verlauf,
                            (inhalt, zustand, hinweis) -> speichere(antwort, inhalt, zustand, hinweis));
                    return null;
                }));
        return ergebnis;
    }

    /** Was eine Antwort bisher ergeben hat. Das Warten übernimmt der Aufrufer mit dem Ergebnis. */
    interface Zuschauer {

        /** Wartet auf Neues nach den ersten {@code ab} Zeichen, höchstens für die Dauer des Takts. */
        Stand warte(int ab) throws InterruptedException;
    }

    /** Sieht einer Antwort zu, egal ob sie noch entsteht oder schon fertig ist. */
    Zuschauer verfolge(UUID ich, UUID gespraech, UUID nachricht, Duration takt) {
        // Zuerst der Lauf: Endet er danach, steht das Ergebnis noch in ihm.
        Optional<Antwortlauf> lauf = antworten.zu(nachricht);
        Nachricht bisher = finde(ich, gespraech, nachricht);
        return lauf.<Zuschauer>map(l -> ab -> l.warte(ab, takt)).orElse(ab -> new Stand("", bisher));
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

    private Nachricht speichere(Nachricht antwort, String text, Zustand zustand, @Nullable String hinweis) {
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
                    antwort.erstelltAm());
        }
        return new Nachricht(antwort.id(), antwort.rolle(), inhalt, zustand, hinweis, antwort.erstelltAm());
    }

    private Nachricht finde(UUID ich, UUID gespraech, UUID nachricht) {
        return nachrichten(ich, gespraech).stream()
                .filter(n -> n.id().equals(nachricht) && n.rolle() == Rolle.WUEHLMAUS)
                .findFirst()
                .orElseThrow(NichtGefunden::new);
    }

    private List<Nachricht> nachrichten(UUID ich, UUID gespraech) {
        Supplier<List<Nachricht>> ausDatenbank = () ->
                jdbc.sql("""
                        select n.* from nachricht n join gespraech g on g.id = n.gespraech_id
                         where g.id = ? and g.person_id = ? order by n.id
                        """).params(gespraech, ich).query(Gespraeche::lies).list();
        List<Nachricht> nachrichten = ausDatenbank.get();
        if (nachrichten.stream().noneMatch(this::verwaist)) {
            return nachrichten;
        }
        // Vielleicht endete die Antwort genau zwischen Datenbank und Nachsehen, dann steht sie jetzt da.
        return ausDatenbank.get().stream()
                .map(n -> verwaist(n)
                        ? new Nachricht(n.id(), n.rolle(), n.text(), Zustand.ABGEBROCHEN, null, n.erstelltAm())
                        : n)
                .toList();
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

    private static Nachricht lies(ResultSet zeile, int nr) throws SQLException {
        return new Nachricht(
                zeile.getObject("id", UUID.class),
                Rolle.valueOf(zeile.getString("rolle").toUpperCase(Locale.ROOT)),
                zeile.getString("text"),
                Zustand.valueOf(zeile.getString("zustand").toUpperCase(Locale.ROOT)),
                zeile.getString("hinweis"),
                zeit(zeile, "erstellt_am"));
    }

    private static Instant zeit(ResultSet zeile, String spalte) throws SQLException {
        return zeile.getObject(spalte, OffsetDateTime.class).toInstant();
    }

    private static String klein(Enum<?> wert) {
        return wert.name().toLowerCase(Locale.ROOT);
    }
}
