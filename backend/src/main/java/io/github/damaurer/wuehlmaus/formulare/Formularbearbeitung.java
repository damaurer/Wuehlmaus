package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.texte.Formulardateien.Kopie;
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
    private final TransactionTemplate transaktion;

    Formularbearbeitung(
            Dokumente dokumente,
            Formulare formulare,
            Formulareintraege eintraege,
            Formularstellen stellen,
            Formularansichten ansichten,
            Formularerledigung erledigung,
            Fassungen fassungen,
            TransactionTemplate transaktion) {
        this.dokumente = dokumente;
        this.formulare = formulare;
        this.eintraege = eintraege;
        this.stellen = stellen;
        this.ansichten = ansichten;
        this.erledigung = erledigung;
        this.fassungen = fassungen;
        this.transaktion = transaktion;
    }

    /** @param wert {@code null}, damit wieder der Vorschlag der App gilt */
    void aendere(UUID ich, long nummer, int nr, @Nullable String wert) {
        eintraege.setze(ich, offenes(ich, nummer), nr, wert);
    }

    /** Nur bei Formularen, deren Datei keine Felder kennt. */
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

    /** @return die Nummer des neuen Felds */
    int ergaenze(UUID ich, long nummer, int seite, List<Integer> lage) {
        return stellen.ergaenze(ich, offenes(ich, nummer), seite, lage);
    }

    /**
     * @param mitFassung ob die ausgefüllte Datei zum Original kommt. Wer das Formular auf anderem Weg erledigt hat, will das
     *     nicht
     * @param trotzdem siehe {@link Formularansichten#zu}
     */
    void stelleFertig(UUID ich, long nummer, boolean mitFassung, boolean trotzdem)
            throws IOException, InterruptedException {
        Formular formular = offenes(ich, nummer);
        if (!mitFassung) {
            wechsle(ich, formular, true);
            return;
        }
        Kopie kopie = ansichten.datei(ich, nummer, trotzdem, false);
        fassungen.lege(ich, formular.dokument(), kopie.name(), kopie.mime(), kopie.inhalt(), () -> {
            if (!erledigung.wechsle(ich, formular.dokument(), formular.datei().sha256(), true)) {
                throw schonErledigt();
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

    /** Wirft {@link Abgelehnt}, wenn es schon erledigt ist. Sonst passte die abgelegte Fassung nicht mehr dazu. */
    Formular offenes(UUID ich, long nummer) {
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
