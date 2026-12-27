package io.github.damaurer.wuehlmaus.ueberblick;

import io.github.damaurer.wuehlmaus.dokumente.Abheften;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.erwartungen.Erwartungen;
import io.github.damaurer.wuehlmaus.erwartungen.Erwartungen.Zustand;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristenliste;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Kurzstand;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Vergleichsliste;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Die nächsten Fristen und die Bereiche, in denen gerade etwas steht. */
@Component
class Ueberblick {

    /** Die übrigen stehen in der ganzen Liste. */
    static final int FRISTEN = 5;

    enum Bereichsart {
        /** Vorausgefüllte Formulare, die noch jemand prüfen und fertigstellen soll */
        FORMULARE,
        RECHNUNGEN,
        /** Laufende Verträge */
        VERTRAEGE,
        /** Kontoexporte */
        KONTEN,
        /** Regelmäßige Dokumente, auf die die App achtet oder achten könnte */
        REGELMAESSIG,
        /** Abrechnungen neben ihrem Vorgänger und Verträge, die teurer geworden sind */
        VERGLEICH,
        /** Belege und Vorschläge für die Steuererklärung */
        STEUERMAPPE,
        /** Was Belege an Dingen im Haushalt nennen */
        KAEUFE,
        /** Wer vom eigenen Umzug oder der neuen Bankverbindung noch nichts weiß */
        UMZUG,
        ABHEFTEN
    }

    /**
     * @param anzahl genau so viele zeigt der Bereich mit demselben Vorfilter. Einen Umzug sieht nur die Person selbst
     * @param jahr nur bei der Steuermappe
     */
    record Bereich(Bereichsart art, long anzahl, @Nullable Integer jahr) {

        Bereich(Bereichsart art, long anzahl) {
            this(art, anzahl, null);
        }
    }

    /** @param bereiche nur solche, in denen etwas steht, immer in derselben Reihenfolge */
    record Ueberblicksstand(Fristenliste fristen, List<Bereich> bereiche) {}

    private final Fristen fristen;
    private final Vertraege vertraege;
    private final Kontobewegungen kontobewegungen;
    private final Erwartungen erwartungen;
    private final Vergleiche vergleiche;
    private final Steuermappen steuermappen;
    private final Kaeufe kaeufe;
    private final Mitteilungen mitteilungen;
    private final Abheften abheften;
    private final OffeneFormulare formulare;

    Ueberblick(
            Fristen fristen,
            Vertraege vertraege,
            Kontobewegungen kontobewegungen,
            Erwartungen erwartungen,
            Vergleiche vergleiche,
            Steuermappen steuermappen,
            Kaeufe kaeufe,
            Mitteilungen mitteilungen,
            Abheften abheften,
            OffeneFormulare formulare) {
        this.formulare = formulare;
        this.fristen = fristen;
        this.vertraege = vertraege;
        this.kontobewegungen = kontobewegungen;
        this.erwartungen = erwartungen;
        this.vergleiche = vergleiche;
        this.steuermappen = steuermappen;
        this.kaeufe = kaeufe;
        this.mitteilungen = mitteilungen;
        this.abheften = abheften;
    }

    Ueberblicksstand zeige(UUID ich, Vorfilter vorfilter) {
        Kurzstand steuern = steuermappen.kurz(ich, vorfilter);
        Vergleichsliste vergleich = vergleiche.liste(ich, vorfilter);
        List<Frist> alle = fristen.alle(ich, vorfilter);
        return new Ueberblicksstand(
                Fristen.nurArt(alle, null).erste(FRISTEN),
                Stream.of(
                                new Bereich(
                                        Bereichsart.FORMULARE,
                                        formulare.liste(ich, vorfilter).size()),
                                new Bereich(
                                        Bereichsart.RECHNUNGEN,
                                        fristen.liste(ich, vorfilter, Fristart.ZAHLUNG)
                                                .anzahl()),
                                new Bereich(
                                        Bereichsart.VERTRAEGE,
                                        vertraege.laufende(ich, vorfilter).size()),
                                new Bereich(
                                        Bereichsart.KONTEN,
                                        kontobewegungen.exporte(ich, vorfilter).size()),
                                new Bereich(
                                        Bereichsart.REGELMAESSIG,
                                        erwartungen.liste(ich, vorfilter).stream()
                                                .filter(eine -> eine.zustand() != Zustand.AUS)
                                                .count()),
                                new Bereich(
                                        Bereichsart.VERGLEICH,
                                        vergleich.abrechnungen().size()
                                                + vergleich.preise().size()),
                                new Bereich(Bereichsart.STEUERMAPPE, steuern.anzahl(), steuern.jahr()),
                                new Bereich(Bereichsart.KAEUFE, kaeufe.anzahl(ich, vorfilter)),
                                new Bereich(Bereichsart.UMZUG, mitteilungen.offene(ich)),
                                new Bereich(Bereichsart.ABHEFTEN, abheften.anzahl(ich, vorfilter)))
                        .filter(bereich -> bereich.anzahl() > 0)
                        .toList());
    }
}
