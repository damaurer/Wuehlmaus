package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Woran ein Auftrag gescheitert ist, in Worten ohne Inhalte: Die Meldung einer Ausnahme kann Dateinamen, Text aus
 * Dokumenten oder Zugangsdaten enthalten. Steht kleingeschrieben in der Datenbank.
 */
public enum Fehlerursache {
    ABLAGE_FEHLT(Text.von("auftrag.ursache.ablageFehlt")),
    LLM_FEHLT(Text.von("auftrag.ursache.llmFehlt")),
    LLM_FEHLER(Text.von("auftrag.ursache.llmFehler")),
    MODELL_FEHLT(Text.von("auftrag.ursache.modellFehlt")),
    KEIN_PLATZ(Text.von("auftrag.ursache.keinPlatz")),
    KEIN_RECHT(Text.von("auftrag.ursache.keinRecht")),
    DATEI_FEHLT(Text.von("auftrag.ursache.dateiFehlt")),
    ZU_LANGSAM(Text.von("auftrag.ursache.zuLangsam")),
    ZU_WENIG_SPEICHER(Text.von("auftrag.ursache.zuWenigSpeicher")),
    DATENBANK(Text.von("auftrag.ursache.datenbank")),
    LESEN_SCHREIBEN(Text.von("auftrag.ursache.lesenSchreiben")),
    ABGEBROCHEN(Text.von("auftrag.ursache.abgebrochen")),
    UNBEKANNT(Text.von("auftrag.ursache.unbekannt"));

    private final Text text;

    Fehlerursache(Text text) {
        this.text = text;
    }

    Text text() {
        return text;
    }

    String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Auch für Fehler von vor V71, zu denen keine Ursache gespeichert ist. */
    static Fehlerursache aus(@Nullable String gespeichert) {
        for (Fehlerursache ursache : values()) {
            if (ursache.gespeichert().equals(gespeichert)) {
                return ursache;
            }
        }
        return UNBEKANNT;
    }
}
