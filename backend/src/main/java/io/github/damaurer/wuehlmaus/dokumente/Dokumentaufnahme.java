package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Macht aus Dateien Dokumente. Nur mit {@code Zugriff.alsDienst}.
 *
 * <p>Derselbe Inhalt ist dasselbe Dokument, egal wie oft und wo er liegt. Alle Dateien eines Dokuments
 * haben deshalb dieselbe Prüfsumme.
 */
@Component
public class Dokumentaufnahme {

    /**
     * @param datei Größe und Zeitpunkt, wie sie vor und nach dem Bilden der Prüfsumme waren
     * @param altbestand war beim ersten Durchsehen der Quelle schon da
     * @param eingeliefertVon sieht das Dokument bis zur Zuordnung als einzige Person
     */
    public record NeueDatei(
            UUID quelleId,
            Eintrag.Datei datei,
            Pruefsumme pruefsumme,
            String mime,
            String titel,
            boolean altbestand,
            UUID eingeliefertVon) {}

    /** Eine Datei, die schon zu einem Dokument gehört. */
    public record BekannteDatei(UUID id, Ablagepfad pfad) {}

    private record Vorhandene(UUID dokument, String sha256) {}

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher ereignisse;

    Dokumentaufnahme(JdbcClient jdbc, ApplicationEventPublisher ereignisse) {
        this.jdbc = jdbc;
        this.ereignisse = ereignisse;
    }

    /** Die Quelle für den Bestandsordner. Es gibt sie nur einmal, auch wenn der Ordner umzieht. */
    public UUID bestandsquelle() {
        jdbc.sql("insert into quelle (art, name) values ('bestand', 'Bestand') on conflict do nothing")
                .update();
        return jdbc.sql("select id from quelle where art = 'bestand'")
                .query(UUID.class)
                .single();
    }

    /** Ob die Quelle schon einmal ganz durchgesehen ist. Bis dahin gehört alles darin zum Altbestand. */
    public boolean erfasst(UUID quelle) {
        return jdbc.sql("select erfasst_am is not null from quelle where id = ?")
                .param(quelle)
                .query(Boolean.class)
                .single();
    }

    /** Was von jetzt an dazukommt, ist neu. */
    public void vermerkeErfasst(UUID quelle) {
        jdbc.sql("update quelle set erfasst_am = now() where id = ? and erfasst_am is null")
                .param(quelle)
                .update();
    }

