package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Die Übergänge eines Auftrags in der Datenbank. Die Uhr der Datenbank gilt.
 *
 * <p>Alles, was einen laufenden Auftrag ändert, verlangt dessen Sperre. Wer sie verloren hat, ändert
 * nichts mehr.
 */
@Component
class Warteschlange {

    static final int VERSUCHE = Auftrag.VERSUCHE;

    private static final int FEHLER_LAENGE = 2000;
    private static final TypeReference<Map<String, String>> ANGABEN = new TypeReference<>() {};

    record Uebernommen(Auftrag auftrag, UUID sperre) {}

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TransactionTemplate transaktion;
    private final Fehlerursachen ursachen;
    private final long sperrdauerMillis;

    Warteschlange(
            JdbcClient jdbc,
            JsonMapper json,
            PlatformTransactionManager transaktionen,
            Fehlerursachen ursachen,
            @Value("${wuehlmaus.auftraege.sperrdauer}") Duration sperrdauer) {
        this.jdbc = jdbc;
        this.json = json;
        this.transaktion = new TransactionTemplate(transaktionen);
        this.ursachen = ursachen;
        this.sperrdauerMillis = sperrdauer.toMillis();
    }

    /**
     * Übernimmt den nächsten Auftrag, auch einen, dessen Ausführung abgebrochen ist.
     *
     * @param mitLlm nur Aufträge, die das LLM brauchen, sonst nur die übrigen
     * @param ohne Arten, die gerade nicht beginnen dürfen
     */
    Optional<Uebernommen> uebernimm(boolean mitLlm, Set<String> ohne) {
        return jdbc.sql("""
                        update auftrag set zustand = 'laeuft', versuche = versuche + 1, sperre = gen_random_uuid(),
                               gesperrt_bis = now() + :sperrdauer * interval '1 millisecond'
                         where id = (
                           select id from auftrag
                            where ((zustand = 'bereit' and fruehestens_am <= now())
                                or (zustand = 'laeuft' and gesperrt_bis < now() and versuche < :versuche))
                              and braucht_llm = :mitLlm and art <> all (:ohne)
                            order by vorrang, fruehestens_am
                            limit 1 for update skip locked)
                        returning id, art, angaben, versuche, sperre
                        """)
                .param("sperrdauer", sperrdauerMillis)
                .param("versuche", VERSUCHE)
                .param("mitLlm", mitLlm)
                .param("ohne", ohne.toArray(String[]::new))
                .query((satz, nummer) -> new Uebernommen(
                        new Auftrag(
                                satz.getObject("id", UUID.class),
                                satz.getString("art"),
                                json.readValue(satz.getString("angaben"), ANGABEN),
                                satz.getInt("versuche")),
                        satz.getObject("sperre", UUID.class)))
                .optional();
    }

    void verlaengere(Uebernommen arbeit) {
        jdbc.sql("""
                        update auftrag set gesperrt_bis = now() + ? * interval '1 millisecond'
                         where id = ? and sperre = ?
                        """)
                .params(sperrdauerMillis, arbeit.auftrag().id(), arbeit.sperre())
                .update();
    }

    /**
     * Vermerkt den Auftrag als fertig und speichert sein Ergebnis, beides oder keines.
     *
     * @return {@code false}, wenn die Sperre inzwischen verloren ist
     */
    boolean schliesseAb(Uebernommen arbeit, Abschluss abschluss, boolean taeglich) {
        return transaktion.execute(status -> {
            if (beende(arbeit) == 0) {
                return false;
            }
            if (taeglich) {
                // Der gelungene Lauf macht frühere gescheiterte Läufe derselben Aufgabe gegenstandslos.
                jdbc.sql("delete from auftrag where art = ? and zustand = 'gescheitert'")
                        .param(arbeit.auftrag().art())
                        .update();
            }
            abschluss.speichere();
            return true;
        });
    }

    /** Nach dem letzten Versuch ist Schluss, sonst geht es nach einer wachsenden Pause weiter. */
    void vermerkeFehler(Uebernommen arbeit, Throwable fehler) {
        boolean gescheitert = letzterVersuch(arbeit);
        jdbc.sql("""
                        update auftrag set zustand = :zustand, sperre = null, gesperrt_bis = null,
                               letzter_fehler = :fehler, ursache = :ursache, fehlerklassen = :klassen,
                               beendet_am = case when :gescheitert then now() end,
                               fruehestens_am = now() + :pause * interval '1 second'
                         where id = :id and sperre = :sperre
                        """)
                .param("zustand", gescheitert ? "gescheitert" : "bereit")
                .param("gescheitert", gescheitert)
                .param("fehler", text(fehler))
                .param("ursache", ursachen.zu(fehler).gespeichert())
                .param("klassen", Fehlerursachen.klassen(fehler))
                .param(
                        "pause",
                        gescheitert ? 0 : pause(arbeit.auftrag().versuch()).toSeconds())
                .param("id", arbeit.auftrag().id())
                .param("sperre", arbeit.sperre())
                .update();
    }

    /**
     * Beim geordneten Beenden und wenn die Arbeit Platz gemacht hat: Der Versuch zählt nicht, und es geht
     * weiter, sobald es wieder darf.
     */
    void gibZurueck(Uebernommen arbeit) {
        jdbc.sql("""
                        update auftrag set zustand = 'bereit', sperre = null, gesperrt_bis = null, versuche = versuche - 1
                         where id = ? and sperre = ?
                        """).params(arbeit.auftrag().id(), arbeit.sperre()).update();
    }

    /**
     * Beendet Aufträge, bei denen auch der letzte Versuch abgebrochen ist. Ein Auftrag, der das Backend
     * abstürzen lässt, tut das sonst immer wieder.
     */
    int beendeAbgebrochene() {
        return jdbc.sql("""
                        update auftrag set zustand = 'gescheitert', sperre = null, gesperrt_bis = null, beendet_am = now(),
                               letzter_fehler = 'Das Backend wurde jedes Mal mittendrin beendet.', ursache = :ursache,
                               fehlerklassen = null
                         where zustand = 'laeuft' and gesperrt_bis < now() and versuche >= :versuche
                        """)
                .param("ursache", Fehlerursache.ABGEBROCHEN.gespeichert())
                .param("versuche", VERSUCHE)
                .update();
    }

    int loescheFertige(Duration aelterAls) {
        return jdbc.sql("""
                        delete from auftrag
                         where zustand = 'fertig' and beendet_am < now() - ? * interval '1 second'
                        """).param(aelterAls.toSeconds()).update();
    }

    static boolean letzterVersuch(Uebernommen arbeit) {
        return arbeit.auftrag().letzterVersuch();
    }

    /** 1, 4, 16 und 64 Minuten: Kurze Störungen sind schnell vorbei, lange kosten wenig. */
    static Duration pause(int versuch) {
        return Duration.ofMinutes(1L << 2 * (versuch - 1));
    }

    private int beende(Uebernommen arbeit) {
        return jdbc.sql("""
                        update auftrag set zustand = 'fertig', sperre = null, gesperrt_bis = null, beendet_am = now()
                         where id = ? and sperre = ?
                        """).params(arbeit.auftrag().id(), arbeit.sperre()).update();
    }

    private static String text(Throwable fehler) {
        String text = fehler.toString().replace("\0", ""); // Nullzeichen nimmt PostgreSQL nicht an
        return text.substring(0, Math.min(text.length(), FEHLER_LAENGE));
    }
}
