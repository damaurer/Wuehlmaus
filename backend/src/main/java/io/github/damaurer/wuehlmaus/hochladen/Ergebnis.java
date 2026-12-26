package io.github.damaurer.wuehlmaus.hochladen;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.Locale;

/** Was aus einer hochgeladenen Datei wurde. Steht kleingeschrieben in der Datenbank. */
enum Ergebnis {
    NEU,
    /** Denselben Inhalt gab es schon */
    SCHON_DA,
    /** Legen Betriebssysteme von selbst an, will niemand im Archiv */
    HILFSDATEI,
    LEER,
    ZU_GROSS,
    ARCHIV_IM_ARCHIV,
    ARCHIV_GESCHUETZT,
    ARCHIV_UNLESBAR,
    ARCHIV_ZU_GROSS,
    KEIN_PLATZ,
    /** Soll nie im offenen Archiv liegen */
    NOTFALLMAPPE,
    GESTOERT;

    /** Warum kein Dokument daraus wurde. */
    Text grund() {
        return switch (this) {
            case NEU, SCHON_DA, HILFSDATEI -> throw new IllegalStateException("Das ist kein Problem: " + this);
            case LEER -> Text.von("hochladen.problem.leer");
            case ZU_GROSS -> Text.von("hochladen.problem.zuGross");
            case ARCHIV_IM_ARCHIV -> Text.von("hochladen.problem.archivImArchiv");
            case ARCHIV_GESCHUETZT -> Text.von("hochladen.problem.archivGeschuetzt");
            case ARCHIV_UNLESBAR -> Text.von("hochladen.problem.archivUnlesbar");
            case ARCHIV_ZU_GROSS -> Text.von("hochladen.problem.archivZuGross");
            case KEIN_PLATZ -> Text.von("hochladen.problem.keinPlatz");
            case NOTFALLMAPPE -> Text.von("hochladen.problem.notfallmappe");
            case GESTOERT -> Text.von("hochladen.problem.gestoert");
        };
    }

    String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Ergebnis aus(String gespeichert) {
        return valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }
}
