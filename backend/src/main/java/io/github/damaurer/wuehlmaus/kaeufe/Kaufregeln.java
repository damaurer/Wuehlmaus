package io.github.damaurer.wuehlmaus.kaeufe;

import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Unterlagenart;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Woran die App erkennt, dass ein Dokument der Beleg für etwas ist, das man behält, oder eine Anleitung oder Garantiekarte
 * dazu. Feste Regeln, kein LLM.
 */
final class Kaufregeln {

    /** @param text der Anfang des Dokuments */
    record Merkmale(@Nullable String art, String titel, String text) {}

    /** @param weitere was der Beleg außerdem nennt */
    record Ware(String name, List<String> weitere) {}

    enum Naehe {
        KEINE,
        VIELLEICHT,
        SICHER
    }

    /** Woran sich erkennen lässt, ob zwei Dokumente dasselbe Ding meinen. */
    record Kennzeichen(Set<Integer> dinge, Set<String> eigene, Set<String> nummern) {}

    /** Als Muster für die Datenbank, siehe {@link Kaufabfrage}. */
    static final String UNTERLAGE = "(anleitung|gebrauchsanweisung|handbuch|garantie-?(karte|urkunde|schein|zertifikat"
            + "|bestätigung|bedingungen|erklärung|nachweis))";

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final Set<String> BELEG = Set.of("Rechnung", "Quittung");
    private static final Set<String> KEINE_UNTERLAGE = Set.of(
            "Rechnung", "Quittung", "Mahnung", "Lohnabrechnung", "Kontoauszug", "Bescheid", "Bescheinigung", "Vertrag");

    private static final Pattern KAUFVERTRAG = Pattern.compile("kaufvertrag", FLAGS);
    private static final Pattern IMMOBILIE =
            Pattern.compile("immobilie|grundstück|eigentumswohnung|wohnungseigentum|notar", FLAGS);
    private static final int KOPF = 400;

    /**
     * Solche Rechnungen kommen immer wieder oder gelten einer Arbeit. Kein Ausdruck, denn der Überblick sucht das jedes
     * Mal in allen Rechnungen, und so geht es viel schneller.
     */
    private static final List<String> KEIN_KAUF = List.of(
            "abrechnungszeitraum",
            "rechnungszeitraum",
            "leistungszeitraum",
            "grundgebühr",
            "grundpreis",
            "zählerstand",
            "zählernummer",
            "versicherungsschein",
            "arbeitslohn",
            "arbeitszeit",
            "arbeitsstunden",
            "monteurstunde",
            "stornorechnung",
            "rechnungskorrektur",
            "gutschriftsnummer");

    private static final Pattern TARIF = Pattern.compile("(?<!\\p{L})tarif");

    private static final Pattern GARANTIE = Pattern.compile("garantie(?!r)|gewährleistung", FLAGS);

    private static final Pattern NUMMER = Pattern.compile(
            "(?:(?:serien|rahmen|geräte|fahrgestell)-?\\s?(?:nummer|nr\\.?)|\\bs/n|\\bimei)[\\s:#|]{0,5}(?<wert>[a-z\\d][a-z\\d/ -]{3,30})",
            FLAGS);

    /** Eines davon steht vor jeder {@link #NUMMER}. Erst danach zu sehen geht viel schneller. */
    private static final List<String> VOR_NUMMER = List.of("serien", "rahmen", "geräte", "fahrgestell", "s/n", "imei");

    private static final Pattern BETRAG =
            Pattern.compile("-?(?:\\d{1,3}(?:\\.\\d{3})+|\\d{1,7}),\\d{2}(?:€|eur)?", FLAGS);
    private static final Pattern WAEHRUNG = Pattern.compile("€|eur|euro|\\d{1,2}%|%|[ab*|]", FLAGS);
    private static final Pattern ANZAHL =
            Pattern.compile("\\d{1,3}(?:x|st\\.?|stk\\.?)?|x|st\\.?|stk\\.?|stück", FLAGS);
    private static final Pattern DAVOR =
            Pattern.compile("^[^\\p{L}]*(?:(?<=\\d ?)(?:x|st\\.?|stk\\.?|stück)\\s[^\\p{L}]*)?", FLAGS);

    /** Zeilen mit einem Betrag, in denen nichts Gekauftes steht. */
    private static final Pattern KEINE_WARE = Pattern.compile(
            ":$|summe|gesamt|netto|brutto|steuer|mwst|ust\\b|betrag|zahlung|bezahlt|gegeben|rückgeld|\\bbar\\b|\\bkarte\\b"
                    + "|rabatt|skonto|gutschein|gutschrift|pfand|versand|liefer|porto|anschluss|montage|entsorgung|miet"
                    + "|leih|reparatur|wartung|inspektion|gebühr|versicher|monat|ersatzteil|zubehör|kaution|anzahlung"
                    + "|\\p{L}(?:tasche|hülle|beutel|filter|kabel|raum|schloss|folie|patrone|reinigung)n?\\b",
            FLAGS);

