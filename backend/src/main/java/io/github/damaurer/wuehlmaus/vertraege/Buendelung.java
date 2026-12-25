package io.github.damaurer.wuehlmaus.vertraege;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Zuordnung;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Welche Dokumente zum selben Vertrag gehören: die mit derselben Vertragsnummer, sonst die mit derselben Kundennummer
 * beim selben Absender. Was ein Mensch festgelegt hat, geht vor. Im Zweifel bleiben Dokumente getrennt.
 */
final class Buendelung {

    private final List<List<Quelldokument>> vertraege = new ArrayList<>();
    /** Gehören zusammen, aber keines davon zeigt für sich allein, dass es einen Vertrag gibt. */
    private final List<List<Quelldokument>> lose = new ArrayList<>();

    private Buendelung() {}

    /** @return je Vertrag alle Dokumente dazu, mindestens eines */
    static List<List<Quelldokument>> buendle(Collection<Quelldokument> dokumente) {
        Buendelung ergebnis = new Buendelung();
        Map<Zuordnung, List<Quelldokument>> nach = dokumente.stream()
                .collect(groupingBy(dokument -> dokument.hand().zuordnung()));
        nach.getOrDefault(Zuordnung.EIGENER, List.of()).forEach(dokument -> ergebnis.nimm(List.of(dokument)));
        ergebnis.buendleVonSelbst(nach.getOrDefault(Zuordnung.AUTOMATISCH, List.of()));
        ergebnis.verteileLose();
        ergebnis.haengeAn(nach.getOrDefault(Zuordnung.MIT, List.of()));
        return ergebnis.vertraege;
    }

    private void buendleVonSelbst(List<Quelldokument> dokumente) {
        Map<String, List<Quelldokument>> jeNummer = new LinkedHashMap<>();
        Map<String, List<Quelldokument>> jeKunde = new LinkedHashMap<>();
        for (Quelldokument dokument : dokumente) {
            if (dokument.nummer() != null) {
                jeNummer.computeIfAbsent(dokument.nummer(), n -> new ArrayList<>())
                        .add(dokument);
            } else if (dokument.kunde() != null) {
                jeKunde.computeIfAbsent(dokument.kunde(), k -> new ArrayList<>())
                        .add(dokument);
            } else {
                nimm(List.of(dokument));
            }
        }
        jeNummer.values().forEach(this::nimm);
        for (List<Quelldokument> gleiche : jeKunde.values()) {
            List<Quelldokument> eigene = gleiche.stream()
                    .filter(Quelldokument::istVertragsdokument)
                    .filter(Quelldokument::begruendetVertrag)
                    .toList();
            if (eigene.size() > 1) {
                // Mehrere Verträge bei derselben Firma. Zu welchem eine Rechnung gehört, sagt die Kundennummer nicht.
                eigene.forEach(dokument -> nimm(List.of(dokument)));
            } else {
                nimm(gleiche);
            }
        }
    }

    private void nimm(List<Quelldokument> gruppe) {
        (gruppe.stream().anyMatch(Quelldokument::begruendetVertrag) ? vertraege : lose).add(new ArrayList<>(gruppe));
    }

    private void verteileLose() {
        List<List<Quelldokument>> feste = vertraege.stream().map(List::copyOf).collect(toList());
        for (List<Quelldokument> gruppe : lose) {
            einziger(feste, gruppe, Quelldokument::nummer)
                    .or(() -> einziger(feste, gruppe, Quelldokument::kunde))
                    .ifPresent(nr -> vertraege.get(nr).addAll(gruppe));
        }
    }

    /** Stelle in der Liste. Leer auch, wenn es mehrere gibt. */
    private static Optional<Integer> einziger(
            List<List<Quelldokument>> feste,
            List<Quelldokument> gruppe,
            Function<Quelldokument, @Nullable String> kennung) {
        List<String> gesucht =
                gruppe.stream().map(kennung).filter(Objects::nonNull).toList();
        List<Integer> passende = new ArrayList<>();
        for (int i = 0; i < feste.size(); i++) {
            if (feste.get(i).stream().map(kennung).anyMatch(eine -> eine != null && gesucht.contains(eine))) {
                passende.add(i);
            }
        }
        return passende.size() == 1 ? Optional.of(passende.getFirst()) : Optional.empty();
    }

    private void haengeAn(List<Quelldokument> dokumente) {
        List<Quelldokument> offen = new ArrayList<>(dokumente);
        boolean weiter = true;
        while (weiter) {
            // Das genannte Dokument kann selbst erst in dieser Runde dazugekommen sein.
            weiter = offen.removeIf(dokument -> vertragMit(dokument.hand().mit())
                    .map(vertrag -> vertrag.add(dokument))
                    .orElse(false));
        }
        // Das andere Dokument ist weg oder für die Person nicht zu sehen.
        offen.stream().filter(Quelldokument::begruendetVertrag).forEach(dokument -> nimm(List.of(dokument)));
    }

    private Optional<List<Quelldokument>> vertragMit(@Nullable UUID dokument) {
        return vertraege.stream()
                .filter(vertrag -> vertrag.stream().anyMatch(eines -> eines.id().equals(dokument)))
                .findFirst();
    }
}
