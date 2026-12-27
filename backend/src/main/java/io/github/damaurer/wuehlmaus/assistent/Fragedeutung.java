package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toMap;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Liest aus einer Frage, in wessen Dokumenten zu suchen ist, um welche Jahre es geht und ob sie an die
 * vorige anknüpft.
 *
 * <p>Das sind feste Regeln und bewusst kein LLM: Von ihnen hängt ab, wessen Dokumente eine Antwort
 * verwendet. Im Zweifel bleibt es bei den eigenen.
 */
final class Fragedeutung {

    record Person(UUID id, String name) {}

    /**
     * Wonach zu suchen ist.
     *
     * @param text die Frage, bei einer Nachfrage ergänzt um das, worauf sie sich bezieht
     * @param bei in den Dokumenten dieser Personen und den gemeinsamen, leer heißt bei allen
     * @param jahre um die es geht, oft keine
     * @param nachfrage knüpft an die vorige an
     */
    record Suchauftrag(String text, Set<UUID> bei, Set<Integer> jahre, boolean nachfrage) {}

    /**
     * Worum es zuletzt im Gespräch ging.
     *
     * @param bei wie in {@link Suchauftrag}
     * @param antwort leer, wenn es keine gab
     */
    record Vorher(String text, Set<UUID> bei, String antwort) {}

    private record Wort(String text, String klein, int anfang, int ende) {}

    /** @param besitz „Annas …“ oder „… von Anna“, nicht nur eine Erwähnung */
    private record Nennung(Set<Integer> woerter, boolean besitz) {}

    private static final Pattern WORT = Pattern.compile("[\\p{L}\\p{N}]+(?:[-'’][\\p{L}\\p{N}]+)*['’]?");

    /** Nicht als Teil einer längeren Nummer. */
    private static final Pattern JAHR = Pattern.compile("(?<![\\p{L}\\p{N}/-])(?:19|20)\\d{2}(?![\\p{L}\\p{N}/-])");

    private static final Pattern JAHR_DAVOR =
            muster("(jahr|jahre) (davor|zuvor|vorher)|vorjahr(es|s)?|(vorigen|vorherigen) jahr(es)?|davor|zuvor");
    private static final Pattern JAHR_DANACH = muster("(jahr|jahre) (danach|darauf|später)|(folge|nächsten )jahr(es)?");
    private static final Pattern VORLETZTES_JAHR = muster("vorletzte[ns]? jahr(es)?");
    private static final Pattern LETZTES_JAHR =
            muster("(letzte[ns]?|vergangene[ns]?|vorige[ns]?) jahr(es)?|vorjahr(es|s)?");
    private static final Pattern DIESES_JAHR = muster("(diese[ns]?|aktuelle[ns]?|laufende[ns]?) jahr(es)?|heuer");

    private static final String LEUTE = "(personen|leuten?|nutzern?|bewohnern?|(familien|haushalts)?mitgliedern?)";

    /** „Von allen“, aber nicht „von allen Rechnungen“. */
    private static final Pattern BEI_ALLEN = muster("(bei|von|für|in|unter) (uns )?allen"
            + "(?=\\W*$|\\W*[,;.:?!]| (anderen|zusammen|die|der|den|das)\\b| " + LEUTE + "\\b)( (anderen|zusammen))?( "
            + LEUTE + ")?|aller? " + LEUTE + "|(bei|von) (den )?anderen(?=\\W*$| " + LEUTE + ")( " + LEUTE
            + ")?|(bei|von) (jedem|jeder person)|überall|(ganzen?|gesamten?) (familie|haushalt)");

    /** Gilt nur, wenn niemand genannt ist: „alle Dokumente von Anna“ sind nicht alle. */
    private static final Pattern ALLE_DOKUMENTE = muster("allen? dokumenten?");

