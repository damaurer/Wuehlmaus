package io.github.damaurer.wuehlmaus.erwartungen;

import java.util.Locale;

/** Wie oft ein Dokument kommt. Steht kleingeschrieben in der Datenbank. */
public enum Rhythmus {
    MONAT(1, 0.25, 4, 14, 3),
    QUARTAL(3, 0.2, 3, 30, 2),
    HALBJAHR(6, 0.12, 3, 45, 1),
    JAHR(12, 0.17, 3, 75, 1);

    private final int monate;
    private final double toleranz;
    private final int mindestens;
    private final int karenz;
    private final int ausfaelle;

    /**
     * @param toleranz so weit darf ein Abstand abweichen, als Anteil des Rhythmus
     * @param mindestens so viele Dokumente braucht es, um ihn zu erkennen
     * @param karenz so viele Tage nach dem erwarteten Tag fehlt es. Mehr als die Toleranz, denn auch ein spätes
     *     Dokument muss erst in die App kommen
     * @param ausfaelle fehlen zuletzt mehr, kommt vermutlich nichts mehr, und die App schlägt es nicht vor
     */
    Rhythmus(int monate, double toleranz, int mindestens, int karenz, int ausfaelle) {
        this.monate = monate;
        this.toleranz = toleranz;
        this.mindestens = mindestens;
        this.karenz = karenz;
        this.ausfaelle = ausfaelle;
    }

    int monate() {
        return monate;
    }

    double toleranz() {
        return toleranz;
    }

    int mindestens() {
        return mindestens;
    }

    int karenz() {
        return karenz;
    }

    int ausfaelle() {
        return ausfaelle;
    }

    String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Rhythmus aus(String gespeichert) {
        return valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }
}
