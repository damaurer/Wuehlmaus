package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dateibewegungen.Bewegung;
import io.github.damaurer.wuehlmaus.dokumente.Dateibewegungen.Geplant;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bringt die Datei eines zugeordneten Dokuments an ihren Ort im Archiv und auf Wunsch wieder zurück.
 *
 * <p>Das betrifft nur Dateien in der eigenen Ablage. Was im Ordner mit vorhandenen Dokumenten liegt, holt erst
 * die {@link Umsortierung} dorthin.
 */
@Component
public class Archivierung implements Auftragsart {

    public static final String NAME = "dokument_ablegen";
    private static final String DOKUMENT = "dokument";

    /** Nur beim Zurücklegen: genau diese Bewegung und keine andere. */
    private static final String BEWEGUNG = "bewegung";

    /** Geht schnell und braucht kein LLM. */
    private static final int VORRANG = 2 * NeuerAuftrag.NORMALER_VORRANG;

    private static final Pattern NUMMER = Pattern.compile(" \\((\\d{1,6})\\)(\\.[A-Za-z0-9]+)?$");

    /** Für {@code datei f} und {@code dokument d}: Beschränktes oder Unterschriebenes im offenen Archiv oder umgekehrt. */
    static final String IM_FALSCHEN_BEREICH =
            "(f.ablage_id is not null and starts_with(f.pfad, case when d.beschraenkt or f.unterschrieben then '"
                    + Ordnerschema.OFFEN + "/' else '" + Ordnerschema.BESCHRAENKT + "/' end))";

    /** Damit eine ausgefüllte Fassung im selben Ordner neben ihrem Original steht. */
    static final String AUSGEFUELLT = " ausgefüllt";

    static final String UNTERSCHRIEBEN = " unterschrieben";

    /** Was hinter dem Titel steht, wenn die Datei nicht das Original ist. */
    static String zusatz(boolean unterschrieben, @Nullable Schreibenart schreiben) {
        if (schreiben == null) {
            return unterschrieben ? UNTERSCHRIEBEN : AUSGEFUELLT;
        }
        return schreiben.zusatz() + (unterschrieben ? UNTERSCHRIEBEN : "");
    }

    private record Datei(
            UUID id,
            String pfad,
            String sha256,
            boolean fassung,
            boolean unterschrieben,
            @Nullable String schreiben) {}

    private record Angaben(
            @Nullable LocalDate datum, @Nullable String absender, String titel) {}

    private final JdbcClient jdbc;
    private final Ordnerschema schema;
    private final Dateibewegungen bewegungen;
    private final Dateiablage dateiablage;
    private final Auftraege auftraege;

    Archivierung(
            JdbcClient jdbc,
            Ordnerschema schema,
            Dateibewegungen bewegungen,
            Dateiablage dateiablage,
            Auftraege auftraege) {
        this.jdbc = jdbc;
        this.schema = schema;
        this.bewegungen = bewegungen;
        this.dateiablage = dateiablage;
        this.auftraege = auftraege;
    }

    /**
     * Nach allem aufzurufen, was den Ort ändert: Zuordnung, Beschränkung oder Papierkorb. Nur mit {@code
     * Zugriff.alsDienst}. Gibt es nichts zu verschieben, geschieht nichts.
     */
    public void veranlasse(UUID dokument) {
        jdbc.sql("""
                        select altbestand from dokument d where id = ? and ordner_id is not null
                           and exists (select from datei f where f.dokument_id = d.id and f.ablage_id is not null)
                        """)
                .param(dokument)
                .query(Boolean.class)
                .optional()
                .ifPresent(altbestand -> auftraege.stelleEin(NeuerAuftrag.fuer(NAME)
                        .mitAngaben(Map.of(DOKUMENT, dokument.toString()))
                        .mitVorrang(VORRANG)
                        .fuerAltbestand(altbestand)));
    }