    private static final Set<String> VERWANDT = Set.of(
            "frau",
            "ehefrau",
            "mann",
            "mannes",
            "ehemann",
            "ehemannes",
            "partner",
            "partners",
            "partnerin",
            "freund",
            "freundes",
            "freundin",
            "sohn",
            "sohnes",
            "tochter",
            "kind",
            "kindes",
            "schwester",
            "bruder",
            "bruders",
            "mutter",
            "vater",
            "vaters",
            "oma",
            "opa",
            "opas");

    /** Kleingeschrieben sind das keine Namen. */
    private static final Set<String> AUCH_WOERTER =
            Set.of("april", "august", "ernst", "frank", "juli", "mai", "mark", "rose", "will", "wolf");

    /** „Ich brauche Annas Steuernummer“ fragt nicht nach den eigenen Dokumenten. */
    private static final Set<String> BITTE =
            Set.of("brauche", "bräuchte", "benötige", "suche", "will", "möchte", "hätte", "wüsste", "finde");

    /** Allein sagen sie nicht, wonach gefragt ist. Besteht eine Nachricht nur daraus, ist sie eine Nachfrage. */
    private static final Set<String> FUELLWOERTER =
            Set.of(("und oder aber auch noch mal nochmal denn dann bitte nun jetzt "
                            + "doch nur so nein ja der die das den dem des ein eine einen einer von vom bei für im in am an aus zu "
                            + "zum zur mit um seit bis ab ich du wir mir mich dir uns er sie es ist war sind waren hat habe haben "
                            + "hatte wird sieht sah steht wie was wer wo wann warum wieso welche welcher welches wem wessen hoch "
                            + "viel viele lange oft teuer jahr jahre jahres davor danach zuvor vorher darauf suche such schau zeig "
                            + "zeige gib kannst dokumente dokumenten sonst")
                    .split(" "));

    /** Sie beziehen sich auf etwas, das schon genannt ist. */
    private static final Pattern RUECKBEZUG = muster("davon|dazu|dafür|darin|daraus|damit|dort|derselben?|denselben|"
            + "demselben|dasselbe|dies(e[rsnm]?)?(?! (jahr|monat|woche|tag))");

    private static final Pattern ANSCHLUSS = muster("^\\W*(und|oder|aber)");

    private final UUID ich;
    private final Map<UUID, String> personen;
    private final int diesesJahr;

    Fragedeutung(UUID ich, List<Person> personen, int diesesJahr) {
        this.ich = ich;
        this.personen =
                personen.stream().collect(toMap(Person::id, p -> normal(p.name()), (a, b) -> a, LinkedHashMap::new));
        this.diesesJahr = diesesJahr;
    }

    /**
     * @param vorher fehlt am Anfang eines Gesprächs
     * @param hoechstens so lang darf der Text zum Suchen sein
     */
    Suchauftrag deute(String eingabe, @Nullable Vorher vorher, int hoechstens) {
        String frage = kuerze(normal(eingabe).strip(), hoechstens);
        String klein = frage.toLowerCase(Locale.GERMAN);
        List<Wort> woerter = woerter(frage);
        Map<UUID, Nennung> genannt = genannte(woerter);
        Set<Integer> meine = meine(woerter, genannt);
        Set<UUID> bei = bei(klein, woerter, genannt, !meine.isEmpty());

        // Was ist an der Frage neu, außer Person und Jahr?
        Set<Integer> erklaert = new HashSet<>(meine);
        genannt.values().forEach(nennung -> erklaert.addAll(nennung.woerter()));
        List<Pattern> angaben = List.of(
                JAHR, JAHR_DAVOR, JAHR_DANACH, VORLETZTES_JAHR, LETZTES_JAHR, DIESES_JAHR, BEI_ALLEN, ALLE_DOKUMENTE);
        angaben.forEach(muster -> markiere(muster, klein, woerter, erklaert));
        boolean ohneThema = true;
        for (int i = 0; i < woerter.size(); i++) {
            ohneThema &=
                    erklaert.contains(i) || FUELLWOERTER.contains(woerter.get(i).klein());
        }
        boolean knuepftAn = vorher != null
                && (ohneThema
                        || RUECKBEZUG.matcher(klein).find()
                        || ANSCHLUSS.matcher(klein).find() && bei == null);
        if (!knuepftAn) {
            Set<Integer> jahre = jahre(klein, null);
            String text = ergaenze(frage, jahre, hoechstens);
            return new Suchauftrag(text, bei == null ? Set.of(ich) : bei, jahre, false);
        }

        Set<Integer> jahre = jahre(klein, vorher);
        String thema = vorher.text();
        if (bei != null && !bei.isEmpty()) {
            thema = ohne(thema, true); // Jetzt geht es um jemand anderen.
        }
        Set<Integer> bisher = jahreIn(thema);
        if (jahre.isEmpty()) {
            jahre = bisher;
        } else {
            thema = mitJahren(thema, jahre);
        }
        String neu = ohneThema
                ? genannt.keySet().stream()
                        .filter(id -> bei != null && bei.contains(id))
                        .map(personen::get)
                        .collect(joining(" "))
                : frage;
        String text = neu.isEmpty()
                ? thema
                : kuerze(thema, Math.max(0, hoechstens - neu.length() - 1)).strip() + " " + neu;
        return new Suchauftrag(kuerze(text.strip(), hoechstens), bei == null ? vorher.bei() : bei, jahre, true);
    }

