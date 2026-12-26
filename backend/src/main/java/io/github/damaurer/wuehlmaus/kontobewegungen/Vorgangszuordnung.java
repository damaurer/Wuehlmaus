package io.github.damaurer.wuehlmaus.kontobewegungen;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Findet zu jedem Umsatz eines Exports heraus, ob ihn die App schon aus einem anderen Export kennt. Zwei gleiche
 * Umsätze im selben Export sind immer zwei Vorgänge: Wer am selben Tag zweimal dasselbe kauft, hat zweimal gezahlt.
 */
final class Vorgangszuordnung {

    /** @param herkunft gleich bei Exporten, die dieselbe Bank im selben Format geliefert hat */
    record Bekannt(UUID vorgang, String herkunft, Umsatz umsatz) {}

    private record Schluessel(LocalDate tag, BigDecimal betrag, String waehrung) {}

    private Vorgangszuordnung() {}

    /** @return je Umsatz sein Vorgang, in derselben Reihenfolge */
    static List<UUID> ordne(List<Umsatz> umsaetze, String herkunft, List<Bekannt> bekannte, Supplier<UUID> neu) {
        Map<Schluessel, List<Bekannt>> jeSchluessel = new HashMap<>();
        for (Bekannt bekannt : bekannte) {
            jeSchluessel
                    .computeIfAbsent(schluessel(bekannt.umsatz()), s -> new ArrayList<>())
                    .add(bekannt);
        }
        @Nullable UUID[] ergebnis = new UUID[umsaetze.size()];
        Set<UUID> vergeben = new HashSet<>();
        // Erst alle, die genau gleich lauten. Sonst nähme ein anderer Umsatz ihnen den Vorgang weg.
        List<BiPredicate<Umsatz, Bekannt>> durchgaenge = List.of(
                (umsatz, bekannt) -> gleicherText(umsatz, bekannt.umsatz()),
                (umsatz, bekannt) -> !bekannt.herkunft().equals(herkunft)
                        && umsatz.konto().equals(bekannt.umsatz().konto()));
        for (BiPredicate<Umsatz, Bekannt> passt : durchgaenge) {
            for (int i = 0; i < ergebnis.length; i++) {
                if (ergebnis[i] != null) {
                    continue;
                }
                Umsatz umsatz = umsaetze.get(i);
                for (Bekannt bekannt : jeSchluessel.getOrDefault(schluessel(umsatz), List.of())) {
                    if (vertraeglich(umsatz.konto(), bekannt.umsatz().konto())
                            && vertraeglich(umsatz.iban(), bekannt.umsatz().iban())
                            && passt.test(umsatz, bekannt)
                            && vergeben.add(bekannt.vorgang())) {
                        ergebnis[i] = bekannt.vorgang();
                        break;
                    }
                }
            }
        }
        List<UUID> vorgaenge = new ArrayList<>();
        for (UUID vorgang : ergebnis) {
            vorgaenge.add(vorgang == null ? neu.get() : vorgang);
        }
        return vorgaenge;
    }

    private static Schluessel schluessel(Umsatz umsatz) {
        return new Schluessel(umsatz.tag(), umsatz.betrag(), umsatz.waehrung());
    }

    /** Manche Bank nennt kein Konto. Das ist kein Widerspruch. */
    private static boolean vertraeglich(String eines, String anderes) {
        return eines.isEmpty() || anderes.isEmpty() || eines.equals(anderes);
    }

    private static boolean gleicherText(Umsatz eines, Umsatz anderes) {
        return einheitlich(eines.name()).equals(einheitlich(anderes.name()))
                && einheitlich(eines.zweck()).equals(einheitlich(anderes.zweck()));
    }

    /** Je nach Export stehen Leerzeichen anders, denn früher waren die Zeilen kurz. */
    private static String einheitlich(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\d]", "");
    }
}
