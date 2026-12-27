package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ausgefüllte Fassungen von Formularen und Schreiben zu einem Dokument. Sie liegen in der eigenen Ablage im selben Ordner wie das Original, ziehen mit ihm
 * um, und wer das Dokument sieht, sieht auch sie. Nur eine mit Unterschrift sieht allein, wer unterschrieben hat, und sie
 * liegt nie im offenen Archiv. Gelesen und durchsucht werden sie nicht.
 */
@Component
public class Fassungen {

    /**
     * @param name der Datei, ohne die Ordner davor
     * @param person von der sie stammt. Fehlt, wenn es das Konto nicht mehr gibt
     * @param loeschbar nur, wer sie abgelegt hat, kann sie löschen
     * @param unterschrieben sieht nur, von wem sie stammt
     * @param schreiben fehlt bei einem ausgefüllten Formular
     */
    public record Fassung(
            UUID id,
            String name,
            long groesse,
            Instant am,
            @Nullable String person,
            boolean loeschbar,
            boolean unterschrieben,
            @Nullable Schreibenart schreiben) {}

    /**
     * @param name den hat sie, bis das Dokument einen Ordner hat
     * @param mime fehlt, wenn es das Format des Originals ist
     * @param unterschrieben mit der Unterschrift der Person, die sie ablegt
     * @param schreiben fehlt bei einem ausgefüllten Formular
     */
    public record NeueFassung(
            String name,
            @Nullable String mime,
            byte[] inhalt,
            boolean unterschrieben,
            @Nullable Schreibenart schreiben) {}

    /**
     * Für Fassungen, die mit einer E-Mail hinausgehen sollen.
     *
     * @param karte die der E-Mail
     * @param vorlage Prüfsumme des leeren Formulars. Fehlt bei einem Schreiben
     */
    public record Versandentwurf(UUID karte, @Nullable String vorlage) {}

    /**
     * @param name so heißt sie als Anhang, egal wie die Datei im Archiv gerade heißt
     * @param entwurf sie geht erst noch hinaus, siehe {@link #bereiteVor}
     * @param schreiben fehlt bei einem ausgefüllten Formular
     */
    public record Versandfassung(
            UUID id,
            Dokument dokument,
            Originale.Original datei,
            String name,
            boolean unterschrieben,
            boolean entwurf,
            @Nullable Schreibenart schreiben) {}

    /**
     * @param vorlage Prüfsumme des leeren Formulars. Fehlt bei einem Schreiben, und wenn die Fassung schon vorher beim
     *     Original lag
     * @param entwurf sie entstand für diese E-Mail
     * @param schreiben fehlt bei einem ausgefüllten Formular
     */
    public record Verschickte(
            UUID dokument,
            boolean unterschrieben,
            @Nullable String vorlage,
            boolean entwurf,
            @Nullable Schreibenart schreiben) {}

    private record Abgelegte(Ablagepfad pfad, Pruefsumme summe, NeueFassung fassung) {}

    /** Der Aufrufer schließt den Inhalt. */
    public record Fassungsinhalt(String name, long groesse, InputStream inhalt) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dokumente dokumente;
    private final Dateibewegungen bewegungen;
    private final Archivierung archivierung;
    private final Originale originale;

