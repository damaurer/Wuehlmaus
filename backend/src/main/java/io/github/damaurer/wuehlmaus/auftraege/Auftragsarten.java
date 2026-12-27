package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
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
    private Set<String> nurMitLlm = Set.of();

    Auftragsarten(ObjectProvider<Auftragsart> gefunden) {
        this.gefunden = gefunden;
    }

    /** Zwei Arten mit demselben Namen lassen den Start scheitern. */
    @Override
    public void afterSingletonsInstantiated() {
        arten = gefunden.stream().collect(Collectors.toUnmodifiableMap(Auftragsart::name, Function.identity()));
        machenPlatz = namen(Auftragsart::machtPlatz);
        nurMitLlm = namen(art -> art.brauchtLlm() && !art.gehtMitErsatzmodell());
    }

    private Set<String> namen(Predicate<Auftragsart> welche) {
        return arten.values().stream().filter(welche).map(Auftragsart::name).collect(Collectors.toUnmodifiableSet());
    }

    Auftragsart zu(String name) {
        Auftragsart art = arten.get(name);
        if (art == null) {
            throw new IllegalArgumentException("Unbekannte Auftragsart: " + name);
        }
        return art;
    }

    /** Auch für Arten, die es nicht mehr gibt. */
    Text bezeichnung(String name) {
        Auftragsart art = arten.get(name);
        return art == null ? Text.von("auftrag.art.unbekannt") : art.bezeichnung();
    }

    /** Namen der Arten, die während einer Frage im Chat ruhen. */
    Set<String> machenPlatz() {
        return machenPlatz;
    }

    /** Namen der Arten, die auf das eingestellte LLM warten, auch wenn das Ersatzmodell übernimmt. */
    Set<String> nurMitLlm() {
        return nurMitLlm;
    }

    Iterable<Auftragsart> alle() {
        return arten.values();
    }
}