    /**
     * Legt die Datei kurz danach wieder dorthin, wo sie vor dieser Bewegung lag, unter dem alten Namen. Sie
     * bleibt dort, bis das Dokument neu eingeordnet wird. Läuft in einer Transaktion mit {@code
     * Zugriff.alsDienst} und prüft die Rechte selbst.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void nimmZurueck(UUID ich, UUID bewegung) {
        Geplant geplant = bewegungen.nimmZurueck(ich, bewegung);
        auftraege.stelleEin(NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(
                        DOKUMENT,
                        geplant.dokument().toString(),
                        BEWEGUNG,
                        geplant.bewegung().toString())));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.dokumentAblegen");
    }

    /** Die Datei wird dabei zweimal ganz gelesen. */
    @Override
    public Duration hoechstdauer() {
        return Duration.ofHours(3);
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException, InterruptedException {
        String bewegung = auftrag.angaben().get(BEWEGUNG);
        if (bewegung != null) {
            Optional<Bewegung> offen = bewegungen.offeneMit(UUID.fromString(bewegung));
            return offen.isEmpty()
                    ? Abschluss.NICHTS
                    : bewegungen.setzeFort(offen.get()).map(this::abschluss).orElse(Abschluss.NICHTS);
        }
        UUID dokument = UUID.fromString(auftrag.angaben().get(DOKUMENT));
        for (Datei datei : dateien(dokument)) {
            Optional<Bewegung> offen = bewegungen.offeneZu(datei.id());
            Optional<Bewegung> bewegt;
            try {
                bewegt = offen.isPresent() ? bewegungen.setzeFort(offen.get()) : legeAb(dokument, datei);
            } catch (NoSuchFileException e) {
                if (offen.isPresent() || bewegungen.liegtNoch(datei.id(), null, new Ablagepfad(datei.pfad()))) {
                    throw e;
                }
                return () -> veranlasse(dokument); // Ein anderer Auftrag war schneller.
            }
            if (offen.isPresent() || bewegt.isPresent()) {
                // Danach noch einmal nachsehen: Vielleicht gibt es weitere, oder das Ziel ist jetzt ein anderes.
                Abschluss abschluss = bewegt.map(this::abschluss).orElse(Abschluss.NICHTS);
                return () -> {
                    abschluss.speichere();
                    veranlasse(dokument);
                };
            }
        }
        return Abschluss.NICHTS;
    }

    private Abschluss abschluss(Bewegung bewegung) {
        return () -> {
            UUID datei = bewegung.datei();
            jdbc.sql("""
                            update datei set duplikat = false
                             where id = ? and duplikat and exists (
                               select from dateibewegung where id = ? and nimmt_zurueck is null)
                            """).params(datei, bewegung.id()).update();
            bewegungen.schliesseAb(bewegung, datei);
        };
    }

    /** Leer, wenn die Datei schon richtig liegt. */
    private Optional<Bewegung> legeAb(UUID dokument, Datei datei) throws IOException, InterruptedException {
        Angaben angaben = jdbc.sql("""
                        select d.datum, a.name as absender, d.titel
                          from dokument d left join absender a on a.id = d.absender_id where d.id = ?
                        """).param(dokument).query(Angaben.class).single();
        Ablagepfad ordner = schema.verzeichnisFuer(dokument, datei.unterschrieben());
        Ablagepfad jetzt = new Ablagepfad(datei.pfad());
        String jetzigerName = Dateibewegungen.name(jetzt);
        String endung = Namen.endung(jetzigerName);
        String zusatz = datei.fassung() ? zusatz(datei.unterschrieben(), Schreibenart.aus(datei.schreiben())) : "";
        Function<Collection<String>, String> name =
                belegt -> Namen.datei(angaben.datum(), angaben.absender(), angaben.titel(), zusatz, endung, belegt);
        if (ordner.mit(jetzigerName).equals(jetzt) && passt(jetzigerName, name)) {
            return Optional.empty();
        }
        Pruefsumme inhalt = new Pruefsumme(datei.sha256());
        if (!dateiablage.ablage().pruefsumme(jetzt).equals(inhalt)) {
            throw new IOException("Die Datei hat sich geändert, seit sie aufgenommen ist");
        }
        return Optional.of(bewegungen.verschiebe(datei.id(), jetzt, inhalt, ordner, name));
    }

    /** Ob die Datei schon so heißt, mit oder ohne Nummer dahinter. */
    private static boolean passt(String jetzt, Function<Collection<String>, String> name) {
        Matcher nummeriert = NUMMER.matcher(jetzt);
        int nummer = nummeriert.find() ? Integer.parseInt(nummeriert.group(1)) : 1;
        List<String> davor = new ArrayList<>();
        while (davor.size() < nummer) {
            String moeglich = name.apply(davor);
            if (Namen.gleich(moeglich, jetzt)) {
                return true;
            }
            davor.add(moeglich);
        }
        return false;
    }

    /**
     * Was ins Archiv gehört. Ein Duplikat nur, wenn es den Inhalt sonst nirgends mehr gibt. Was jemand
     * zurücklegen ließ, bleibt liegen, bis es eine neuere Zuordnung gibt, das Dokument im Papierkorb war oder die Datei
     * im falschen Bereich liegt.
     */
    private List<Datei> dateien(UUID dokument) {
        return jdbc.sql("""
                        select f.id, f.pfad, encode(f.sha256, 'hex') as sha256, f.fassung_am is not null as fassung,
                               f.unterschrieben, f.schreiben
                          from datei f join dokument d on d.id = f.dokument_id
                         where d.id = ? and d.ordner_id is not null
                           and f.ablage_id is not null and f.vermisst_seit is null and f.versandkarte_id is null
                           and (not f.duplikat or f.id = (
                             select x.id from datei x where x.dokument_id = d.id and x.vermisst_seit is null
                                and x.fassung_am is null
                              order by x.duplikat, x.id limit 1))
                           and (d.geloescht_am is not null or %s or not exists (
                             select from dateibewegung b
                              where b.datei_id = f.id and b.nimmt_zurueck is not null and b.zustand = 'ausgefuehrt'
                                and not exists (
                                  select from dateibewegung n
                                   where n.datei_id = f.id and n.ausgefuehrt_am > b.ausgefuehrt_am)
                                and b.geplant_am > coalesce((
                                  select z.erstellt_am from zuordnung z
                                   where z.dokument_id = d.id and z.zustand <> 'ersetzt'), '-infinity')))
                         order by f.id
                        """.formatted(IM_FALSCHEN_BEREICH))
                .param(dokument)
                .query(Datei.class)
                .list();
    }
}