    /** @return leer für alle, {@code null}, wenn die Frage nichts dazu sagt */
    private @Nullable Set<UUID> bei(String klein, List<Wort> woerter, Map<UUID, Nennung> genannt, boolean meine) {
        if (BEI_ALLEN.matcher(klein).find()) {
            return Set.of();
        }
        if (genannt.isEmpty()) {
            return meine ? Set.of(ich) : ALLE_DOKUMENTE.matcher(klein).find() ? Set.of() : null;
        }
        Set<UUID> ergebnis = new HashSet<>(genannt.keySet());
        // „Wann habe ich Anna Geld überwiesen?“ steht eher in den eigenen Dokumenten.
        boolean nurErwaehnt = genannt.values().stream().noneMatch(Nennung::besitz);
        if (meine || nurErwaehnt && fragendeHandelt(woerter)) {
            ergebnis.add(ich);
        }
        return Set.copyOf(ergebnis);
    }

    private static boolean fragendeHandelt(List<Wort> woerter) {
        for (int i = 0; i < woerter.size(); i++) {
            if (Set.of("ich", "wir").contains(woerter.get(i).klein())
                    && !BITTE.contains(klein(woerter, i + 1))
                    && !BITTE.contains(klein(woerter, i - 1))) {
                return true;
            }
        }
        return false;
    }

    /** Wo „mein“ und „unser“ stehen, außer in „meine Frau Anna“. */
    private static Set<Integer> meine(List<Wort> woerter, Map<UUID, Nennung> genannt) {
        Set<Integer> namen = new HashSet<>();
        genannt.values().forEach(nennung -> namen.addAll(nennung.woerter()));
        Set<Integer> ergebnis = new HashSet<>();
        for (int i = 0; i < woerter.size(); i++) {
            boolean verwandt = VERWANDT.contains(klein(woerter, i + 1)) && namen.contains(i + 2);
            if (!verwandt && woerter.get(i).klein().matches("(mein|unser|unsr)(e|er|em|en|es)?|eigenen?")) {
                ergebnis.add(i);
            }
        }
        return ergebnis;
    }

