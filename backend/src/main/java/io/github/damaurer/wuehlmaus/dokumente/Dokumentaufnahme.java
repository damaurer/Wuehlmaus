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
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Macht aus Dateien Dokumente. Nur mit {@code Zugriff.alsDienst}.
 *
 * <p>Derselbe Inhalt ist dasselbe Dokument, egal wie oft und wo er liegt. Alle Dateien eines Dokuments
 * haben deshalb dieselbe Prüfsumme, bis auf ausgefüllte {@link Fassungen}.
 */
@Component
public class Dokumentaufnahme {

    /**
     * @param datei Größe und Zeitpunkt, wie sie vor und nach dem Bilden der Prüfsumme waren
     * @param vorher wo die Datei im Eingang lag. Dann liegt sie jetzt in der eigenen Ablage, sonst noch in der
     *     Quelle
     * @param duplikat denselben Inhalt gab es schon
     * @param altbestand war beim ersten Durchsehen der Quelle schon da
     * @param eingeliefertVon sieht das Dokument bis zur Zuordnung als einzige Person
     * @param schluessel woran die Quelle die Datei wiedererkennt, wenn sie aus einer Nachricht stammt. Auch dann liegt
     *     sie in der eigenen Ablage. Sonst genügt ihr Pfad
     */
    public record NeueDatei(
            UUID quelleId,
            Eintrag.Datei datei,
            @Nullable Ablagepfad vorher,
            boolean duplikat,
            Pruefsumme pruefsumme,
            String mime,
            String titel,
            boolean altbestand,
            UUID eingeliefertVon,
            @Nullable String schluessel) {

        public NeueDatei(
                UUID quelleId,
                Eintrag.Datei datei,
                @Nullable Ablagepfad vorher,
                boolean duplikat,
                Pruefsumme pruefsumme,
                String mime,
                String titel,
                boolean altbestand,
                UUID eingeliefertVon) {
            this(quelleId, datei, vorher, duplikat, pruefsumme, mime, titel, altbestand, eingeliefertVon, null);
        }

        private boolean inEigenerAblage() {
            return vorher != null || schluessel != null;
        }
    }

    /** Eine Datei, die schon zu einem Dokument gehört. */
    public record BekannteDatei(UUID id, Ablagepfad pfad) {}

    private record Vorhandene(UUID dokument, String sha256) {}

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher ereignisse;
    private final Archivierung archivierung;

