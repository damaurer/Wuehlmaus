package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.joining;

import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Titelaenderung;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Erkennt, wenn die Person etwas ändern will, und bereitet es vor. Das LLM ist daran nicht beteiligt. Ist
 * nicht eindeutig, was gemeint ist, fragt die App nach.
 */
@Component
class Auftragsannahme {

    static final String VORBEREITET = "Ich habe die Änderung vorbereitet. Sie gilt erst, wenn du sie bestätigst.";

    private static final String BEISPIEL = "zum Beispiel: Benenne Dokument 12 in „Mietvertrag“ um.";
    private static final String WELCHES = "Ich weiß nicht, welches Dokument du meinst. Nenne seinen Titel oder seine"
            + " Nummer, " + BEISPIEL + " Die Nummer steht auf der Seite des Dokuments.";
    private static final String WIE = "Wie soll das Dokument heißen? Schreib " + BEISPIEL;
    private static final int GENANNT_HOECHSTENS = 5;

    /**
     * @param plan fehlt, wenn die App nur nachfragt
     * @param dokumente alle, von denen im Text oder im Plan etwas steht
     */
    record Ergebnis(String text, @Nullable Plan<?> plan, List<Dokument> dokumente) {}

    private final Dokumente dokumente;
    private final Titelaenderung titelaenderung;

    Auftragsannahme(Dokumente dokumente, Titelaenderung titelaenderung) {
        this.dokumente = dokumente;
        this.titelaenderung = titelaenderung;
    }

    /**
     * @param vorige die letzte Antwort im Gespräch, fehlt am Anfang
     * @return {@code null}, wenn die Nachricht kein Auftrag ist
     */
    @Nullable
    Ergebnis nimmAn(UUID ich, String nachricht, @Nullable Nachricht vorige) {
        Umbenennung umbenennung = Umbenennung.aus(nachricht);
        if (umbenennung == null) {
            return null;
        }
        List<Dokument> gemeint = gemeint(ich, umbenennung, vorige);
        if (gemeint.isEmpty()) {
            return new Ergebnis(WELCHES, null, List.of());
        }
        if (gemeint.size() > 1) {
            return mehrere(gemeint);
        }
        if (umbenennung.neu() == null) {
            return new Ergebnis(WIE, null, List.of());
        }
        try {
            return new Ergebnis(VORBEREITET, titelaenderung.plane(gemeint.getFirst(), umbenennung.neu()), gemeint);
        } catch (Abgelehnt e) {
            return new Ergebnis(e.detail(), null, gemeint);
        }
    }

    private List<Dokument> gemeint(UUID ich, Umbenennung umbenennung, @Nullable Nachricht vorige) {
        if (umbenennung.nummer() != null) {
            try {
                return List.of(dokumente.finde(ich, umbenennung.nummer()));
            } catch (NichtGefunden e) {
                return List.of();
            }
        }
        if (umbenennung.bisher() == null) {
            List<Karte> karten = vorige == null ? List.of() : vorige.karten();
            List<Karte> quellen = karten.stream().filter(Karte::quelle).toList();
            return (quellen.isEmpty() ? karten : quellen)
                    .stream().map(Karte::dokument).toList();
        }
        // Eines mehr, damit auffällt, dass es noch weitere gibt.
        List<Dokument> eigene = dokumente.mitTitel(ich, ich, umbenennung.bisher(), GENANNT_HOECHSTENS + 1);
        return eigene.isEmpty() ? dokumente.mitTitel(ich, null, umbenennung.bisher(), GENANNT_HOECHSTENS + 1) : eigene;
    }

    private static Ergebnis mehrere(List<Dokument> gemeint) {
        List<Dokument> genannt = gemeint.subList(0, Math.min(gemeint.size(), GENANNT_HOECHSTENS));
        String liste = genannt.stream().map(Auftragsannahme::zeile).collect(joining("\n"));
        String mehr = gemeint.size() > genannt.size() ? "\nEs gibt noch weitere." : "";
        return new Ergebnis(
                "Dazu passen mehrere Dokumente. Nenne die Nummer, " + BEISPIEL + "\n\n" + liste + mehr, null, genannt);
    }

    private static String zeile(Dokument dokument) {
        return "Dokument " + dokument.nummer() + ": „" + dokument.titel() + "“"
                + (dokument.pfad() == null ? "" : ", Datei " + dokument.pfad());
    }
}
