package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * In welchen Papierordner etwas gehört, zum Beispiel „Steuern 2026“ in den Ordner „Steuern 2026“. Alle Personen
 * sehen und ändern dieselben Regeln. Was daraus für ein Dokument folgt, rechnet die Sicht {@code original_geltung}
 * jedes Mal neu aus, deshalb gelten Änderungen sofort und auch für ältere Dokumente.
 */
@Component
public class Papierregeln {

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Regelbesitz {
        /** Egal, wem es gehört */
        ALLE,
        /** Nur, was mehreren oder allen gehört */
        GEMEINSAM,
        PERSON
    }

    /**
     * @param ortId wohin es gehört
     * @param person Name, nur bei {@code PERSON}
     * @param jahr des Ordners in der App, fehlt für jedes Jahr
     */
    public record Papierregel(
            UUID id,
            UUID ortId,
            String kategorie,
            Regelbesitz besitz,
            @Nullable String person,
            @Nullable Integer jahr) {}

    /**
     * @param kategorie Name einer vorhandenen
     * @param person Id, nur bei {@code PERSON}
     */
    public record Papierwunsch(
            UUID ort,
            String kategorie,
            Regelbesitz besitz,
            @Nullable UUID person,
            @Nullable Integer jahr) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Kategorien kategorien;
    private final Orte orte;

    Papierregeln(JdbcClient jdbc, TransactionTemplate transaktion, Kategorien kategorien, Orte orte) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.kategorien = kategorien;
        this.orte = orte;
    }

    public List<Papierregel> alle() {
        return jdbc.sql("""
                        select r.id, r.ort_id, k.name as kategorie, upper(r.besitz) as besitz, p.name as person, r.jahr
                          from papierregel r join kategorie k on k.id = r.kategorie_id
                          left join person p on p.id = r.person_id
                         order by lower(k.name), r.jahr nulls first, r.besitz, lower(p.name)
                        """).query(Papierregel.class).list();
    }

    /**
     * Für dieselben Dokumente gilt immer nur eine.
     *
     * @param ersetzen auch wenn sie bisher woandershin gehören. Sonst wird die Person gefragt
     */
    public void legeAn(UUID ich, Papierwunsch wunsch, boolean ersetzen) {
        if (wunsch.besitz() == null || (wunsch.besitz() == Regelbesitz.PERSON) != (wunsch.person() != null)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("papierregel.fehler.besitz"));
        }
        if (wunsch.jahr() != null) {
            Verschieben.pruefeJahr(wunsch.jahr());
        }
        // Mit den Rechten der Person: Eine Kategorie aus verborgenen Dokumenten gibt es für sie nicht.
        UUID kategorie = Optional.ofNullable(wunsch.kategorie())
                .flatMap(kategorien::finde)
                .orElseThrow(
                        () -> new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("vorschlag.fehler.kategorieUnbekannt")));
        if (wunsch.person() != null
                && !jdbc.sql("select exists (select from person where id = ?)")
                        .param(wunsch.person())
                        .query(Boolean.class)
                        .single()) {
            throw new NichtGefunden();
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            orte.halteFest(wunsch.ort());
            record Bisher(UUID id, UUID ort, String pfad) {}
            // Gleichzeitig entstandene fängt der eindeutige Index ab.
            Optional<Bisher> bisher = jdbc.sql("""
                            select id, ort_id as ort, array_to_string(ortspfad(ort_id), ' › ') as pfad from papierregel
                             where kategorie_id = :kategorie and besitz = :besitz
                               and person_id is not distinct from cast(:person as uuid)
                               and jahr is not distinct from cast(:jahr as int)
                               for update
                            """)
                    .param("kategorie", kategorie)
                    .param("besitz", gespeichert(wunsch.besitz()))
                    .param("person", wunsch.person())
                    .param("jahr", wunsch.jahr())
                    .query(Bisher.class)
                    .optional();
            if (bisher.isPresent()) {
                if (bisher.get().ort().equals(wunsch.ort())) {
                    return null;
                }
                if (!ersetzen) {
                    throw new Abgelehnt(
                            HttpStatus.CONFLICT,
                            Text.von(
                                    "papierregel.fehler.gibtEsSchon",
                                    "ort",
                                    bisher.get().pfad()));
                }
                jdbc.sql("update papierregel set ort_id = ? where id = ?")
                        .params(wunsch.ort(), bisher.get().id())
                        .update();
                protokolliere(ich, "papierregel_geaendert", bisher.get().id());
                return null;
            }
            UUID id = jdbc.sql("""
                            insert into papierregel (ort_id, kategorie_id, besitz, person_id, jahr)
                            values (:ort, :kategorie, :besitz, cast(:person as uuid), cast(:jahr as int)) returning id
                            """)
                    .param("ort", wunsch.ort())
                    .param("kategorie", kategorie)
                    .param("besitz", gespeichert(wunsch.besitz()))
                    .param("person", wunsch.person())
                    .param("jahr", wunsch.jahr())
                    .query(UUID.class)
                    .single();
            protokolliere(ich, "papierregel_angelegt", id);
            return null;
        }));
    }

    /** Was schon bestätigt ist, bleibt es. */
    public void entferne(UUID ich, UUID id) {
        if (alle().stream().noneMatch(regel -> regel.id().equals(id))) {
            throw new NichtGefunden();
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql("delete from papierregel where id = ?").param(id).update();
            protokolliere(ich, "papierregel_entfernt", id);
            return null;
        }));
    }

    private void protokolliere(UUID ich, String art, UUID regel) {
        jdbc.sql("insert into protokoll (person_id, art, vorgang_id) values (?, ?, ?)")
                .params(ich, art, regel)
                .update();
    }

    private static String gespeichert(Regelbesitz besitz) {
        return besitz.name().toLowerCase(Locale.ROOT);
    }
}
