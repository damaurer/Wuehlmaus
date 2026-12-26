package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.NeueFassung;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Verschickte;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.formulare.Formularempfaenger;
import io.github.damaurer.wuehlmaus.formulare.Formularempfaenger.Empfaengervorschlag;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare;
import io.github.damaurer.wuehlmaus.formulare.Unterschriften;
import io.github.damaurer.wuehlmaus.formulare.Unterschriften.Unterschriftslage;
import io.github.damaurer.wuehlmaus.formulare.Unterschriftsverwendung;
import io.github.damaurer.wuehlmaus.formulare.Unterschriftsverwendung.Zweck;
import io.github.damaurer.wuehlmaus.schreiben.Schreibenansichten.Schreibenansicht;
import io.github.damaurer.wuehlmaus.versand.Fassungsversand;
import io.github.damaurer.wuehlmaus.versand.Fassungsversand.Anschreiben;
import io.github.damaurer.wuehlmaus.versand.Versandfolge;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Ändert ein Schreiben, legt es zum Dokument und bereitet die E-Mail damit vor. Hinaus geht sie erst, wenn die Person sie im
 * Modul {@code versand} bestätigt.
 */
@Component
class Schreibenbearbeitung implements Versandfolge {

    /**
     * @param betreff immer auf Deutsch, wie das Schreiben
     * @param text ebenso
     */
    record Schreibenversand(List<Empfaengervorschlag> empfaenger, String betreff, String text) {}

    private final Dokumente dokumente;
    private final Schreibenansichten ansichten;
    private final Schreibeneintraege eintraege;
    private final Schreibenablage ablage;
    private final Fassungen fassungen;
    private final Formularempfaenger empfaenger;
    private final Unterschriften unterschriften;
    private final Unterschriftsverwendung verwendung;
    private final Fassungsversand versand;

    Schreibenbearbeitung(
            Dokumente dokumente,
            Schreibenansichten ansichten,
            Schreibeneintraege eintraege,
            Schreibenablage ablage,
            Fassungen fassungen,
            Formularempfaenger empfaenger,
            Unterschriften unterschriften,
            Unterschriftsverwendung verwendung,
            Fassungsversand versand) {
        this.dokumente = dokumente;
        this.ansichten = ansichten;
        this.eintraege = eintraege;
        this.ablage = ablage;
        this.fassungen = fassungen;
        this.empfaenger = empfaenger;
        this.unterschriften = unterschriften;
        this.verwendung = verwendung;
        this.versand = versand;
    }

    /** @param wert {@code null}, damit wieder gilt, was die App einsetzt */
    void aendere(UUID ich, long nummer, Schreibenart art, Brieffeld feld, @Nullable String wert) {
        Dokument dokument = offenes(ich, nummer, art);
        if (!Brieffeld.fuer(art).contains(feld)) {
            throw new NichtGefunden();
        }
        if (feld == Brieffeld.UNTERSCHRIFT && wert != null && !wert.isBlank()) {
            pruefeUnterschrift(ich, dokument);
        }
        eintraege.setze(ich, dokument.id(), art, feld, wert);
    }

    private void pruefeUnterschrift(UUID ich, Dokument dokument) {
        if (!OffeneFormulare.betrifft(dokumente, ich, dokument.id())) {
            throw new Abgelehnt(HttpStatus.FORBIDDEN, Text.von("schreiben.fehler.nichtDeineUnterschrift"));
        }
        if (unterschriften.stand(ich).lage() != Unterschriftslage.BEREIT) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("formular.fehler.keineUnterschrift"));
        }
    }

    /** Danach steht wieder überall, was die App einsetzt. */
    void beginneNeu(UUID ich, long nummer, Schreibenart art) {
        eintraege.verwirf(ich, offenes(ich, nummer, art).id(), art);
    }

    /** Wie bei Formularen: Unterschriebenes sieht nur die Person selbst, das ohne Unterschrift alle anderen. */
    void legeAb(UUID ich, long nummer, Schreibenart art) throws IOException, InterruptedException {
        Dokument dokument = offenes(ich, nummer, art);
        List<NeueFassung> neue = ansichten.zumAblegen(ich, nummer, art);
        fassungen.lege(ich, dokument.id(), neue, () -> {
            ablage.vermerkeDabei(ich, dokument.id(), art);
            if (neue.stream().anyMatch(NeueFassung::unterschrieben)) {
                verwendung.vermerkeDabei(ich, dokument.id(), Zweck.ABGELEGT);
            }
        });
    }

    Schreibenversand vorschlag(UUID ich, long nummer, Schreibenart art) {
        Schreibenansicht schreiben = ansichten.zu(ich, nummer, art);
        String betreff = Objects.requireNonNullElse(schreiben.wert(Brieffeld.BETREFF), art.wort());
        return new Schreibenversand(
                empfaenger.vorschlaege(ich, schreiben.dokument(), art),
                betreff,
                "Guten Tag,\n\nanbei erhalten Sie mein Schreiben „" + betreff
                        + "“.\n\nBitte bestätigen Sie mir, dass Sie es bekommen haben.\n\nViele Grüße\n"
                        + Objects.requireNonNullElse(schreiben.wert(Brieffeld.NAME), ""));
    }

    /**
     * Hält das Schreiben fest, wie es gerade ist, und legt eine Karte dazu an.
     *
     * @return die Id der Karte
     */
    UUID bereiteVor(UUID ich, long nummer, Schreibenart art, Anschreiben anschreiben)
            throws IOException, InterruptedException {
        Dokument dokument = offenes(ich, nummer, art);
        // Das mit Unterschrift steht vorn. Gibt es keines, geht das ohne hinaus.
        return versand.lege(ich, dokument.id(), ansichten.zumAblegen(ich, nummer, art), null, anschreiben);
    }

    /** Wirft {@link Abgelehnt}, wenn die Person es gerade verschicken will. Sonst passte die Fassung nicht mehr dazu. */
    private Dokument offenes(UUID ich, long nummer, Schreibenart art) {
        Dokument dokument = ansichten.dokument(ich, nummer, art);
        if (versand.offene(ich, dokument.id(), art).isPresent()) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("schreiben.fehler.email"));
        }
        return dokument;
    }

    /** Das nächste Schreiben beginnt wieder von vorn. Eine verwendete Unterschrift vermerkt das Modul {@code formulare}. */
    @Override
    public void verschickt(UUID ich, Verschickte fassung) {
        if (fassung.schreiben() != null && fassung.entwurf()) {
            eintraege.verwirf(ich, fassung.dokument(), fassung.schreiben());
            ablage.vermerkeDabei(ich, fassung.dokument(), fassung.schreiben());
        }
    }
}
