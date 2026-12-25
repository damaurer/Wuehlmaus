package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.dokumente.Abheften.Abheftliste;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokumentliste;
import io.github.damaurer.wuehlmaus.dokumente.Orte.Ort;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Was an einem Ort und in allem darin auf Papier liegt. Dorthin führt sein Etikett. */
@Component
class Ortsinhalte {

    private static final int JE_SEITE = 50;

    /** Für Abfragen mit den Parametern {@code ich}, {@code besitzer} und {@code ort}. */
    private static final String LIEGT_HIER = """
             from dokument d join original o on o.dokument_id = d.id
            where o.zustand = 'bestaetigt' and o.ort_id in (select orte_in(:ort))
              and\s""" + Dokumente.SICHTBAR + " and " + Dokumente.GEHOERT;

    /**
     * @param pfad Namen der Orte, der äußerste zuerst, dieser zuletzt
     * @param liegtHier was laut einem Menschen hier liegt, das neueste zuerst
     * @param fehltNoch was hierher gehört, ohne dass jemand es bestätigt hat
     * @param weitere so viele kämen ohne den Vorfilter dazu, nur sichtbare
     */
    record Ortsinhalt(Ort ort, List<String> pfad, Dokumentliste liegtHier, Abheftliste fehltNoch, long weitere) {}

    private final JdbcClient jdbc;
    private final Orte orte;
    private final Dokumente dokumente;
    private final Abheften abheften;

    Ortsinhalte(JdbcClient jdbc, Orte orte, Dokumente dokumente, Abheften abheften) {
        this.jdbc = jdbc;
        this.orte = orte;
        this.dokumente = dokumente;
        this.abheften = abheften;
    }

    /**
     * @param besitzer nur Dokumente dieser Person samt den gemeinsamen, {@code null} für alle
     * @param seite ab 0, gilt nur für {@code liegtHier}
     * @throws NichtGefunden wenn es den Ort nicht gibt oder nicht mehr gibt
     */
    Ortsinhalt zu(UUID ich, long nummer, @Nullable UUID besitzer, int seite) {
        Ort ort = orte.finde(nummer);
        long anzahl = anzahl(ich, ort.id(), besitzer);
        List<UUID> ids = jdbc.sql("select d.id" + LIEGT_HIER + " order by d.nummer desc limit :hoechstens offset :ab")
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("ort", ort.id())
                .param("hoechstens", JE_SEITE)
                .param("ab", (long) Math.max(seite, 0) * JE_SEITE)
                .query(UUID.class)
                .list();
        List<Dokument> gefunden = dokumente.finde(ich, ids).stream()
                .sorted(Comparator.comparingLong(Dokument::nummer).reversed())
                .toList();
        Abheftliste offen = abheften.liste(ich, Vorfilter.von(besitzer), ort.id());
        long weitere = besitzer == null
                ? 0
                : anzahl(ich, ort.id(), null) - anzahl + abheften.offenAn(ich, ort.id()) - offen.anzahl();
        return new Ortsinhalt(ort, orte.pfad(ort.id()), new Dokumentliste(anzahl, gefunden), offen, weitere);
    }

    private long anzahl(UUID ich, UUID ort, @Nullable UUID besitzer) {
        return jdbc.sql("select count(*)" + LIEGT_HIER)
                .param("ich", ich)
                .param("besitzer", besitzer)
                .param("ort", ort)
                .query(Long.class)
                .single();
    }
}
