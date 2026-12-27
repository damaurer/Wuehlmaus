package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

/** Stellen der App, zu denen eine Antwort führen kann. Steht kleingeschrieben in der Datenbank. */
enum Sprungziel {
    EINGANG(Text.von("sprung.eingang"), "/eingang", null),
    ABHEFTEN(Text.von("sprung.abheften"), "/eingang/abheften", null),
    UEBERBLICK(Text.von("sprung.ueberblick"), "/ueberblick", null),
    FRISTEN(Text.von("sprung.fristen"), "/ueberblick/fristen", null),
    KALENDER(Text.von("sprung.kalender"), "/ueberblick/kalender", null),
    FORMULARE(Text.von("sprung.formulare"), "/ueberblick/formulare", null),
    RECHNUNGEN(Text.von("sprung.rechnungen"), "/ueberblick/rechnungen", null),
    VERTRAEGE(Text.von("sprung.vertraege"), "/ueberblick/vertraege", null),
    KONTOBEWEGUNGEN(Text.von("sprung.kontobewegungen"), "/ueberblick/konten", null),
    REGELMAESSIG(Text.von("sprung.regelmaessig"), "/ueberblick/regelmaessig", null),
    VERGLEICH(Text.von("sprung.vergleich"), "/ueberblick/vergleich", null),
    STEUERMAPPE(Text.von("sprung.steuermappe"), "/ueberblick/steuermappe", null),
    KAEUFE(Text.von("sprung.kaeufe"), "/ueberblick/kaeufe", null),
    NOTFALLMAPPE(Text.von("sprung.notfallmappe"), "/ueberblick/notfallmappe", null),
    UMZUG(Text.von("sprung.umzug"), "/ueberblick/umzug", null),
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
    /** Nur zusammen mit einem {@link Schreibenziel} */
    SCHREIBEN(Text.von("sprung.schreiben"), "/dokumente", null),
    EINSTELLUNGEN(Text.von("sprung.einstellungen"), "/einstellungen", null),
    KONTO(Text.von("sprung.konto"), "/einstellungen", "konto"),
    ANGABEN(Text.von("sprung.angaben"), "/einstellungen/angaben", null),
    UNTERSCHRIFT(Text.von("sprung.unterschrift"), "/einstellungen/unterschrift", null),
    PERSONEN(Text.von("sprung.personen"), "/einstellungen", "personen"),
    GRUPPEN(Text.von("sprung.gruppen"), "/einstellungen", "gruppen"),
    LLM(Text.von("sprung.llm"), "/einstellungen", "llm"),
    LLM_PC(Text.von("sprung.llmPc"), "/einstellungen", "llm-pc"),
    WEBSUCHE(Text.von("sprung.websuche"), "/einstellungen", "websuche"),
    EINRICHTUNG(Text.von("sprung.einrichtung"), "/einstellungen", "einrichtung"),
    SICHERUNG(Text.von("sprung.sicherung"), "/einstellungen", "sicherung"),
    GESCHEITERTE_AUFGABEN(Text.von("sprung.gescheiterteAufgaben"), "/einstellungen/aufgaben", null);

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

    /** Was außer der Stelle noch feststehen muss. Liegt als JSON in der Datenbank. */
    sealed interface Sprungangaben permits Antwortziel, Schreibenziel, Steuerjahr {}

    /** @param auftrag was in der Antwort stehen soll, manchmal leer */
    public record Antwortziel(UUID email, String auftrag) implements Sprungangaben {}

    /** @param dokument Nummer */
    record Schreibenziel(long dokument, Schreibenart art) implements Sprungangaben {}

    record Steuerjahr(int jahr) implements Sprungangaben {}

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

    /**
     * @param angaben als JSON
     * @return {@code null} auch dann, wenn es die Stelle inzwischen nicht mehr gibt
     */
    static @Nullable Sprung aus(@Nullable String gespeichert, @Nullable String angaben, JsonMapper json) {
        for (Sprungziel ziel : values()) {
            if (ziel.gespeichert().equals(gespeichert)) {
                if (angaben == null) {
                    return ziel.sprung;
                }
                Class<? extends Sprungangaben> art = switch (ziel) {
                    case SCHREIBEN -> Schreibenziel.class;
                    case STEUERMAPPE -> Steuerjahr.class;
                    default -> Antwortziel.class;
                };
                return ziel.sprung(json.readValue(angaben, art));
            }
        }
        return null;
    }

    private Sprung sprung(Sprungangaben angaben) {
        return switch (angaben) {
            case Antwortziel antwort -> new Sprung(sprung.text(), sprung.adresse(), sprung.abschnitt(), antwort);
            case Schreibenziel ziel ->
                new Sprung(
                        sprung.text(),
                        sprung.adresse() + "/" + ziel.dokument() + "/schreiben/"
                                + ziel.art().gespeichert(),
                        null,
                        null);
            case Steuerjahr jahr -> new Sprung(sprung.text(), sprung.adresse() + "/" + jahr.jahr(), null, null);
        };
    }
}
