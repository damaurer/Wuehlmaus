package io.github.damaurer.wuehlmaus.vertraege;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Notizen;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Stand;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Zuordnung;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertrag;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Was eine Person an einem Vertrag ändern kann. Es gilt für alle, die das Dokument sehen, und jeder von ihnen darf es. */
@Component
class Vertragspflege {

    /** @param vertrag fehlt, wenn das Dokument zu keinem gehört */
    record Zugehoerigkeit(Zuordnung zuordnung, @Nullable Vertrag vertrag) {}

    private final Vertraege vertraege;
    private final Vertragsdokumente vertragsdokumente;
    private final Dokumente dokumente;
    private final Notizen notizen;
    private final TransactionTemplate transaktion;
    private final Clock uhr;

    Vertragspflege(
            Vertraege vertraege,
            Vertragsdokumente vertragsdokumente,
            Dokumente dokumente,
            Notizen notizen,
            TransactionTemplate transaktion,
            Clock uhr) {
        this.vertraege = vertraege;
        this.vertragsdokumente = vertragsdokumente;
        this.dokumente = dokumente;
        this.notizen = notizen;
        this.transaktion = transaktion;
        this.uhr = uhr;
    }

    /**
     * Ein Vertrag, zu dem es kein Dokument gibt. Damit er wie alle anderen jemandem gehört und sich finden lässt, legt
     * die App eine Notiz mit seinem Namen an.
     *
     * @return ihre Nummer
     */
    long legeAn(UUID ich, Handangaben angaben, Besitz besitz) {
        Handangaben geprueft = angaben.geprueft();
        String name = geprueft.name();
        if (name == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("vertrag.fehler.nameFehlt"));
        }
        LocalDate heute = LocalDate.now(uhr);
        return Zugriff.alsDienst(() -> transaktion.execute(status -> {
            long nummer = notizen.legeAn(ich, name, besitz);
            vertragsdokumente.aendere(
                    ich,
                    dokumente.finde(ich, nummer).id(),
                    bisher -> new Stand(Zuordnung.EIGENER, null, geprueft, heute, false));
            return nummer;
        }));
    }

    void setzeAngaben(UUID ich, long nummer, Handangaben angaben) {
        Handangaben geprueft = angaben.geprueft();
        LocalDate heute = LocalDate.now(uhr);
        boolean leer = geprueft.equals(Handangaben.KEINE);
        aendere(
                ich,
                vertrag(ich, nummer).dokument().id(),
                bisher -> geprueft.equals(bisher.angaben())
                        ? bisher
                        : new Stand(
                                bisher.zuordnung(),
                                bisher.mit(),
                                leer ? null : geprueft,
                                leer ? null : heute,
                                bisher.alsFrist()));
    }

    /** Nimmt den Kündigungstag unter die Fristen auf. Verlängert sich der Vertrag, rückt er dort von selbst weiter. */
    void setzeFrist(UUID ich, long nummer, boolean alsFrist) {
        Vertrag vertrag = vertrag(ich, nummer);
        if (alsFrist && !Vertraege.alsFristMoeglich(vertrag.kuendigung())) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("vertrag.fehler.keinTag"));
        }
        aendere(
                ich,
                vertrag.dokument().id(),
                bisher -> new Stand(bisher.zuordnung(), bisher.mit(), bisher.angaben(), bisher.am(), alsFrist));
    }

    Zugehoerigkeit zugehoerigkeit(UUID ich, long nummer) {
        Dokument dokument = dokumente.finde(ich, nummer);
        return new Zugehoerigkeit(
                vertragsdokumente.stand(dokument.id()).zuordnung(),
                vertraege.vertragZu(ich, nummer).orElse(null));
    }

    /** @param vertrag Nummer eines Dokuments, das dazugehört. Nur bei {@link Zuordnung#MIT} */
    void ordneZu(UUID ich, long nummer, Zuordnung zuordnung, @Nullable Long vertrag) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        UUID mit = null;
        if (zuordnung == Zuordnung.MIT) {
            if (vertrag == null) {
                throw new NichtGefunden();
            }
            mit = vertrag(ich, vertrag).dokument().id();
            if (mit.equals(dokument)) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("vertrag.fehler.kreis"));
            }
        }
        UUID ziel = mit;
        aendere(ich, dokument, bisher -> new Stand(zuordnung, ziel, bisher.angaben(), bisher.am(), bisher.alsFrist()));
    }

    private Vertrag vertrag(UUID ich, long nummer) {
        return vertraege.vertragZu(ich, nummer).orElseThrow(NichtGefunden::new);
    }

    private void aendere(UUID ich, UUID dokument, UnaryOperator<Stand> aenderung) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            vertragsdokumente.aendere(ich, dokument, aenderung);
            return null;
        }));
    }
}
