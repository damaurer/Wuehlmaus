package io.github.damaurer.wuehlmaus.kaeufe;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Dinge, zu denen man Beleg und Anleitung aufhebt, und wie sie noch heißen. Alles in Kleinbuchstaben. */
final class Warenwoerter {

    /**
     * Je Zeile dasselbe Ding. Es zählt auch am Ende eines Worts, „Akkubohrschrauber“ ist also ein Bohrschrauber, und der
     * längste Treffer gilt.
     */
    private static final List<String> GRUPPEN = List.of(
            "waschmaschine waschautomat waschvollautomat waschtrockner",
            "trockner wäschetrockner kondenstrockner",
            "spülmaschine geschirrspüler geschirrspülmaschine geschirrspülautomat",
            "kühlschrank gefrierkombination kühlkombination kühlgerät",
            "gefrierschrank gefriertruhe",
            "herd backofen ofen einbauherd",
            "kochfeld",
            "mikrowelle",
            "dunstabzugshaube abzugshaube",
            "kaffeemaschine kaffeevollautomat kaffeeautomat espressomaschine siebträger siebträgermaschine",
            "wasserkocher",
            "toaster",
            "küchenmaschine",
            "mixer stabmixer",
            "fritteuse",
            "staubsauger sauger saugroboter",
            "bügeleisen bügelstation",
            "nähmaschine",
            "föhn fön haartrockner",
            "rasierer rasierapparat",
            "elektrozahnbürste schallzahnbürste",
            "fernseher tv fernsehgerät tv-gerät",
            "laptop notebook macbook ultrabook",
            "computer pc desktop-pc",
            "tablet ipad",
            "handy smartphone mobiltelefon iphone",
            "telefon",
            "monitor bildschirm",
            "drucker multifunktionsgerät",
            "scanner",
            "router",
            "festplatte",
            "spielekonsole spielkonsole playstation xbox",
            "kamera",
            "kopfhörer headset ohrhörer",
            "lautsprecher soundbar",
            "radio",
            "plattenspieler",
            "smartwatch",
            "armbanduhr wanduhr",
            "beamer projektor",
            "fahrrad trekkingrad rennrad kinderrad tourenrad citybike mountainbike",
            "e-bike pedelec elektrofahrrad elektrorad",
            "e-scooter tretroller",
            "motorrad motorroller",
            "auto pkw kleinwagen gebrauchtwagen neuwagen kraftfahrzeug",
            "kinderwagen buggy",
            "kindersitz autositz",
            "rasenmäher mähroboter rasenroboter",
            "laubbläser",
            "hochdruckreiniger",
            "heckenschere",
            "bohrmaschine",
            "akkuschrauber bohrschrauber",
            "säge",
            "schleifer schleifmaschine",
            "grill",
            "schreibtisch",
            "tisch",
            "stuhl",
            "sofa couch",
            "schrank",
            "regal",
            "bett",
            "matratze",
            "kommode",
            "sessel",
            "lampe leuchte",
            "klimagerät klimaanlage",
            "ventilator",
            "heizgerät heizlüfter",
            "luftreiniger",
            "luftentfeuchter",
            "markise",
            "teppich");

    /** So nennt man sie nur im Gespräch. In Belegen heißt „rad“ oder „wagen“ zu oft etwas anderes. */
    private static final Map<String, String> UMGANGSSPRACHLICH =
            Map.of("rad", "fahrrad", "wagen", "auto", "fahrzeug", "auto", "rechner", "computer", "telefon", "handy");

    private static final Map<String, Integer> NUMMERN = nummern();

    private static final Pattern TRENNER = Pattern.compile("[^\\p{L}\\p{N}-]+");
    private static final Pattern BEUGUNG = Pattern.compile("(?:e?n|s|e)$");

    /** „automatisch“ und „praktisch“ sind keine Tische, und „Ibuprofen“ ist kein Ofen. */
    private static final Pattern TAEUSCHT =
            Pattern.compile("(?:[aeiouäkp]|iden|then|[mgl]an)tisch(?:e[nmrs]?)?$|profen$");

    private static final int STAMM_MINDESTENS = 5;

    /** So kurze gelten nur als ganzes Wort oder hinter einem Bindestrich. */
    private static final int KURZ = 3;

    private Warenwoerter() {}

    private static Map<String, Integer> nummern() {
        Map<String, Integer> nummern = new HashMap<>();
        for (int i = 0; i < GRUPPEN.size(); i++) {
            for (String wort : GRUPPEN.get(i).split(" ")) {
                nummern.put(wort, i);
            }
        }
        return Map.copyOf(nummern);
    }

    /** Alle Wörter in Kleinbuchstaben. */
    static Set<String> woerter(String text) {
        Set<String> woerter = new HashSet<>();
        for (String wort : TRENNER.split(text.toLowerCase(Locale.GERMAN))) {
            if (wort.length() > 1) {
                woerter.add(wort);
            }
        }
        return woerter;
    }

    /** Welche Dinge darin vorkommen, als Nummern, die nur untereinander vergleichbar sind. */
    static Set<Integer> dinge(Set<String> woerter) {
        Set<Integer> dinge = new HashSet<>();
        for (String wort : woerter) {
            Integer ding = ding(wort);
            if (ding != null) {
                dinge.add(ding);
            }
        }
        return dinge;
    }

    static @Nullable Integer ding(String wort) {
        if (TAEUSCHT.matcher(wort).find()) {
            return null;
        }
        Integer ding = endetMit(wort);
        for (String endung : List.of("n", "s", "e", "en")) {
            if (ding == null && wort.length() - endung.length() >= STAMM_MINDESTENS && wort.endsWith(endung)) {
                ding = endetMit(wort.substring(0, wort.length() - endung.length()));
            }
        }
        return ding;
    }

    private static @Nullable Integer endetMit(String wort) {
        for (int i = 0; i < wort.length() - 1; i++) {
            Integer ding = NUMMERN.get(wort.substring(i));
            if (ding != null && (wort.length() - i > KURZ || i == 0 || wort.charAt(i - 1) == '-')) {
                return ding;
            }
        }
        return null;
    }

    /**
     * Ob etwas gemeint sein kann, das so heißt.
     *
     * @param gefragt ein Wort der Person
     * @param woerter siehe {@link #woerter}
     * @param dinge siehe {@link #dinge}
     */
    static boolean passt(String gefragt, Set<String> woerter, Set<Integer> dinge) {
        String klein = gefragt.toLowerCase(Locale.GERMAN);
        String wort = UMGANGSSPRACHLICH.getOrDefault(klein, klein);
        Integer ding = ding(wort);
        if (ding != null) {
            return dinge.contains(ding);
        }
        String stamm = stamm(klein);
        return woerter.stream().anyMatch(eines -> eines.startsWith(stamm) || eines.endsWith(stamm));
    }

    private static String stamm(String wort) {
        return wort.length() > STAMM_MINDESTENS ? BEUGUNG.matcher(wort).replaceFirst("") : wort;
    }
}
