package io.github.damaurer.wuehlmaus.api;

import com.ibm.icu.text.MessageFormat;
import com.ibm.icu.util.ULocale;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.hamcrest.FeatureMatcher;
import org.hamcrest.Matcher;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Der deutsche Satz zu einem {@link Text}, so wie ihn die Oberfläche aus ihrer Sprachdatei bildet. */
public final class Deutsch {

    static final Map<String, String> SPRACHDATEI = JsonMapper.shared()
            .readValue(Path.of("../frontend/src/sprachen/de.json").toFile(), new TypeReference<>() {});

    private Deutsch() {}

    public static String von(Text text) {
        return satz(text.schluessel(), text.werte());
    }

    /** Was die Person liest, wenn die API so ablehnt. */
    public static String ausFehler(String antwort) {
        return von(JsonMapper.shared()
                .treeToValue(JsonMapper.shared().readTree(antwort).get("text"), Text.class));
    }

    /** Für einen Text aus einer Antwort der API. */
    public static Matcher<Object> lautet(Matcher<? super String> satz) {
        return new FeatureMatcher<Object, String>(satz, "auf Deutsch", "auf Deutsch") {
            @Override
            protected String featureValueOf(Object text) {
                return wert(text).toString();
            }
        };
    }

    private static String satz(String schluessel, Map<?, ?> werte) {
        String muster = SPRACHDATEI.get(schluessel);
        if (muster == null) {
            throw new IllegalArgumentException("Fehlt in de.json: " + schluessel);
        }
        Map<String, Object> eingesetzt = new HashMap<>();
        for (Map.Entry<?, ?> eintrag : werte.entrySet()) {
            String name = eintrag.getKey().toString();
            Object wert = wert(eintrag.getValue());
            eingesetzt.put(name, wert);
            if (wert instanceof Number) {
                // Das Frontend setzt Zahlen ohne eigenes Format ohne Tausenderpunkt ein, ICU mit.
                muster = muster.replace("{" + name + "}", wert.toString());
            }
        }
        return new MessageFormat(muster, ULocale.GERMANY).format(eingesetzt);
    }

    private static Object wert(Object wert) {
        return switch (wert) {
            case Text text -> von(text);
            case Map<?, ?> text -> satz((String) text.get("schluessel"), (Map<?, ?>) text.get("werte"));
            case Collection<?> zeilen ->
                zeilen.stream().map(zeile -> wert(zeile).toString()).collect(Collectors.joining("\n"));
            case Number zahl -> zahl;
            default -> wert.toString();
        };
    }
}
