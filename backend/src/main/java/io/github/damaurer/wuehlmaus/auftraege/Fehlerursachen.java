package io.github.damaurer.wuehlmaus.auftraege;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/** Macht aus einer Ausnahme, was sich davon anzeigen lässt. Ihre Meldung gehört nie dazu. */
@Component
class Fehlerursachen {

    /** Ausnahmen können sich im Kreis enthalten. */
    private static final int TIEFE = 8;

    private final ObjectProvider<Fehlerdeutung> deutungen;

    Fehlerursachen(ObjectProvider<Fehlerdeutung> deutungen) {
        this.deutungen = deutungen;
    }

    /** Die innerste erkannte Ausnahme zählt, denn die äußeren verpacken sie nur. */
    Fehlerursache zu(Throwable fehler) {
        return kette(fehler).reversed().stream()
                .flatMap(einer -> deute(einer).stream())
                .findFirst()
                .orElseGet(() -> kette(fehler).stream().anyMatch(IOException.class::isInstance)
                        ? Fehlerursache.LESEN_SCHREIBEN
                        : Fehlerursache.UNBEKANNT);
    }

    /** Die Namen der Klassen, von außen nach innen. Damit lässt sich ein Fehler im Quelltext finden. */
    static String klassen(Throwable fehler) {
        return kette(fehler).stream()
                .map(einer -> einer.getClass().getName().replaceFirst("^.*\\.", ""))
                .distinct()
                .collect(Collectors.joining(", "));
    }

    private Optional<Fehlerursache> deute(Throwable fehler) {
        return deutungen.stream()
                .flatMap(deutung -> deutung.deute(fehler).stream())
                .findFirst()
                .or(() -> Optional.ofNullable(allgemein(fehler)));
    }

    private static Fehlerursache allgemein(Throwable fehler) {
        return switch (fehler) {
            case TimeoutException e -> Fehlerursache.ZU_LANGSAM;
            case InterruptedIOException e -> Fehlerursache.ZU_LANGSAM;
            // Unterbrochen wird sonst nur beim Beenden und für Fragen im Chat, und das gilt nicht als Fehler.
            case InterruptedException e -> Fehlerursache.ZU_LANGSAM;
            case ClosedByInterruptException e -> Fehlerursache.ZU_LANGSAM;
            case OutOfMemoryError e -> Fehlerursache.ZU_WENIG_SPEICHER;
            case AccessDeniedException e -> Fehlerursache.KEIN_RECHT;
            case NoSuchFileException e -> Fehlerursache.DATEI_FEHLT;
            case FileNotFoundException e -> Fehlerursache.DATEI_FEHLT;
            case IOException e when istVoll(e) -> Fehlerursache.KEIN_PLATZ;
            case SQLException e -> Fehlerursache.DATENBANK;
            case DataAccessException e -> Fehlerursache.DATENBANK;
            case TransactionException e -> Fehlerursache.DATENBANK;
            default -> null;
        };
    }

    /** Dafür hat Java keine eigene Ausnahme, die Meldung stammt vom Betriebssystem. */
    private static boolean istVoll(IOException fehler) {
        String meldung = String.valueOf(fehler.getMessage()).toLowerCase(Locale.ROOT);
        return meldung.contains("no space left on device") || meldung.contains("disk quota exceeded");
    }

    private static List<Throwable> kette(Throwable fehler) {
        return Stream.iterate(fehler, einer -> einer != null, Throwable::getCause)
                .limit(TIEFE)
                .toList();
    }
}
