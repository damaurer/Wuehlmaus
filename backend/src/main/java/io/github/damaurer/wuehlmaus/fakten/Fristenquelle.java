package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Ein Modul, das Kündigungstage selbst ausrechnet. Sie stehen dann mit unter den {@link Fristen}. Jede Bean dieses Typs
 * wird von selbst gefunden.
 */
public interface Fristenquelle {

    /** @param dokument an ihm hängt die Frist, je Dokument höchstens eine */
    record Vertragsfrist(Dokument dokument, LocalDate tag) {}

    /** Nur aus Dokumenten, die die Person sehen darf und die zum Vorfilter gehören. */
    List<Vertragsfrist> kuendigungsfristen(UUID ich, Vorfilter vorfilter);
}