    /** Ob alles, was dieses Dokument betrifft, hinter neuen Dokumenten zurücksteht. */
    public boolean altbestand(UUID dokument) {
        return jdbc.sql("select altbestand from dokument where id = ?")
                .param(dokument)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    /** Welche dieser Dateien genau so, mit gleicher Größe und gleichem Zeitpunkt, schon aufgenommen sind. */
    public Set<Ablagepfad> unveraenderte(UUID quelle, Collection<Eintrag.Datei> dateien) {
        if (dateien.isEmpty()) {
            return Set.of();
        }
        Set<Eintrag.Datei> bekannt = jdbc.sql("""
                        select pfad, groesse, geaendert_am from datei
                         where quelle_id = :quelle and pfad in (:pfade)
                           and geaendert_am is not null and vermisst_seit is null
                        """)
                .param("quelle", quelle)
                .param("pfade", dateien.stream().map(d -> d.pfad().wert()).toList())
                .query((satz, zeile) -> new Eintrag.Datei(
                        new Ablagepfad(satz.getString("pfad")),
                        satz.getLong("groesse"),
                        satz.getObject("geaendert_am", OffsetDateTime.class).toInstant()))
                .set();
        return dateien.stream()
                .filter(bekannt::contains)
                .map(Eintrag.Datei::pfad)
                .collect(Collectors.toSet());
    }

    /**
     * Darf beliebig oft mit derselben Datei laufen. Hat eine bekannte Datei neuen Inhalt, bekommt ihr
     * Dokument ihn. Gibt es den bisherigen Inhalt noch an einem anderen Ort, bleibt er dort das
     * bisherige Dokument, und der neue wird ein eigenes. Danach kommt {@link DateiAufgenommen}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void nimmAuf(NeueDatei neu) {
        String pfad = neu.datei().pfad().wert();
        String sha256 = neu.pruefsumme().sha256();
        Optional<Vorhandene> bisher = jdbc.sql("""
                        select dokument_id, encode(sha256, 'hex') as sha256 from datei where quelle_id = ? and pfad = ?
                        """)
                .params(neu.quelleId(), pfad)
                .query((satz, zeile) ->
                        new Vorhandene(satz.getObject("dokument_id", UUID.class), satz.getString("sha256")))
                .optional();
        sperreInhalte(sha256, bisher.map(Vorhandene::sha256).orElse(sha256));

        UUID dokument = mitInhalt(sha256)
                .or(() -> bisher.map(Vorhandene::dokument).filter(d -> ersetzeInhalt(d, pfad, neu.quelleId())))
                .orElseGet(() -> legeAn(neu));
        if (!neu.altbestand()) {
            // Ein altes Dokument hat gerade jemand geändert oder noch einmal abgelegt.
            jdbc.sql("update dokument set altbestand = false where id = ? and altbestand")
                    .param(dokument)
                    .update();
        }
        jdbc.sql("""
                        insert into datei (dokument_id, quelle_id, pfad, sha256, groesse, geaendert_am, mime)
                        values (:dokument, :quelle, :pfad, decode(:sha256, 'hex'), :groesse, :geaendertAm,
                                -- Hat schon jemand in denselben Inhalt gesehen, zählt das mehr als die Endung.
                                coalesce((select mime from datei where sha256 = decode(:sha256, 'hex') limit 1), :mime))
                        on conflict (ablage_id, quelle_id, pfad) do update
                          set dokument_id = excluded.dokument_id, sha256 = excluded.sha256, groesse = excluded.groesse,
                              geaendert_am = excluded.geaendert_am, mime = excluded.mime, vermisst_seit = null
                        """)
                .param("dokument", dokument)
                .param("quelle", neu.quelleId())
                .param("pfad", pfad)
                .param("sha256", sha256)
                .param("groesse", neu.datei().groesse())
                .param("geaendertAm", neu.datei().geaendertAm().atOffset(ZoneOffset.UTC))
                .param("mime", neu.mime())
                .update();
        jdbc.sql("""
                        insert into herkunft (dokument_id, quelle_id, externer_schluessel) values (?, ?, ?)
                        on conflict (quelle_id, externer_schluessel) do update
                          set dokument_id = excluded.dokument_id, eingegangen_am = now()
                          where herkunft.dokument_id <> excluded.dokument_id
                        """).params(dokument, neu.quelleId(), pfad).update();
        ereignisse.publishEvent(new DateiAufgenommen(dokument));
    }

    /**
     * Dateien, die zuletzt noch da waren, in fester Reihenfolge.
     *
     * @param nach Id der letzten Datei aus dem vorigen Aufruf, beim ersten Mal nur Nullen
     */
    public List<BekannteDatei> vorhandene(UUID quelle, UUID nach, int anzahl) {
        return jdbc.sql("""
                        select id, pfad from datei
                         where quelle_id = ? and id > ? and vermisst_seit is null order by id limit ?
                        """)
                .params(quelle, nach, anzahl)
                .query((satz, zeile) ->
                        new BekannteDatei(satz.getObject("id", UUID.class), new Ablagepfad(satz.getString("pfad"))))
                .list();
    }

    /** Merkt sich, was der Inhalt über das Format verrät. Gilt, solange der Inhalt derselbe bleibt. */
    public void setzeMime(UUID dokument, Pruefsumme inhalt, String mime) {
        jdbc.sql("update datei set mime = ? where dokument_id = ? and sha256 = decode(?, 'hex')")
                .params(mime, dokument, inhalt.sha256())
                .update();
    }

    /**
     * Merkt sich, ob das Lesen gar keinen Text ergab. Solche Dokumente stehen nur beim Stand des
     * Einlesens, bis jemand Titel und Kategorie ergänzt.
     */
    public void setzeUnlesbar(UUID dokument, boolean unlesbar) {
        jdbc.sql("update dokument set unlesbar = :unlesbar where id = :dokument and unlesbar <> :unlesbar")
                .param("unlesbar", unlesbar)
                .param("dokument", dokument)
                .update();
    }

    /** Das Dokument bleibt. Taucht die Datei wieder auf, nimmt {@link #nimmAuf} den Vermerk zurück. */
    public void vermisse(UUID datei) {
        jdbc.sql("update datei set vermisst_seit = now() where id = ?")
                .param(datei)
                .update();
    }

    /**
     * Zwei gleiche Dateien, die gleichzeitig ankommen, würden sonst zwei Dokumente. Feste Reihenfolge,
     * damit sich zwei Vorgänge nicht gegenseitig blockieren.
     */
    private void sperreInhalte(String... summen) {
        for (String summe : new TreeSet<>(List.of(summen))) {
            jdbc.sql("select 1 from pg_advisory_xact_lock(hashtextextended(?, 0))")
                    .param("wuehlmaus.datei:" + summe)
                    .query(Integer.class)
                    .single();
        }
    }

    private Optional<UUID> mitInhalt(String sha256) {
        return jdbc.sql("select dokument_id from datei where sha256 = decode(?, 'hex') order by id limit 1")
                .param(sha256)
                .query(UUID.class)
                .optional();
    }

    /**
     * Ob das Dokument den neuen Inhalt dieser Datei bekommen kann, weil der bisherige nirgends sonst liegt.
     * Vermisste Dateien vergisst es dann, sie hatten den bisherigen Inhalt.
     */
    private boolean ersetzeInhalt(UUID dokument, String pfad, UUID quelle) {
        boolean anderswo = jdbc.sql("""
                        select exists (select from datei
                                        where dokument_id = :dokument and vermisst_seit is null
                                          and not (quelle_id is not distinct from :quelle and pfad = :pfad))
                        """)
                .param("dokument", dokument)
                .param("quelle", quelle)
                .param("pfad", pfad)
                .query(Boolean.class)
                .single();
        if (!anderswo) {
            jdbc.sql("""
                            delete from datei where dokument_id = :dokument and vermisst_seit is not null
                               and not (quelle_id is not distinct from :quelle and pfad = :pfad)
                            """)
                    .param("dokument", dokument)
                    .param("quelle", quelle)
                    .param("pfad", pfad)
                    .update();
        }
        return !anderswo;
    }

    private UUID legeAn(NeueDatei neu) {
        return jdbc.sql("insert into dokument (titel, eingeliefert_von, altbestand) values (?, ?, ?) returning id")
                .params(neu.titel(), neu.eingeliefertVon(), neu.altbestand())
                .query(UUID.class)
                .single();
    }
}
