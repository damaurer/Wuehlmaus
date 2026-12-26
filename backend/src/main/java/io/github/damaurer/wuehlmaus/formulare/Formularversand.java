package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.NeueFassung;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Verschickte;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.formulare.Formularempfaenger.Empfaengervorschlag;
import io.github.damaurer.wuehlmaus.formulare.Unterschriftsverwendung.Zweck;
import io.github.damaurer.wuehlmaus.versand.Fassungsversand;
import io.github.damaurer.wuehlmaus.versand.Fassungsversand.Anschreiben;
import io.github.damaurer.wuehlmaus.versand.Versandfolge;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Bereitet die E-Mail vor, mit der ein ausgefülltes Formular zurückgeht. Hinaus geht sie erst, wenn die Person sie im Modul
 * {@code versand} bestätigt. Erst danach ist das Formular erledigt.
 */
@Component
class Formularversand implements Versandfolge {

    private static final int TITEL_HOECHSTENS = 150;

    /**
     * @param betreff immer auf Deutsch, wie die Formulare
     * @param text ebenso
     */
    record Versandvorschlag(List<Empfaengervorschlag> empfaenger, String betreff, String text) {}

    private final JdbcClient jdbc;
    private final Dokumente dokumente;
    private final Formulare formulare;
    private final Formularempfaenger empfaenger;
    private final Formularansichten ansichten;
    private final Formularbearbeitung bearbeitung;
    private final Formularerledigung erledigung;
    private final Unterschriftsverwendung verwendung;
    private final Fassungsversand versand;

    Formularversand(
            JdbcClient jdbc,
            Dokumente dokumente,
            Formulare formulare,
            Formularempfaenger empfaenger,
            Formularansichten ansichten,
            Formularbearbeitung bearbeitung,
            Formularerledigung erledigung,
            Unterschriftsverwendung verwendung,
            Fassungsversand versand) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
        this.formulare = formulare;
        this.empfaenger = empfaenger;
        this.ansichten = ansichten;
        this.bearbeitung = bearbeitung;
        this.erledigung = erledigung;
        this.verwendung = verwendung;
        this.versand = versand;
    }

    Versandvorschlag vorschlag(UUID ich, long nummer) {
        Dokument dokument = dokumente.finde(ich, nummer);
        String name = jdbc.sql("select name from person where id = ?")
                .param(ich)
                .query(String.class)
                .single();
        String titel = dokument.titel()
                .substring(
                        0,
                        dokument.titel().offsetByCodePoints(0, Math.min(TITEL_HOECHSTENS, laenge(dokument.titel()))));
        return new Versandvorschlag(
                empfaenger.vorschlaege(ich, dokument),
                "Ausgefülltes Formular: " + titel,
                "Guten Tag,\n\nanbei sende ich Ihnen das ausgefüllte Formular „" + titel + "“.\n\nViele Grüße\n"
                        + name);
    }

    private static int laenge(String text) {
        return text.codePointCount(0, text.length());
    }

    /**
     * Hält das Formular so fest, wie es gerade ausgefüllt ist, und legt eine Karte dazu an.
     *
     * @param trotzdem siehe {@link Formularansichten#zu}
     * @return die Id der Karte
     */
    UUID bereiteVor(UUID ich, long nummer, boolean trotzdem, Anschreiben anschreiben)
            throws IOException, InterruptedException {
        Formular formular = bearbeitung.offenes(ich, nummer);
        // Die mit Unterschrift steht vorn. Gibt es keine, geht die ohne hinaus.
        List<NeueFassung> neue = ansichten.zumAblegen(ich, nummer, trotzdem);
        return versand.lege(ich, formular.dokument(), neue, formular.datei().sha256(), anschreiben);
    }

    @Override
    public void verschickt(UUID ich, Verschickte fassung) {
        String vorlage = fassung.vorlage();
        // Gehört zum Dokument inzwischen eine andere Datei, ist deren Formular noch offen.
        if (vorlage != null
                && formulare
                        .zu(fassung.dokument())
                        .filter(formular -> formular.datei().sha256().equals(vorlage))
                        .isPresent()) {
            erledigung.wechsle(ich, fassung.dokument(), vorlage, true);
        }
        if (fassung.unterschrieben()) {
            verwendung.vermerkeDabei(ich, fassung.dokument(), Zweck.VERSCHICKT);
        }
    }
}
