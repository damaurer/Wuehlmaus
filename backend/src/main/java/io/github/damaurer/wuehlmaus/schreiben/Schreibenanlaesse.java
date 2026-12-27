package io.github.damaurer.wuehlmaus.schreiben;

import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.dokumente.Absendernamen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertrag;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertragseinzelheiten;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Zugehoerig;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Worum es in einem Schreiben geht. Läuft mit {@code Zugriff.alsPerson}. */
@Component
class Schreibenanlaesse {

    /**
     * @param dokument an ihm hängt das Schreiben
     * @param vertrag fehlt, wenn das Dokument zu keinem gehört
     * @param worum Name des Vertrags, was gekauft wurde oder Titel des Dokuments
     * @param dokumente aus denen Nummern und Vorgaben kommen, das wichtigste zuerst
     */
    record Anlass(Dokument dokument, @Nullable Vertrag vertrag, String worum, List<Dokument> dokumente) {}

    private final Dokumente dokumente;
    private final Vertraege vertraege;
    private final Kaeufe kaeufe;

    Schreibenanlaesse(Dokumente dokumente, Vertraege vertraege, Kaeufe kaeufe) {
        this.kaeufe = kaeufe;
        this.dokumente = dokumente;
        this.vertraege = vertraege;
    }

    /** Wirft {@link NichtGefunden}, wenn eine Kündigung zu keinem Vertrag gehörte. */
    Anlass zu(UUID ich, long nummer, Schreibenart art) {
        Dokument dokument = dokumente.finde(ich, nummer);
        Vertragseinzelheiten einzelheiten = vertraege.finde(ich, nummer).orElse(null);
        if (einzelheiten == null) {
            if (art == Schreibenart.KUENDIGUNG) {
                throw new NichtGefunden();
            }
            return new Anlass(dokument, null, worum(ich, dokument, art), mitWeiteren(ich, art, List.of(dokument)));
        }
        Vertrag vertrag = einzelheiten.vertrag();
        Dokument wichtigstes = art == Schreibenart.KUENDIGUNG ? vertrag.dokument() : dokument;
        List<Dokument> alle = new ArrayList<>(List.of(wichtigstes));
        einzelheiten.dokumente().stream()
                .sorted(Comparator.comparing(Zugehoerig::haupt).reversed())
                .map(Zugehoerig::dokument)
                .filter(weiteres -> !weiteres.id().equals(wichtigstes.id()))
                .forEach(alle::add);
        return new Anlass(
                wichtigstes,
                vertrag,
                art == Schreibenart.KUENDIGUNG ? vertrag.name() : worum(ich, dokument, art),
                mitWeiteren(ich, art, alle));
    }

    /** Eine neue Anschrift betrifft alles bei dieser Firma. Deshalb kommen ihre übrigen Verträge dazu. */
    private List<Dokument> mitWeiteren(UUID ich, Schreibenart art, List<Dokument> bisher) {
        String absender = bisher.stream()
                .map(Dokument::absender)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        if (art != Schreibenart.AENDERUNG || absender == null) {
            return bisher;
        }
        String kern = Absendernamen.kern(absender);
        Set<UUID> schon = bisher.stream().map(Dokument::id).collect(toSet());
        List<UUID> weitere = vertraege.laufendeMitQuellen(ich, Vorfilter.von(ich)).stream()
                .filter(stamm -> stamm.vertrag().dokument().absender() != null
                        && kern.equals(
                                Absendernamen.kern(stamm.vertrag().dokument().absender())))
                .flatMap(stamm -> stamm.quellen().stream())
                .filter(id -> !schon.contains(id))
                .toList();
        return weitere.isEmpty()
                ? bisher
                : Stream.concat(
                                bisher.stream(),
                                dokumente.finde(ich, weitere).stream()
                                        .sorted(Comparator.comparingInt(eines -> weitere.indexOf(eines.id()))))
                        .toList();
    }

    /** „Die Waschmaschine“ versteht der Verkäufer besser als „Rechnung vom 16. Februar“. */
    private String worum(UUID ich, Dokument dokument, Schreibenart art) {
        return art == Schreibenart.REKLAMATION
                ? kaeufe.name(ich, dokument.nummer()).orElse(dokument.titel())
                : dokument.titel();
    }

    /** Worin etwas zu diesem Schreiben stehen kann. Auch dann, wenn es den Vertrag nicht mehr gibt. */
    List<Dokument> quellen(UUID ich, Dokument dokument, Schreibenart art) {
        return vertraege.finde(ich, dokument.nummer()).isPresent()
                ? zu(ich, dokument.nummer(), art).dokumente()
                : List.of(dokument);
    }
}
