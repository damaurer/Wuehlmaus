package io.github.damaurer.wuehlmaus.datenbank;

import java.lang.ScopedValue.CallableOp;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Legt fest, in wessen Namen Datenbankzugriffe laufen.
 *
 * <p>Ohne Angabe gilt die Personenrolle ohne Person, und die sieht keine geschützten Zeilen. Der
 * Rahmen gilt nur im aufrufenden Thread und muss vor Beginn der Transaktion gesetzt sein.
 */
public final class Zugriff {

    enum Rolle {
        PERSON,
        DIENST
    }

    private record Rahmen(Rolle rolle, UUID person) {}

    private static final Rahmen NIEMAND = new Rahmen(Rolle.PERSON, null);
    private static final ScopedValue<Rahmen> RAHMEN = ScopedValue.newInstance();

    private Zugriff() {}

    /** Für Anfragen einer angemeldeten Person. Der Zeilenschutz der Datenbank ist wirksam. */
    public static <T, X extends Throwable> T alsPerson(UUID person, CallableOp<T, X> arbeit) throws X {
        return ausfuehren(new Rahmen(Rolle.PERSON, Objects.requireNonNull(person)), arbeit);
    }

    /** Für Hintergrundarbeit und die Anmeldung. Der Zeilenschutz ist nicht wirksam. */
    public static <T, X extends Throwable> T alsDienst(CallableOp<T, X> arbeit) throws X {
        return ausfuehren(new Rahmen(Rolle.DIENST, null), arbeit);
    }

    static Rolle rolle() {
        return RAHMEN.orElse(NIEMAND).rolle();
    }

    /** Die angemeldete Person oder {@code null}. */
    static UUID person() {
        return RAHMEN.orElse(NIEMAND).person();
    }

    private static <T, X extends Throwable> T ausfuehren(Rahmen rahmen, CallableOp<T, X> arbeit) throws X {
        if (TransactionSynchronizationManager.isActualTransactionActive() && !rahmen.equals(RAHMEN.orElse(NIEMAND))) {
            // Die Verbindung der laufenden Transaktion behielte ihre bisherigen Rechte.
            throw new IllegalStateException("Der Zugriff lässt sich nicht innerhalb einer Transaktion wechseln.");
        }
        return ScopedValue.where(RAHMEN, rahmen).call(arbeit);
    }
}
