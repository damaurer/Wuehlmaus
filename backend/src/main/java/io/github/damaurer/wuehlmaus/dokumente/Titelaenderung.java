package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Titelstand;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Ein Dokument bekommt einen neuen Titel. Die Datei behält ihren Namen. */
@Component
public class Titelaenderung implements Aktionsart<Titelaenderung.Angaben> {

    record Angaben(UUID dokument, String alt, String neu) {}

    private final Dokumente dokumente;
    private final Protokoll protokoll;

    Titelaenderung(Dokumente dokumente, Protokoll protokoll) {
        this.protokoll = protokoll;
        this.dokumente = dokumente;
    }

    /** Wirft {@link Abgelehnt}, wenn der Titel nicht geht oder schon so lautet. */
    public Plan<?> plane(Dokument dokument, String titel) {
        String neu = Dokumente.pruefeTitel(titel);
        if (neu.equals(dokument.titel())) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("dokument.fehler.titelGleich"));
        }
        return new Plan<>(
                this,
                new Angaben(dokument.id(), dokument.titel(), neu),
                new Vorschau(
                        Text.von("aktion.titelAendern"),
                        List.of(new Aenderung(Text.von("dokument.titel"), dokument.titel(), neu))),
                Set.of(dokument.id()));
    }

    @Override
    public String name() {
        return "titel_aendern";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        dokumente.benenneUm(ich, angaben.dokument(), angaben.alt(), angaben.neu(), null);
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        UUID eintrag = protokoll.finde(
                angaben.dokument(),
                Verlaufsarten.UMBENANNT,
                new Titelstand(angaben.alt()),
                new Titelstand(angaben.neu()));
        dokumente.benenneUm(ich, angaben.dokument(), angaben.neu(), angaben.alt(), eintrag);
    }
}
