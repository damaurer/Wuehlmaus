package io.github.damaurer.wuehlmaus.mitteilungen;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.mitteilungen.Angabenwechsel.Wechsel;
import io.github.damaurer.wuehlmaus.mitteilungen.Empfaengersuche.Kontenstand;
import io.github.damaurer.wuehlmaus.mitteilungen.Empfaengersuche.Liste;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungsstaende.Vermerk;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Angabenstand;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Stammdatum;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Wer von einem Umzug oder einer neuen Bankverbindung erfahren muss. Schreiben geht an jeden einzeln, mit dem Baustein aus
 * dem Modul {@code schreiben}. Für mehrere auf einmal gibt es hier bewusst nichts.
 */
@Component
public class Mitteilungen {

    /** Steht kleingeschrieben in der Datenbank. */
    public enum Mitteilungsstand {
        OFFEN,
        VERSCHICKT,
        /** Der Empfänger hat es bestätigt oder richtig übernommen */
        ERLEDIGT,
        NICHT_NOETIG
    }

    /** Warum jemand in der Liste steht. */
    public enum Grundart {
        VERTRAG,
        BEHOERDE,
        VERSICHERUNG,
        BANK,
        ARBEITGEBER,
        /** Bucht regelmäßig ab oder bekommt regelmäßig Geld */
        ZAHLUNG,
        /** Überweist regelmäßig etwas */
        EINGANG,
        /** Schreibt öfter, sonst ist nichts bekannt */
        KONTAKT
    }

    /**
     * @param titel des Vertrags oder Dokuments. Bei Zahlungen der Name im Kontoauszug, wenn er anders lautet als der des
     *     Empfängers
     * @param dokument Nummer, bei einem Vertrag die, unter der es ihn gibt
     * @param tag der letzten Zahlung oder des neuesten Dokuments
     * @param betrag der letzten Zahlung, ohne Vorzeichen
     * @param vermutlichBeendet nur bei einem Vertrag
     */
    public record Mitteilungsgrund(
            Grundart art,
            @Nullable String titel,
            @Nullable Long dokument,
            @Nullable LocalDate tag,
            @Nullable BigDecimal betrag,
            @Nullable String waehrung,
            boolean vermutlichBeendet) {}

    /**
     * @param schluessel bleibt gleich, solange sich der Name nicht ändert
     * @param sicher sonst ist es nur eine Vermutung
     * @param dokument daran hängt das Schreiben. Fehlt, wenn die App nur Zahlungen kennt
     * @param am seit wann der Stand gilt, fehlt nur, solange niemand etwas vermerkt hat
     */
    public record Mitteilungsempfaenger(
            String schluessel,
            String name,
            List<Mitteilungsgrund> gruende,
            boolean sicher,
            @Nullable Long dokument,
            Mitteilungsstand stand,
            @Nullable LocalDate am) {

        public boolean offen() {
            return stand == Mitteilungsstand.OFFEN;
        }

        Mitteilungsempfaenger mit(Vermerk vermerk) {
            return new Mitteilungsempfaenger(
                    schluessel, name, gruende, sicher, dokument, vermerk.stand(), vermerk.am());
        }
    }

    /** @param eingetragen steht schon in „Meine Angaben“ */
    public record Wechselangabe(Stammdatenart art, String wert, boolean eingetragen) {}

    /**
     * @param wechsel fehlt, solange die Person nichts eingetragen hat. Dann ist alles andere leer
     * @param empfaenger die sicheren zuerst, dann nach Namen
     * @param konten fehlt, wenn es keine Kontoexporte gibt. Dann kennt die App keine Zahlungen
     */
    public record Mitteilungsliste(
            @Nullable Wechsel wechsel,
            List<Wechselangabe> angaben,
            List<Mitteilungsempfaenger> empfaenger,
            @Nullable Kontenstand konten) {}

    private final Angabenwechsel wechsel;
    private final Empfaengersuche suche;
    private final Mitteilungsstaende staende;
    private final Stammdaten stammdaten;

    Mitteilungen(Angabenwechsel wechsel, Empfaengersuche suche, Mitteilungsstaende staende, Stammdaten stammdaten) {
        this.wechsel = wechsel;
        this.suche = suche;
        this.staende = staende;
        this.stammdaten = stammdaten;
    }

    /** Läuft mit {@code Zugriff.alsPerson}, wie alles hier. */
    public Mitteilungsliste zeige(UUID ich) {
        Wechsel neu = wechsel.zu(ich).orElse(null);
        if (neu == null) {
            return new Mitteilungsliste(null, List.of(), List.of(), null);
        }
        Liste liste = suche.finde(ich);
        Map<String, Vermerk> vermerke = staende.zu(ich);
        return new Mitteilungsliste(
                neu,
                angaben(ich, neu),
                liste.gefundene().stream()
                        .map(gefunden -> Stream.concat(
                                        Stream.of(gefunden.empfaenger().schluessel()), gefunden.frueher().stream())
                                .map(vermerke::get)
                                .filter(Objects::nonNull)
                                .findFirst()
                                .map(gefunden.empfaenger()::mit)
                                .orElse(gefunden.empfaenger()))
                        .toList(),
                liste.konten());
    }

    /** Wie viele sicher noch nichts wissen. 0 auch dann, wenn sich gerade nichts ändert. */
    public long offene(UUID ich) {
        return zeige(ich).empfaenger().stream()
                .filter(einer -> einer.offen() && einer.sicher())
                .count();
    }

    private List<Wechselangabe> angaben(UUID ich, Wechsel neu) {
        List<Angabenstand> bekannte = stammdaten.stand(ich);
        List<Wechselangabe> angaben = new ArrayList<>();
        if (neu.anschrift() != null) {
            angaben.add(angabe(Stammdatenart.ANSCHRIFT, neu.anschrift(), neu.gueltigAb(), bekannte));
        }
        if (neu.iban() != null) {
            angaben.add(angabe(Stammdatenart.IBAN, neu.iban(), neu.gueltigAb(), bekannte));
        }
        return angaben;
    }

    private static Wechselangabe angabe(Stammdatenart art, String wert, LocalDate ab, List<Angabenstand> bekannte) {
        boolean eingetragen = bekannte.stream()
                .filter(stand -> stand.art() == art)
                .anyMatch(stand -> Optional.ofNullable(stand.aktuell())
                                .filter(aktuell -> aktuell.wert().equals(wert))
                                .isPresent()
                        || Stream.concat(stand.kuenftige().stream(), stand.fruehere().stream())
                                .anyMatch(eine -> istDiese(eine, wert, ab)));
        return new Wechselangabe(art, wert, eingetragen);
    }

    private static boolean istDiese(Stammdatum eine, String wert, LocalDate ab) {
        return eine.wert().equals(wert) && ab.equals(eine.gueltigAb());
    }

    /** Trägt die neuen Werte ab dem Stichtag in „Meine Angaben“ ein. Bis dahin gelten dort die bisherigen. */
    @Transactional
    void uebernimm(UUID ich) {
        Wechsel neu = wechsel.zu(ich).orElseThrow(NichtGefunden::new);
        for (Wechselangabe angabe : angaben(ich, neu)) {
            if (!angabe.eingetragen()) {
                stammdaten.trageEin(ich, angabe.art(), angabe.wert(), neu.gueltigAb(), null);
            }
        }
    }
}
