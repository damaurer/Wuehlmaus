package io.github.damaurer.wuehlmaus.ablage;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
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
    private final Duration geduld;

    private volatile OrdnerAblage ablage;
    private volatile Text problem;
    private volatile long pruefungSeit;
    private volatile boolean prueftGerade;
    private volatile Thread thread;

    @Autowired
    Dateiablage(JdbcClient jdbc, @Value("${wuehlmaus.ablage}") Path wurzel) {
        this(jdbc, wurzel, Duration.ofSeconds(10));
    }

    Dateiablage(JdbcClient jdbc, Path wurzel, Duration geduld) {
        this.jdbc = jdbc;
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
                ablage = new OrdnerAblage(wurzel, kennung.isPresent() ? kennung.get() : richteEin(kennzeichen));
            }
            if (!erreichbar(ablage) && nochLeer()) {
                // Beim Einrichten wechselt der Ordner noch. Dann beginnt die Ablage im neuen von vorn.
                ablage = new OrdnerAblage(wurzel, richteEin(kennzeichen));
            }
            ablage.pruefeErreichbar();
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
        return Files.isWritable(wurzel) ? null : KEINE_RECHTE;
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
            ablage.pruefeErreichbar();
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