    /** „Fahrzeug Kleinwagen Typ Hoppel“ in einem Kaufvertrag */
    private static final Pattern GEGENSTAND = Pattern.compile(
            "^[\\s|]*(?:kauf)?(?:gegenstand|fahrzeug|artikel|gerät|marke und modell|marke/modell)[\\s:|]+(?<name>\\p{L}.{2,79})$",
            FLAGS | Pattern.MULTILINE);

    /** So schreibt die App die Positionen einer E-Rechnung auf, der Preis steht darunter. */
    private static final Pattern POSITION =
            Pattern.compile("^\\d{1,4}\\. (?<name>\\p{L}.{2,79})\\n(?:.+\\n){0,12}?Menge: ", Pattern.MULTILINE);

    private static final int NAME_HOECHSTENS = 80;
    private static final int WEITERE_HOECHSTENS = 9;

    /** Steht bei vielen Dingen und sagt nicht, welches es ist. */
    private static final Set<String> ALLERWELTSWORT = Set.of(
            "schwarz",
            "weiß",
            "grau",
            "silber",
            "blau",
            "grün",
            "edelstahl",
            "holz",
            "eiche",
            "buche",
            "farbe",
            "größe",
            "rahmenhöhe",
            "zoll",
            "liter",
            "watt",
            "volt",
            "stück",
            "gerät",
            "modell",
            "marke",
            "serie",
            "neu",
            "gebraucht",
            "inkl",
            "inklusive",
            "ohne",
            "oder",
            "eine",
            "für",
            "mit",
            "black",
            "white",
            "typ");

    private Kaufregeln() {}

    /** Ob es der Beleg für einen Kauf ist. */
    static boolean istKauf(Merkmale merkmale) {
        if ("Vertrag".equals(merkmale.art())) {
            String kopf = kopf(merkmale);
            return KAUFVERTRAG.matcher(kopf).find() && !IMMOBILIE.matcher(kopf).find();
        }
        if (!kaufbeleg(merkmale)) {
            return false;
        }
        List<String> posten = posten(merkmale.text());
        return posten.stream().anyMatch(Kaufregeln::istWare)
                || posten.isEmpty()
                        && istWare(merkmale.titel())
                        && !KEINE_WARE.matcher(merkmale.titel()).find()
                || GARANTIE.matcher(merkmale.text()).find()
                        && !nummern(merkmale.text()).isEmpty();
    }

    /** Ob überhaupt Gekauftes darin stehen könnte, auch Verbrauchtes. */
    static boolean kaufbeleg(Merkmale merkmale) {
        if (merkmale.art() == null || !BELEG.contains(merkmale.art())) {
            return false;
        }
        String text = merkmale.text().toLowerCase(Locale.GERMAN);
        return KEIN_KAUF.stream().noneMatch(text::contains)
                && !(text.contains("tarif") && TARIF.matcher(text).find());
    }

    /** Was gekauft wurde. Ist es im Text nicht zu erkennen, der Titel. */
    static Ware ware(Merkmale merkmale) {
        List<String> posten = posten(merkmale.text());
        List<String> namen = posten.stream().filter(Kaufregeln::istWare).toList();
        if (namen.isEmpty()) {
            Matcher gegenstand = GEGENSTAND.matcher(merkmale.text());
            namen = gegenstand.find()
                    ? List.of(
                            gegenstand.group("name").replaceAll("[\\s|]+", " ").strip())
                    : istWare(merkmale.titel()) || posten.size() != 1 ? List.of() : posten;
        }
        return namen.isEmpty()
                ? new Ware(merkmale.titel(), List.of())
                : new Ware(
                        namen.getFirst(),
                        namen.stream()
                                .skip(1)
                                .filter(name -> !name.equals(merkmale.titel()))
                                .limit(WEITERE_HOECHSTENS)
                                .toList());
    }

    static @Nullable Unterlagenart unterlage(Merkmale merkmale) {
        if (merkmale.art() != null && KEINE_UNTERLAGE.contains(merkmale.art())) {
            return null;
        }
        Unterlagenart nachTitel = unterlage(merkmale.titel());
        if (nachTitel != null) {
            return nachTitel;
        }
        // Nur als Überschrift. „Die Anleitung liegt bei“ steht auch in Briefen.
        return kopf(merkmale)
                .lines()
                .filter(zeile -> zeile.strip().split("\\s+").length <= 6)
                .map(Kaufregeln::unterlage)
                .filter(art -> art != null)
                .findFirst()
                .orElse(null);
    }

    private static @Nullable Unterlagenart unterlage(String text) {
        Matcher treffer = Pattern.compile(UNTERLAGE, FLAGS).matcher(text);
        return !treffer.find()
                ? null
                : treffer.group().toLowerCase(Locale.GERMAN).startsWith("garantie")
                        ? Unterlagenart.GARANTIEKARTE
                        : Unterlagenart.ANLEITUNG;
    }

    static Kennzeichen kennzeichen(Ware ware, String text) {
        return kennzeichen(ware.name() + " " + String.join(" ", ware.weitere()), text);
    }

