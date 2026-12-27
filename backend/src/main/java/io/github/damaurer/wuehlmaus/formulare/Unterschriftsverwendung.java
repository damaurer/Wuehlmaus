package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Jedes Mal, wenn eine Datei oder ein Druckbild mit einer Unterschrift entsteht. Das Ansehen auf der Seite zählt nicht. Den
 * Eintrag sieht nur, wer unterschrieben hat, dafür sorgt der Zeilenschutz.
 */
@Component
public class Unterschriftsverwendung implements Verlaufsart<Unterschriftsverwendung.Verwendungsstand> {

    /** Steht so auch in V63. */
    static final String ART = "unterschrift_verwendet";

    /** Steht als Name in der Datenbank. */
    public enum Zweck {
        GESPEICHERT(Text.von("verlauf.unterschrift.gespeichert")),
        GEDRUCKT(Text.von("verlauf.unterschrift.gedruckt")),
        ABGELEGT(Text.von("verlauf.unterschrift.abgelegt")),
        VERSCHICKT(Text.von("verlauf.unterschrift.verschickt"));

        private final Text text;

        Zweck(Text text) {
            this.text = text;
        }

        Text text() {
            return text;
        }
    }

    public record Verwendungsstand(Zweck zweck) {}

    private final Protokoll protokoll;
    private final TransactionTemplate transaktion;

    Unterschriftsverwendung(Protokoll protokoll, TransactionTemplate transaktion) {
        this.protokoll = protokoll;
        this.transaktion = transaktion;
    }

    public void vermerke(UUID ich, UUID dokument, Zweck zweck) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            vermerkeDabei(ich, dokument, zweck);
            return null;
        }));
    }

    /** In einer Transaktion mit {@code Zugriff.alsDienst}. */
    public void vermerkeDabei(UUID ich, UUID dokument, Zweck zweck) {
        protokoll.schreibe(new Protokoll.Aenderung(ich, ART, dokument, null, null, new Verwendungsstand(zweck), null));
    }

    @Override
    public String art() {
        return ART;
    }

    @Override
    public Class<Verwendungsstand> stand() {
        return Verwendungsstand.class;
    }

    @Override
    public Text text(Eintrag<Verwendungsstand> eintrag) {
        return eintrag.nachher().zweck().text();
    }
}
