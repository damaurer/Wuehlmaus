package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.einordnung.Datumsangaben;
import io.github.damaurer.wuehlmaus.stammdaten.Angabeneintrag;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Trägt eine eigene Angabe ein: „Meine neue Anschrift ist …“. Die anderer Personen ändert niemand. */
@Component
class AngabeEintragen implements Aendern {

    private static final String TAG =
            "(?:dem )?(?:\\d{1,2}\\. ?\\d{1,2}\\. ?\\d{4}|\\d{1,2}\\. ?\\p{L}{3,9}\\.? \\d{4}|\\d{4}-\\d{2}-\\d{2})";

    private static final String AB_DAVOR = "(?:(?:ab|seit) (?<davor>" + TAG + ") )?";
    private static final String AB_DANACH = "(?:,? (?:(?:gültig|gilt) )?(?:ab|seit) (?<danach>" + TAG + "))?";
    private static final String WERT = "[:,]* (?<wert>[^ ].*?)";

    /** Mit einem Fragezeichen am Ende will jemand etwas wissen: „Meine Kontonummer 1234, wo steht die?“ */
    private static final List<Pattern> AUSSAGEN = Auftrag.muster(
            AB_DAVOR + "(?:(?:ist|lautet) )?meine?r? (?:(?:neue[rs]?|aktuelle[rs]?|richtige[rs]?) )?"
                    + Angabenwort.SACHE + "(?: (?:ist|lautet|heißt))?(?: (?:jetzt|nun|ab sofort))?" + WERT + AB_DANACH,
            "ich wohne (?:jetzt|nun|ab sofort|(?:ab|seit) (?<davor>" + TAG + "))(?<sache>)(?: (?:in der|im|am|in))?"
                    + "(?<wert> .+ \\d{5} .+)(?<danach>)");

    private static final List<Pattern> AUFTRAEGE = Auftrag.muster(
            Auftrag.BITTE + "(?:ändere?|aktualisiere|setze?|korrigiere|berichtige) (?:bitte )?meine?n? "
                    + Angabenwort.SACHE + " (?:auf|in|zu)" + WERT + AB_DANACH + "(?<davor>)",
            Auftrag.BITTE + "(?:trage?|speichere?) (?:bitte )?(?:als )?meine?n? " + Angabenwort.SACHE + WERT
                    + "(?: ein)?" + AB_DANACH + "(?<davor>)",
            Auftrag.BITTE + "meine?n? " + Angabenwort.SACHE + " (?:auf|in|zu)" + WERT + AB_DANACH
                    + "(?<davor>) (?:ändern|aktualisieren|setzen|korrigieren|berichtigen)");

    /** „Meine Anschrift ist falsch“ ist keine. */
    private static final Pattern KEIN_WERT = Pattern.compile(
            "(?iu)(?:nicht|falsch|veraltet|richtig|noch|immer|geheim|unbekannt|weg|abgelaufen|bei|in|im|auf|wichtig)\\b.*");

    private final Angabeneintrag eintrag;

    AngabeEintragen(Angabeneintrag eintrag) {
        this.eintrag = eintrag;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Meine neue Anschrift ist Ahornweg 7, 12345 Musterstadt.",
                "Ab 1.3.2027 ist meine Adresse Ahornweg 7, 12345 Musterstadt",
                "Ich wohne jetzt im Ahornweg 7, 12345 Musterstadt",
                "Meine Telefonnummer ist 030 23125 110",
                "Mein Geburtsort ist Musterhausen",
                "Aktualisiere meine E-Mail-Adresse auf erika@beispiel.example");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        // In Anschriften trennt ein Zeilenende Straße und Ort.
        String text = Auftrag.einzeilig(auftrag.wortlaut().replaceAll("(?<=[^:,\\s])[ ,]*\\R\\s*", ", "));
        boolean frage = auftrag.wortlaut().endsWith("?");
        return Stream.concat(frage ? Stream.empty() : AUSSAGEN.stream(), AUFTRAEGE.stream())
                .map(muster -> muster.matcher(text))
                .filter(Matcher::matches)
                .findFirst()
                .map(treffer -> bereiteVor(auftrag, treffer))
                .orElse(null);
    }

    private @Nullable Vorbereitung bereiteVor(Auftrag auftrag, Matcher treffer) {
        Stammdatenart art =
                treffer.group("sache").isEmpty() ? Stammdatenart.ANSCHRIFT : Angabenwort.art(treffer.group("sache"));
        String wert = Dokumentbezug.ohneZitat(treffer.group("wert").strip());
        if (!klingtNach(art, wert) || AngabePruefen.meintGenannte(auftrag)) {
            return null;
        }
        String ab = treffer.group("davor") == null || treffer.group("davor").isEmpty()
                ? treffer.group("danach")
                : treffer.group("davor");
        LocalDate gueltigAb = null;
        if (ab != null && !ab.isEmpty()) {
            Set<LocalDate> tage = Datumsangaben.in(ab);
            if (tage.size() != 1) {
                return new Vorbereitung(Text.von("fakt.fehler.datum"), null, List.of());
            }
            gueltigAb = tage.iterator().next();
        }
        try {
            return new Vorbereitung(
                    Text.von("chat.vorbereitet"), eintrag.plane(auftrag.ich(), art, wert, gueltigAb), List.of());
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.text(), null, List.of());
        }
    }

    /** Im Zweifel ist es eine Frage oder eine Bemerkung. Ob der Wert geht, prüft das Modul stammdaten. */
    private static boolean klingtNach(Stammdatenart art, String wert) {
        return !KEIN_WERT.matcher(wert).matches()
                && switch (art) {
                    case EMAIL -> wert.contains("@");
                    case GEBURTSORT -> wert.matches("\\p{Lu}.{1,60}");
                    default -> wert.matches(".*\\d.*");
                };
    }
}
