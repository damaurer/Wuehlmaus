package io.github.damaurer.wuehlmaus.auftraege;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Alle bekannten Arten. Sammelt sie erst nach dem Start ein, denn sie dürfen {@link Auftraege} nutzen. */
@Component
class Auftragsarten implements SmartInitializingSingleton {

    private final ObjectProvider<Auftragsart> gefunden;

    private Map<String, Auftragsart> arten = Map.of();
    private Set<String> machenPlatz = Set.of();

    Auftragsarten(ObjectProvider<Auftragsart> gefunden) {
        this.gefunden = gefunden;
    }

    /** Zwei Arten mit demselben Namen lassen den Start scheitern. */
    @Override
    public void afterSingletonsInstantiated() {
        arten = gefunden.stream().collect(Collectors.toUnmodifiableMap(Auftragsart::name, Function.identity()));
        machenPlatz = arten.values().stream()
                .filter(Auftragsart::machtPlatz)
                .map(Auftragsart::name)
                .collect(Collectors.toUnmodifiableSet());
    }

    Auftragsart zu(String name) {
        Auftragsart art = arten.get(name);
        if (art == null) {
            throw new IllegalArgumentException("Unbekannte Auftragsart: " + name);
        }
        return art;
    }

    /** Namen der Arten, die während einer Frage im Chat ruhen. */
    Set<String> machenPlatz() {
        return machenPlatz;
    }

    Iterable<Auftragsart> alle() {
        return arten.values();
    }
}
