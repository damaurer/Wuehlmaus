package io.github.damaurer.wuehlmaus.websuche;

import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.websuche.Suchdienst.Suchfehler;
import io.github.damaurer.wuehlmaus.websuche.Suchdienst.Webtreffer;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;

/**
 * Sucht im Web, aber nie von selbst: Aus dem Chat entsteht nur eine Karte mit dem Suchtext. Hinaus geht er erst mit
 * {@link #suche}, und dort steht nichts Persönliches, das die Person nicht eigens zugelassen hat.
 */
@Component
public class Websuche {

    public static final int SUCHTEXT_HOECHSTENS = 200;

    /** Verrät nichts über den Haushalt. */
    private static final String PROBE = "Wikipedia";

    /**
     * Eine Stelle im Suchtext, die nur mit eigener Zustimmung hinausgeht.
     *
     * @param ende nicht mehr dabei
     */
    public record Persoenliches(int anfang, int ende, Text was) {}

    /**
     * @param suchtext der Vorschlag, nach dem Suchen der zuletzt gesuchte
     * @param persoenliches was darin auffällt
     * @param gesuchtAm fehlt, solange nichts hinausging
     */
    public record Websuchkarte(
            UUID id,
            String suchtext,
            List<Persoenliches> persoenliches,
            @Nullable Instant gesuchtAm) {}

    private final Websuchspeicher speicher;
    private final Suchdienst suchdienst;
    private final Suchtextpruefung pruefung;
    private final Websuchergebnisse ergebnisse;
    private final Zugaenge zugaenge;
    private final JdbcClient jdbc;
    private final Clock uhr;

    Websuche(
            Websuchspeicher speicher,
            Suchdienst suchdienst,
            Suchtextpruefung pruefung,
            Websuchergebnisse ergebnisse,
            Zugaenge zugaenge,
            JdbcClient jdbc,
            Clock uhr) {
        this.speicher = speicher;
        this.suchdienst = suchdienst;
        this.pruefung = pruefung;
        this.ergebnisse = ergebnisse;
        this.zugaenge = zugaenge;
        this.jdbc = jdbc;
        this.uhr = uhr;
    }

    public boolean eingerichtet() {
        return Zugriff.alsDienst(speicher::lies).isPresent();
    }

    /** Legt die Karte zu einer Antwort im Chat an. Hinaus geht dabei nichts. */
    public void schlageVor(UUID ich, UUID nachricht, String suchtext) {
        jdbc.sql("insert into websuche (person_id, nachricht_id, suchtext) values (?, ?, ?)")
                .params(ich, nachricht, kurz(einzeilig(suchtext)))
                .update();
    }

    /** Die Karten zu diesen Antworten, soweit es welche gibt. */
    public Map<UUID, Websuchkarte> zu(UUID ich, Collection<UUID> nachrichten) {
        record Zeile(
                UUID nachrichtId,
                UUID id,
                String suchtext,
                @Nullable OffsetDateTime gesuchtAm) {}
        if (nachrichten.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                        select nachricht_id, id, suchtext, gesucht_am from websuche
                         where person_id = ? and nachricht_id = any (?)
                        """).params(ich, nachrichten.toArray(UUID[]::new)).query(Zeile.class).list().stream()
                .collect(toMap(
                        Zeile::nachrichtId,
                        zeile -> new Websuchkarte(
                                zeile.id(),
                                zeile.suchtext(),
                                pruefung.pruefe(ich, zeile.suchtext()),
                                zeile.gesuchtAm() == null
                                        ? null
                                        : zeile.gesuchtAm().toInstant())));
    }

    /** Schickt nichts hinaus. */
    List<Persoenliches> pruefe(UUID ich, @Nullable String suchtext) {
        String text = einzeilig(suchtext);
        return text.length() > SUCHTEXT_HOECHSTENS ? List.of() : pruefung.pruefe(ich, text);
    }

    /**
     * Schickt genau diesen Text an den Suchdienst.
     *
     * @param zugelassen was die Person trotz des Hinweises mitschicken will. Fehlt etwas davon, geht nichts hinaus
     */
    List<Webtreffer> suche(UUID ich, UUID karte, @Nullable String suchtext, @Nullable Set<String> zugelassen) {
        String text = einzeilig(suchtext);
        if (text.isEmpty() || text.length() > SUCHTEXT_HOECHSTENS) {
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST, Text.von("websuche.fehler.laenge", "hoechstens", SUCHTEXT_HOECHSTENS));
        }
        if (jdbc.sql("select from websuche where id = ? and person_id = ?")
                .params(karte, ich)
                .query((zeile, nr) -> true)
                .optional()
                .isEmpty()) {
            throw new NichtGefunden();
        }
        Set<String> erlaubt = zugelassen == null ? Set.of() : zugelassen;
        if (pruefung.pruefe(ich, text).stream()
                .anyMatch(fund -> !erlaubt.contains(text.substring(fund.anfang(), fund.ende())))) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("websuche.fehler.persoenliches"));
        }
        jdbc.sql("update websuche set suchtext = ?, gesucht_am = ? where id = ?")
                .params(text, OffsetDateTime.now(uhr), karte)
                .update();
        return frage(text);
    }

    /** Ob der Suchdienst antwortet. Auch das nur, wenn der Verwalter es auslöst. */
    @PreAuthorize("hasRole('VERWALTER')")
    int probiere() {
        return frage(PROBE).size();
    }

    private List<Webtreffer> frage(String text) {
        Websucheinstellung einstellung = Zugriff.alsDienst(speicher::lies)
                .orElseThrow(() -> new Abgelehnt(HttpStatus.CONFLICT, Text.von("websuche.fehler.nichtEingerichtet")));
        String schluessel = schluessel(einstellung.zugang());
        String ergebnis = Websuchergebnisse.GESCHEITERT;
        try {
            List<Webtreffer> treffer =
                    suchdienst.suche(einstellung.anbieter(), speicher.adresse(einstellung), schluessel, text);
            ergebnis = treffer.isEmpty() ? Websuchergebnisse.NICHTS : Websuchergebnisse.TREFFER;
            return treffer;
        } catch (Suchfehler e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, e.text());
        } finally {
            String ausgang = ergebnis;
            Zugriff.alsDienst(() -> {
                ergebnisse.merke(einstellung.anbieter(), ausgang);
                return null;
            });
        }
    }

    private String schluessel(@Nullable UUID zugang) {
        if (zugang == null) {
            return "";
        }
        try {
            return Zugriff.alsDienst(() -> zugaenge.lies(zugang)).klartext();
        } catch (IllegalStateException e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("websuche.fehler.schluesselUnlesbar"));
        }
    }

    static String einzeilig(@Nullable String text) {
        return text == null ? "" : text.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
    }

    /** Möglichst bis zum Ende eines Wortes. */
    private static String kurz(String text) {
        if (text.length() <= SUCHTEXT_HOECHSTENS) {
            return text;
        }
        int ende = text.lastIndexOf(' ', SUCHTEXT_HOECHSTENS);
        return text.substring(0, ende > SUCHTEXT_HOECHSTENS / 2 ? ende : SUCHTEXT_HOECHSTENS)
                .strip();
    }
}
