package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Jemand hat ein Schreiben zum Dokument gelegt. Das sehen alle, die das Dokument sehen. */
@Component
class Schreibenablage implements Verlaufsart<Schreibenablage.Ablagestand> {

    static final String ART = "schreiben_abgelegt";

    record Ablagestand(Schreibenart schreiben) {}

    private final Protokoll protokoll;

    Schreibenablage(Protokoll protokoll) {
        this.protokoll = protokoll;
    }

    /** In einer Transaktion mit {@code Zugriff.alsDienst}. */
    void vermerkeDabei(UUID ich, UUID dokument, Schreibenart art) {
        protokoll.schreibe(new Protokoll.Aenderung(ich, ART, dokument, null, null, new Ablagestand(art), null));
    }

    @Override
    public String art() {
        return ART;
    }

    @Override
    public Class<Ablagestand> stand() {
        return Ablagestand.class;
    }

    @Override
    public Text text(Eintrag<Ablagestand> eintrag) {
        return switch (eintrag.nachher().schreiben()) {
            case KUENDIGUNG -> Text.von("verlauf.schreiben.kuendigung");
            case REKLAMATION -> Text.von("verlauf.schreiben.reklamation");
            case AENDERUNG -> Text.von("verlauf.schreiben.aenderung");
        };
    }
}
