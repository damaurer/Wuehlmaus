package io.github.damaurer.wuehlmaus.kaeufe;

import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Beginn;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Garantieart;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Was eine Seite über die Dauer einer Garantie sagt. Feste Muster, kein LLM. Was an eine Bedingung geknüpft ist, zählt
 * nicht: Lieber ist das Ende unbekannt als falsch.
 *
 * @param monate fehlt, wenn {@code bis} dasteht
 * @param beginn ab wann sie gilt, fehlt bei {@code bis}
 * @param anfang Stelle auf der Seite, bis {@code ende}
 */
record Garantieangabe(
        Garantieart art,
        @Nullable Integer monate,
        @Nullable LocalDate bis,
        @Nullable Beginn beginn,
        String wortlaut,
        int anfang,
        int ende) {

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    /** Weiter weg geht es um etwas anderes. */
    private static final int ABSTAND_HOECHSTENS = 80;

    private static final int KOMMA = 30;

    private static final int WORTLAUT_HOECHSTENS = 240;
    private static final int MONATE_HOECHSTENS = 360;

    private static final Map<String, Integer> ZAHLWOERTER = Map.ofEntries(
            Map.entry("zwei", 2),
            Map.entry("drei", 3),
            Map.entry("vier", 4),
            Map.entry("fünf", 5),
            Map.entry("sechs", 6),
            Map.entry("sieben", 7),
            Map.entry("acht", 8),
            Map.entry("neun", 9),
            Map.entry("zehn", 10),
            Map.entry("zwölf", 12),
            Map.entry("fünfzehn", 15),
            Map.entry("achtzehn", 18),
            Map.entry("zwanzig", 20),
            Map.entry("vierundzwanzig", 24),
            Map.entry("fünfundzwanzig", 25),
            Map.entry("dreißig", 30),
            Map.entry("sechsunddreißig", 36));

    private static final List<String> MONATE = List.of(
            "januar",
            "februar",
            "märz",
            "april",
            "mai",
            "juni",
            "juli",
            "august",
            "september",
            "oktober",
            "november",
            "dezember");

    /** „Preisgarantie“ und „Garantiezins“ haben mit dem Gegenstand nichts zu tun. */
    private static final Pattern WORT = Pattern.compile(
            "(?<!preis|preis-|zurück-|zurück|zufriedenheits|zins|mobilitäts|liefer|renten|kapital)"
                    + "(?:(?<garantie>garantie(?!r|zins|rente|kapital|fonds))|gewährleistung(?!s?ausschluss))",
            FLAGS);

    private static final Pattern DAUER = Pattern.compile(
            "(?<![\\p{L}\\d.,/-])(?<zahl>\\d{1,3}|eine?[mnrs]?|" + String.join("|", ZAHLWOERTER.keySet())
                    + ")(?: ?\\([^)\\n]{1,20}\\))?[\\s-]{0,3}(?<einheit>jahr|jährig|monat)",
            FLAGS);

    private static final Pattern TAG = Pattern.compile(
            "(?<!\\d)(?<tag>\\d{1,2})\\.\\s?(?:(?<monat>\\d{1,2})\\.|(?<name>" + String.join("|", MONATE)
                    + "))\\s?(?<jahr>20\\d\\d)(?!\\d)",
            FLAGS);

    /** So steht es vor dem letzten Tag. */
    private static final Pattern BIS =
            Pattern.compile("(?:\\bbis|\\bend(?:et|e)|ende|ablauf|läuft|\\bab)\\b[^\\d]{0,30}$", FLAGS);

    /** Das ist keine Zusage, oder sie hängt von etwas ab, das der Beleg nicht verrät. */
    private static final Pattern BEDINGT = Pattern.compile(
            "bis zu|möglich|optional|verlänger|registrier|aufpreis|gegen einen? |abschlie|erweiter|zusatzgarantie"
                    + "|garantieversicherung|\\bkeine?r?\\b|\\bohne\\b|ausgeschlossen|\\bbinnen\\b|melde|erlischt|angebot|erhältlich",
            FLAGS);

    private static final Pattern AB_KAUF = Pattern.compile(
            "\\bab (?:dem )?(?:kauf|rechnung|verkauf|beleg|erwerb)|\\b(?:nach|seit) (?:dem )?kauf|kaufdatum|rechnungsdatum|verkaufsdatum",
            FLAGS);
    private static final Pattern AB_ANDEREM = Pattern.compile(
            "lieferung|lieferdatum|übergabe|inbetriebnahme|einbau|abnahme|installation|zustellung|\\berhalt\\b", FLAGS);

    /** Ein Punkt hinter einer Zahl gehört zu ihr. */
    private static final Pattern SATZENDE = Pattern.compile("(?<!\\d)[.!?](?=\\s|$)|\\n\\s*\\n");

    /** In der Reihenfolge, in der sie dastehen. */
    static List<Garantieangabe> lies(String seite) {
        List<Garantieangabe> alle = new ArrayList<>();
        Matcher satzende = SATZENDE.matcher(seite);
        int anfang = 0;
        while (anfang < seite.length()) {
            int ende = satzende.find(anfang) ? satzende.end() : seite.length();
            liesSatz(seite, anfang, ende, alle);
            anfang = ende;
        }
        return alle;
    }

    /** In Tabellen steht alles in einer Zeile. Nur wenn sie nichts ergibt, zählen die Nachbarzeilen mit. */
    private static void liesSatz(String seite, int anfang, int ende, List<Garantieangabe> alle) {
        if (!WORT.matcher(seite).region(anfang, ende).find()) {
            return;
        }
        int bisher = alle.size();
        int beginn = anfang;
        while (beginn < ende) {
            int umbruch = seite.indexOf('\n', beginn);
            int schluss = umbruch < 0 || umbruch > ende ? ende : umbruch;
            liesStelle(seite, beginn, schluss, alle);
            beginn = schluss + 1;
        }
        if (alle.size() == bisher) {
            liesStelle(seite, anfang, ende, alle);
        }
    }

    private static void liesStelle(String seite, int anfang, int ende, List<Garantieangabe> alle) {
        String stelle = seite.substring(anfang, ende);
        List<Matcher> woerter = new ArrayList<>();
        Matcher wort = WORT.matcher(stelle);
        while (wort.find()) {
            Matcher eines = WORT.matcher(stelle);
            eines.find(wort.start());
            woerter.add(eines);
        }
        if (woerter.isEmpty()) {
            return;
        }
        Matcher tag = TAG.matcher(stelle);
        boolean mitTag = false;
        while (tag.find()) {
            Garantieart art = naechste(stelle, woerter, tag.start(), tag.end());
            LocalDate bis = tag(tag);
            if (art != null
                    && bis != null
                    && BIS.matcher(stelle.substring(Math.max(0, tag.start() - 40), tag.start()))
                            .find()) {
                alle.add(angabe(art, null, bis, null, seite, anfang, ende));
                mitTag = true;
            }
        }
        if (mitTag || BEDINGT.matcher(stelle).find()) {
            return;
        }
        Matcher dauer = DAUER.matcher(stelle);
        while (dauer.find()) {
            Garantieart art = naechste(stelle, woerter, dauer.start(), dauer.end());
            int monate = monate(dauer);
            if (art != null && monate > 0 && monate <= MONATE_HOECHSTENS) {
                alle.add(angabe(art, monate, null, beginn(stelle), seite, anfang, ende));
            }
        }
    }

    private static Garantieangabe angabe(
            Garantieart art,
            @Nullable Integer monate,
            @Nullable LocalDate bis,
            @Nullable Beginn beginn,
            String seite,
            int anfang,
            int ende) {
        int von = anfang;
        while (von < ende && !Character.isLetterOrDigit(seite.charAt(von))) {
            von++;
        }
        int nach = Math.max(von, ende);
        while (nach > von && Character.isWhitespace(seite.charAt(nach - 1))) {
            nach--;
        }
        String wortlaut = seite.substring(von, nach).replaceAll("\\s+", " ");
        return new Garantieangabe(
                art,
                monate,
                bis,
                beginn,
                wortlaut.length() > WORTLAUT_HOECHSTENS ? wortlaut.substring(0, WORTLAUT_HOECHSTENS) + "…" : wortlaut,
                von,
                nach);
    }

    /** Fehlt, wenn zu weit davon entfernt nichts von einer Garantie steht. */
    private static @Nullable Garantieart naechste(String stelle, List<Matcher> woerter, int anfang, int ende) {
        Garantieart art = null;
        int abstand = ABSTAND_HOECHSTENS + 1;
        for (Matcher wort : woerter) {
            boolean danach = wort.start() >= ende;
            String zwischen = danach
                    ? stelle.substring(ende, wort.start())
                    : stelle.substring(Math.min(wort.end(), anfang), anfang);
            // In „2 Jahre Gewährleistung, 5 Jahre Garantie“ gehört zusammen, was kein Komma trennt.
            int weg = zwischen.length() + (zwischen.contains(",") ? KOMMA : 0);
            if (weg < abstand) {
                abstand = weg;
                art = wort.group("garantie") == null ? Garantieart.GEWAEHRLEISTUNG : Garantieart.GARANTIE;
            }
        }
        return art;
    }

    private static int monate(Matcher dauer) {
        String zahl = dauer.group("zahl").toLowerCase(Locale.GERMAN);
        int anzahl = Character.isDigit(zahl.charAt(0)) ? Integer.parseInt(zahl) : ZAHLWOERTER.getOrDefault(zahl, 1);
        return dauer.group("einheit").toLowerCase(Locale.GERMAN).startsWith("j") ? anzahl * 12 : anzahl;
    }

    private static @Nullable LocalDate tag(Matcher tag) {
        int monat = tag.group("monat") != null
                ? Integer.parseInt(tag.group("monat"))
                : MONATE.indexOf(tag.group("name").toLowerCase(Locale.GERMAN)) + 1;
        try {
            return LocalDate.of(Integer.parseInt(tag.group("jahr")), monat, Integer.parseInt(tag.group("tag")));
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static Beginn beginn(String stelle) {
        return AB_ANDEREM.matcher(stelle).find()
                ? Beginn.ANDERER
                : AB_KAUF.matcher(stelle).find() ? Beginn.KAUF : Beginn.UNGENANNT;
    }
}
