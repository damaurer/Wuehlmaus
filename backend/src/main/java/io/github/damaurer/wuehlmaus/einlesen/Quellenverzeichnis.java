package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Quellenart;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Was die Überwachung über die Quellen wissen muss. Nur mit {@code Zugriff.alsDienst}. */
@Component
class Quellenverzeichnis {

    record Ordner(UUID id, Ablagepfad pfad, boolean aktiv) {}

    /** Damit eine Änderung sofort gilt und nicht erst beim nächsten Nachsehen. */
    record QuelleGeaendert() {}

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher ereignisse;

    Quellenverzeichnis(JdbcClient jdbc, ApplicationEventPublisher ereignisse) {
        this.ereignisse = ereignisse;
        this.jdbc = jdbc;
    }

    /** Alle Ordner dieser Art, auch abgeschaltete. */
    List<Ordner> ordner(Quellenart art) {
        return jdbc.sql("select id, pfad, aktiv from quelle where art = ? and pfad is not null order by id")
                .param(gespeichert(art))
                .query((satz, zeile) -> new Ordner(
                        satz.getObject("id", UUID.class),
                        new Ablagepfad(satz.getString("pfad")),
                        satz.getBoolean("aktiv")))
                .list();
    }

    /** Für Eingang und Bestand, die es nur einmal gibt. Vor dem ersten Einlesen sind sie an. */
    boolean aktiv(Quellenart art) {
        return jdbc.sql("select coalesce((select aktiv from quelle where art = ?), true)")
                .param(gespeichert(art))
                .query(Boolean.class)
                .single();
    }

    /** Auf die Minute genau, sonst entstünde bei jedem Nachsehen eine neue Zeile. */
    void vermerkeNachgesehen(UUID quelle) {
        jdbc.sql("""
                        update quelle set nachgesehen_am = now()
                         where id = ? and (nachgesehen_am is null or nachgesehen_am < now() - interval '1 minute')
                        """).param(quelle).update();
    }

    /**
     * Wird aus einem Ordner im Eingang eine eigene Quelle, gehört ihr auch, was dort schon gefunden, aber noch nicht
     * aufgenommen ist.
     */
    void uebergibFunde(UUID eingang) {
        jdbc.sql("""
                        update fund f set quelle_id = q.id
                          from quelle q
                         where f.quelle_id = ? and q.art = 'eingangsordner' and starts_with(f.pfad, q.pfad || '/')
                           and not exists (select from fund x where x.quelle_id = q.id and x.pfad = f.pfad)
                        """).param(eingang).update();
    }

    /** Wirft {@link NichtGefunden}, wenn die Person von der Quelle nichts wissen darf. */
    boolean darfSchalten(UUID ich, UUID quelle) {
        record Recht(boolean postfach, boolean eigenes, boolean verwalter) {}
        Recht recht = jdbc.sql("""
                        select art = 'postfach' as postfach, coalesce(person_id = :ich, false) as eigenes,
                               exists (select from person where id = :ich and rolle = 'verwalter' and aktiv) as verwalter
                          from quelle where id = :quelle and getrennt_am is null
                        """)
                .param("ich", ich)
                .param("quelle", quelle)
                .query(Recht.class)
                .optional()
                .filter(eines -> !eines.postfach() || eines.eigenes())
                .orElseThrow(NichtGefunden::new);
        return recht.postfach() || recht.verwalter();
    }

    /**
     * Nur in einer Transaktion. Ob die Person das darf, prüft der Aufrufer.
     *
     * @return ob sich etwas geändert hat
     */
    boolean schalte(UUID ich, UUID quelle, boolean aktiv) {
        boolean bisher = jdbc.sql("select aktiv from quelle where id = ? for update")
                .param(quelle)
                .query(Boolean.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        if (bisher == aktiv) {
            return false;
        }
        jdbc.sql("update quelle set aktiv = ? where id = ?")
                .params(aktiv, quelle)
                .update();
        vermerke(ich, aktiv ? "quelle_eingeschaltet" : "quelle_abgeschaltet", quelle, null, null);
        return true;
    }

    /**
     * Schreibt ins Protokoll und meldet {@link QuelleGeaendert}. Die Id der Quelle steht in {@code vorgang_id}.
     *
     * @param vorher als JSON, ebenso {@code nachher}
     */
    void vermerke(UUID ich, String art, UUID quelle, @Nullable String vorher, @Nullable String nachher) {
        jdbc.sql(
                        "insert into protokoll (person_id, art, vorgang_id, vorher, nachher) values (?, ?, ?, ?::jsonb, ?::jsonb)")
                .params(ich, art, quelle, vorher, nachher)
                .update();
        ereignisse.publishEvent(new QuelleGeaendert());
    }

    static String gespeichert(Quellenart art) {
        return art.name().toLowerCase(Locale.ROOT);
    }
}
