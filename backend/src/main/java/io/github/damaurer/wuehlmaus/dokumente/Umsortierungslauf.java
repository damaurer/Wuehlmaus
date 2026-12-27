package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Bestandsumzug;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.InhaltGeaendert;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dateibewegungen.Bewegung;
import io.github.damaurer.wuehlmaus.dokumente.Umsortierung.Bleibegrund;
import io.github.damaurer.wuehlmaus.dokumente.Umsortierung.Phase;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Die Arbeit hinter der {@link Umsortierung}: berechnet die Vorschau, bringt nach der Freigabe eine Datei nach der
 * anderen an ihren Ort oder alle zurück.
 *
 * <p>Ein Auftrag erledigt einen Schub und stellt den nächsten ein. Jede Datei ist für sich abgeschlossen, deshalb
 * geht es nach einem Abbruch genau dort weiter.
 */
@Component
public class Umsortierungslauf implements Auftragsart {

    public static final String NAME = "bestand_umsortieren";
    private static final String DURCHGANG = "durchgang";

    private static final int SCHUB = 50;
    private static final int SCHUB_VORSCHAU = 500;

    /** So viele Dateien hintereinander dürfen scheitern. Danach liegt es wohl nicht an den Dateien. */
    static final int FEHLER_HINTEREINANDER = 5;

    /**
     * Eine Datei der Vorschau und wo sie jetzt liegt.
     *
     * @param quelle {@code null}, wenn sie in der eigenen Ablage liegt
     * @param offen ist noch nicht umgezogen, höchstens unterwegs
     * @param ordner der des Dokuments in der App
     */
    private record Zeile(
            UUID id,
            UUID datei,
            String vonOrdner,
            String vonName,
            String nachOrdner,
            String nachName,
            boolean warBeschraenkt,
            boolean offen,
            @Nullable UUID quelle,
            String pfad,
            String sha256,
            boolean vermisst,
            @Nullable UUID ordner,
            boolean beschraenkt) {}

    private record Vorhandene(
            UUID id,
            String pfad,
            UUID ordner,
            boolean beschraenkt,
            @Nullable LocalDate datum,
            @Nullable String absender,
            String titel,
            boolean doppelt,
            boolean ausgenommen) {}

    /** Danach geht es von selbst nicht weiter. */
    private static final class Angehalten extends Exception {

        private final transient Text grund;

        Angehalten(Text grund) {
            super(grund.schluessel());
            this.grund = grund;
        }
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Ordnerschema schema;
    private final Dateibewegungen bewegungen;
    private final Dokumentaufnahme aufnahme;
    private final Bestandsumzug umzug;
    private final Bestandsordner bestand;
    private final Dateiablage dateiablage;
    private final Auftraege auftraege;
    private final JsonMapper json;

    private final ReentrantLock einzeln = new ReentrantLock();

    Umsortierungslauf(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Ordnerschema schema,
            Dateibewegungen bewegungen,
            Dokumentaufnahme aufnahme,
            Bestandsumzug umzug,
            Bestandsordner bestand,
            Dateiablage dateiablage,
            Auftraege auftraege,
            JsonMapper json) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.schema = schema;
        this.bewegungen = bewegungen;
        this.aufnahme = aufnahme;
        this.umzug = umzug;
        this.bestand = bestand;
        this.dateiablage = dateiablage;
        this.auftraege = auftraege;
        this.json = json;
    }

