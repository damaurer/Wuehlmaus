package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.Locale;

/** Steht kleingeschrieben in der Datenbank. */
public enum Faktart {
    IBAN,
    STEUER_ID,
    STEUERNUMMER,
    /** Alle anderen Nummern, zum Beispiel Kundennummer oder Aktenzeichen */
    NUMMER,
    BETRAG,
    /** Bis zu diesem Tag ist etwas zu tun */
    FRIST,
    DATUM,
    /** Tag eines Steuerbescheids, gegen den ein Einspruch möglich ist. Findet nur {@link Bescheiddatum} */
    BESCHEIDDATUM,
    /** Was ein Dokument über einen Vertrag sagt, siehe {@link Vertragsangabe}. Findet nur {@link Vertragsmuster} */
    VERTRAG,
    /** Straße und Ort einer Person im Haushalt. Findet nur {@link Personenangaben} */
    ANSCHRIFT,
    /** Findet nur {@link Personenangaben} */
    GEBURTSDATUM,
    SONSTIGES;

    /** Solche Nummern finden feste Muster, nicht das LLM. */
    boolean ausMuster() {
        return this == IBAN || this == STEUER_ID || this == STEUERNUMMER;
    }

    /** Nur Nummern gehören jemandem. Beträge und Tage nicht. */
    boolean istNummer() {
        return ausMuster() || this == NUMMER;
    }

    /** Ob sich nachrechnen lässt, dass sie richtig abgelesen sind. */
    boolean mitPruefziffer() {
        return this == IBAN || this == STEUER_ID;
    }

    /** Wie die Art in der Oberfläche heißt. */
    public Text text() {
        return switch (this) {
            case IBAN -> Text.von("fakt.art.iban");
            case STEUER_ID -> Text.von("fakt.art.steuerId");
            case STEUERNUMMER -> Text.von("fakt.art.steuernummer");
            case NUMMER -> Text.von("fakt.art.nummer");
            case BETRAG -> Text.von("fakt.art.betrag");
            case FRIST -> Text.von("fakt.art.frist");
            case DATUM -> Text.von("fakt.art.datum");
            case BESCHEIDDATUM -> Text.von("fakt.art.bescheiddatum");
            case VERTRAG -> Text.von("fakt.art.vertrag");
            case ANSCHRIFT -> Text.von("fakt.art.anschrift");
            case GEBURTSDATUM -> Text.von("fakt.art.geburtsdatum");
            case SONSTIGES -> Text.von("fakt.art.sonstiges");
        };
    }

    public String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Faktart aus(String gespeichert) {
        return valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }
}