    Dokumentaufnahme(JdbcClient jdbc, ApplicationEventPublisher ereignisse, Archivierung archivierung) {
        this.archivierung = archivierung;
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

    /** Die Quelle für den Eingang in der eigenen Ablage. Was dort ankommt, ist immer neu. */
    public UUID eingangsquelle() {
        jdbc.sql("""
                        insert into quelle (art, name, erfasst_am) values ('eingang', 'Eingang', now())
                        on conflict do nothing
                        """).update();
        return jdbc.sql("select id from quelle where art = 'eingang'")
                .query(UUID.class)
                .single();
    }

    /** Die Quelle für alles, was jemand im Browser hochlädt. */
    public UUID hochladequelle() {
        jdbc.sql("""
                        insert into quelle (art, name, erfasst_am) values ('hochgeladen', 'Hochgeladen', now())
                        on conflict do nothing
                        """).update();
        return jdbc.sql("select id from quelle where art = 'hochgeladen'")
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

    /**
     * Welche dieser Dateien genau so, mit gleicher Größe und gleichem Zeitpunkt, schon aufgenommen sind.
     *
     * <p>Dazu gehört auch, was gerade in den Eingang oder den Bestand zurückgelegt wird: Dort liegt die Datei schon, bevor ihr
     * neuer Pfad eingetragen ist. Und was liegen blieb, obwohl das Dokument gelöscht ist. Alles fragt eine einzige
     * Abfrage, sonst fiele der Augenblick dazwischen durch.
     */
    public Set<Ablagepfad> unveraenderte(UUID quelle, Collection<Eintrag.Datei> dateien) {
        if (dateien.isEmpty()) {
            return Set.of();
        }
        Set<Eintrag.Datei> bekannt = jdbc.sql("""
                        select pfad, groesse, geaendert_am from datei
                         where pfad in (:pfade)
                           and (quelle_id = :quelle
                             or ablage_id is not null and exists (
                               select from quelle where id = :quelle and art in ('eingang', 'eingangsordner')))
                           and geaendert_am is not null and vermisst_seit is null
                        union all
                        select b.nach_pfad, f.groesse, f.geaendert_am
                          from dateibewegung b join datei f on f.id = b.datei_id
                         where b.nach_pfad in (:pfade) and b.zustand = 'geplant' and f.geaendert_am is not null
                           and (b.nach_quelle_id = :quelle
                             or b.nach_quelle_id is null and exists (
                               select from quelle where id = :quelle and art in ('eingang', 'eingangsordner')))
                        union all
                        select p.pfad, g.groesse, g.geaendert_am
                          from unnest(array[:pfade]) as p (pfad)
                          join geloeschte_datei g on g.pfad = sha256(convert_to(p.pfad, 'UTF8'))
                         where g.quelle_id = :quelle and g.groesse is not null and g.geaendert_am is not null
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
     * Ob jemand genau diesen Inhalt aus dieser Quelle gelöscht hat, oder ob es eine Notfallmappe ist, siehe
     * {@link AusgegebeneMappen}. Die Datei liegt dort noch, soll aber nicht von selbst ein Dokument werden, auch nicht
     * unter einem anderen Namen. Dann ist sie danach vermerkt.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean bleibtGeloescht(NeueDatei neu) {
        String sha256 = neu.pruefsumme().sha256();
        sperreInhalte(sha256);
        if (mitInhalt(sha256).isPresent()) {
            return false; // Inzwischen gibt es das Dokument wieder.
        }
        return jdbc.sql("""
                                insert into geloeschte_datei (quelle_id, pfad, sha256, groesse, geaendert_am)
                                select :quelle, sha256(convert_to(:pfad, 'UTF8')), decode(:sha256, 'hex'), :groesse, :am
                                 where exists (select from geloeschte_datei
                                                where quelle_id = :quelle and sha256 = decode(:sha256, 'hex'))
                                    or exists (select from datei
                                                where quelle_id = :quelle and sha256 = decode(:sha256, 'hex'))
                                    or exists (select from ausgegebene_mappe where sha256 = decode(:sha256, 'hex'))
                                on conflict (quelle_id, pfad) do update
                                  set sha256 = excluded.sha256, groesse = excluded.groesse,
                                      geaendert_am = excluded.geaendert_am
                                """)
                        .param("quelle", neu.quelleId())
                        .param("pfad", neu.datei().pfad().wert())
                        .param("sha256", sha256)
                        .param("groesse", neu.datei().groesse())
                        .param("am", neu.datei().geaendertAm().atOffset(ZoneOffset.UTC))
                        .update()
                > 0;
    }

    /**
     * Darf beliebig oft mit derselben Datei laufen. Hat eine bekannte Datei neuen Inhalt, bekommt ihr
     * Dokument ihn. Gibt es den bisherigen Inhalt noch an einem anderen Ort, bleibt er dort das
     * bisherige Dokument, und der neue wird ein eigenes. Danach kommt {@link DateiAufgenommen}.
     *
     * @return Id der Datei
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID nimmAuf(NeueDatei neu) {
        String pfad = neu.datei().pfad().wert();
        String sha256 = neu.pruefsumme().sha256();
        UUID ablage = neu.inEigenerAblage() ? ablage() : null;
        UUID quelle = neu.inEigenerAblage() ? null : neu.quelleId();
        if (neu.vorher() != null) {
            // Jemand hat sie in den Eingang zurücklegen lassen und dort geändert.
            jdbc.sql("update datei set pfad = ? where ablage_id = ? and pfad = ?")
                    .params(pfad, ablage, neu.vorher().wert())
                    .update();
        }
        Optional<Vorhandene> bisher = jdbc.sql("""
                        select dokument_id, encode(sha256, 'hex') as sha256 from datei
                         where ablage_id is not distinct from cast(:ablage as uuid)
                           and quelle_id is not distinct from cast(:quelle as uuid) and pfad = :pfad
                        """)
                .param("ablage", ablage)
                .param("quelle", quelle)
                .param("pfad", pfad)
                .query((satz, zeile) ->
                        new Vorhandene(satz.getObject("dokument_id", UUID.class), satz.getString("sha256")))
                .optional();
        sperreInhalte(sha256, bisher.map(Vorhandene::sha256).orElse(sha256));

        UUID dokument = mitInhalt(sha256)
                .or(() -> bisher.map(Vorhandene::dokument).filter(d -> ersetzeInhalt(d, pfad, quelle)))
                .orElseGet(() -> legeAn(neu));
        if (!neu.altbestand()) {
            // Ein altes Dokument hat gerade jemand geändert oder noch einmal abgelegt.
            jdbc.sql("update dokument set altbestand = false where id = ? and altbestand")
                    .param(dokument)
                    .update();
        }
        UUID datei = jdbc.sql("""
                        insert into datei (dokument_id, ablage_id, quelle_id, pfad, duplikat, sha256, groesse,
                                           geaendert_am, mime)
                        values (:dokument, cast(:ablage as uuid), cast(:quelle as uuid), :pfad, :duplikat,
                                decode(:sha256, 'hex'), :groesse, :geaendertAm,
                                -- Hat schon jemand in denselben Inhalt gesehen, zählt das mehr als die Endung.
                                coalesce((select mime from datei where sha256 = decode(:sha256, 'hex') limit 1), :mime))
                        on conflict (ablage_id, quelle_id, pfad) do update
                          set dokument_id = excluded.dokument_id, sha256 = excluded.sha256, groesse = excluded.groesse,
                              geaendert_am = excluded.geaendert_am, mime = excluded.mime, vermisst_seit = null,
                              duplikat = excluded.duplikat
                        returning id
                        """)
                .param("dokument", dokument)
                .param("ablage", ablage)
                .param("quelle", quelle)
                .param("pfad", pfad)
                .param("duplikat", neu.duplikat())
                .param("sha256", sha256)
                .param("groesse", neu.datei().groesse())
                .param("geaendertAm", neu.datei().geaendertAm().atOffset(ZoneOffset.UTC))
                .param("mime", neu.mime())
                .query(UUID.class)
                .single();
        // Im Eingang kommen oft verschiedene Dateien unter demselben Namen an.
        String schluessel = neu.schluessel() != null
                ? neu.schluessel()
                : neu.vorher() == null ? pfad : neu.vorher().wert() + ":" + sha256;
        vermerkeHerkunft(dokument, neu.quelleId(), schluessel);
        ereignisse.publishEvent(new DateiAufgenommen(dokument));
        // Ist es schon eingeordnet, etwa weil bisher nur die Datei fehlte, kommt sie gleich an ihren Ort.
        archivierung.veranlasse(dokument);
        return datei;
    }

    void vermerkeHerkunft(UUID dokument, UUID quelle, String schluessel) {
        jdbc.sql("""
                        insert into herkunft (dokument_id, quelle_id, externer_schluessel) values (?, ?, ?)
                        on conflict (quelle_id, externer_schluessel) do update
                          set dokument_id = excluded.dokument_id, eingegangen_am = now()
                          where herkunft.dokument_id <> excluded.dokument_id
                        """).params(dokument, quelle, schluessel).update();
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
    void sperreInhalte(String... summen) {
        for (String summe : new TreeSet<>(List.of(summen))) {
            jdbc.sql("select 1 from pg_advisory_xact_lock(hashtextextended(?, 0))")
                    .param("wuehlmaus.datei:" + summe)
                    .query(Integer.class)
                    .single();
        }
    }

    private UUID ablage() {
        return jdbc.sql("select id from ablage").query(UUID.class).single();
    }

    /** Was gelöscht ist, zählt nicht. Kommt derselbe Inhalt wieder herein, wird er ein neues Dokument. */
    Optional<UUID> mitInhalt(String sha256) {
        return jdbc.sql("""
                        select f.dokument_id from datei f join dokument d on d.id = f.dokument_id
                         where f.sha256 = decode(?, 'hex') and d.geloescht_am is null and f.fassung_am is null
                         order by f.id limit 1
                        """).param(sha256).query(UUID.class).optional();
    }

    /**
     * Ob das Dokument den neuen Inhalt dieser Datei bekommen kann, weil der bisherige nirgends sonst liegt und
     * niemand es gelöscht hat.
     * Vermisste Dateien vergisst es dann, sie hatten den bisherigen Inhalt.
     */
    private boolean ersetzeInhalt(UUID dokument, String pfad, @Nullable UUID quelle) {
        boolean anderswo = jdbc.sql("""
                        select exists (select from dokument where id = :dokument and geloescht_am is not null)
                            or exists (select from datei
                                        where dokument_id = :dokument and vermisst_seit is null and fassung_am is null
                                          and not (quelle_id is not distinct from cast(:quelle as uuid) and pfad = :pfad))
                        """)
                .param("dokument", dokument)
                .param("quelle", quelle)
                .param("pfad", pfad)
                .query(Boolean.class)
                .single();
        if (!anderswo) {
            jdbc.sql("""
                            delete from datei where dokument_id = :dokument and vermisst_seit is not null and fassung_am is null
                               and not (quelle_id is not distinct from cast(:quelle as uuid) and pfad = :pfad)
                            """)
                    .param("dokument", dokument)
                    .param("quelle", quelle)
                    .param("pfad", pfad)
                    .update();
        }
        return !anderswo;
    }

    private UUID legeAn(NeueDatei neu) {
        return jdbc.sql("""
                        with neu as (
                          insert into dokument (titel, eingeliefert_von, altbestand) values (?, ?, ?)
                          returning id, eingeliefert_von),
                        betrifft as (
                          insert into dokument_neu (dokument_id, person_id, seit)
                          select id, eingeliefert_von, case when ? then '-infinity' else clock_timestamp() end
                            from neu where eingeliefert_von is not null)
                        select id from neu
                        """)
                // Zu älteren Nachrichten gibt es eine einzige Meldung, wenn alle gelesen sind.
                .params(
                        neu.titel(),
                        neu.eingeliefertVon(),
                        neu.altbestand(),
                        neu.altbestand() && neu.schluessel() != null)
                .query(UUID.class)
                .single();
    }
}
