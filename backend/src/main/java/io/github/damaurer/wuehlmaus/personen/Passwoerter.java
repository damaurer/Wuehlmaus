package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import java.text.Normalizer;
import java.time.InstantSource;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Prüft und verschlüsselt die Passwörter der Personen mit Argon2. */
@Component
class Passwoerter {

    private static final int MINDESTENS = 10;
    private static final int HOECHSTENS = 200;

    private final PasswordEncoder argon2 = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final Anmeldebremse bremse = new Anmeldebremse(InstantSource.system());
    /** Jede Berechnung belegt 16 MB. Viele Anmeldungen auf einmal sollen den Speicher nicht füllen. */
    private final Semaphore plaetze = new Semaphore(4);

    private final String hashOhneKonto = argon2.encode(UUID.randomUUID().toString());

    String verschluessele(@Nullable String passwort) {
        if (passwort == null || passwort.isBlank() || passwort.length() < MINDESTENS) {
            throw ungueltig(Text.von("konto.fehler.passwortZuKurz", "mindestens", MINDESTENS));
        }
        if (passwort.length() > HOECHSTENS) {
            throw ungueltig(Text.von("konto.fehler.passwortZuLang", "hoechstens", HOECHSTENS));
        }
        return rechne(() -> argon2.encode(einheitlich(passwort)));
    }

    /**
     * Rechnet auch ohne Konto, damit die Dauer nicht verrät, ob es den Anmeldenamen gibt.
     *
     * @return ob das Passwort zu der Person gehört
     */
    boolean passt(@Nullable Person person, String anmeldename, @Nullable String passwort) {
        // Der Hash steht für Konto und Passwort: Nach dem Zurücksetzen gilt keine alte Wartezeit mehr.
        String konto = person == null ? anmeldename : person.passwortHash();
        bremse.versuch(konto);
        String hash = person == null ? hashOhneKonto : person.passwortHash();
        boolean zuLang = passwort == null || passwort.length() > HOECHSTENS;
        boolean richtig = rechne(() -> argon2.matches(zuLang ? "" : einheitlich(passwort), hash));
        if (person == null || !richtig) {
            return false;
        }
        bremse.erfolg(konto);
        return true;
    }

    /** Manche Geräte schicken ein ä als a mit zwei Punkten. */
    private static String einheitlich(String passwort) {
        return Normalizer.normalize(passwort, Normalizer.Form.NFC);
    }

    private <T> T rechne(Supplier<T> arbeit) {
        plaetze.acquireUninterruptibly();
        try {
            return arbeit.get();
        } finally {
            plaetze.release();
        }
    }

    private static Abgelehnt ungueltig(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