    static Kennzeichen kennzeichenUnterlage(Merkmale merkmale) {
        return kennzeichen(merkmale.titel() + "\n" + kopf(merkmale), merkmale.text());
    }

    private static Kennzeichen kennzeichen(String worum, String text) {
        Set<String> woerter = Warenwoerter.woerter(worum);
        Set<String> eigene = new HashSet<>();
        for (String wort : woerter) {
            boolean mitZiffer = wort.chars().anyMatch(Character::isDigit);
            boolean mitBuchstabe = wort.chars().anyMatch(Character::isLetter);
            if (mitBuchstabe
                    && (mitZiffer ? wort.length() >= 3 : wort.length() >= 4)
                    && !ALLERWELTSWORT.contains(wort)
                    && Warenwoerter.ding(wort) == null) {
                eigene.add(wort);
            }
        }
        return new Kennzeichen(Warenwoerter.dinge(woerter), eigene, nummern(text));
    }

    /** Ob eine Unterlage zu einem Kauf gehört. */
    static Naehe naehe(Kennzeichen kauf, Kennzeichen unterlage) {
        if (!kauf.nummern().isEmpty() && !unterlage.nummern().isEmpty()) {
            return gemeinsame(kauf.nummern(), unterlage.nummern()) > 0 ? Naehe.SICHER : Naehe.KEINE;
        }
        boolean dasselbe = gemeinsame(kauf.dinge(), unterlage.dinge()) > 0;
        if (!dasselbe && !kauf.dinge().isEmpty() && !unterlage.dinge().isEmpty()) {
            return Naehe.KEINE;
        }
        int eigene = gemeinsame(kauf.eigene(), unterlage.eigene());
        return eigene > 1 || dasselbe && eigene > 0
                ? Naehe.SICHER
                : dasselbe || eigene > 0 ? Naehe.VIELLEICHT : Naehe.KEINE;
    }

    private static <T> int gemeinsame(Set<T> eine, Set<T> andere) {
        int anzahl = 0;
        for (T eines : eine) {
            if (andere.contains(eines)) {
                anzahl++;
            }
        }
        return anzahl;
    }

    private static boolean istWare(String name) {
        return !Warenwoerter.dinge(Warenwoerter.woerter(name)).isEmpty();
    }

    /** Was in Zeilen vor einem Betrag oder als Position einer E-Rechnung steht. */
    static List<String> posten(String text) {
        List<String> posten = new ArrayList<>();
        if (text.contains("Menge: ")) {
            Matcher position = POSITION.matcher(text);
            while (position.find()) {
                if (!KEINE_WARE.matcher(position.group("name")).find()) {
                    posten.add(position.group("name"));
                }
            }
        }
        for (String zeile : text.split("\n")) {
            // Ohne Komma steht kein Betrag darin.
            String name = zeile.indexOf(',') < 0 ? null : posten(zeile.strip().split("[\\s|]+"));
            if (name != null && !posten.contains(name)) {
                posten.add(name);
            }
        }
        return posten;
    }

    private static @Nullable String posten(String[] teile) {
        int ende = teile.length;
        int betraege = 0;
        while (ende > 0) {
            String teil = teile[ende - 1];
            if (BETRAG.matcher(teil).matches()) {
                betraege++;
            } else if (!WAEHRUNG.matcher(teil).matches()
                    // „Notebook 14 899,00“ sind keine 14 Notebooks. Erst neben Einzelpreis und Summe ist es die Anzahl.
                    && !(betraege > 1 && ANZAHL.matcher(teil).matches())) {
                break;
            }
            ende--;
        }
        if (betraege == 0) {
            return null;
        }
        String name =
                DAVOR.matcher(String.join(" ", List.of(teile).subList(0, ende))).replaceFirst("");
        return name.length() < 3
                        || name.length() > NAME_HOECHSTENS
                        || KEINE_WARE.matcher(name).find()
                ? null
                : name;
    }

    /** Woran sich ein einzelnes Gerät erkennen lässt. */
    private static Set<String> nummern(String text) {
        String klein = text.toLowerCase(Locale.GERMAN);
        if (VOR_NUMMER.stream().noneMatch(klein::contains)) {
            return Set.of();
        }
        Set<String> nummern = new HashSet<>();
        Matcher treffer = NUMMER.matcher(text);
        while (treffer.find()) {
            // Was hinter dem ersten Leerraum steht, gehört nur dazu, wenn es Ziffern sind.
            String wert = treffer.group("wert").replaceAll("\\s+(?!\\d).*", "").replaceAll("[^\\p{L}\\d]", "");
            if (wert.length() >= 5 && wert.chars().anyMatch(Character::isDigit)) {
                nummern.add(wert.toUpperCase(Locale.ROOT));
            }
        }
        return nummern;
    }

    private static String kopf(Merkmale merkmale) {
        return merkmale.text().substring(0, Math.min(KOPF, merkmale.text().length()));
    }
}
