package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ausgefüllte Fassungen von Formularen. Sie liegen in der eigenen Ablage im selben Ordner wie das Original, ziehen mit ihm
 * um, und wer das Dokument sieht, sieht auch sie. Gelesen und durchsucht werden sie nicht.
 */
@Component
public class Fassungen {

    /**
     * @param name der Datei, ohne die Ordner davor
     * @param person von der sie stammt. Fehlt, wenn es das Konto nicht mehr gibt
     * @param loeschbar nur, wer sie abgelegt hat, kann sie löschen
     */
    public record Fassung(
            UUID id,
            String name,
            long groesse,
            Instant am,
            @Nullable String person,
            boolean loeschbar) {}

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

    /** Die neueste zuerst. Ob die Person das Dokument sehen darf, prüft der Zeilenschutz. */
    public List<Fassung> zu(UUID ich, UUID dokument) {
        return jdbc.sql("""
                        select f.id, f.pfad, f.groesse, f.fassung_am, p.name, f.fassung_von = :ich as eigene
                          from datei f left join person p on p.id = f.fassung_von
                         where f.dokument_id = :dokument and f.fassung_am is not null
                         order by f.fassung_am desc, f.id
                        """)
                .param("ich", ich)
                .param("dokument", dokument)
                .query((satz, zeile) -> new Fassung(
                        satz.getObject("id", UUID.class),
                        Dateibewegungen.name(new Ablagepfad(satz.getString("pfad"))),
                        satz.getLong("groesse"),
                        satz.getObject("fassung_am", OffsetDateTime.class).toInstant(),
                        satz.getString("name"),
                        satz.getBoolean("eigene")))
                .list();
    }

    /**
     * Legt eine Fassung zum Original.
     *
     * @param name den hat sie, bis das Dokument einen Ordner hat
     * @param mime fehlt, wenn es das Format des Originals ist
     * @param dazu läuft in derselben Transaktion mit {@code Zugriff.alsDienst}. Wirft es, bleibt nichts zurück
     */
    public void lege(UUID ich, UUID dokument, String name, @Nullable String mime, byte[] inhalt, Runnable dazu)
            throws IOException, InterruptedException {
        Path datei = Files.createTempFile("wuehlmaus-fassung", null);
        try {
            Files.write(datei, inhalt);
            Pruefsumme summe;
            try (InputStream daten = Files.newInputStream(datei)) {
                summe = Pruefsumme.uebertrage(daten, OutputStream.nullOutputStream());
            }
            Ablagepfad pfad = lege(name, datei, summe);
            try {
                Zugriff.alsDienst(() -> transaktion.execute(status -> {
                    dazu.run();
                    jdbc.sql("""
                                    insert into datei (dokument_id, ablage_id, pfad, sha256, groesse, geaendert_am, mime,
                                                       fassung_am, fassung_von)
                                    select ?, a.id, ?, decode(?, 'hex'), ?, now(), coalesce(?::text, (
                                             select f.mime from datei f where f.dokument_id = ? and f.fassung_am is null
                                              order by f.id limit 1), 'application/octet-stream'), now(), ?
                                      from ablage a
                                    """)
                            .params(dokument, pfad.wert(), summe.sha256(), inhalt.length, mime, dokument, ich)
                            .update();
                    archivierung.veranlasse(dokument);
                    return null;
                }));
            } catch (RuntimeException e) {
                Zugriff.alsDienst(() -> {
                    bewegungen.loesche(pfad);
                    return null;
                });
                throw e;
            }
        } finally {
            Files.deleteIfExists(datei);
        }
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

    /** Löscht sie für immer. Wirft {@link NichtGefunden}, wenn sie von jemand anderem stammt. */
    public void loesche(UUID ich, long nummer, UUID fassung) throws IOException, InterruptedException {
        UUID dokument = dokumente.finde(ich, nummer).id();
        try {
            Zugriff.alsDienst(() -> {
                bewegungen.ungestoert(
                        () -> transaktion.executeWithoutResult(status -> entferne(ich, dokument, fassung)));
                return null;
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private void entferne(UUID ich, UUID dokument, UUID fassung) {
        jdbc.sql("select id from datei where id = ? and dokument_id = ? and fassung_von = ? for update")
                .params(fassung, dokument, ich)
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
