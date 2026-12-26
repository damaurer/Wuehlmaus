package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Bestandsumzug;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart.Hindernis;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Dateistand;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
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
 * Verschiebt Dateien in der eigenen Ablage und zwischen ihr und dem Ordner mit vorhandenen Dokumenten, ohne dass je eine verloren geht. Nur mit {@code
 * Zugriff.alsDienst}.
 *
 * <p>Drei Schritte: Die Bewegung wird als geplant eingetragen, dann ausgeführt und mit der Prüfsumme
 * geprüft, dann mit {@link #schliesseAb} als ausgeführt eingetragen. Bricht das irgendwo ab, führt {@link
 * #setzeFort} es beim nächsten Versuch zu Ende.
 */
@Component
public class Dateibewegungen {

    /**
     * @param datei fehlt, solange die Datei noch nicht aufgenommen ist
     * @param vonQuelle der Bestand, {@code null} für die eigene Ablage, ebenso {@code nachQuelle}
     */
    public record Bewegung(
            UUID id,
            @Nullable UUID datei,
            @Nullable UUID vonQuelle,
            Ablagepfad von,
            @Nullable UUID nachQuelle,
            Ablagepfad nach,
            Pruefsumme pruefsumme) {

        boolean mitBestand() {
            return vonQuelle != null || nachQuelle != null;
        }
    }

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
            @Nullable UUID vonQuelle,
            String von,
            @Nullable UUID nachQuelle,
            String nach,
            @Nullable UUID quelle,
            String pfad,
            String sha256,
            String zustand,
            UUID dokument,
            boolean beschraenkt) {}

    private static final String SPALTEN =
            "select id, datei_id, von_quelle_id, von_pfad, nach_quelle_id, nach_pfad, encode(sha256, 'hex') as sha256"
                    + " from dateibewegung ";

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dateiablage dateiablage;
    private final Protokoll protokoll;
    private final Bestandsumzug bestandsumzug;
    private final Bestandsordner bestand;

    /** Einer nach dem anderen: So bleibt ein freier Name frei, bis die Datei dort liegt. */
    private final ReentrantLock einzeln = new ReentrantLock();

    Dateibewegungen(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dateiablage dateiablage,
            Protokoll protokoll,
            Bestandsumzug bestandsumzug,
            Bestandsordner bestand) {
        this.bestandsumzug = bestandsumzug;
        this.bestand = bestand;
        this.protokoll = protokoll;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dateiablage = dateiablage;
    }

    /** Die noch nicht abgeschlossene Bewegung einer Datei, die an diesem Ort in der eigenen Ablage lag. */
    public Optional<Bewegung> offene(Ablagepfad von) {
        return jdbc.sql(SPALTEN + "where zustand = 'geplant' and von_quelle_id is null and von_pfad = ?")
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
            return bewege(null, null, von, inhalt, ordner, belegt -> Namen.bisheriger(name(von), belegt));
        } finally {
            einzeln.unlock();
        }
    }

    /**
     * Legt eine Datei neu in den internen Bereich, bei bekanntem Inhalt zu den Duplikaten. Bis sie aufgenommen ist,
     * steht sie in keiner Tabelle. Bricht es vorher ab, findet der nächste Versuch sie wieder.
     *
     * @param name den bekommt sie, wenn er dort frei ist
     */
    Ablagepfad lege(String name, Path datei, Pruefsumme inhalt) throws IOException, InterruptedException {
        einzeln.lockInterruptibly();
        try {
            Ablage ablage = dateiablage.ablage();
            Ablagepfad ordner = bekannt(Ablagepfad.WURZEL, inhalt) ? Ordnerschema.DUPLIKATE : Ordnerschema.INTERN;
            List<String> belegt = new ArrayList<>();
            while (true) {
                Ablagepfad ziel = ordner.mit(Namen.bisheriger(name, belegt));
                if (!vergeben(null, ziel)) {
                    try (InputStream daten = Files.newInputStream(datei)) {
                        ablage.schreibe(ziel, daten);
                        return ziel;
                    } catch (FileAlreadyExistsException e) {
                        if (ablage.pruefsumme(ziel).equals(inhalt)) {
                            return ziel;
                        }
                    }
                }
                belegt.add(name(ziel));
            }
        } finally {
            einzeln.unlock();
        }
    }

    /** Solange das läuft, bewegt sich keine Datei. */
    void ungestoert(Runnable arbeit) throws InterruptedException {
        einzeln.lockInterruptibly();
        try {
            arbeit.run();
        } finally {
            einzeln.unlock();
        }
    }

    /**
     * Löscht alle Dateien des Dokuments in der eigenen Ablage. Nur innerhalb von {@link #ungestoert}, damit keine davon
     * gerade unterwegs ist. Ist ein Umzug abgebrochen, kann sie an beiden Orten liegen.
     *
     * <p>Im Eingang und bei abgebrochenen Umzügen liegt unter dem Namen vielleicht schon etwas anderes. Dort zählt der
     * Inhalt.
     */
    void loescheDateien(UUID dokument) throws IOException {
        loescheDateien(dokument, null);
    }

    /** Wie {@link #loescheDateien(UUID)}, nur mit dieser einen. */
    void loescheDatei(UUID dokument, UUID datei) throws IOException {
        loescheDateien(dokument, datei);
    }

    private void loescheDateien(UUID dokument, @Nullable UUID datei) throws IOException {
        record Fundort(String pfad, String sha256, boolean sicher) {}
        List<Fundort> orte = jdbc.sql("""
                        select f.pfad, encode(f.sha256, 'hex') as sha256,
                               not starts_with(f.pfad, :eingang) and not exists (
                                 select from dateibewegung b where b.datei_id = f.id and b.zustand = 'geplant') as sicher
                          from datei f where f.dokument_id = :dokument and f.ablage_id is not null
                           and f.id = coalesce(cast(:datei as uuid), f.id)
                        union
                        select o.pfad, encode(f.sha256, 'hex'), false
                          from dateibewegung b join datei f on f.id = b.datei_id
                          cross join lateral (values (b.von_quelle_id, b.von_pfad), (b.nach_quelle_id, b.nach_pfad))
                            as o (quelle, pfad)
                         where f.dokument_id = :dokument and b.zustand = 'geplant' and o.quelle is null
                           and f.id = coalesce(cast(:datei as uuid), f.id)
                        """)
                .param("eingang", Ordnerschema.EINGANG.wert() + "/")
                .param("dokument", dokument)
                .param("datei", datei)
                .query(Fundort.class)
                .list();
        Ablage ablage = dateiablage.ablage();
        for (Fundort ort : orte) {
            Ablagepfad pfad = new Ablagepfad(ort.pfad());
            if (ort.sicher() || liegtDort(ablage, pfad, new Pruefsumme(ort.sha256()))) {
                ablage.loesche(pfad);
            }
        }
    }

    void loesche(Ablagepfad pfad) throws IOException {
        dateiablage.ablage().loesche(pfad);
    }

    private static boolean liegtDort(Ablage ablage, Ablagepfad pfad, Pruefsumme inhalt) throws IOException {
        try {
            return ablage.pruefsumme(pfad).equals(inhalt);
        } catch (NoSuchFileException e) {
            return false;
        }
    }

    /** Ob die Datei zu den Duplikaten gekommen ist. */
    public static boolean istDuplikat(Bewegung bewegung) {
        return istDuplikat(bewegung.nach());
    }

    static boolean istDuplikat(Ablagepfad pfad) {
        return pfad.wert().startsWith(Ordnerschema.DUPLIKATE.wert() + "/");
    }

    /** @param name bekommt die Namen, die im Ordner schon vergeben sind, und nennt einen anderen */
    Bewegung verschiebe(
            UUID datei, Ablagepfad von, Pruefsumme inhalt, Ablagepfad ordner, Function<Collection<String>, String> name)
            throws IOException, InterruptedException {
        einzeln.lockInterruptibly();
        try {
            pruefeOrt(datei, null, von);
            return bewege(datei, null, von, inhalt, ordner, name);
        } finally {
            einzeln.unlock();
        }
    }

    /**
     * Wie {@link #verschiebe}, aber aus dem Bestand in die eigene Ablage.
     *
     * @throws io.github.damaurer.wuehlmaus.ablage.InhaltGeaendert wenn die Datei nicht mehr diesen Inhalt hat
     */
    Bewegung holeAusBestand(
            UUID datei,
            UUID quelle,
            Ablagepfad von,
            Pruefsumme inhalt,
            Ablagepfad ordner,
            Function<Collection<String>, String> name)
            throws IOException, InterruptedException {
        einzeln.lockInterruptibly();
        try {
            pruefeOrt(datei, quelle, von);
            return bewege(datei, quelle, von, inhalt, ordner, name);
        } finally {
            einzeln.unlock();
        }
    }

    /**
     * Bringt eine Datei aus der eigenen Ablage an genau diesen Ort im Bestand.
     *
     * @return leer, wenn dort inzwischen etwas anderes liegt
     */
    Optional<Bewegung> legeInBestand(UUID datei, UUID quelle, Ablagepfad nach)
            throws IOException, InterruptedException {
        einzeln.lockInterruptibly();
        try {
            record Ort(String pfad, String sha256) {}
            Ort ort = jdbc.sql("select pfad, encode(sha256, 'hex') as sha256 from datei where id = ?")
                    .param(datei)
                    .query(Ort.class)
                    .single();
            Ablagepfad von = new Ablagepfad(ort.pfad());
            pruefeOrt(datei, null, von);
            if (vergeben(quelle, nach) || !frei(bestand.quelle().orElseThrow(), nach)) {
                return Optional.empty();
            }
            UUID letzte = jdbc.sql("""
                            select id from dateibewegung
                             where datei_id = :datei and zustand = 'ausgefuehrt' and von_quelle_id = :quelle
                               and von_pfad = :nach and nach_quelle_id is null and nach_pfad = :von
                             order by ausgefuehrt_am desc limit 1
                            """)
                    .param("datei", datei)
                    .param("quelle", quelle)
                    .param("nach", nach.wert())
                    .param("von", von.wert())
                    .query(UUID.class)
                    .optional()
                    .orElse(null);
            Bewegung bewegung = plane(datei, null, von, quelle, nach, new Pruefsumme(ort.sha256()), letzte);
            try {
                fuehreAus(bewegung);
                return Optional.of(bewegung);
            } catch (FileAlreadyExistsException e) {
                gibAuf(bewegung);
                return Optional.empty();
            }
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
            if (bewegung.mitBestand()) {
                fuehreAus(bewegung);
            } else {
                dateiablage.ablage().vollende(bewegung.von(), bewegung.nach(), bewegung.pruefsumme());
                pruefe(bewegung);
            }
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
        sperre(datei);
        int abgeschlossen = jdbc.sql("""
                        update dateibewegung set zustand = 'ausgefuehrt', ausgefuehrt_am = now(), datei_id = ?
                         where id = ? and zustand = 'geplant'
                        """).params(datei, bewegung.id()).update();
        if (abgeschlossen == 0) {
            return; // Ein anderer Auftrag war schneller.
        }
        if (bewegung.mitBestand()) {
            wechsleOrt(bewegung, datei);
        } else {
            jdbc.sql("update datei set pfad = ? where id = ?")
                    .params(bewegung.nach().wert(), datei)
                    .update();
        }
        jdbc.sql("""
                        update dateibewegung set zustand = 'zurueckgenommen'
                         where id = (select nimmt_zurueck from dateibewegung where id = ?)
                        """).param(bewegung.id()).update();
        record Umzug(
                @Nullable UUID ich, UUID dokument, @Nullable UUID nimmtZurueck, boolean fassung) {}
        Umzug umzug = jdbc.sql("""
                        select b.person_id as ich, f.dokument_id as dokument, b.nimmt_zurueck,
                               f.fassung_am is not null as fassung
                          from dateibewegung b join datei f on f.id = b.datei_id where b.id = ?
                        """).param(bewegung.id()).query(Umzug.class).single();
        if (umzug.fassung()) {
            return; // Sie folgt dem Original. Dessen Umzug steht schon im Verlauf.
        }
        protokoll.schreibe(new Aenderung(
                umzug.ich(),
                Verlaufsarten.DATEI,
                umzug.dokument(),
                bewegung.id(),
                new Dateistand(datei, bewegung.von().wert(), imBestand(bewegung.vonQuelle())),
                new Dateistand(datei, bewegung.nach().wert(), imBestand(bewegung.nachQuelle())),
                umzug.nimmtZurueck() == null ? null : protokoll.zuVorgang(Verlaufsarten.DATEI, umzug.nimmtZurueck())));
    }

    private static @Nullable Boolean imBestand(@Nullable UUID quelle) {
        return quelle == null ? null : true;
    }

    private void wechsleOrt(Bewegung bewegung, UUID datei) {
        if (bewegung.nachQuelle() != null) {
            // Vielleicht hat die Durchsicht sie dort schon als neue Datei aufgenommen.
            jdbc.sql("""
                            delete from datei where quelle_id = :quelle and pfad = :pfad and id <> :datei
                               and dokument_id = (select dokument_id from datei where id = :datei)
                            """)
                    .param("quelle", bewegung.nachQuelle())
                    .param("pfad", bewegung.nach().wert())
                    .param("datei", datei)
                    .update();
        }
        jdbc.sql("""
                        update datei set pfad = :pfad, quelle_id = cast(:quelle as uuid), vermisst_seit = null,
                               ablage_id = case when cast(:quelle as uuid) is null then (select id from ablage) end,
                               duplikat = :duplikat
                         where id = :datei
                        """)
                .param("pfad", bewegung.nach().wert())
                .param("quelle", bewegung.nachQuelle())
                .param("duplikat", bewegung.nachQuelle() == null && istDuplikat(bewegung))
                .param("datei", datei)
                .update();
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
        jdbc.sql("delete from dateibewegung where zustand = 'geplant' and datei_id is null"
                        + " and von_quelle_id is null and von_pfad = ?")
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
                        insert into dateibewegung (datei_id, von_quelle_id, von_pfad, nach_quelle_id, nach_pfad, sha256,
                                                   nimmt_zurueck, person_id)
                        values (?, cast(? as uuid), ?, cast(? as uuid), ?, decode(?, 'hex'), ?, ?) returning id
                        """)
                .params(weg.datei(), weg.quelle(), weg.pfad(), weg.vonQuelle(), weg.von(), weg.sha256(), bewegung, ich)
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
        if (!weg.zustand().equals("ausgefuehrt")
                || !weg.pfad().equals(weg.nach())
                || !Objects.equals(weg.quelle(), weg.nachQuelle())) {
            return new Hindernis(Text.von("bewegung.fehler.nichtDieLetzte"));
        }
        // Im Bestand gilt keine Beschränkung. Zurück darf nur, was schon beschränkt war, als es dort lag.
        boolean offenerOrt = weg.vonQuelle() == null
                ? weg.von().startsWith(Ordnerschema.OFFEN + "/")
                : !weg.nach().startsWith(Ordnerschema.BESCHRAENKT + "/");
        if (weg.beschraenkt() && offenerOrt) {
            return new Hindernis(Text.von("bewegung.fehler.beschraenkt"));
        }
        if (!weg.beschraenkt() && weg.vonQuelle() == null && weg.von().startsWith(Ordnerschema.BESCHRAENKT + "/")) {
            return new Hindernis(Text.von("bewegung.fehler.offen"));
        }
        if ((weg.vonQuelle() != null || weg.nachQuelle() != null) && !bestand.beschreibbar()) {
            return new Hindernis(Text.von("bewegung.fehler.bestandNurLesend"));
        }
        return vergeben(weg.vonQuelle(), new Ablagepfad(weg.von()))
                ? new Hindernis(Text.von("bewegung.fehler.belegt"))
                : null;
    }

    private Rueckweg rueckweg(UUID ich, UUID bewegung, String sperre) {
        return jdbc.sql("""
                        select f.id as datei, b.von_quelle_id as von_quelle, b.von_pfad as von,
                               b.nach_quelle_id as nach_quelle, b.nach_pfad as nach, f.quelle_id as quelle, f.pfad,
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
            @Nullable UUID vonQuelle,
            Ablagepfad von,
            Pruefsumme inhalt,
            Ablagepfad ordner,
            Function<Collection<String>, String> name)
            throws IOException {
        Ablage ablage = dateiablage.ablage();
        List<String> belegt = new ArrayList<>();
        while (true) {
            Ablagepfad ziel = ordner.mit(name.apply(belegt));
            if (!vergeben(null, ziel) && frei(ablage, ziel)) {
                Bewegung bewegung = plane(datei, vonQuelle, von, null, ziel, inhalt, null);
                try {
                    if (vonQuelle != null) {
                        fuehreAus(bewegung);
                    } else {
                        ablage.verschiebe(von, ziel);
                        pruefe(bewegung);
                    }
                    return bewegung;
                } catch (FileAlreadyExistsException e) {
                    // Gerade eben hat ein anderes Programm etwas dorthin gelegt.
                    gibAuf(bewegung);
                }
            }
            belegt.add(name(ziel));
        }
    }

    /**
     * Zwischen Bestand und eigener Ablage, auch zum Fortsetzen. Der Inhalt am neuen Ort ist danach geprüft. Bleibt
     * die Datei, wo sie ist, ist die Bewegung vergessen, außer am Ziel liegt etwas anderes. Das meldet sie dem
     * Aufrufer.
     */
    private void fuehreAus(Bewegung bewegung) throws IOException {
        boolean zurueck = bewegung.nachQuelle() != null;
        UUID quelle = zurueck ? bewegung.nachQuelle() : bewegung.vonQuelle();
        try {
            bestandsumzug.verlagere(
                    Objects.requireNonNull(quelle), zurueck, bewegung.von(), bewegung.nach(), bewegung.pruefsumme());
        } catch (AblageNichtErreichbar | FileAlreadyExistsException e) {
            throw e;
        } catch (IOException e) {
            Dateiquelle hier = zurueck ? dateiablage.ablage() : bestand.quelle().orElseThrow();
            Dateiquelle dort = zurueck ? bestand.quelle().orElseThrow() : dateiablage.ablage();
            if (!frei(hier, bewegung.von()) && frei(dort, bewegung.nach())) {
                gibAuf(bewegung);
            }
            throw e;
        }
    }

    /** Vielleicht ist sie inzwischen umgezogen, seit der Aufrufer nachgesehen hat. */
    private void pruefeOrt(UUID datei, @Nullable UUID quelle, Ablagepfad pfad) throws NoSuchFileException {
        if (!liegtNoch(datei, quelle, pfad)) {
            throw new NoSuchFileException(pfad.wert());
        }
    }

    /** Falsch, sobald jemand die Datei von dort wegbewegt oder das vorhat. */
    boolean liegtNoch(UUID datei, @Nullable UUID quelle, Ablagepfad pfad) {
        return jdbc.sql("""
                        select exists (select from datei
                                        where id = :datei and pfad = :pfad
                                          and quelle_id is not distinct from cast(:quelle as uuid))
                           and not exists (select from dateibewegung where datei_id = :datei and zustand = 'geplant')
                        """)
                .param("datei", datei)
                .param("pfad", pfad.wert())
                .param("quelle", quelle)
                .query(Boolean.class)
                .single();
    }

    /** Bis zum Ende der Transaktion wird für die Datei keine Bewegung geplant oder abgeschlossen. */
    private void sperre(UUID datei) {
        jdbc.sql("select id from datei where id = ? for no key update")
                .param(datei)
                .query(UUID.class)
                .optional();
    }

    /**
     * Prüft den Ort noch einmal: {@link #schliesseAb} läuft ohne {@link #einzeln}. Wird eine frühere Bewegung der Datei
     * genau jetzt fertig, begänne diese hier sonst an einem Ort, an dem nichts mehr liegt, und käme nie zu Ende.
     */
    private Bewegung plane(
            @Nullable UUID datei,
            @Nullable UUID vonQuelle,
            Ablagepfad von,
            @Nullable UUID nachQuelle,
            Ablagepfad nach,
            Pruefsumme inhalt,
            @Nullable UUID nimmtZurueck)
            throws NoSuchFileException {
        UUID id = transaktion.execute(status -> {
            if (datei != null) {
                sperre(datei);
                if (!liegtNoch(datei, vonQuelle, von)) {
                    return null;
                }
            }
            return jdbc.sql("""
                        insert into dateibewegung (datei_id, von_quelle_id, von_pfad, nach_quelle_id, nach_pfad, sha256,
                                                   nimmt_zurueck)
                        values (cast(:datei as uuid), cast(:vonQuelle as uuid), :von, cast(:nachQuelle as uuid), :nach,
                                decode(:sha256, 'hex'), cast(:nimmtZurueck as uuid)) returning id
                        """)
                    .param("datei", datei)
                    .param("vonQuelle", vonQuelle)
                    .param("nachQuelle", nachQuelle)
                    .param("nimmtZurueck", nimmtZurueck)
                    .param("von", von.wert())
                    .param("nach", nach.wert())
                    .param("sha256", inhalt.sha256())
                    .query(UUID.class)
                    .single();
        });
        if (id == null) {
            throw new NoSuchFileException(von.wert());
        }
        return new Bewegung(id, datei, vonQuelle, von, nachQuelle, nach, inhalt);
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
    private boolean vergeben(@Nullable UUID quelle, Ablagepfad ziel) {
        if (quelle != null) {
            return jdbc.sql("""
                            select exists (select from datei where quelle_id = :quelle and pfad = :pfad)
                                or exists (select from dateibewegung
                                            where zustand = 'geplant' and nach_quelle_id = :quelle and nach_pfad = :pfad)
                            """)
                    .param("quelle", quelle)
                    .param("pfad", ziel.wert())
                    .query(Boolean.class)
                    .single();
        }
        return jdbc.sql("""
                        select exists (select from datei where ablage_id is not null and lower(pfad) = lower(:pfad))
                            or exists (select from dateibewegung
                                        where zustand = 'geplant' and nach_quelle_id is null
                                          and lower(nach_pfad) = lower(:pfad))
                        """).param("pfad", ziel.wert()).query(Boolean.class).single();
    }

    private static boolean frei(Dateiquelle ablage, Ablagepfad ziel) throws IOException {
        try {
            ablage.angaben(ziel);
            return false;
        } catch (NoSuchFileException e) {
            return true;
        }
    }

    /** Auch wenn die andere Datei gerade erst auf dem Weg herein ist. Vermisste und Gelöschte zählen nicht. */
    private boolean bekannt(Ablagepfad von, Pruefsumme inhalt) {
        return jdbc.sql("""
                        select exists (select from datei f join dokument d on d.id = f.dokument_id
                                        where f.sha256 = decode(:sha256, 'hex') and f.vermisst_seit is null and f.fassung_am is null
                                          and d.geloescht_am is null and not (f.ablage_id is not null and f.pfad = :von))
                            or exists (select from dateibewegung b
                                        where b.zustand = 'geplant' and b.sha256 = decode(:sha256, 'hex')
                                          and b.von_pfad <> :von and not exists (
                                            select from datei f join dokument d on d.id = f.dokument_id
                                             where f.id = b.datei_id and (d.geloescht_am is not null or f.fassung_am is not null)))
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
                satz.getObject("von_quelle_id", UUID.class),
                new Ablagepfad(satz.getString("von_pfad")),
                satz.getObject("nach_quelle_id", UUID.class),
                new Ablagepfad(satz.getString("nach_pfad")),
                new Pruefsumme(satz.getString("sha256")));
    }
}
