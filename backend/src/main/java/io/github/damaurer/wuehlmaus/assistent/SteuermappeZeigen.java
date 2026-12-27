package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Steuerjahr;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Fehlbeleg;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Steuermappe;
import io.github.damaurer.wuehlmaus.steuern.Steuerthema;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Nennt Summen und vermutlich fehlende Belege für die Steuererklärung. */
@Component
class SteuermappeZeigen implements Lesen {

    /** Die übrigen stehen auf der Seite. */
    private static final int GENANNT_HOECHSTENS = 5;

    private static final int FRUEHESTENS = 1990;

    private static final String JAHR =
            "(?: (?:(?:für|von|aus)(?: das jahr)? )?(?<jahr>(?:19|20)\\d\\d|letztes jahr|dieses jahr))?";
    private static final String BELEGE =
            "(?:steuerbelege|belege für (?:die |meine |unsere )?(?:steuer|steuererklärung))";
    private static final String NOCH = "(?: (?:denn|noch|mir|uns))*";

    private static final List<Pattern> FEHLT = Auftrag.muster(
            "(?:welche|was für) " + BELEGE + JAHR + " fehlen" + NOCH,
            "(?:welche|was für) belege fehlen" + NOCH
                    + " für (?:die |meine |unsere )?(?:steuer|steuererklärung|steuermappe)" + JAHR,
            "(?:fehlt|fehlen)" + NOCH
                    + " (?:etwas|was|belege) (?:für|in) (?:die |der |meine |meiner |unsere |unserer )?"
                    + "(?:steuer|steuererklärung|steuermappe)" + JAHR);

    private static final List<Pattern> ZEIGEN = Auftrag.muster(
            Auftrag.BITTE + "(?:öffne|zeige?)(?: mir| uns)?(?: bitte)? (?:(?:die|meine|unsere|alle) )?(?:steuermappe|"
                    + BELEGE + ")" + JAHR + "(?: an)?",
            "(?:was|welche belege) (?:ist|sind|steckt|liegt|liegen) (?:schon )?in (?:der|meiner|unserer) steuermappe"
                    + JAHR,
            "(?:meine |unsere |die )?steuermappe" + JAHR);

    private final Steuermappen mappen;
    private final Clock uhr;

    SteuermappeZeigen(Steuermappen mappen, Clock uhr) {
        this.mappen = mappen;
        this.uhr = uhr;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Zeig mir die Steuermappe 2025",
                "Öffne die Steuermappe",
                "Was ist in meiner Steuermappe?",
                "Zeige mir die Belege für die Steuererklärung 2025",
                "Welche Belege fehlen noch für die Steuer?",
                "Fehlt etwas in der Steuermappe 2025?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        Matcher fehlt = treffer(auftrag, FEHLT);
        Matcher treffer = fehlt == null ? treffer(auftrag, ZEIGEN) : fehlt;
        if (treffer == null) {
            return null;
        }
        Integer jahr = jahr(treffer.group("jahr"));
        int heuer = LocalDate.now(uhr).getYear();
        if (jahr != null && (jahr < FRUEHESTENS || jahr > heuer + 1)) {
            return new Auskunft(Text.von("steuer.fehler.jahr"), List.of(), List.of(), Sprungziel.STEUERMAPPE);
        }
        Steuermappe mappe = mappen.zeige(auftrag.ich(), Vorfilter.von(auftrag.ich()), jahr);
        return fehlt == null ? inhalt(mappe) : fehlende(mappe);
    }

    private static @Nullable Matcher treffer(Auftrag auftrag, List<Pattern> alle) {
        return alle.stream()
                .map(muster -> muster.matcher(auftrag.text()))
                .filter(Matcher::matches)
                .findFirst()
                .orElse(null);
    }

    private @Nullable Integer jahr(@Nullable String gesagt) {
        if (gesagt == null) {
            return null;
        }
        int heuer = LocalDate.now(uhr).getYear();
        return switch (gesagt.charAt(0)) {
            case 'l', 'L' -> heuer - 1;
            case 'd', 'D' -> heuer;
            default -> Integer.valueOf(gesagt);
        };
    }

    private static Auskunft inhalt(Steuermappe mappe) {
        String jahr = Integer.toString(mappe.jahr());
        return auskunft(
                mappe,
                mappe.anzahl() == 0
                        ? Text.von(
                                "chat.steuer.leer",
                                "jahr",
                                jahr,
                                "vorschlaege",
                                mappe.vorschlaege().size())
                        : Text.von(
                                "chat.steuer.inhalt",
                                "jahr",
                                jahr,
                                "anzahl",
                                mappe.anzahl(),
                                "zeilen",
                                mappe.themen().stream()
                                        .map(thema -> Text.von(
                                                "chat.steuer.thema",
                                                "thema",
                                                name(thema.thema()),
                                                "anzahl",
                                                thema.belege().size(),
                                                "summe",
                                                String.format(Locale.GERMANY, "%,.2f €", thema.summe()),
                                                "ohne",
                                                thema.ohneBetrag()))
                                        .toList(),
                                "vorschlaege",
                                mappe.vorschlaege().size(),
                                "fehlt",
                                mappe.fehlende().size()),
                List.of());
    }

    private static Text name(Steuerthema thema) {
        return switch (thema) {
            case EINKOMMEN -> Text.von("steuer.thema.EINKOMMEN");
            case KAPITAL -> Text.von("steuer.thema.KAPITAL");
            case ARBEIT -> Text.von("steuer.thema.ARBEIT");
            case SPENDEN -> Text.von("steuer.thema.SPENDEN");
            case HANDWERKER -> Text.von("steuer.thema.HANDWERKER");
            case VERSICHERUNGEN -> Text.von("steuer.thema.VERSICHERUNGEN");
            case GESUNDHEIT -> Text.von("steuer.thema.GESUNDHEIT");
            case KINDER -> Text.von("steuer.thema.KINDER");
            case SONSTIGES -> Text.von("steuer.thema.SONSTIGES");
        };
    }

    private static Auskunft fehlende(Steuermappe mappe) {
        String jahr = Integer.toString(mappe.jahr());
        List<Fehlbeleg> alle = mappe.fehlende();
        if (alle.isEmpty()) {
            return auskunft(mappe, Text.von("chat.steuer.fehltNichts", "jahr", jahr), List.of());
        }
        List<Fehlbeleg> genannt = alle.subList(0, Math.min(alle.size(), GENANNT_HOECHSTENS));
        return auskunft(
                mappe,
                Text.von(
                        "chat.steuer.fehlt",
                        "jahr",
                        jahr,
                        "anzahl",
                        alle.size(),
                        "zeilen",
                        genannt.stream()
                                .map(eines -> Text.von(
                                        "chat.steuer.fehltZeile",
                                        "absender",
                                        eines.absender(),
                                        "titel",
                                        eines.dokument().titel(),
                                        "nummer",
                                        Long.toString(eines.dokument().nummer())))
                                .toList()),
                genannt);
    }

    private static Auskunft auskunft(Steuermappe mappe, Text text, List<Fehlbeleg> genannt) {
        return new Auskunft(
                text,
                genannt.stream().map(Fehlbeleg::dokument).toList(),
                List.of(),
                Sprungziel.STEUERMAPPE,
                new Steuerjahr(mappe.jahr()));
    }
}
