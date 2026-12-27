package io.github.damaurer.wuehlmaus.websuche;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.fakten.Faktenabgleich;
import io.github.damaurer.wuehlmaus.websuche.Websuche.Persoenliches;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Findet Persönliches in einem Suchtext, mit festen Regeln und ohne LLM. Im Zweifel fällt eine Stelle auf: Das kostet
 * einen Tipp, das Gegenteil verriete etwas.
 *
 * <p>Verglichen wird nur mit Dokumenten, die die Person sehen darf. Sonst verriete ein Hinweis, was in anderen steht.
 */
@Component
class Suchtextpruefung {

    private static final Text NAME = Text.von("websuche.fund.name");
    private static final Text ANSCHRIFT = Text.von("websuche.fund.anschrift");
    private static final Text NUMMER = Text.von("websuche.fund.nummer");
    private static final Text DATUM = Text.von("websuche.fund.datum");
    private static final Text EMAIL = Text.von("websuche.fund.email");
    private static final Text GESPEICHERT = Text.von("websuche.fund.gespeichert");

    private static final int ZIFFERN_MINDESTENS = 5;

    private static final String HAUSNUMMER = "\\s{0,3}\\d{1,4}(?:\\s?[a-z])?(?![\\p{L}\\d])";

    private static final List<Pattern> ANSCHRIFTEN = Stream.of(
                    // Ahornweg 7
                    "(?<![\\p{L}\\d])(?:\\p{L}{2,30}[ -])?\\p{L}{0,40}(?:straße|strasse|str\\.?|weg|allee|gasse|platz"
                            + "|ring|damm|ufer|park|chaussee|promenade|steig|stieg|pfad|graben|kai|markt|hof|haus)"
                            + HAUSNUMMER,
                    // Am Alten Bach 5, Straße des Friedens 12
                    "(?<![\\p{L}\\d])(?:am|an der|an den|auf dem|auf der|im|in der|in den|zum|zur|hinter der|hinter dem"
                            + "|unter den|vor dem|vor der|straße der|straße des)"
                            + " (?!(?:jahr|januar|februar|märz|april|mai|juni|juli|august|september|oktober|november"
                            + "|dezember|kapitel|teil|artikel|alter|top)\\b)"
                            + "(?:\\p{L}{3,30} )?\\p{L}{3,30}" + HAUSNUMMER,
                    // 00815 Musterhausen
                    "(?<!\\d)\\d{5} \\p{L}{3,40}")
            .map(muster -> Pattern.compile(muster, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE))
            .toList();

    private static final Pattern ADRESSE = Pattern.compile("[\\p{L}\\d._%+-]{1,64}@[\\p{L}\\d.-]{1,100}");

    private static final Pattern TAG = Pattern.compile(
            "(?iu)(?<!\\d)(?:\\d{1,2}[./-]\\s?\\d{1,2}[./-]\\s?(?:\\d{4}|\\d{2})|\\d{4}-\\d{2}-\\d{2}"
                    + "|\\d{1,2}\\.?\\s?(?:jan|feb|mär|mrz|apr|mai|jun|jul|aug|sep|okt|nov|dez)\\p{L}{0,7}\\.?\\s?\\d{4})(?!\\d)");

    private static final Pattern STUECK = Pattern.compile("[^\\s,;:„“\"?!]+");

    /** Verbindet Teile einer Nummer, etwa {@code 030 / 123} und {@code 65 010185 M 012}. */
    private static final Pattern NUR_ZEICHEN = Pattern.compile("[-–/().+]{1,3}|\\p{Lu}");

    /** {@code XX-MB 412} */
    private static final Pattern KENNZEICHEN = Pattern.compile(
            "(?<![\\p{L}\\d])(?:(?iu:\\p{L}{1,3}-\\p{L}{1,2})|\\p{Lu}{1,3} \\p{Lu}{1,2}) ?\\d{1,4}[EHeh]?(?![\\p{L}\\d])");

    private static final String JAHR = "(?:19|20)\\d{2}";

    /** Ein Jahr, zwei Jahre oder ein Monat */
    private static final Pattern ZEIT = Pattern.compile(JAHR + "(?:[-–/](?:" + JAHR + "|\\d{2}))?|\\d{1,2}[./]" + JAHR);

    /** Zeiten, Beträge und runde Zahlen sagen nichts über den Haushalt. */
    private static final Pattern HARMLOS = Pattern.compile("(?:" + ZEIT
            + "|\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?|\\d+,\\d{1,2}|\\d{1,4}0{3,6})(?:€|%|[a-zA-Z]{1,3})?\\.?");

    /** Danach ist auch eine lange Zahl eine Menge. */
    private static final Pattern EINHEIT = Pattern.compile(
            "(?iu)^\\s?(?:€|euro|eur|cent|dollar|km|m|kilometer|meter|kg|kwh|watt|wh|qm|m²|liter|einwohner|prozent|%)(?![\\p{L}\\d])");

