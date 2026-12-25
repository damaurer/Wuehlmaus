package io.github.damaurer.wuehlmaus.ablage;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Kennt die eingestellte Ablage und weiß, ob sie erreichbar ist.
 *
 * <p>Nachgesehen wird in einem eigenen Thread, denn eine Netzwerkfreigabe ohne Gegenstelle kann jeden
 * Zugriff minutenlang anhalten. Start, Oberfläche und Suche warten deshalb nie auf die Ablage.
 */
@Component
public class Dateiablage implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(Dateiablage.class);

    private static final Duration PAUSE = Duration.ofSeconds(10);
    private static final Text KEINE_RECHTE = Text.von("ablage.keineRechte");

    private final JdbcClient jdbc;
    private final Path wurzel;
    private final @Nullable Path archiv;
    private final Duration geduld;

    private volatile OrdnerAblage ablage;
    private volatile Text problem;
    private volatile long pruefungSeit;
    private volatile boolean prueftGerade;
    private volatile boolean archivZiehtUm;
    private volatile Thread thread;

    /** @param archiv leer, wenn das offene Archiv keinen eigenen Ordner hat */
    @Autowired
    Dateiablage(
            JdbcClient jdbc,
            @Value("${wuehlmaus.ablage}") Path wurzel,
            @Value("${wuehlmaus.archiv.ordner}") String archiv) {
        this(jdbc, wurzel, archiv.isBlank() ? null : Path.of(archiv), Duration.ofSeconds(10));
    }

    Dateiablage(JdbcClient jdbc, Path wurzel, @Nullable Path archiv, Duration geduld) {
        this.jdbc = jdbc;
        this.archiv = archiv == null ? null : archiv.toAbsolutePath().normalize();
        this.geduld = geduld;
        this.wurzel = wurzel.toAbsolutePath().normalize();
    }

    /** Die eingestellte Ablage. Auch ihre Methoden melden, wenn sie nicht erreichbar ist. */
    public Ablage ablage() throws AblageNichtErreichbar {
        OrdnerAblage aktuell = ablage;
        if (aktuell == null) {
            throw new AblageNichtErreichbar("Die Dateiablage ist noch nicht eingerichtet.");
        }
        return aktuell;
    }

    OrdnerAblage ordner() throws AblageNichtErreichbar {
        return (OrdnerAblage) ablage();
    }

    /** Warum die Ablage nicht zu gebrauchen ist und was dagegen hilft. Antwortet sofort. */
    public Optional<Text> hinweis() {
        if (archivZiehtUm) {
            return Optional.of(Text.von("ablage.archivZiehtUm"));
        }
        if (prueftGerade && System.nanoTime() - pruefungSeit > geduld.toNanos()) {
            return Optional.of(Text.von("ablage.antwortetNicht"));
        }
        return Optional.ofNullable(problem);
    }

    @Override
    public synchronized void start() {
        if (thread == null) {
            thread = Thread.ofPlatform().daemon().name("ablage-pruefung").unstarted(this::laufe);
            thread.start();
        }
    }

    /** Wartet nicht: Hängt der Zugriff auf die Freigabe, lässt er sich auch nicht unterbrechen. */
    @Override
    public synchronized void stop() {
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    @Override
    public boolean isRunning() {
        return thread != null;
    }

    private void laufe() {
        while (thread == Thread.currentThread()) {
            try {
                pruefe();
            } catch (RuntimeException e) {
                // Meist ist die Datenbank kurz weg.
                LOG.error("Die Dateiablage ließ sich nicht prüfen", e);
            }
            try {
                Thread.sleep(PAUSE);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    void pruefe() {
        pruefungSeit = System.nanoTime();
        prueftGerade = true;
        try {
            Text neu = Zugriff.alsDienst(this::sucheProblem);
            if (neu != null && !neu.equals(problem)) {
                LOG.warn("Die Dateiablage ist nicht zu gebrauchen, Näheres steht unter „Einstellungen“");
            } else if (neu == null && problem != null) {
                LOG.info("Die Dateiablage ist wieder erreichbar");
            }
            problem = neu;
        } finally {
            prueftGerade = false;
        }
    }

    private Text sucheProblem() {
        if (!Files.isDirectory(wurzel)) {
            return Text.von("ablage.ordnerFehlt");
        }
        try {
            Optional<String> kennzeichen = OrdnerAblage.liesKennzeichen(wurzel);
            if (ablage == null) {
                Optional<UUID> kennung = gespeicherteKennung();
                ablage = new OrdnerAblage(wurzel, kennung.isPresent() ? kennung.get() : richteEin(kennzeichen), archiv);
            }
            if (!erreichbar(ablage) && nochLeer()) {
                // Beim Einrichten wechselt der Ordner noch. Dann beginnt die Ablage im neuen von vorn.
                ablage = new OrdnerAblage(wurzel, richteEin(kennzeichen), archiv);
            }
            ablage.pruefeObersten();
        } catch (AblageNichtErreichbar e) {
            return Text.von(
                    "ablage.kennzeichenFehlt",
                    "datei",
                    OrdnerAblage.KENNZEICHEN,
                    "inhalt",
                    gespeicherteKennung().orElseThrow().toString());
        } catch (IOException e) {
            return KEINE_RECHTE;
        }
        if (!Files.isWritable(wurzel)) {
            return KEINE_RECHTE;
        }
        ablage.schuetze();
        return archiv == null ? sucheFruehresArchiv() : sucheArchivproblem(archiv);
    }

    /** Früher lag das Archiv in einem eigenen Ordner, jetzt ist keiner mehr eingestellt. */
    private @Nullable Text sucheFruehresArchiv() {
        try {
            if (ablage.archivPasst()) {
                return null;
            }
            List<String> bekannte = bekannteImArchiv();
            if (!bekannte.isEmpty() && fehlenAlle(bekannte)) {
                return Text.von("ablage.archivNichtEingestellt");
            }
            Files.delete(wurzel.resolve(OrdnerAblage.GETRENNT));
            return null;
        } catch (IOException e) {
            return KEINE_RECHTE;
        }
    }

    /** Richtet den eigenen Ordner beim ersten Mal ein und bringt hinein, was bisher in der Ablage lag. */
    private @Nullable Text sucheArchivproblem(Path ordner) {
        if (!Files.isDirectory(ordner)) {
            return Text.von("ablage.archivFehlt");
        }
        try {
            if (!ablage.archivPasst()) {
                UUID kennung = gespeicherteKennung().orElseThrow();
                if (Archivumzug.enthaeltAblage(ordner, kennung)) {
                    return Text.von("ablage.archivEnthaeltAblage");
                }
                boolean eigenes = OrdnerAblage.liesKennzeichen(ordner)
                        .map(OrdnerAblage.archivkennzeichen(kennung)::equals)
                        .orElse(true);
                if (!eigenes && Archivumzug.hatDateien(ordner)) {
                    return Text.von("ablage.archivGehoertAnderer");
                }
                if (!Files.isWritable(ordner)) {
                    return Text.von("ablage.archivKeineRechte");
                }
                List<String> bekannte = bekannteImArchiv();
                if (!bekannte.isEmpty()
                        && fehlenAlle(bekannte)
                        && !Archivumzug.hatDateien(wurzel.resolve(Bereiche.OFFEN))) {
                    return Text.von("ablage.archivLeer");
                }
                try {
                    archivZiehtUm = true;
                    Archivumzug.verlagere(wurzel, ordner, kennung);
                } catch (IOException e) {
                    LOG.warn("Das offene Archiv ließ sich nicht in seinen eigenen Ordner bringen", e);
                    return Text.von("ablage.archivUmzugGescheitert");
                } finally {
                    archivZiehtUm = false;
                }
                OrdnerAblage.trenneArchiv(wurzel, ordner, kennung);
            }
        } catch (IOException e) {
            return Text.von("ablage.archivKeineRechte");
        }
        return Files.isWritable(ordner) ? null : Text.von("ablage.archivKeineRechte");
    }

    /** Eine Stichprobe genügt, um den richtigen Ordner von einem leeren zu unterscheiden. */
    private List<String> bekannteImArchiv() {
        return jdbc.sql("""
                        select pfad from datei
                         where ablage_id is not null and vermisst_seit is null and starts_with(pfad, ?) limit 100
                        """).param(Bereiche.OFFEN + "/").query(String.class).list();
    }

    private boolean fehlenAlle(List<String> pfade) throws IOException {
        for (String pfad : pfade) {
            if (ablage.gibtEs(new Ablagepfad(pfad))) {
                return false;
            }
        }
        return true;
    }

    /** Bringt der Ordner schon ein Kennzeichen mit, etwa nach einer Neuinstallation, gilt es weiter. */
    private UUID richteEin(Optional<String> kennzeichen) throws IOException {
        UUID kennung = kennzeichen.flatMap(Dateiablage::alsKennung).orElse(null);
        if (kennung == null) {
            kennung = UUID.randomUUID();
            OrdnerAblage.schreibeKennzeichen(wurzel, kennung);
        }
        jdbc.sql("""
                        insert into ablage (id, art) values (?, 'ordner')
                        on conflict ((true)) do update set id = excluded.id
                        """).param(kennung).update();
        return kennung;
    }

    private static boolean erreichbar(OrdnerAblage ablage) {
        try {
            ablage.pruefeObersten();
            return true;
        } catch (AblageNichtErreichbar e) {
            return false;
        }
    }

    /** Solange kein Dokument eine Datei in der Ablage hat, geht mit einem anderen Ordner nichts verloren. */
    private boolean nochLeer() {
        return jdbc.sql("select not exists (select from datei where ablage_id is not null)")
                .query(Boolean.class)
                .single();
    }

    private Optional<UUID> gespeicherteKennung() {
        return jdbc.sql("select id from ablage").query(UUID.class).optional();
    }

    private static Optional<UUID> alsKennung(String text) {
        try {
            return Optional.of(UUID.fromString(text));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
