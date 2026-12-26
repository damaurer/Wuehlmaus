package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.NeueFassung;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.formulare.Unterschriften.Unterschriftslage;
import io.github.damaurer.wuehlmaus.formulare.Unterschriftsverwendung.Zweck;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.versand.Fassungsversand;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Ändert die Felder eines Formulars und stellt es fertig. */
@Component
class Formularbearbeitung {

    private final Dokumente dokumente;
    private final Formulare formulare;
    private final Formulareintraege eintraege;
    private final Formularstellen stellen;
    private final Formularansichten ansichten;
    private final Formularerledigung erledigung;
    private final Fassungen fassungen;
    private final Unterschriften unterschriften;
    private final Unterschriftsverwendung verwendung;
    private final Fassungsversand versand;
    private final TransactionTemplate transaktion;

    Formularbearbeitung(
            Dokumente dokumente,
            Formulare formulare,
            Formulareintraege eintraege,
            Formularstellen stellen,
            Formularansichten ansichten,
            Formularerledigung erledigung,
            Fassungen fassungen,
            Unterschriften unterschriften,
            Unterschriftsverwendung verwendung,
            Fassungsversand versand,
            TransactionTemplate transaktion) {
        this.dokumente = dokumente;
        this.formulare = formulare;
        this.eintraege = eintraege;
        this.stellen = stellen;
        this.ansichten = ansichten;
        this.erledigung = erledigung;
        this.fassungen = fassungen;
        this.unterschriften = unterschriften;
        this.verwendung = verwendung;
        this.versand = versand;
        this.transaktion = transaktion;
    }

    /** @param wert {@code null}, damit wieder der Vorschlag der App gilt */
    void aendere(UUID ich, long nummer, int nr, @Nullable String wert) {
        Formular formular = offenes(ich, nummer);
        if (wert != null
                && !wert.isEmpty()
                && formular.inhalt().felder().stream()
                        .anyMatch(feld -> feld.nr() == nr && feld.art() == Feldart.UNTERSCHRIFT)) {
            pruefeUnterschrift(ich, formular);
        }
        eintraege.setze(ich, formular, nr, wert);
    }

    /** Unterschreiben kann nur, an wen sich das Formular richtet, auch wenn jemand anderes es ausfüllen darf. */
    private void pruefeUnterschrift(UUID ich, Formular formular) {
        if (!OffeneFormulare.betrifft(dokumente, ich, formular.dokument())) {
            throw new Abgelehnt(HttpStatus.FORBIDDEN, Text.von("formular.fehler.nichtDeineUnterschrift"));
        }
        if (unterschriften.stand(ich).lage() != Unterschriftslage.BEREIT) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("formular.fehler.keineUnterschrift"));
        }
    }

    /** Nur bei Formularen, deren Datei keine Felder kennt, und bei der selbst ergänzten Unterschrift. */
    void verschiebe(UUID ich, long nummer, int nr, int seite, List<Integer> lage) {
        stellen.setze(ich, offenes(ich, nummer), nr, seite, lage);
    }

    /** Danach liegt das Feld wieder dort, wo die App es gefunden hat. Selbst ergänzte verschwinden samt Eintrag. */
    void legeZurueck(UUID ich, long nummer, int nr) {
        Formular formular = offenes(ich, nummer);
        if (Formularstellen.istEigenes(nr)) {
            eintraege.setze(ich, formular, nr, null);
        }
        stellen.entferne(ich, formular, nr);
    }

    /**
     * @param unterschrift die hinterlegte Unterschrift statt Text
     * @return die Nummer des neuen Felds
     */
    int ergaenze(UUID ich, long nummer, int seite, List<Integer> lage, boolean unterschrift) {
        Formular formular = offenes(ich, nummer);
        if (unterschrift) {
            pruefeUnterschrift(ich, formular);
        }
        return stellen.ergaenze(ich, formular, seite, lage, unterschrift);
    }

    /**
     * Mit Unterschrift entstehen zwei Fassungen: Die unterschriebene sieht nur die Person selbst, dieselbe ohne
     * Unterschrift sehen alle, die das Original sehen.
     *
     * @param mitFassung ob die ausgefüllte Datei zum Original kommt. Wer das Formular auf anderem Weg erledigt hat, will das
     *     nicht
     * @param trotzdem siehe {@link Formularansichten#zu}
     */
    void stelleFertig(UUID ich, long nummer, boolean mitFassung, boolean trotzdem)
            throws IOException, InterruptedException {
        if (!mitFassung) {
            // Das geht auch, wenn noch eine E-Mail wartet. Auf ihr steht es dann.
            wechsle(ich, unerledigtes(ich, nummer), true);
            return;
        }
        Formular formular = offenes(ich, nummer);
        List<NeueFassung> neue = ansichten.zumAblegen(ich, nummer, trotzdem);
        fassungen.lege(ich, formular.dokument(), neue, () -> {
            if (!erledigung.wechsle(ich, formular.dokument(), formular.datei().sha256(), true)) {
                throw schonErledigt();
            }
            if (neue.stream().anyMatch(NeueFassung::unterschrieben)) {
                verwendung.vermerkeDabei(ich, formular.dokument(), Zweck.ABGELEGT);
            }
        });
    }

    /** Abgelegte Fassungen bleiben. */
    void oeffneWieder(UUID ich, long nummer) {
        wechsle(ich, bereites(ich, nummer), false);
    }

    private void wechsle(UUID ich, Formular formular, boolean erledigt) {
        Zugriff.alsDienst(() -> transaktion.execute(status ->
                erledigung.wechsle(ich, formular.dokument(), formular.datei().sha256(), erledigt)));
    }

    /**
     * Wirft {@link Abgelehnt}, wenn es schon erledigt ist oder die Person es gerade verschicken will. Sonst passte die
     * Fassung nicht mehr dazu.
     */
    Formular offenes(UUID ich, long nummer) {
        Formular formular = unerledigtes(ich, nummer);
        if (versand.offene(ich, formular.dokument(), null).isPresent()) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("formular.fehler.email"));
        }
        return formular;
    }

    private Formular unerledigtes(UUID ich, long nummer) {
        Formular formular = bereites(ich, nummer);
        if (erledigung.zu(formular.dokument(), formular.datei().sha256()).isPresent()) {
            throw schonErledigt();
        }
        return formular;
    }

    private Formular bereites(UUID ich, long nummer) {
        return formulare
                .zu(dokumente.finde(ich, nummer).id())
                .filter(formular -> formular.zugeordnet() && !formular.inhalt().gesperrt())
                .map(formular -> stellen.setzeEin(ich, formular))
                .orElseThrow(NichtGefunden::new);
    }

    private static Abgelehnt schonErledigt() {
        return new Abgelehnt(HttpStatus.CONFLICT, Text.von("formular.fehler.erledigt"));
    }
}
