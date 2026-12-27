package io.github.damaurer.wuehlmaus.ablage;

import java.util.Set;

/** Oberste Ordner der Ablage, für die besondere Regeln gelten. */
public final class Bereiche {

    /** Was hier liegt, dürfen alle sehen, auch ohne die App. */
    public static final String OFFEN = "Archiv";

    public static final String BESCHRAENKT = "Beschränkt";

    /** Hier legt nur die Wühlmaus Ordner an und räumt sie wieder weg. */
    static final Set<String> GEORDNET = Set.of(OFFEN, BESCHRAENKT);

    /** Hier kann Beschränktes liegen, auch als Rest eines abgebrochenen Hochladens. */
    static final Set<String> NUR_FUER_UNS = Set.of(BESCHRAENKT, "Intern", "Duplikate", Zwischenlager.ORDNER);

    private Bereiche() {}
}