    /** Wer genannt ist, und mit welchen Wörtern. */
    private Map<UUID, Nennung> genannte(List<Wort> woerter) {
        // Wer am Handy alles kleinschreibt, soll trotzdem verstanden werden.
        boolean allesKlein = woerter.stream()
                .skip(1)
                .noneMatch(wort -> Character.isUpperCase(wort.text().codePointAt(0)));
        Map<UUID, Nennung> treffer = new LinkedHashMap<>();
        personen.forEach((id, name) -> {
            List<String> teile = List.of(name.toLowerCase(Locale.GERMAN).split("\\s+"));
            Set<Integer> stellen = new HashSet<>();
            boolean besitz = false;
            for (int i = 0; i < woerter.size(); i++) {
                Wort wort = woerter.get(i);
                if (!Character.isUpperCase(wort.text().codePointAt(0))
                        && (!allesKlein || AUCH_WOERTER.contains(wort.klein()))) {
                    continue;
                }
                for (int teil = 0; teil < teile.size(); teil++) {
                    // Den Nachnamen teilen sich viele, auch Firmen. Er zählt nur nach dem Vornamen oder „Frau“.
                    boolean nachname = teil > 0 && teil == teile.size() - 1;
                    if (nachname
                            && !stellen.contains(i - 1)
                            && !Set.of("frau", "herr", "herrn").contains(klein(woerter, i - 1))) {
                        continue;
                    }
                    String gemeint = teile.get(teil);
                    if (istName(wort.klein(), gemeint)) {
                        stellen.add(i);
                        besitz |= !wort.klein().equals(gemeint)
                                || gemeint.matches(".*[sxzß]")
                                        && i + 1 < woerter.size()
                                        && (allesKlein
                                                || Character.isUpperCase(woerter.get(i + 1)
                                                        .text()
                                                        .codePointAt(0)))
                                || Set.of("von", "bei").contains(klein(woerter, i - 1))
                                || VERWANDT.contains(klein(woerter, i - 1));
                    }
                }
            }
            if (!stellen.isEmpty()) {
                treffer.put(id, new Nennung(Set.copyOf(stellen), besitz));
            }
        });
        // „Anna Beispiel“ meint nicht auch Anna Muster, obwohl deren Vorname dasteht.
        Map<UUID, Nennung> ergebnis = new LinkedHashMap<>();
        treffer.forEach((id, nennung) -> {
            boolean genauer = treffer.values().stream()
                    .anyMatch(andere ->
                            andere.woerter().size() > nennung.woerter().size()
                                    && andere.woerter().containsAll(nennung.woerter()));
            if (!genauer) {
                ergebnis.put(id, nennung);
            }
        });
        return ergebnis;
    }

    /** Auch im Genitiv: „Annas“, „Anna's“, „Jonas'“. */
    private static boolean istName(String wort, String name) {
        return wort.equals(name) || wort.equals(name + "s") || wort.matches(Pattern.quote(name) + "['’]s?");
    }

    /** @param vorher fehlt, wenn die Frage für sich steht. Dann zählt „Vorjahr“ ab heute */
    private Set<Integer> jahre(String klein, @Nullable Vorher vorher) {
        Set<Integer> ergebnis = jahreIn(klein);
        if (!ergebnis.isEmpty()) {
            return ergebnis;
        }
        if (vorher != null) {
            boolean davor = JAHR_DAVOR.matcher(klein).find();
            if (davor || JAHR_DANACH.matcher(klein).find()) {
                TreeSet<Integer> bisher = new TreeSet<>(jahreIn(vorher.text()));
                if (bisher.isEmpty()) {
                    bisher.addAll(jahreIn(vorher.antwort()));
                    if (bisher.size() > 1) {
                        return Set.of(); // Welches davon gemeint ist, bleibt offen.
                    }
                }
                return bisher.isEmpty() ? Set.of() : Set.of(davor ? bisher.first() - 1 : bisher.last() + 1);
            }
        }
        if (VORLETZTES_JAHR.matcher(klein).find()) {
            return Set.of(diesesJahr - 2);
        }
        if (LETZTES_JAHR.matcher(klein).find()) {
            return Set.of(diesesJahr - 1);
        }
        return DIESES_JAHR.matcher(klein).find() ? Set.of(diesesJahr) : Set.of();
    }

    private static Set<Integer> jahreIn(String text) {
        Set<Integer> ergebnis = new TreeSet<>();
        JAHR.matcher(text).results().forEach(jahr -> ergebnis.add(Integer.valueOf(jahr.group())));
        return ergebnis;
    }

