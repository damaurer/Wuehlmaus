package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.api.Text;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Der Ordner, in den gesichert wird, meistens eine Freigabe eines anderen Geräts.
 *
 * <p>Darin liegt wie in der Dateiablage eine Datei mit einem Kennzeichen. Fehlt sie, ist vermutlich die Freigabe
 * nicht eingehängt. Ohne diese Prüfung landete die Sicherung dann unbemerkt auf dem eigenen Gerät.
 */
@Component
class Sicherungsziel {

    static final String KENNZEICHEN = ".wuehlmaus-sicherung";
    private static final String KENNZEICHEN_ABLAGE = ".wuehlmaus-ablage";

    enum Zustand {
        /** In der {@code .env} steht keines. */
        KEINES,
        NICHT_DA,
        KEINE_RECHTE,
        ANTWORTET_NICHT,
        /** Zu gebrauchen, aber der Verwalter hat es noch nicht bestätigt. */
        NEU,
        /** Schon bestätigt, aber jetzt liegt dort etwas anderes oder ein leerer Ordner. */
        KENNZEICHEN_FEHLT,
        /** Dort sichert eine andere Installation. */
        FREMD,
        IST_DIE_ABLAGE,
        BEREIT;

        Text text() {
            return switch (this) {
                case KEINES -> Text.von("sicherung.ziel.keines");
                case NICHT_DA -> Text.von("sicherung.ziel.nichtDa");
                case KEINE_RECHTE -> Text.von("sicherung.ziel.keineRechte");
                case ANTWORTET_NICHT -> Text.von("sicherung.ziel.antwortetNicht");
                case NEU -> Text.von("sicherung.ziel.neu");
                case KENNZEICHEN_FEHLT -> Text.von("sicherung.ziel.kennzeichenFehlt");
                case FREMD -> Text.von("sicherung.ziel.fremd");
                case IST_DIE_ABLAGE -> Text.von("sicherung.ziel.istDieAblage");
                case BEREIT -> Text.von("sicherung.ziel.bereit");
            };
        }
    }

    /** @param selberDatentraeger liegt vermutlich auf derselben Festplatte wie die Dokumente */
    record Lage(Zustand zustand, boolean selberDatentraeger) {}

    private final @Nullable Path wurzel;
    private final Path ablage;

    /** Eine Freigabe ohne Gegenstelle hält jeden Zugriff an. Dann wartet höchstens ein Thread darauf. */
    private @Nullable CompletableFuture<?> laufend;

    /** @param ordner leer, wenn keiner eingestellt ist */
    Sicherungsziel(@Value("${wuehlmaus.sicherung.ordner}") String ordner, @Value("${wuehlmaus.ablage}") Path ablage) {
        this.wurzel = ordner.isBlank() ? null : Path.of(ordner).toAbsolutePath().normalize();
        this.ablage = ablage;
    }

    boolean eingestellt() {
        return wurzel != null;
    }

    Path wurzel() {
        if (wurzel == null) {
            throw new IllegalStateException("Es ist kein Ordner für die Sicherung eingestellt.");
        }
        return wurzel;
    }

    /** @param kennung dieser Installation, leer vor der ersten Bestätigung */
    Lage pruefe(Optional<UUID> kennung, Duration geduld) {
        if (wurzel == null) {
            return new Lage(Zustand.KEINES, false);
        }
        return mitGeduld(
                geduld,
                () -> new Lage(zustand(kennung), selberDatentraeger()),
                new Lage(Zustand.ANTWORTET_NICHT, false));
    }

    /** Legt das Kennzeichen an. Danach ist das Ziel {@link Zustand#BEREIT}, wenn die Lage zurückkommt, die das sagt. */
    Lage richteEin(UUID kennung, Duration geduld) {
        return mitGeduld(
                geduld,
                () -> {
                    Zustand vorher = zustand(Optional.of(kennung));
                    if (vorher == Zustand.KENNZEICHEN_FEHLT) {
                        try {
                            schreibeKennzeichen(kennung);
                        } catch (IOException e) {
                            return new Lage(Zustand.KEINE_RECHTE, false);
                        }
                    }
                    return new Lage(zustand(Optional.of(kennung)), selberDatentraeger());
                },
                new Lage(Zustand.ANTWORTET_NICHT, false));
    }

    long freierPlatz() throws IOException {
        return Files.getFileStore(wurzel()).getUsableSpace();
    }

    private Zustand zustand(Optional<UUID> kennung) {
        if (!Files.isDirectory(wurzel)) {
            return Zustand.NICHT_DA;
        }
        if (!Files.isWritable(wurzel)) {
            return Zustand.KEINE_RECHTE;
        }
        if (Files.exists(wurzel.resolve(KENNZEICHEN_ABLAGE))) {
            return Zustand.IST_DIE_ABLAGE;
        }
        String gefunden;
        try {
            gefunden = Files.readString(wurzel.resolve(KENNZEICHEN), StandardCharsets.ISO_8859_1)
                    .strip();
        } catch (NoSuchFileException e) {
            return kennung.isEmpty() ? Zustand.NEU : Zustand.KENNZEICHEN_FEHLT;
        } catch (IOException e) {
            return Files.isDirectory(wurzel) ? Zustand.KEINE_RECHTE : Zustand.NICHT_DA;
        }
        return kennung.map(UUID::toString).equals(Optional.of(gefunden)) ? Zustand.BEREIT : Zustand.FREMD;
    }

    private void schreibeKennzeichen(UUID kennung) throws IOException {
        try (FileChannel kanal = FileChannel.open(
                wurzel.resolve(KENNZEICHEN), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            kanal.write(StandardCharsets.US_ASCII.encode(kennung + "\n"));
            kanal.force(true);
        }
    }

    private boolean selberDatentraeger() {
        try {
            return Files.getAttribute(wurzel, "unix:dev").equals(Files.getAttribute(ablage, "unix:dev"));
        } catch (IOException | UnsupportedOperationException | IllegalArgumentException e) {
            return false; // Lässt sich hier nicht feststellen.
        }
    }

    private synchronized Lage mitGeduld(Duration geduld, Callable<Lage> arbeit, Lage sonst) {
        if (laufend != null && !laufend.isDone()) {
            return sonst;
        }
        CompletableFuture<Lage> ergebnis = new CompletableFuture<>();
        laufend = ergebnis;
        Thread.ofPlatform().daemon().name("sicherung-ziel").start(() -> {
            try {
                ergebnis.complete(arbeit.call());
            } catch (Throwable e) {
                ergebnis.completeExceptionally(e);
            }
        });
        try {
            return ergebnis.get(geduld.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return sonst;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return sonst;
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }
}