    private static final Pattern IN_TAUSENDERN = Pattern.compile("\\d{1,3}(?: \\d{3})+|\\d+");

    /** Kurze Nummern, die nur auffallen, wenn sie in Dokumenten stehen: {@code M-25}, {@code R2/118}, {@code 4711} */
    private static final Pattern KURZE_NUMMER = Pattern.compile(
            "(?=[^\\d]*\\d)(?:[\\p{L}\\d]{1,12}[-/.])+[\\p{L}\\d]{1,12}|\\p{L}{1,4}\\d{3,4}\\p{L}?|\\d{3,4}");

    private static final Pattern WORT = Pattern.compile("(?<![\\p{L}\\d])\\p{L}[\\p{L}-]*\\p{L}");

    /** Stehen auch vor Nachnamen oder nach „Frau“, sind aber keine Namen. */
    private static final Set<String> KEINE_NAMEN =
            Set.of(("ab aber alle als also am an auch auf aus bei beim bis das dass"
                            + " dein deine dem den der des die dies diese doch dr du durch ein eine einem einen einer eines er es"
                            + " familie firma frau frauen für gegen haben hat herr herren herrn ich ihr ihre ihrem ihren im in ist"
                            + " ja kann kein keine man mein meine mit nach nein nicht noch nur ob oder ohne person personen prof"
                            + " sehr seit sich sie sind so über um und uns unser unsere unter vom von vor war was wann wer wie wir"
                            + " wird wo zu zum zur zwischen")
                    .split(" "));

    private final Faktenabgleich faktenabgleich;
    private final JdbcClient jdbc;

    Suchtextpruefung(Faktenabgleich faktenabgleich, JdbcClient jdbc) {
        this.faktenabgleich = faktenabgleich;
        this.jdbc = jdbc;
    }

    /** Von vorn nach hinten und ohne Überschneidungen. */
    List<Persoenliches> pruefe(UUID ich, String text) {
        if (text.isBlank()) {
            return List.of();
        }
        List<Persoenliches> funde = new ArrayList<>();
        ANSCHRIFTEN.forEach(muster -> ergaenze(funde, muster, text, ANSCHRIFT));
        ergaenze(funde, ADRESSE, text, EMAIL);
        ergaenze(funde, TAG, text, DATUM);
        ergaenze(funde, KENNZEICHEN, text, NUMMER);
        nummern(funde, text);
        faktenabgleich
                .finde(ich, text)
                .forEach(stelle -> funde.add(new Persoenliches(stelle.anfang(), stelle.ende(), GESPEICHERT)));
        namen(funde, text);
        return zusammen(funde, text);
    }

    private static void ergaenze(List<Persoenliches> funde, Pattern muster, String text, Text was) {
        muster.matcher(text)
                .results()
                .forEach(treffer -> funde.add(new Persoenliches(treffer.start(), treffer.end(), was)));
    }

    private void nummern(List<Persoenliches> funde, String text) {
        List<MatchResult> stuecke = STUECK.matcher(text).results().toList();
        Map<String, List<MatchResult>> kurze = new HashMap<>();
        int nr = 0;
        while (nr < stuecke.size()) {
            if (ziffern(stuecke.get(nr).group()) == 0) {
                nr++;
                continue;
            }
            // „030 123 45-67“ und „DE12 3456 …“ sind eine Nummer.
            int letztes = nr;
            for (int weiter = nr + 1; weiter < stuecke.size(); weiter++) {
                String stueck = stuecke.get(weiter).group();
                boolean verbindet = NUR_ZEICHEN.matcher(stueck).matches();
                boolean getrennt = text.substring(
                                stuecke.get(weiter - 1).end(),
                                stuecke.get(weiter).start())
                        .chars()
                        .anyMatch(zeichen -> !Character.isWhitespace(zeichen));
                if (getrennt || !verbindet && (ziffern(stueck) == 0 || Character.isLetter(stueck.charAt(0)))) {
                    break;
                }
                if (!verbindet) {
                    letztes = weiter;
                }
            }
            List<MatchResult> nummer = stuecke.subList(nr, letztes + 1);
            nr = letztes + 1;
            int anfang = nummer.getFirst().start();
            int ende = nummer.getLast().end();
            if (EINHEIT.matcher(text.substring(ende)).find()
                    && IN_TAUSENDERN.matcher(text.substring(anfang, ende)).matches()) {
                continue;
            }
            int ziffern = nummer.stream()
                    .map(MatchResult::group)
                    .filter(stueck -> !HARMLOS.matcher(stueck).matches())
                    .mapToInt(Suchtextpruefung::ziffern)
                    .sum();
            if (ziffern >= ZIFFERN_MINDESTENS) {
                funde.add(new Persoenliches(anfang, ende, NUMMER));
                continue;
            }
            for (MatchResult stueck : nummer) {
                String kern = stueck.group().replaceAll("^[(\\[.'’-]+|[)\\].'’-]+$", "");
                if (KURZE_NUMMER.matcher(kern).matches() && !ZEIT.matcher(kern).matches()) {
                    kurze.computeIfAbsent(kern, k -> new ArrayList<>()).add(stueck);
                }
            }
        }
        if (!kurze.isEmpty()) {
            jdbc.sql("select * from nummern_in_dokumenten(?)")
                    .param(kurze.keySet().toArray(String[]::new))
                    .query(String.class)
                    .list()
                    .forEach(nummer -> kurze.get(nummer)
                            .forEach(s -> funde.add(new Persoenliches(s.start(), s.end(), GESPEICHERT))));
        }
    }