    /** Setzt die neuen Jahre dorthin, wo das bisherige stand, sonst ans Ende. */
    private static String mitJahren(String thema, Set<Integer> jahre) {
        String neu = jahre.stream().map(String::valueOf).collect(joining(" "));
        Matcher bisher = JAHR.matcher(thema);
        StringBuilder ergebnis = new StringBuilder();
        boolean erstes = true;
        while (bisher.find()) {
            bisher.appendReplacement(ergebnis, erstes ? neu : "");
            erstes = false;
        }
        bisher.appendTail(ergebnis);
        return einzeilig(erstes ? ergebnis + " " + neu : ergebnis.toString());
    }

    /** Die Suche findet „letztes Jahr“ in keinem Dokument, 2025 schon. */
    private static String ergaenze(String frage, Set<Integer> jahre, int hoechstens) {
        String text = jahreIn(frage).isEmpty() && !jahre.isEmpty() ? mitJahren(frage, jahre) : frage;
        return text.length() > hoechstens ? frage : text;
    }

    /** Für die Suche. Die Namen stehen in vielen Dokumenten und verdrängten sonst, worum es geht. */
    String ohneNamen(Suchauftrag auftrag) {
        if (auftrag.bei().isEmpty()) {
            return auftrag.text();
        }
        String text = ohne(auftrag.text(), false);
        return text.chars().anyMatch(Character::isLetterOrDigit) ? text : auftrag.text();
    }

    /** Ohne Namen, auf Wunsch auch ohne „mein“. */
    private String ohne(String text, boolean auchMeine) {
        List<Wort> woerter = woerter(text);
        Map<UUID, Nennung> genannt = genannte(woerter);
        Set<Integer> weg = auchMeine ? meine(woerter, genannt) : new HashSet<>();
        genannt.values().stream().flatMap(nennung -> nennung.woerter().stream()).forEach(stelle -> {
            weg.add(stelle);
            if (Set.of("von", "bei").contains(klein(woerter, stelle - 1))) {
                weg.add(stelle - 1);
            }
        });
        if (weg.isEmpty()) {
            return text;
        }
        StringBuilder ergebnis = new StringBuilder(text);
        for (int i = woerter.size() - 1; i >= 0; i--) {
            if (weg.contains(i)) {
                ergebnis.delete(woerter.get(i).anfang(), woerter.get(i).ende());
            }
        }
        return einzeilig(ergebnis.toString());
    }

    private static void markiere(Pattern muster, String klein, List<Wort> woerter, Set<Integer> stellen) {
        Matcher treffer = muster.matcher(klein);
        while (treffer.find()) {
            for (int i = 0; i < woerter.size(); i++) {
                if (woerter.get(i).anfang() >= treffer.start() && woerter.get(i).ende() <= treffer.end()) {
                    stellen.add(i);
                }
            }
        }
    }

    private static List<Wort> woerter(String text) {
        List<Wort> ergebnis = new ArrayList<>();
        Matcher treffer = WORT.matcher(text);
        while (treffer.find()) {
            String wort = treffer.group();
            ergebnis.add(new Wort(wort, wort.toLowerCase(Locale.GERMAN), treffer.start(), treffer.end()));
        }
        return ergebnis;
    }

    private static String klein(List<Wort> woerter, int stelle) {
        return stelle < 0 || stelle >= woerter.size() ? "" : woerter.get(stelle).klein();
    }

    /** Ganze Wörter in kleingeschriebenem Text. */
    private static Pattern muster(String ausdruck) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + ausdruck + ")(?![\\p{L}\\p{N}])");
    }

    /** Umlaute stehen danach immer als ein Zeichen da, manche Geräte schreiben zwei. */
    private static String normal(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    private static String einzeilig(String text) {
        return text.replaceAll("\\s+", " ").replaceAll(" (?=[?!.,])", "").strip();
    }

    private static String kuerze(String text, int hoechstens) {
        if (text.length() <= hoechstens) {
            return text;
        }
        boolean halb = hoechstens > 0 && Character.isHighSurrogate(text.charAt(hoechstens - 1));
        return text.substring(0, halb ? hoechstens - 1 : hoechstens);
    }
}
