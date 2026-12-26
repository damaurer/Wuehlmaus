package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Hakt eine Rechnung aus dem Chat als bezahlt ab. */
@Component
public class Bezahlung implements Aktionsart<Bezahlung.Angaben> {

    /** @param gelesen siehe {@link Fristen.Merkmal} */
    record Angaben(UUID dokument, List<String> gelesen) {}

    private final Fristen fristen;
    private final Fristerledigung erledigung;
    private final Dokumente dokumente;

    Bezahlung(Fristen fristen, Fristerledigung erledigung, Dokumente dokumente) {
        this.fristen = fristen;
        this.erledigung = erledigung;
        this.dokumente = dokumente;
    }

    /** @param frist eine offene zum Bezahlen, siehe {@link Fristen#zahlungen} */
    public Plan<?> plane(UUID ich, Frist frist) {
        Dokument dokument = frist.dokument();
        List<String> gelesen =
                fristen.zuErledigen(ich, dokument.nummer(), frist.angabe().id()).gelesen();
        return new Plan<>(
                this,
                new Angaben(dokument.id(), gelesen),
                new Vorschau(
                        Text.von("aktion.bezahlt"),
                        List.of(new Vorschau.Aenderung(
                                Text.von("allgemein.wortlaut", "text", dokument.titel()),
                                Text.von(
                                        "aktion.bezahlt.offen",
                                        "was",
                                        frist.was(),
                                        "wert",
                                        frist.angabe().wert()),
                                Text.von("aktion.bezahlt.danach")))),
                Set.of(dokument.id()));
    }

    /**
     * Was an diesem Dokument noch als offen gilt, wenn jemand die nächste Frist bezahlt.
     *
     * @return leer, wenn schon alles bezahlt ist oder das Dokument keinen Tag zum Bezahlen nennt
     */
    public List<String> offen(UUID ich, long nummer) {
        return fristen.zahlungen(ich, nummer).stream()
                .filter(frist -> frist.erledigt() == null)
                .findFirst()
                .map(frist ->
                        fristen.zuErledigen(ich, nummer, frist.angabe().id()).gelesen())
                .orElse(List.of());
    }

    /**
     * Hakt ab oder nimmt das zurück, ohne Eintrag im Verlauf. Den schreibt, wer weiß, warum. Läuft in einer Transaktion
     * mit {@code Zugriff.alsDienst}. Ob die Person das darf, prüft der Aufrufer.
     *
     * @param ich {@code null}, wenn es von selbst geschieht
     * @param gelesen siehe {@link #offen}
     */
    public void vermerke(@Nullable UUID ich, UUID dokument, List<String> gelesen, boolean bezahlt) {
        erledigung.vermerkeBezahlt(ich, dokument, gelesen, bezahlt);
    }

    @Override
    public String name() {
        return "rechnung_bezahlt";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        wechsle(ich, angaben, true);
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        wechsle(ich, angaben, false);
    }

    private void wechsle(UUID ich, Angaben angaben, boolean bezahlt) {
        if (dokumente.finde(ich, List.of(angaben.dokument())).isEmpty()) {
            throw new NichtGefunden();
        }
        if (!erledigung.wechsleBezahlt(ich, angaben.dokument(), angaben.gelesen(), bezahlt)) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("zahlung.fehler.inzwischenGeaendert"));
        }
    }
}