    private static int ziffern(String text) {
        return (int) text.chars().filter(Character::isDigit).count();
    }

    /** Personen aus dem Haushalt und Namen aus Dokumenten. */
    private void namen(List<Persoenliches> funde, String text) {
        Set<String> haushalt = new HashSet<>();
        Set<String> nachnamen = new HashSet<>();
        for (String name :
                jdbc.sql("select name from person").query(String.class).list()) {
            List<String> teile = WORT.matcher(name)
                    .results()
                    .map(MatchResult::group)
                    .filter(teil -> !KEINE_NAMEN.contains(klein(teil)))
                    .toList();
            teile.forEach(teil -> haushalt.add(klein(teil)));
            if (teile.size() > 1) {
                nachnamen.add(teile.getLast());
            }
        }
        List<String> reihe = new ArrayList<>();
        Map<String, List<MatchResult>> stellen = new HashMap<>();
        WORT.matcher(text).results().forEach(wort -> {
            boolean imHaushalt = false;
            for (String form : formen(wort.group())) {
                imHaushalt |= haushalt.contains(klein(form));
                reihe.add(form);
                stellen.computeIfAbsent(form, f -> new ArrayList<>()).add(wort);
            }
            if (imHaushalt) {
                funde.add(new Persoenliches(wort.start(), wort.end(), NAME));
            }
        });
        if (!reihe.isEmpty()) {
            jdbc
                    .sql("select * from namen_in_dokumenten(?, ?)")
                    .params(reihe.toArray(String[]::new), nachnamen.toArray(String[]::new))
                    .query(String.class)
                    .list()
                    .stream()
                    .flatMap(name -> Stream.of(name.split(" ")))
                    .flatMap(name -> stellen.get(name).stream())
                    .forEach(wort -> funde.add(new Persoenliches(wort.start(), wort.end(), NAME)));
        }
    }

    /** So geschrieben, wie der Name in Dokumenten stünde, auch ohne das s am Ende von „Miras“. */
    private static List<String> formen(String wort) {
        if (KEINE_NAMEN.contains(klein(wort))) {
            return List.of();
        }
        boolean gemischt = !wort.equals(klein(wort)) && !wort.equals(wort.toUpperCase(Locale.GERMAN));
        String name = gemischt ? wort : wort.substring(0, 1).toUpperCase(Locale.GERMAN) + klein(wort.substring(1));
        return name.length() > 3 && name.endsWith("s")
                ? List.of(name, name.substring(0, name.length() - 1))
                : List.of(name);
    }

    private static String klein(String text) {
        return text.toLowerCase(Locale.GERMAN);
    }

    private static List<Persoenliches> zusammen(List<Persoenliches> funde, String text) {
        List<Persoenliches> ergebnis = new ArrayList<>();
        for (Persoenliches fund : funde.stream()
                .sorted(Comparator.comparingInt(Persoenliches::anfang)
                        .thenComparing(
                                Comparator.comparingInt(Persoenliches::ende).reversed()))
                .toList()) {
            Persoenliches voriger = ergebnis.isEmpty() ? null : ergebnis.getLast();
            boolean ueberschneidet = voriger != null && fund.anfang() < voriger.ende();
            boolean selberName = voriger != null
                    && !ueberschneidet
                    && fund.was().equals(NAME)
                    && voriger.was().equals(NAME)
                    && text.substring(voriger.ende(), fund.anfang()).isBlank();
            if (!ueberschneidet && !selberName) {
                ergebnis.add(fund);
                continue;
            }
            boolean laenger = fund.ende() - fund.anfang() > voriger.ende() - voriger.anfang();
            ergebnis.set(
                    ergebnis.size() - 1,
                    new Persoenliches(
                            voriger.anfang(),
                            Math.max(voriger.ende(), fund.ende()),
                            laenger ? fund.was() : voriger.was()));
        }
        return ergebnis;
    }
}
