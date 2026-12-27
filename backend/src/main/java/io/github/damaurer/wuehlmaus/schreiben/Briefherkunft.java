package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import org.jspecify.annotations.Nullable;

/**
 * Woher eine Angabe in einem Schreiben kommt.
 *
 * @param art wohin es zum Nachsehen geht
 * @param text derselbe Ort in Worten
 * @param stelle nur bei {@link Art#DOKUMENT} und {@link Art#VERTRAG}
 */
record Briefherkunft(Art art, Text text, @Nullable Briefstelle stelle) {

    enum Art {
        KONTO,
        /** „Meine Angaben“ */
        ANGABEN,
        /** Die Seite „Umzug oder neue Bankverbindung“ */
        UMZUG,
        DOKUMENT,
        /** Aus den Angaben des Vertrags berechnet */
        VERTRAG,
        /** Von der App formuliert oder festgelegt */
        VORLAGE,
        SELBST,
        UNTERSCHRIFT
    }

    /**
     * @param dokument Nummer
     * @param seite beginnt bei 1. 0, wenn es das ganze Dokument betrifft
     * @param anfang Stelle im Text der Seite, bis {@code ende}
     */
    record Briefstelle(long dokument, int seite, int anfang, int ende) {}

    static Briefherkunft aus(Fund fund) {
        return aus(
                fund.dokument(),
                fund.angabe().seite(),
                fund.angabe().anfang(),
                fund.angabe().ende());
    }

    static Briefherkunft aus(Dokument dokument, int seite, int anfang, int ende) {
        return new Briefherkunft(
                Art.DOKUMENT,
                Text.von("schreiben.herkunft.dokument", "titel", dokument.titel(), "seite", seite),
                new Briefstelle(dokument.nummer(), seite, anfang, ende));
    }

    /** Aus den Angaben zum Dokument, nicht von einer Seite. */
    static Briefherkunft aus(Dokument dokument) {
        return new Briefherkunft(
                Art.DOKUMENT,
                Text.von("schreiben.herkunft.zumDokument", "titel", dokument.titel()),
                new Briefstelle(dokument.nummer(), 0, 0, 0));
    }

    static Briefherkunft ausVertrag(Dokument dokument) {
        return new Briefherkunft(
                Art.VERTRAG, Text.von("schreiben.herkunft.vertrag"), new Briefstelle(dokument.nummer(), 0, 0, 0));
    }

    static Briefherkunft von(Art art) {
        return new Briefherkunft(
                art,
                switch (art) {
                    case KONTO -> Text.von("schreiben.herkunft.konto");
                    case ANGABEN -> Text.von("schreiben.herkunft.angaben");
                    case UMZUG -> Text.von("schreiben.herkunft.umzug");
                    case VORLAGE -> Text.von("schreiben.herkunft.vorlage");
                    case SELBST -> Text.von("schreiben.herkunft.selbst");
                    case UNTERSCHRIFT -> Text.von("schreiben.herkunft.unterschrift");
                    case DOKUMENT, VERTRAG -> throw new IllegalArgumentException("Dazu gehört ein Dokument");
                },
                null);
    }

    static Briefherkunft heute() {
        return new Briefherkunft(Art.VORLAGE, Text.von("schreiben.herkunft.heute"), null);
    }
}
