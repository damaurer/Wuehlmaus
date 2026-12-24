package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart.Hindernis;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Dateistand;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Verschiebt Dateien in der eigenen Ablage, ohne dass je eine verloren geht. Nur mit {@code
 * Zugriff.alsDienst}.
 *
 * <p>Drei Schritte: Die Bewegung wird als geplant eingetragen, dann ausgeführt und mit der Prüfsumme
 * geprüft, dann mit {@link #schliesseAb} als ausgeführt eingetragen. Bricht das irgendwo ab, führt {@link
 * #setzeFort} es beim nächsten Versuch zu Ende.
 */
@Component
public class Dateibewegungen {

    /** @param datei fehlt, solange die Datei noch nicht aufgenommen ist */
    public record Bewegung(UUID id, @Nullable UUID datei, Ablagepfad von, Ablagepfad nach, Pruefsumme pruefsumme) {}

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Zustand {
        /** Beginnt gleich oder läuft gerade */
        GEPLANT,
        AUSGEFUEHRT,
        /** Am Ziel lag inzwischen etwas anderes. Die Datei ist geblieben, wo sie war */
        GESCHEITERT,
        ZURUECKGENOMMEN
    }

    private record Rueckweg(
            UUID datei,
            String von,
            String nach,
            String pfad,
            String sha256,
            String zustand,
            UUID dokument,
            boolean beschraenkt) {}

    private static final String SPALTEN =
            "select id, datei_id, von_pfad, nach_pfad, encode(sha256, 'hex') as sha256 from dateibewegung ";

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dateiablage dateiablage;
    private final Protokoll protokoll;

    /** Einer nach dem anderen: So bleibt ein freier Name frei, bis die Datei dort liegt. */
    private final ReentrantLock einzeln = new ReentrantLock();

    Dateibewegungen(JdbcClient jdbc, TransactionTemplate transaktion, Dateiablage dateiablage, Protokoll protokoll) {
        this.protokoll = protokoll;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dateiablage = dateiablage;
    }

    /** Die noch nicht abgeschlossene Bewegung einer Datei, die an diesem Ort lag. */
    public Optional<Bewegung> offene(Ablagepfad von) {
        return jdbc.sql(SPALTEN + "where zustand = 'geplant' and von_pfad = ?")
                .param(von.wert())
                .query(Dateibewegungen::lies)
                .optional();
    }

    Optional<Bewegung> offeneZu(UUID datei) {
        return jdbc.sql(SPALTEN + "where zustand = 'geplant' and datei_id = ?")
                .param(datei)
                .query(Dateibewegungen::lies)
                .optional();
    }

    Optional<Bewegung> offeneMit(UUID id) {
        return jdbc.sql(SPALTEN + "where zustand = 'geplant' and id = ?")
                .param(id)
                .query(Dateibewegungen::lies)
                .optional();
    }

    /**
     * Holt eine Datei aus dem Eingang in den internen Bereich, bei bekanntem Inhalt zu den Duplikaten. Ihren
     * Namen behält sie, wenn er dort frei ist.
     */
    public Bewegung holeHerein(Ablagepfad von, Pruefsumme inhalt) throws IOException, InterruptedException {
        einzeln.lockInterruptibly();
        try {
            Ablagepfad ordner = bekannt(von, inhalt) ? Ordnerschema.DUPLIKATE : Ordnerschema.INTERN;
            return bewege(null, von, inhalt, ordner, belegt -> Namen.bisheriger(name(von), belegt));
        } finally {
            einzeln.unlock();
        }
    }

    /** Ob die Datei zu den Duplikaten gekommen ist. */
    public static boolean istDuplikat(Bewegung bewegung) {
        return bewegung.nach().wert().startsWith(Ordnerschema.DUPLIKATE.wert() + "/");
    }

    /** @param name bekommt die Namen, die im Ordner schon vergeben sind, und nennt einen anderen */
    Bewegung verschiebe(
            UUID datei, Ablagepfad von, Pruefsumme inhalt, Ablagepfad ordner, Function<Collection<String>, String> name)
            throws IOException, InterruptedException {
        einzeln.lockInterruptibly();
        try {
            return bewege(datei, von, inhalt, ordner, name);
        } finally {
            einzeln.unlock();
        }
    }

    /**
     * Führt eine offene Bewegung zu Ende, egal wie weit sie gekommen ist.
     *
     * @return leer, wenn die Bewegung nicht mehr offen ist, weil am Ziel inzwischen etwas anderes liegt oder ein
     *     anderer Auftrag schneller war
     * @throws NoSuchFileException wenn die Datei an keinem der beiden Orte liegt
     * @throws DateiGeaendert wenn sie am Ziel liegt, aber mit anderem Inhalt
     */
    public Optional<Bewegung> setzeFort(Bewegung bewegung) throws IOException, InterruptedException {
        einzeln.lockInterruptibly();
        try {
            if (offeneMit(bewegung.id()).isEmpty()) {
                return Optional.empty();
            }
            dateiablage.ablage().vollende(bewegung.von(), bewegung.nach(), bewegung.pruefsumme());
            pruefe(bewegung);
            return Optional.of(bewegung);
        } catch (FileAlreadyExistsException e) {
            if (bewegung.datei() == null) {
                pruefeEingang(bewegung);
            }
            gibAuf(bewegung);
            return Optional.empty();
        } finally {
            einzeln.unlock();
        }
    }

    /**
     * Der dritte Schritt, zusammen mit allem, was daraus folgt.
     *
     * @param datei die verschobene Datei
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void schliesseAb(Bewegung bewegung, UUID datei) {
        int abgeschlossen = jdbc.sql("""
                        update dateibewegung set zustand = 'ausgefuehrt', ausgefuehrt_am = now(), datei_id = ?
                         where id = ? and zustand = 'geplant'
                        """).params(datei, bewegung.id()).update();
        if (abgeschlossen == 0) {
            return; // Ein anderer Auftrag war schneller.
        }
        jdbc.sql("update datei set pfad = ? where id = ?")
                .params(bewegung.nach().wert(), datei)
                .update();
        jdbc.sql("""
                        update dateibewegung set zustand = 'zurueckgenommen'
                         where id = (select nimmt_zurueck from dateibewegung where id = ?)
                        """).param(bewegung.id()).update();
        record Umzug(
                @Nullable UUID ich, UUID dokument, @Nullable UUID nimmtZurueck) {}
        Umzug umzug = jdbc.sql("""
                        select b.person_id as ich, f.dokument_id as dokument, b.nimmt_zurueck
                          from dateibewegung b join datei f on f.id = b.datei_id where b.id = ?
                        """).param(bewegung.id()).query(Umzug.class).single();
        protokoll.schreibe(new Aenderung(
                umzug.ich(),
                Verlaufsarten.DATEI,
                umzug.dokument(),
                bewegung.id(),
                new Dateistand(datei, bewegung.von().wert()),
                new Dateistand(datei, bewegung.nach().wert()),
                umzug.nimmtZurueck() == null ? null : protokoll.zuVorgang(Verlaufsarten.DATEI, umzug.nimmtZurueck())));
    }

    /** Die Datei hat jetzt diesen Inhalt. Damit rechnet der nächste Versuch. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erwarte(Bewegung bewegung, Pruefsumme inhalt) {
        jdbc.sql("update dateibewegung set sha256 = decode(?, 'hex') where id = ? and zustand = 'geplant'")
                .params(inhalt.sha256(), bewegung.id())
                .update();
    }

    /** Die Datei im Eingang gibt es nicht mehr, weder dort noch am Ziel. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void vergiss(Ablagepfad von) {
        jdbc.sql("delete from dateibewegung where zustand = 'geplant' and datei_id is null and von_pfad = ?")
                .param(von.wert())
                .update();
    }

    /**
     * Plant den Weg zurück an den alten Ort, unter dem alten Namen. Prüft die Rechte selbst. Ausführen muss
     * es danach {@link Archivierung}.
     *
     * @return das Dokument und die neue Bewegung
     */
    @Transactional(propagation = Propagation.MANDATORY)
    Geplant nimmZurueck(UUID ich, UUID bewegung) {
        Rueckweg weg = rueckweg(ich, bewegung, " for update of f");
        Hindernis hindernis = hindernis(weg);
        if (hindernis != null) {
            throw abgelehnt(hindernis.grund());
        }
        UUID neu = jdbc.sql("""
                        insert into dateibewegung (datei_id, von_pfad, nach_pfad, sha256, nimmt_zurueck, person_id)
                        values (?, ?, ?, decode(?, 'hex'), ?, ?) returning id
                        """)
                .params(weg.datei(), weg.pfad(), weg.von(), weg.sha256(), bewegung, ich)
                .query(UUID.class)
                .single();
        return new Geplant(weg.dokument(), neu);
    }

    record Geplant(UUID dokument, UUID bewegung) {}

    /** Warum sich diese Bewegung jetzt nicht zurücknehmen lässt, {@code null}, wenn nichts dagegen spricht. */
    @Nullable
    Hindernis hindernis(UUID ich, UUID bewegung) {
        return hindernis(rueckweg(ich, bewegung, ""));
    }

    private @Nullable Hindernis hindernis(Rueckweg weg) {
        if (offeneZu(weg.datei()).isPresent()) {
            return new Hindernis(Text.von("bewegung.fehler.laeuft"), true);
        }
        if (!weg.zustand().equals("ausgefuehrt") || !weg.pfad().equals(weg.nach())) {
            return new Hindernis(Text.von("bewegung.fehler.nichtDieLetzte"));
        }
        if (weg.beschraenkt() && weg.von().startsWith(Ordnerschema.OFFEN + "/")) {
            return new Hindernis(Text.von("bewegung.fehler.beschraenkt"));
        }
        return vergeben(new Ablagepfad(weg.von())) ? new Hindernis(Text.von("bewegung.fehler.belegt")) : null;
    }

    private Rueckweg rueckweg(UUID ich, UUID bewegung, String sperre) {
        return jdbc.sql("""
                        select f.id as datei, b.von_pfad as von, b.nach_pfad as nach, f.pfad,
                               encode(f.sha256, 'hex') as sha256, b.zustand, d.id as dokument, d.beschraenkt
                          from dateibewegung b join datei f on f.id = b.datei_id join dokument d on d.id = f.dokument_id
                         where b.id = :bewegung and
                        """ + Dokumente.SICHTBAR + sperre)
                .param("bewegung", bewegung)
                .param("ich", ich)
                .query(Rueckweg.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    private Bewegung bewege(
            @Nullable UUID datei,
            Ablagepfad von,
            Pruefsumme inhalt,
            Ablagepfad ordner,
            Function<Collection<String>, String> name)
            throws IOException {
        Ablage ablage = dateiablage.ablage();
        List<String> belegt = new ArrayList<>();
        while (true) {
            Ablagepfad ziel = ordner.mit(name.apply(belegt));
            if (!vergeben(ziel) && frei(ablage, ziel)) {
                Bewegung bewegung = plane(datei, von, ziel, inhalt);
                try {
                    ablage.verschiebe(von, ziel);
                    pruefe(bewegung);
                    return bewegung;
                } catch (FileAlreadyExistsException e) {
                    // Gerade eben hat ein anderes Programm etwas dorthin gelegt.
                    gibAuf(bewegung);
                }
            }
            belegt.add(name(ziel));
        }
    }

    private Bewegung plane(@Nullable UUID datei, Ablagepfad von, Ablagepfad nach, Pruefsumme inhalt) {
        UUID id = transaktion.execute(status -> jdbc.sql("""
                        insert into dateibewegung (datei_id, von_pfad, nach_pfad, sha256)
                        values (cast(:datei as uuid), :von, :nach, decode(:sha256, 'hex')) returning id
                        """)
                .param("datei", datei)
                .param("von", von.wert())
                .param("nach", nach.wert())
                .param("sha256", inhalt.sha256())
                .query(UUID.class)
                .single());
        return new Bewegung(id, datei, von, nach, inhalt);
    }

    private void pruefe(Bewegung bewegung) throws IOException {
        Pruefsumme jetzt = dateiablage.ablage().pruefsumme(bewegung.nach());
        if (!jetzt.equals(bewegung.pruefsumme())) {
            throw new DateiGeaendert(bewegung, jetzt);
        }
    }

    /**
     * Liegt auch im Eingang etwas anderes als erwartet, ist das wohl schon die nächste Datei, und an der
     * verschobenen hat jemand weitergeschrieben. Aufgegeben würde sie niemand mehr finden.
     */
    private void pruefeEingang(Bewegung bewegung) throws IOException {
        if (!dateiablage.ablage().pruefsumme(bewegung.von()).equals(bewegung.pruefsumme())) {
            pruefe(bewegung);
        }
    }

    /** Was von selbst geschehen sollte, wird neu geplant. Was jemand wollte, soll er erfahren. */
    private void gibAuf(Bewegung bewegung) {
        transaktion.executeWithoutResult(status -> {
            jdbc.sql("update dateibewegung set zustand = 'gescheitert' where id = ? and nimmt_zurueck is not null")
                    .param(bewegung.id())
                    .update();
            jdbc.sql("delete from dateibewegung where id = ? and nimmt_zurueck is null")
                    .param(bewegung.id())
                    .update();
        });
    }

    /** Auch wenn die Datei dort gerade fehlt oder noch auf dem Weg ist. */
    private boolean vergeben(Ablagepfad ziel) {
        return jdbc.sql("""
                        select exists (select from datei where ablage_id is not null and lower(pfad) = lower(:pfad))
                            or exists (select from dateibewegung
                                        where zustand = 'geplant' and lower(nach_pfad) = lower(:pfad))
                        """).param("pfad", ziel.wert()).query(Boolean.class).single();
    }

    private static boolean frei(Ablage ablage, Ablagepfad ziel) throws IOException {
        try {
            ablage.angaben(ziel);
            return false;
        } catch (NoSuchFileException e) {
            return true;
        }
    }

    /** Auch wenn die andere Datei gerade erst auf dem Weg herein ist. Vermisste zählen nicht. */
    private boolean bekannt(Ablagepfad von, Pruefsumme inhalt) {
        return jdbc.sql("""
                        select exists (select from datei where sha256 = decode(:sha256, 'hex') and vermisst_seit is null
                                          and not (ablage_id is not null and pfad = :von))
                            or exists (select from dateibewegung
                                        where zustand = 'geplant' and sha256 = decode(:sha256, 'hex') and von_pfad <> :von)
                        """)
                .param("sha256", inhalt.sha256())
                .param("von", von.wert())
                .query(Boolean.class)
                .single();
    }

    private static Abgelehnt abgelehnt(Text grund) {
        return new Abgelehnt(HttpStatus.CONFLICT, grund);
    }

    static String name(Ablagepfad pfad) {
        return pfad.wert().substring(pfad.wert().lastIndexOf('/') + 1);
    }

    private static Bewegung lies(ResultSet satz, int zeile) throws SQLException {
        return new Bewegung(
                satz.getObject("id", UUID.class),
                satz.getObject("datei_id", UUID.class),
                new Ablagepfad(satz.getString("von_pfad")),
                new Ablagepfad(satz.getString("nach_pfad")),
                new Pruefsumme(satz.getString("sha256")));
    }
}
