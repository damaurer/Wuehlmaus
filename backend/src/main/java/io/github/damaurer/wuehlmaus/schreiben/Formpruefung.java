package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Versandfassung;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.schreiben.Formvorgaben.Vorgabe;
import io.github.damaurer.wuehlmaus.versand.Anhangpruefung;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Warnt vor dem Versand, wenn das Dokument mehr als eine E-Mail verlangt. */
@Component
class Formpruefung implements Anhangpruefung {

    private final Schreibenanlaesse anlaesse;
    private final Formvorgaben formvorgaben;

    Formpruefung(Schreibenanlaesse anlaesse, Formvorgaben formvorgaben) {
        this.anlaesse = anlaesse;
        this.formvorgaben = formvorgaben;
    }

    @Override
    public List<Text> warnungen(UUID ich, String empfaenger, Versandfassung fassung) {
        Schreibenart art = fassung.schreiben();
        return art == null
                ? List.of()
                : formvorgaben
                        .zu(art, anlaesse.quellen(ich, fassung.dokument(), art))
                        .filter(form -> form.vorgabe() != Vorgabe.TEXTFORM)
                        .map(form -> Text.von("versand.warnung.form", "titel", form.titel(), "satz", form.satz()))
                        .stream()
                        .toList();
    }
}