    Fassungen(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dokumente dokumente,
            Dateibewegungen bewegungen,
            Archivierung archivierung,
            Originale originale) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.bewegungen = bewegungen;
        this.archivierung = archivierung;
        this.originale = originale;
    }

    /**
     * Die neueste zuerst. Ob die Person das Dokument sehen darf, prüft der Zeilenschutz.
     *
     * @param schreiben nur Schreiben, sonst nur ausgefüllte Formulare
     */
    public List<Fassung> zu(UUID ich, UUID dokument, boolean schreiben) {
        return jdbc.sql("""
                        select f.id, f.pfad, f.groesse, f.fassung_am, p.name, f.fassung_von = :ich as eigene,
                               f.unterschrieben, f.schreiben
                          from datei f left join person p on p.id = f.fassung_von
                         where f.dokument_id = :dokument and f.fassung_am is not null and f.versandkarte_id is null
                           and (f.schreiben is not null) = :schreiben
                         order by f.fassung_am desc, f.id
                        """)
                .param("ich", ich)
                .param("dokument", dokument)
                .param("schreiben", schreiben)
                .query((satz, zeile) -> new Fassung(
                        satz.getObject("id", UUID.class),
                        Dateibewegungen.name(new Ablagepfad(satz.getString("pfad"))),
                        satz.getLong("groesse"),
                        satz.getObject("fassung_am", OffsetDateTime.class).toInstant(),
                        satz.getString("name"),
                        satz.getBoolean("eigene"),
                        satz.getBoolean("unterschrieben"),
                        Schreibenart.aus(satz.getString("schreiben"))))
                .list();
    }

    /**
     * Legt Fassungen zum Original.
     *
     * @param dazu läuft in derselben Transaktion mit {@code Zugriff.alsDienst}. Wirft es, bleibt nichts zurück
     */
    public void lege(UUID ich, UUID dokument, List<NeueFassung> neue, Runnable dazu)
            throws IOException, InterruptedException {
        lege(ich, dokument, neue, null, dazu);
    }

    /**
     * Speichert Fassungen, die erst zum Original kommen, wenn ihre E-Mail verschickt ist. Bis dahin sieht sie nur, von wem
     * sie stammen, und sie stehen in keiner Liste.
     *
     * @return ihre Ids in derselben Reihenfolge
     */
    public List<UUID> bereiteVor(UUID ich, UUID dokument, List<NeueFassung> neue, Versandentwurf entwurf)
            throws IOException, InterruptedException {
        return lege(ich, dokument, neue, entwurf, () -> {});
    }

    private List<UUID> lege(
            UUID ich, UUID dokument, List<NeueFassung> neue, @Nullable Versandentwurf entwurf, Runnable dazu)
            throws IOException, InterruptedException {
        List<Abgelegte> abgelegte = new ArrayList<>();
        try {
            for (NeueFassung neu : neue) {
                abgelegte.add(schreibe(neu));
            }
            return Zugriff.alsDienst(() -> transaktion.execute(status -> {
                dazu.run();
                List<UUID> ids = abgelegte.stream()
                        .map(eine -> trageEin(ich, dokument, eine, entwurf))
                        .toList();
                archivierung.veranlasse(dokument);
                return ids;
            }));
        } catch (IOException | InterruptedException | RuntimeException e) {
            Zugriff.alsDienst(() -> {
                for (Abgelegte eine : abgelegte) {
                    bewegungen.loesche(eine.pfad());
                }
                return null;
            });
            throw e;
        }
    }

    private Abgelegte schreibe(NeueFassung neu) throws IOException, InterruptedException {
        Path datei = Files.createTempFile("wuehlmaus-fassung", null);
        try {
            Files.write(datei, neu.inhalt());
            Pruefsumme summe;
            try (InputStream daten = Files.newInputStream(datei)) {
                summe = Pruefsumme.uebertrage(daten, OutputStream.nullOutputStream());
            }
            return new Abgelegte(lege(neu.name(), datei, summe), summe, neu);
        } finally {
            Files.deleteIfExists(datei);
        }
    }

    private UUID trageEin(UUID ich, UUID dokument, Abgelegte eine, @Nullable Versandentwurf entwurf) {
        NeueFassung neu = eine.fassung();
        return jdbc.sql("""
                        insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, geaendert_am, mime,
                                           fassung_am, fassung_von, unterschrieben, versandkarte_id, vorlage_sha256,
                                           schreiben)
                        select ?, a.id, ?, decode(?, 'hex'), ?, now(), coalesce(?::text, (
                                 select f.mime from datei f where f.dokument_id = ? and f.fassung_am is null
                                  order by f.id limit 1), 'application/octet-stream'), now(), ?, ?, ?, decode(?, 'hex'), ?
                          from ablage a
                        returning id
                        """)
                .params(
                        dokument,
                        eine.pfad().wert(),
                        eine.summe().sha256(),
                        neu.inhalt().length,
                        neu.mime(),
                        dokument,
                        ich,
                        neu.unterschrieben(),
                        entwurf == null ? null : entwurf.karte(),
                        entwurf == null ? null : entwurf.vorlage(),
                        neu.schreiben() == null ? null : neu.schreiben().gespeichert())
                .query(UUID.class)
                .single();
    }

    private Ablagepfad lege(String name, Path datei, Pruefsumme summe) throws IOException, InterruptedException {
        try {
            return Zugriff.alsDienst(() -> bewegungen.lege(name, datei, summe));
        } catch (IOException | InterruptedException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public Fassungsinhalt oeffne(UUID ich, long nummer, UUID fassung) throws IOException {
        UUID dokument = dokumente.finde(ich, nummer).id();
        Originale.Original datei = originale.fassung(dokument, fassung).orElseThrow(NichtGefunden::new);
        return new Fassungsinhalt(datei.name(), datei.groesse(), originale.oeffne(datei));
    }

    /** Mit den Rechten der Person: Entwürfe und Unterschriebenes gibt es nur, wenn sie von ihr stammen. */
    public Optional<Versandfassung> zumVersand(UUID ich, UUID fassung) {
        record Zeile(
                UUID dokument,
                boolean unterschrieben,
                boolean entwurf,
                @Nullable Schreibenart schreiben) {}
        return jdbc.sql("""
                        select dokument_id as dokument, unterschrieben, versandkarte_id is not null as entwurf, schreiben
                          from datei
                         where id = :fassung and fassung_am is not null and vermisst_seit is null
                           and (fassung_von = :ich or not unterschrieben and versandkarte_id is null)
                        """)
                .param("fassung", fassung)
                .param("ich", ich)
                .query((satz, nr) -> new Zeile(
                        satz.getObject("dokument", UUID.class),
                        satz.getBoolean("unterschrieben"),
                        satz.getBoolean("entwurf"),
                        Schreibenart.aus(satz.getString("schreiben"))))
                .optional()
                .flatMap(zeile -> originale
                        .fassung(zeile.dokument(), fassung)
                        .flatMap(datei -> dokumente.finde(ich, List.of(zeile.dokument())).stream()
                                .findFirst()
                                .map(dokument -> new Versandfassung(
                                        fassung,
                                        dokument,
                                        datei,
                                        name(dokument, datei, zeile.unterschrieben(), zeile.schreiben()),
                                        zeile.unterschrieben(),
                                        zeile.entwurf(),
                                        zeile.schreiben()))));
    }

    private static String name(
            Dokument dokument, Originale.Original datei, boolean unterschrieben, @Nullable Schreibenart schreiben) {
        String endung = Namen.endung(datei.name());
        return Namen.bereinigter(dokument.titel()
                + Archivierung.zusatz(unterschrieben, schreiben)
                + (endung.isEmpty() ? "" : "." + endung));
    }

    /**
     * Die E-Mail mit diesen Fassungen ist verschickt. Entwürfe liegen danach samt der Fassung ohne Unterschrift beim
     * Original. In einer Transaktion mit {@code Zugriff.alsDienst}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Verschickte> uebernimm(List<UUID> verschickte) {
        List<Verschickte> liste = jdbc.sql("""
                        select dokument_id as dokument, unterschrieben, encode(vorlage_sha256, 'hex') as vorlage,
                               versandkarte_id is not null as entwurf, schreiben
                          from datei
                         where id = any (?) and fassung_am is not null
                        """)
                .param(verschickte.toArray(UUID[]::new))
                .query((satz, nr) -> new Verschickte(
                        satz.getObject("dokument", UUID.class),
                        satz.getBoolean("unterschrieben"),
                        satz.getString("vorlage"),
                        satz.getBoolean("entwurf"),
                        Schreibenart.aus(satz.getString("schreiben"))))
                .list();
        jdbc.sql("""
                        update datei set versandkarte_id = null, vorlage_sha256 = null
                         where versandkarte_id in (select versandkarte_id from datei where id = any (?))
                        """).param(verschickte.toArray(UUID[]::new)).update();
        liste.stream().map(Verschickte::dokument).distinct().forEach(archivierung::veranlasse);
        return liste;
    }

    /** Löscht die Entwürfe einer E-Mail, die nicht hinausgeht. */
    public void verwirfEntwuerfe(UUID ich, UUID karte) throws IOException, InterruptedException {
        record Entwurf(UUID dokument, UUID id) {}
        List<Entwurf> entwuerfe = Zugriff.alsDienst(() -> jdbc.sql(
                        "select dokument_id as dokument, id from datei where versandkarte_id = ? and fassung_von = ?")
                .params(karte, ich)
                .query(Entwurf.class)
                .list());
        for (Entwurf entwurf : entwuerfe) {
            loesche(ich, entwurf.dokument(), entwurf.id(), true);
        }
    }

    /** Löscht sie für immer. Wirft {@link NichtGefunden}, wenn sie von jemand anderem stammt. */
    public void loesche(UUID ich, long nummer, UUID fassung) throws IOException, InterruptedException {
        loesche(ich, dokumente.finde(ich, nummer).id(), fassung, false);
    }

    private void loesche(UUID ich, UUID dokument, UUID fassung, boolean entwurf)
            throws IOException, InterruptedException {
        try {
            Zugriff.alsDienst(() -> {
                bewegungen.ungestoert(
                        () -> transaktion.executeWithoutResult(status -> entferne(ich, dokument, fassung, entwurf)));
                return null;
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private void entferne(UUID ich, UUID dokument, UUID fassung, boolean entwurf) {
        jdbc.sql("""
                        select id from datei
                         where id = ? and dokument_id = ? and fassung_von = ? and (versandkarte_id is not null) = ?
                           for update
                        """)
                .params(fassung, dokument, ich, entwurf)
                .query(UUID.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        try {
            bewegungen.loescheDatei(dokument, fassung);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        jdbc.sql("delete from datei where id = ?").param(fassung).update();
    }
}