    /** Neue Dokumente gehen vor. */
    static NeuerAuftrag fuer(UUID durchgang) {
        return NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(DURCHGANG, durchgang.toString()))
                .fuerAltbestand(true);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.bestandUmsortieren");
    }

    /** Eine sehr große Datei wird mehrmals ganz gelesen und einmal geschrieben. */
    @Override
    public Duration hoechstdauer() {
        return Duration.ofHours(6);
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws Exception {
        UUID durchgang = UUID.fromString(auftrag.angaben().get(DURCHGANG));
        if (!einzeln.tryLock()) {
            return this::machWeiter;
        }
        try {
            Phase phase = phase(durchgang);
            if (phase == Phase.VORBEREITUNG) {
                berechne(durchgang);
                return () -> beendeVorschau(durchgang);
            }
            if (phase != Phase.LAEUFT && phase != Phase.NIMMT_ZURUECK) {
                return this::machWeiter;
            }
            boolean fertig = arbeite(durchgang, phase);
            if (fertig && phase == Phase.NIMMT_ZURUECK && nichtsMehrUnterwegs()) {
                umzug.beende();
            }
            return () -> schliesseAb(durchgang, phase, fertig);
        } catch (Angehalten e) {
            return () -> halteAn(durchgang, e.grund);
        } catch (AblageNichtErreichbar e) {
            return () -> halteAn(durchgang, Text.von("umsortierung.grund.nichtErreichbar"));
        } finally {
            einzeln.unlock();
        }
    }

    /** Leer, wenn es den Durchgang nicht mehr gibt oder er angehalten ist. */
    private @Nullable Phase phase(UUID durchgang) {
        return jdbc.sql("select zustand from umsortierung where id = ? and not angehalten")
                .param(durchgang)
                .query(String.class)
                .optional()
                .map(zustand -> Phase.valueOf(zustand.toUpperCase(Locale.ROOT)))
                .orElse(null);
    }

    // --- Vorschau ---

    /** Beginnt immer von vorn, denn inzwischen kann sich alles geändert haben. */
    private void berechne(UUID durchgang) throws InterruptedException {
        try {
            berechneAlle(durchgang);
        } catch (DataIntegrityViolationException e) {
            if (phase(durchgang) == Phase.VORBEREITUNG) {
                throw e;
            }
            // Jemand hat die Vorschau inzwischen verworfen.
        }
    }

    private void berechneAlle(UUID durchgang) throws InterruptedException {
        jdbc.sql("delete from umsortierung_datei where umsortierung_id = ?")
                .param(durchgang)
                .update();
        Map<String, Ablagepfad> ordner = new HashMap<>();
        UUID letzte = new UUID(0, 0);
        List<Vorhandene> schub = vorhandene(durchgang, letzte);
        while (!schub.isEmpty() && phase(durchgang) == Phase.VORBEREITUNG) {
            List<Vorhandene> dieser = schub;
            transaktion.executeWithoutResult(status -> dieser.forEach(datei -> trageEin(durchgang, datei, ordner)));
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            letzte = schub.getLast().id();
            schub = vorhandene(durchgang, letzte);
        }
    }

    /**
     * Was im Bestand liegt, einen Ordner hat und für die Person sichtbar ist, die gefragt hat. Doppelt ist eine
     * Datei, wenn derselbe Inhalt schon in der eigenen Ablage liegt oder eine frühere hier dorthin kommt.
     */
    private List<Vorhandene> vorhandene(UUID durchgang, UUID nach) {
        return jdbc.sql("""
                        select f.id, f.pfad, d.ordner_id as ordner, d.beschraenkt, d.datum, a.name as absender, d.titel,
                               exists (select from datei x
                                        where x.dokument_id = d.id and x.vermisst_seit is null and x.fassung_am is null
                                          and (x.ablage_id is not null and not x.duplikat
                                            or x.quelle_id = f.quelle_id and x.id < f.id)) as doppelt,
                               exists (select from umsortierung_datei z
                                        where z.datei_id = f.id and z.zustand = 'ausgenommen'
                                          and z.umsortierung_id = (
                                            select max(id::text)::uuid from umsortierung where id < u.id)) as ausgenommen
                          from umsortierung u, datei f
                          join quelle q on q.id = f.quelle_id and q.art = 'bestand'
                          join dokument d on d.id = f.dokument_id left join absender a on a.id = d.absender_id
                         where u.id = :durchgang and f.id > :nach and f.vermisst_seit is null
                           and d.ordner_id is not null
                           and (not d.beschraenkt or exists (
                             select from dokument_sichtbar s
                              where s.dokument_id = d.id and s.person_id = u.erstellt_von))
                         order by f.id limit :anzahl
                        """)
                .param("durchgang", durchgang)
                .param("nach", nach)
                .param("anzahl", SCHUB_VORSCHAU)
                .query(Vorhandene.class)
                .list();
    }

    private void trageEin(UUID durchgang, Vorhandene datei, Map<String, Ablagepfad> ordner) {
        int grenze = datei.pfad().lastIndexOf('/');
        String name = datei.pfad().substring(grenze + 1);
        Ablagepfad ziel = datei.doppelt()
                ? Ordnerschema.DUPLIKATE
                : ordner.computeIfAbsent(
                        datei.ordner() + " " + datei.beschraenkt(),
                        neu -> schema.verzeichnis(datei.ordner(), datei.beschraenkt()));
        Function<Collection<String>, String> namen = datei.doppelt()
                ? belegt -> Namen.bisheriger(name, belegt)
                : belegt -> Namen.datei(datei.datum(), datei.absender(), datei.titel(), Namen.endung(name), belegt);
        jdbc.sql("""
                        insert into umsortierung_datei (umsortierung_id, datei_id, von_ordner, von_name, nach_ordner,
                                                        nach_name, zustand)
                        values (?, ?, ?, ?, ?, ?, ?)
                        """)
                .params(
                        durchgang,
                        datei.id(),
                        grenze < 0 ? "" : datei.pfad().substring(0, grenze),
                        name,
                        ziel.wert(),
                        freierName(durchgang, ziel, namen),
                        datei.ausgenommen() ? "ausgenommen" : "offen")
                .update();
    }

    /** Vorläufig: Liegt beim Umzug doch etwas unter dem Namen, bekommt die Datei die nächste Nummer. */
    private String freierName(UUID durchgang, Ablagepfad ordner, Function<Collection<String>, String> namen) {
        List<String> belegt = new ArrayList<>();
        while (true) {
            String name = namen.apply(belegt);
            boolean frei = jdbc.sql("""
                            select not exists (select from datei
                                                where ablage_id is not null and lower(pfad) = lower(:pfad))
                               and not exists (select from umsortierung_datei
                                                where umsortierung_id = :durchgang and nach_ordner = :ordner
                                                  and lower(nach_name) = lower(:name))
                            """)
                    .param("pfad", ordner.mit(name).wert())
                    .param("durchgang", durchgang)
                    .param("ordner", ordner.wert())
                    .param("name", name)
                    .query(Boolean.class)
                    .single();
            if (frei) {
                return name;
            }
            belegt.add(name);
        }
    }

    private void beendeVorschau(UUID durchgang) {
        sperre(jdbc);
        int geaendert = jdbc.sql(
                        "update umsortierung set zustand = 'vorschau' where id = ? and zustand = 'vorbereitung'")
                .param(durchgang)
                .update();
        if (geaendert == 0) {
            machWeiter(); // Inzwischen hat jemand eine neue begonnen.
            return;
        }
        // Die vorige Vorschau. Was darin ausgenommen war, steht jetzt in dieser.
        jdbc.sql("delete from umsortierung where freigegeben_am is null and id <> ?")
                .param(durchgang)
                .update();
    }

    // --- Umzug ---

    /** @return ob nichts mehr zu tun ist */
    private boolean arbeite(UUID durchgang, Phase phase) throws Angehalten, IOException, InterruptedException {
        boolean zurueck = phase == Phase.NIMMT_ZURUECK;
        List<Zeile> schub = zeilen(durchgang, zurueck);
        if (schub.isEmpty()) {
            return true;
        }
        pruefeOrte(!zurueck && zeilen(durchgang, true).isEmpty());
        int fehler = 0;
        for (Zeile zeile : schub) {
            if (phase(durchgang) != phase) {
                return false; // Jemand hat angehalten oder nimmt schon alles zurück.
            }
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            try {
                Bleibegrund grund = zurueck ? legeZurueck(zeile) : legeAb(zeile);
                if (grund != null) {
                    bleibt(zeile, zurueck, grund);
                }
                fehler = 0;
            } catch (AblageNichtErreichbar e) {
                throw e;
            } catch (InhaltGeaendert e) {
                bleibt(zeile, zurueck, Bleibegrund.GEAENDERT);
            } catch (NoSuchFileException e) {
                bleibt(zeile, zurueck, Bleibegrund.FEHLT);
            } catch (IOException e) {
                bleibt(
                        zeile,
                        zurueck,
                        e instanceof AccessDeniedException ? Bleibegrund.KEINE_RECHTE : Bleibegrund.FEHLER);
                if (++fehler == FEHLER_HINTEREINANDER) {
                    throw new Angehalten(Text.von("umsortierung.grund.fehler"));
                }
            }
        }
        return schub.size() < SCHUB;
    }

    /** @param erster aus diesem Durchgang ist noch nichts umgezogen */
    private void pruefeOrte(boolean erster) throws Angehalten, IOException {
        if (bestand.quelle().isEmpty()) {
            throw new AblageNichtErreichbar("Der Ordner mit den vorhandenen Dokumenten fehlt.");
        }
        dateiablage.ablage().listeAuf(Ablagepfad.WURZEL).close();
        try {
            if (!umzug.beginne(aufnahme.bestandsquelle(), erster)) {
                throw new Angehalten(Text.von("umsortierung.grund.eigeneAblage"));
            }
        } catch (AccessDeniedException e) {
            throw new Angehalten(Text.von("umsortierung.fehler.nurLesend"));
        }
    }

    /**
     * Die nächsten zum Umziehen oder zum Zurücklegen. Zurück muss auch, was bei einem Abbruch gerade unterwegs war.
     */
    private List<Zeile> zeilen(UUID durchgang, boolean zurueck) {
        return jdbc.sql("""
                        select z.id, z.datei_id as datei, z.von_ordner, z.von_name, z.nach_ordner, z.nach_name,
                               z.war_beschraenkt, z.zustand = 'offen' as offen,
                               f.quelle_id as quelle, f.pfad, encode(f.sha256, 'hex') as sha256,
                               f.vermisst_seit is not null as vermisst, d.ordner_id as ordner, d.beschraenkt
                          from umsortierung_datei z join datei f on f.id = z.datei_id
                          join dokument d on d.id = f.dokument_id
                         where z.umsortierung_id = :durchgang
                           and case when :zurueck
                                    then z.zustand = 'verschoben' or z.zustand = 'offen' and exists (
                                      select from dateibewegung b where b.datei_id = f.id and b.zustand = 'geplant')
                                    else z.zustand = 'offen' end
                         order by z.id limit :anzahl
                        """)
                .param("durchgang", durchgang)
                .param("zurueck", zurueck)
                .param("anzahl", SCHUB)
                .query(Zeile.class)
                .list();
    }

    /**
     * Ein früherer Versuch kann mittendrin abgebrochen sein, oder die Datei zieht gerade aus einem anderen Grund um.
     *
     * @return die Zeile, wie sie danach ist
     */
    private Zeile beendeAngefangenes(Zeile zeile) throws IOException, InterruptedException {
        Optional<Bewegung> offen = bewegungen.offeneZu(zeile.datei());
        if (offen.isPresent()) {
            Optional<Bewegung> beendet = bewegungen.setzeFort(offen.get());
            transaktion.executeWithoutResult(
                    status -> beendet.ifPresent(bewegung -> bewegungen.schliesseAb(bewegung, zeile.datei())));
        }
        // Auch ohne: Seit dem Laden des Schubs können Minuten vergangen sein.
        return jdbc.sql("""
                        select z.id, z.datei_id as datei, z.von_ordner, z.von_name, z.nach_ordner, z.nach_name,
                               z.war_beschraenkt, z.zustand = 'offen' as offen,
                               f.quelle_id as quelle, f.pfad, encode(f.sha256, 'hex') as sha256,
                               f.vermisst_seit is not null as vermisst, d.ordner_id as ordner, d.beschraenkt
                          from umsortierung_datei z join datei f on f.id = z.datei_id
                          join dokument d on d.id = f.dokument_id
                         where z.id = ?
                        """).param(zeile.id()).query(Zeile.class).single();
    }

    /** @return warum die Datei bleibt, {@code null}, wenn sie umgezogen ist */
    private @Nullable Bleibegrund legeAb(Zeile alt) throws IOException, InterruptedException {
        Zeile zeile = beendeAngefangenes(alt);
        Ablagepfad von = new Ablagepfad(Umsortierung.pfad(zeile.vonOrdner(), zeile.vonName()));
        if (zeile.quelle() == null) {
            vermerkeVerschoben(zeile, zeile.pfad());
            return null;
        }
        if (zeile.vermisst() || !zeile.pfad().equals(von.wert())) {
            return Bleibegrund.FEHLT;
        }
        Ablagepfad ordner = new Ablagepfad(zeile.nachOrdner());
        boolean duplikat = ordner.equals(Ordnerschema.DUPLIKATE);
        // Freigegeben ist nur, was in der Vorschau stand.
        if (zeile.ordner() == null
                || !duplikat
                        && !schema.verzeichnis(zeile.ordner(), zeile.beschraenkt())
                                .equals(ordner)) {
            return Bleibegrund.ANDERER_ORDNER;
        }
        Bewegung bewegung = bewegungen.holeAusBestand(
                zeile.datei(),
                zeile.quelle(),
                von,
                new Pruefsumme(zeile.sha256()),
                ordner,
                belegt -> belegt.isEmpty()
                        ? zeile.nachName()
                        : duplikat ? Namen.bisheriger(zeile.vonName(), belegt) : name(zeile, belegt));
        transaktion.executeWithoutResult(status -> {
            bewegungen.schliesseAb(bewegung, zeile.datei());
            vermerkeVerschoben(zeile, bewegung.nach().wert());
        });
        return null;
    }

    /** Nur wenn der Name aus der Vorschau inzwischen vergeben ist. */
    private String name(Zeile zeile, Collection<String> belegt) {
        record Angaben(@Nullable LocalDate datum, @Nullable String absender, String titel) {}
        Angaben angaben =
                jdbc.sql("""
                        select d.datum, a.name as absender, d.titel from datei f join dokument d on d.id = f.dokument_id
                          left join absender a on a.id = d.absender_id where f.id = ?
                        """).param(zeile.datei()).query(Angaben.class).single();
        return Namen.datei(angaben.datum(), angaben.absender(), angaben.titel(), Namen.endung(zeile.vonName()), belegt);
    }

    private void vermerkeVerschoben(Zeile zeile, String pfad) {
        int grenze = pfad.lastIndexOf('/');
        jdbc.sql("""
                        update umsortierung_datei set zustand = 'verschoben', war_beschraenkt = ?, nach_ordner = ?,
                               nach_name = ? where id = ?
                        """)
                .params(
                        zeile.beschraenkt(),
                        pfad.substring(0, Math.max(0, grenze)),
                        pfad.substring(grenze + 1),
                        zeile.id())
                .update();
    }

    /** @return warum die Datei in der eigenen Ablage bleibt, {@code null}, wenn sie zurück ist */
    private @Nullable Bleibegrund legeZurueck(Zeile alt) throws IOException, InterruptedException {
        Zeile zeile = beendeAngefangenes(alt);
        Ablagepfad nach = new Ablagepfad(Umsortierung.pfad(zeile.vonOrdner(), zeile.vonName()));
        if (zeile.quelle() == null) {
            if (zeile.offen()) {
                vermerkeVerschoben(zeile, zeile.pfad());
            } else if (zeile.beschraenkt() && !zeile.warBeschraenkt()) {
                return Bleibegrund.BESCHRAENKT;
            }
            Optional<Bewegung> bewegung = bewegungen.legeInBestand(zeile.datei(), aufnahme.bestandsquelle(), nach);
            if (bewegung.isEmpty()) {
                return Bleibegrund.BELEGT;
            }
            transaktion.executeWithoutResult(status -> {
                bewegungen.schliesseAb(bewegung.get(), zeile.datei());
                vermerkeZurueck(zeile);
            });
            return null;
        }
        vermerkeZurueck(zeile);
        return null;
    }

    private void vermerkeZurueck(Zeile zeile) {
        jdbc.sql("update umsortierung_datei set zustand = 'zurueckgelegt' where id = ?")
                .param(zeile.id())
                .update();
    }

    private void bleibt(Zeile zeile, boolean zurueck, Bleibegrund grund) {
        jdbc.sql("update umsortierung_datei set zustand = ?, grund = ? where id = ?")
                .params(zurueck ? "nicht_zurueck" : "geblieben", grund.name().toLowerCase(Locale.ROOT), zeile.id())
                .update();
    }

    /** Ob aus keinem Durchgang mehr eine Datei in der eigenen Ablage liegt. */
    private boolean nichtsMehrUnterwegs() {
        return jdbc.sql("""
                        select not exists (select from umsortierung_datei z join datei f on f.id = z.datei_id
                                            where z.zustand in ('verschoben', 'nicht_zurueck') and f.ablage_id is not null)
                        """).query(Boolean.class).single();
    }

    private void schliesseAb(UUID durchgang, Phase phase, boolean fertig) {
        sperre(jdbc);
        if (fertig) {
            jdbc.sql("""
                            update umsortierung set zustand = ?, beendet_am = now()
                             where id = ? and zustand = ? and not angehalten
                            """)
                    .params(
                            phase == Phase.LAEUFT ? "fertig" : "zurueckgenommen",
                            durchgang,
                            phase.name().toLowerCase(Locale.ROOT))
                    .update();
        }
        machWeiter();
    }

    /**
     * Stellt den nächsten Schub ein, wenn es etwas zu tun gibt. Das kann inzwischen etwas anderes sein: Solange ein
     * Auftrag offen war, hat die {@link Umsortierung} keinen weiteren eingestellt.
     */
    private void machWeiter() {
        sperre(jdbc);
        jdbc.sql("""
                        select id from umsortierung
                         where zustand in ('vorbereitung', 'laeuft', 'nimmt_zurueck') and not angehalten
                        """).query(UUID.class).optional().ifPresent(durchgang -> auftraege.stelleEin(fuer(durchgang)));
    }

    /**
     * Bis zum Ende der Transaktion ändert niemand sonst einen Durchgang. So geht zwischen dem Ende eines Auftrags
     * und der Frage, ob noch einer offen ist, keine Freigabe verloren.
     */
    static void sperre(JdbcClient jdbc) {
        jdbc.sql("lock table umsortierung in share row exclusive mode").update();
    }

    private void halteAn(UUID durchgang, Text grund) {
        sperre(jdbc);
        jdbc.sql("""
                        update umsortierung set angehalten = true, grund = ?::jsonb
                         where id = ? and zustand in ('laeuft', 'nimmt_zurueck') and not angehalten
                        """).params(json.writeValueAsString(grund), durchgang).update();
    }
}
