package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.fakten.Faktart;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Eine Frage, die nur nach einer Nummer fragt, zum Beispiel „Wie lautet meine Steuernummer?“. Was darüber
 * hinausgeht, ist keine: Jedes Wort muss bekannt sein, sonst bleibt es eine Frage an die Dokumente.
 *
 * @param bezeichnung nur bei {@link Faktart#NUMMER}, zum Beispiel {@code kundennummer}
 * @param absender Wörter aus dem Namen der Firma, oft keine
 * @param aeltere gefragt ist nach früheren Werten
 */
record Faktfrage(Faktart art, @Nullable String bezeichnung, List<String> absender, boolean aeltere) {

    private static final String NUMMER = "-? ?(?:nummern?|nr\\b\\.?)";

    /** Solche Nummern bleiben lange gleich. Bei Rechnungsnummern und Ähnlichem ist die neueste nicht die gesuchte. */
    private static final String STAEMME = "kunden|kundenkonto|vertrags|versicherungs|versicherten|krankenversicherungs"
            + "|krankenversicherten|rentenversicherungs|sozialversicherungs|mitglieds|personal|personalausweis|ausweis"
            + "|reisepass|führerschein|zähler|depot|matrikel";

    private static final String STEUER_ID = "(?:steuerliche )?(?:steuer-? ?)?identifikations" + NUMMER
            + "|steuer-? ?id(?:s|ent)?(?:" + NUMMER + ")?|idnr\\b\\.?";
    private static final String STEUERNUMMER = "steuer" + NUMMER + "|st\\.?-? ?nr\\b\\.?";
    private static final String IBAN = "ibans?(?:" + NUMMER + ")?|konto" + NUMMER + "|bankverbindung(?:en)?";

    /** Für Muster in anderen Klassen, ohne Gruppen. */
    static final String SACHE =
            "(?:" + STEUER_ID + "|" + STEUERNUMMER + "|" + IBAN + "|(?:" + STAEMME + ")" + NUMMER + ")";

    private static final Pattern GESUCHT = Pattern.compile("(?<![\\p{L}\\d-])(?:(?<id>" + STEUER_ID + ")|(?<steuer>"
            + STEUERNUMMER + ")|(?<iban>" + IBAN + ")|(?<stamm>" + STAEMME + ")" + NUMMER + ")(?![\\p{L}\\d-])");

    /** @param gemeinsam „unsere“ und nicht „meine“ */
    record Erbeten(Faktfrage frage, boolean gemeinsam) {}

    private static final Pattern ERBETEN =
            Pattern.compile("(?<![\\p{L}\\d-])(?:mein|unser)\\w* (?:neue\\w* |aktuelle\\w* )?" + SACHE
                    + "(?![\\p{L}\\d-])(?!(?: ist| lautet|:)* ?[\\p{L}\\d/-]*\\d)");

    private static final Pattern BEI = Pattern.compile("^ (?:bei|beim|von|vom) (?<wer>.+)$");

    private static final Set<String> AELTER = woerter("alte alten ältere älteren frühere früheren vorige vorigen"
            + " vorherige vorherigen bisherige bisherigen früher vorher damals");

    private static final Set<String> BEKANNT =
            woerter("hallo hi hey moin bitte mal nochmal noch einmal schnell kurz und"
                    + " denn eigentlich jetzt gerade aktuell derzeit heute nun so gern gerne wissen ich mir uns du wir"
                    + " kannst könntest würdest sag sage sagen nenn nenne nennen zeig zeige zeigen gib geben such suche suchen"
                    + " schick schicke schicken brauche bräuchte benötige möchte hätte wüsste wie lautet lauten lautete ist sind"
                    + " war waren heißt was welche welcher welches welchen hat habe haben hatte hatten hast weißt steht finde wo"
                    + " mein meine meiner meinem meinen meins unser unsere unserer unserem unseren die der das den dem eine einen"
                    + " aktuelle aktuellen neue neuen neueste neuesten jetzige jetzigen gültige gültigen eigene eigenen persönliche"
                    + " persönlichen alle allen von bei");

    /** „Und die älteren?“ nach einer solchen Frage */
    private static final Set<String> NUR_WERTE = woerter(
            "nummer nummern wert werte angabe angaben auch es gibt da davor" + " andere anderen weitere weiteren");

    /** @return {@code null}, wenn mehr oder etwas anderes gefragt ist */
    static @Nullable Faktfrage aus(String frage) {
        String text = einzeilig(frage);
        Matcher treffer = GESUCHT.matcher(text);
        if (!treffer.find()) {
            return null;
        }
        String davor = text.substring(0, treffer.start());
        String danach = text.substring(treffer.end());
        List<String> absender = List.of();
        Matcher bei = BEI.matcher(danach);
        if (treffer.group("stamm") != null && bei.matches()) {
            absender = einzeln(bei.group("wer"))
                    .filter(wort -> !BEKANNT.contains(wort))
                    .toList();
            danach = "";
        }
        List<String> uebrige = Stream.concat(einzeln(davor), einzeln(danach)).toList();
        boolean aeltere = uebrige.stream().anyMatch(AELTER::contains);
        // „Was ist eine Steuernummer?“
        boolean allgemein = uebrige.contains("was") && uebrige.contains("eine");
        if (allgemein || !uebrige.stream().allMatch(wort -> BEKANNT.contains(wort) || AELTER.contains(wort))) {
            return null;
        }
        Faktart art = treffer.group("id") != null
                ? Faktart.STEUER_ID
                : treffer.group("steuer") != null
                        ? Faktart.STEUERNUMMER
                        : treffer.group("iban") != null ? Faktart.IBAN : Faktart.NUMMER;
        String stamm = treffer.group("stamm");
        return new Faktfrage(art, stamm == null ? null : stamm + "nummer", absender, aeltere);
    }

    /**
     * Nummern, die eine E-Mail enthalten soll, zum Beispiel „Nenne ihnen meine IBAN“. Was die Person selbst dahinter
     * geschrieben hat, muss niemand nachschlagen.
     */
    static List<Erbeten> erbeten(String auftrag) {
        return ERBETEN.matcher(einzeilig(auftrag))
                .results()
                .flatMap(treffer -> Optional.ofNullable(aus(treffer.group()))
                        .map(frage -> new Erbeten(frage, treffer.group().startsWith("unser")))
                        .stream())
                .distinct()
                .toList();
    }

    /** Ob eine Nachfrage nur ältere oder weitere Werte zu dem will, worum es gerade ging. */
    static boolean willAeltere(String nachfrage) {
        List<String> woerter = einzeln(einzeilig(nachfrage)).toList();
        return woerter.stream()
                        .anyMatch(wort -> AELTER.contains(wort)
                                || Set.of("davor", "andere", "anderen", "weitere", "weiteren")
                                        .contains(wort))
                && woerter.stream()
                        .allMatch(wort -> BEKANNT.contains(wort) || AELTER.contains(wort) || NUR_WERTE.contains(wort));
    }

    Faktfrage nachAelteren() {
        return new Faktfrage(art, bezeichnung, absender, true);
    }

    /** „Stadtwerken“ meint auch „Stadtwerke Musterhausen“. */
    boolean passtZu(@Nullable String name) {
        List<String> namen = name == null
                ? List.of()
                : einzeln(name.toLowerCase(Locale.GERMAN)).toList();
        return absender.stream().allMatch(wort -> namen.stream().anyMatch(teil -> fastGleich(wort, teil)));
    }

    private static boolean fastGleich(String wort, String teil) {
        int kuerzer = Math.min(wort.length(), teil.length());
        int gleich = 0;
        while (gleich < kuerzer && wort.charAt(gleich) == teil.charAt(gleich)) {
            gleich++;
        }
        // Höchstens eine andere Endung
        return wort.equals(teil) || gleich >= 4 && Math.max(wort.length(), teil.length()) - gleich <= 2;
    }

    private static String einzeilig(String text) {
        return Auftrag.einzeilig(text).toLowerCase(Locale.GERMAN);
    }

    /** Ziffern sind auch ein Wort, aber kein bekanntes. */
    private static Stream<String> einzeln(String text) {
        return Pattern.compile("[^\\p{L}\\d]+").splitAsStream(text).filter(wort -> !wort.isEmpty());
    }

    private static Set<String> woerter(String text) {
        return Set.of(text.split(" "));
    }
}
