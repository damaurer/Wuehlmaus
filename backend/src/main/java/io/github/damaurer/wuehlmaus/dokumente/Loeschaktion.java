package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Legt ein Dokument über eine Bestätigungskarte in den {@link Papierkorb}. Endgültig löscht keine Karte. */
@Component
public class Loeschaktion implements Aktionsart<Loeschaktion.Angaben> {

    record Angaben(UUID dokument) {}

    private final Papierkorb papierkorb;

    Loeschaktion(Papierkorb papierkorb) {
        this.papierkorb = papierkorb;
    }

    /** Wirft {@link io.github.damaurer.wuehlmaus.api.Abgelehnt}, wenn die Person es nicht löschen darf. */
    public Plan<?> plane(UUID ich, Dokument dokument) {
        papierkorb.verlangeRecht(ich, dokument);
        return new Plan<>(
                this,
                new Angaben(dokument.id()),
                new Vorschau(
                        Text.von("aktion.dokumentLoeschen"),
                        List.of(new Vorschau.Aenderung(Text.von("dokument.titel"), dokument.titel(), null)),
                        Text.von("aktion.dokumentLoeschen.hinweis")),
                Set.of(dokument.id()));
    }

    @Override
    public String name() {
        return "dokument_loeschen";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        papierkorb.loesche(ich, angaben.dokument());
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        papierkorb.stelleWiederHer(ich, angaben.dokument());
    }
}
