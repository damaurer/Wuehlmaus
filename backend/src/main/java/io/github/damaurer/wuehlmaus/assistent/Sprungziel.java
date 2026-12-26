package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Stellen der App, zu denen eine Antwort führen kann. Steht kleingeschrieben in der Datenbank. */
enum Sprungziel {
    EINGANG(Text.von("sprung.eingang"), "/eingang", null),
    ABHEFTEN(Text.von("sprung.abheften"), "/eingang/abheften", null),
    UEBERBLICK(Text.von("sprung.ueberblick"), "/ueberblick", null),
    FRISTEN(Text.von("sprung.fristen"), "/ueberblick/fristen", null),
    FORMULARE(Text.von("sprung.formulare"), "/ueberblick/formulare", null),
    RECHNUNGEN(Text.von("sprung.rechnungen"), "/ueberblick/rechnungen", null),
    VERTRAEGE(Text.von("sprung.vertraege"), "/ueberblick/vertraege", null),
    KONTOBEWEGUNGEN(Text.von("sprung.kontobewegungen"), "/ueberblick/konten", null),
    REGELMAESSIG(Text.von("sprung.regelmaessig"), "/ueberblick/regelmaessig", null),
    REGELN(Text.von("sprung.regeln"), "/eingang/regeln", null),
    VERANTWORTLICHE(Text.von("sprung.verantwortliche"), "/eingang/verantwortliche", null),
    VERLAUF(Text.von("sprung.verlauf"), "/dokumente/verlauf", null),
    PAPIERKORB(Text.von("sprung.papierkorb"), "/dokumente/papierkorb", null),
    UMSORTIEREN(Text.von("sprung.umsortieren"), "/dokumente/umsortieren", null),
    EINLESESTAND(Text.von("sprung.einlesestand"), "/dokumente/einlesen", null),
    ABLAGEORTE(Text.von("sprung.ablageorte"), "/ablageorte", null),
    ETIKETTEN(Text.von("sprung.etiketten"), "/ablageorte/etiketten", null),
    QUELLEN(Text.von("sprung.quellen"), "/quellen", null),
    UEBERSPRUNGEN(Text.von("sprung.uebersprungen"), "/quellen/uebersprungen", null),
    POSTAUSGANG(Text.von("sprung.postausgang"), "/versand", null),
    /** Nur zusammen mit einem {@link Antwortziel} */
    ANTWORT(Text.von("sprung.antwort"), "/versand/antwort", null),
    EINSTELLUNGEN(Text.von("sprung.einstellungen"), "/einstellungen", null),
    KONTO(Text.von("sprung.konto"), "/einstellungen", "konto"),
    ANGABEN(Text.von("sprung.angaben"), "/einstellungen/angaben", null),
    UNTERSCHRIFT(Text.von("sprung.unterschrift"), "/einstellungen/unterschrift", null),
    PERSONEN(Text.von("sprung.personen"), "/einstellungen", "personen"),
    GRUPPEN(Text.von("sprung.gruppen"), "/einstellungen", "gruppen"),
    LLM(Text.von("sprung.llm"), "/einstellungen", "llm"),
    EINRICHTUNG(Text.von("sprung.einrichtung"), "/einstellungen", "einrichtung"),
    SICHERUNG(Text.von("sprung.sicherung"), "/einstellungen", "sicherung");

    /**
     * Für die Oberfläche.
     *
     * @param text Beschriftung des Knopfs
     * @param adresse in der App
     * @param abschnitt dort, als {@code id} im HTML. Fehlt für den Anfang der Seite
     * @param antwort nur, wenn es zur Antwort auf eine E-Mail geht
     */
    public record Sprung(
            Text text,
            String adresse,
            @Nullable String abschnitt,
            @Nullable Antwortziel antwort) {}

    /** @param auftrag was in der Antwort stehen soll, manchmal leer */
    public record Antwortziel(UUID email, String auftrag) {}

    private final Sprung sprung;

    Sprungziel(Text text, String adresse, @Nullable String abschnitt) {
        this.sprung = new Sprung(text, adresse, abschnitt, null);
    }

    Sprung sprung() {
        return sprung;
    }

    String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** @return {@code null} auch dann, wenn es die Stelle inzwischen nicht mehr gibt */
    static @Nullable Sprung aus(@Nullable String gespeichert, @Nullable Antwortziel antwort) {
        for (Sprungziel ziel : values()) {
            if (ziel.gespeichert().equals(gespeichert)) {
                return new Sprung(ziel.sprung.text(), ziel.sprung.adresse(), ziel.sprung.abschnitt(), antwort);
            }
        }
        return null;
    }
}
