package io.github.damaurer.wuehlmaus.ablage;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hört auf die Meldungen des Betriebssystems für einen Ordner und alles darunter. */
final class Ordnerbeobachtung implements Closeable {

    private static final Logger LOG = LoggerFactory.getLogger(Ordnerbeobachtung.class);

    private final Path wurzel;
    private final WatchService meldungen;
    private final Consumer<Ablagepfad> geaendert;
    private final Map<WatchKey, Path> ordner = new HashMap<>();

    private Ordnerbeobachtung(Path wurzel, WatchService meldungen, Consumer<Ablagepfad> geaendert) {
        this.wurzel = wurzel;
        this.meldungen = meldungen;
        this.geaendert = geaendert;
    }

    static Closeable starte(Path wurzel, Consumer<Ablagepfad> geaendert) throws IOException {
        Ordnerbeobachtung beobachtung =
                new Ordnerbeobachtung(wurzel, wurzel.getFileSystem().newWatchService(), geaendert);
        // Schon das Anmelden aller Ordner kann auf einer Netzwerkfreigabe dauern.
        Thread.ofPlatform().daemon().name("ablage-beobachtung").start(beobachtung::laufe);
        return beobachtung;
    }

    @Override
    public void close() throws IOException {
        meldungen.close();
    }

    private void laufe() {
        try {
            meldeAn(wurzel);
            while (true) {
                WatchKey schluessel = meldungen.take();
                Path betroffen = ordner.get(schluessel);
                verarbeite(schluessel, betroffen);
                if (!schluessel.reset()) {
                    ordner.remove(schluessel);
                }
            }
        } catch (ClosedWatchServiceException e) {
            // Die Beobachtung ist beendet.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void verarbeite(WatchKey schluessel, Path betroffen) {
        boolean melden = false;
        for (WatchEvent<?> ereignis : schluessel.pollEvents()) {
            if (ereignis.kind() == StandardWatchEventKinds.OVERFLOW) {
                // Es kam zu viel auf einmal. Auch neue Ordner können darunter sein.
                meldeAn(betroffen);
                melde(wurzel);
                continue;
            }
            Path name = (Path) ereignis.context();
            if (name.toString().startsWith(Ablagepfad.EIGENE)) {
                continue;
            }
            melden = true;
            Path kind = betroffen.resolve(name);
            if (ereignis.kind() == StandardWatchEventKinds.ENTRY_CREATE
                    && Files.isDirectory(kind, LinkOption.NOFOLLOW_LINKS)) {
                // Bis zur Anmeldung kann darin schon etwas entstanden sein.
                meldeAn(kind).forEach(this::melde);
            }
        }
        if (melden) {
            melde(betroffen);
        }
    }

    /** Meldet einen Ordner samt Unterordnern an und nennt sie. Was nicht geht, bleibt unbeobachtet. */
    private Iterable<Path> meldeAn(Path oberster) {
        Deque<Path> offen = new ArrayDeque<>();
        Deque<Path> angemeldet = new ArrayDeque<>();
        Exception fehler = null;
        int gescheitert = 0;
        offen.add(oberster);
        while (!offen.isEmpty()) {
            Path naechster = offen.remove();
            try {
                ordner.put(
                        naechster.register(
                                meldungen,
                                StandardWatchEventKinds.ENTRY_CREATE,
                                StandardWatchEventKinds.ENTRY_MODIFY,
                                StandardWatchEventKinds.ENTRY_DELETE),
                        naechster);
                angemeldet.add(naechster);
                try (DirectoryStream<Path> inhalt = Files.newDirectoryStream(
                        naechster, kind -> Files.isDirectory(kind, LinkOption.NOFOLLOW_LINKS))) {
                    inhalt.forEach(offen::add);
                }
            } catch (IOException | DirectoryIteratorException e) {
                fehler = e;
                gescheitert++;
            }
        }
        if (fehler != null) {
            LOG.warn("Ordner, die sich nicht beobachten lassen: {}. Zuletzt:", gescheitert, fehler);
        }
        return angemeldet;
    }

    private void melde(Path betroffen) {
        try {
            geaendert.accept(pfad(betroffen));
        } catch (RuntimeException e) {
            LOG.error("Eine Änderung in der Ablage ließ sich nicht verarbeiten", e);
        }
    }

    private Ablagepfad pfad(Path betroffen) {
        Ablagepfad pfad = Ablagepfad.WURZEL;
        if (!betroffen.equals(wurzel)) {
            for (Path teil : wurzel.relativize(betroffen)) {
                pfad = pfad.mit(teil.toString());
            }
        }
        return pfad;
    }
}
