package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Abrechnungsvergleich;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Preiserhoehung;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Vergleichsliste;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Vergleichsstelle;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Vergleichswert;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Sagt, was teurer geworden ist als im Vorjahr. Die Zahlen stehen in den Dokumenten, das LLM rechnet nichts. Lässt sich
 * zu etwas Bestimmtem nichts gegenüberstellen, bleibt es eine Frage an die Dokumente.
 */
@Component
class VergleicheZeigen implements Lesen {

    /** Die übrigen stehen auf der Seite. */
    private static final int GENANNT_HOECHSTENS = 5;

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private static final String VORJAHR = "(?:vorjahr|letzten jahr|vorigen jahr|vergangenen jahr|jahr davor)";
    private static final String TEURER = "(?:teurer|höher|gestiegen|erhöht)(?: geworden| worden)?";
    private static final String SEIT = "(?: (?:als (?:im )?(?:vorjahr|letztes jahr|voriges jahr)|(?:gegenüber|zu) dem "
            + VORJAHR + "|zum vorjahr|seit letztem jahr))?";

    private static final List<Pattern> ALLES = Auftrag.muster(
            "was ist (?:denn |alles |gerade |bei (?:mir|uns) )*" + TEURER + SEIT,
            "was hat sich (?:im vergleich |gegenüber |verglichen )?(?:zum|dem|mit dem) vorjahr (?:geändert|verändert)",
            Auftrag.BITTE
                    + "(?:öffne|zeige?)(?: mir| uns)?(?: bitte)? (?:den |einen )?vergleich (?:mit dem|zum) vorjahr(?: an)?");

    private static final List<Pattern> PREISE = Auftrag.muster(
            "(?:welche|gab es|gibt es)(?: denn| neue)* preiserhöhungen(?: (?:gab es|gibt es|habe ich|haben wir))?",
            "welche (?:meiner |unserer )?verträge (?:sind|wurden) " + TEURER + SEIT,
            Auftrag.BITTE + "(?:öffne|zeige?)(?: mir| uns)?(?: bitte)? (?:die |alle )?preiserhöhungen(?: an)?");

    private static final String ARTIKEL = "(?:die|der|das|den|dem|meine[nr]?|unsere[nr]?|unser|mein)";
    private static final List<Pattern> BESTIMMTES = Auftrag.muster(
            Auftrag.BITTE + "vergleiche? (?:mir )?(?:bitte )?(?:" + ARTIKEL + " )?(?<was>[\\p{L}-]{4,40})"
                    + " (?:mit|zu)(?:m| der| dem| denen)?(?: (?:vom|aus dem|im|des))? " + VORJAHR + "(?:e?s)?",
            "(?:ist|sind) (?:" + ARTIKEL + " )?(?<was>[\\p{L}-]{4,40}) (?:wieder |stark )?" + TEURER + SEIT);

    /** Was davon übrig bleibt, steht auch in anderen Zusammensetzungen: Heizkosten, Heizung. */
    private static final Pattern GRUNDWORT = Pattern.compile("(?:ab|be)?(?:rechnung|scheid|kosten|preis|gebühr|beitrag"
            + "|beiträge|vertrag|verträge|versicherung|verbrauch)(?:en|e|s)?$");

    private static final int STAMM_MINDESTENS = 3;

    /** Was zu einer Preiserhöhung oder einem Vergleich gehört, je Wert eine Zeile. */
    private record Zeile(List<Text> texte, List<Dokument> dokumente) {}

    private final Vergleiche vergleiche;

    VergleicheZeigen(Vergleiche vergleiche) {
        this.vergleiche = vergleiche;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Was ist teurer geworden?",
                "Was ist teurer als im Vorjahr?",
                "Welche Preiserhöhungen gab es?",
                "Welche Verträge sind teurer geworden?",
                "Zeig mir den Vergleich mit dem Vorjahr");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        boolean alles = auftrag.passtZu(ALLES);
        if (alles || auftrag.passtZu(PREISE)) {
            Vergleichsliste liste = vergleiche.liste(auftrag.ich(), Vorfilter.FUER_MICH);
            List<Zeile> zeilen = Stream.concat(
                            liste.preise().stream().map(VergleicheZeigen::zeile),
                            liste.abrechnungen().stream()
                                    .filter(vergleich -> alles && vergleich.auffaellig())
                                    .map(vergleich -> zeile(vergleich, wichtige(vergleich))))
                    .toList();
            return zeilen.isEmpty()
                    ? new Auskunft(
                            alles ? Text.von("chat.vergleich.nichts") : Text.von("chat.vergleich.keinePreise"),
                            List.of(),
                            List.of(),
                            Sprungziel.VERGLEICH)
                    : auskunft(
                            Text.von(
                                    "chat.vergleich.auffaellig",
                                    "anzahl",
                                    zeilen.size(),
                                    "gekuerzt",
                                    Boolean.toString(zeilen.size() > GENANNT_HOECHSTENS),
                                    "zeilen",
                                    texte(zeilen)),
                            zeilen);
        }
        return BESTIMMTES.stream()
                .map(muster -> muster.matcher(auftrag.text()))
                .filter(Matcher::matches)
                .findFirst()
                .map(treffer -> bestimmtes(auftrag, treffer.group("was")))
                .orElse(null);
    }

    private @Nullable Auskunft bestimmtes(Auftrag auftrag, String was) {
        String wort = was.toLowerCase(Locale.GERMAN).replace("neben", "betriebs");
        String ohne = GRUNDWORT.matcher(wort).replaceFirst("");
        String stamm = ohne.length() < STAMM_MINDESTENS ? wort : ohne;
        Vergleichsliste liste = vergleiche.liste(auftrag.ich(), Vorfilter.FUER_MICH);
        List<Zeile> zeilen = new ArrayList<>();
        for (Abrechnungsvergleich vergleich : liste.abrechnungen()) {
            Optional<Vergleichswert> wert = vergleich.werte().stream()
                    .filter(einer -> einer.name().toLowerCase(Locale.GERMAN).contains(stamm))
                    .findFirst()
                    .or(() -> vergleich
                                    .dokument()
                                    .titel()
                                    .toLowerCase(Locale.GERMAN)
                                    .contains(stamm)
                            ? vergleich.werte().stream()
                                    .filter(Vergleichswert::hauptwert)
                                    .findFirst()
                            : Optional.empty());
            wert.ifPresent(einer -> zeilen.add(zeile(vergleich, List.of(einer))));
        }
        liste.preise().stream()
                .filter(preis -> preis.name().toLowerCase(Locale.GERMAN).contains(stamm))
                .map(VergleicheZeigen::zeile)
                .forEach(zeilen::add);
        return zeilen.isEmpty()
                ? null
                : auskunft(Text.von("chat.vergleich.bestimmtes", "zeilen", texte(zeilen)), zeilen);
    }

    private static List<Text> texte(List<Zeile> zeilen) {
        return zeilen.stream()
                .limit(GENANNT_HOECHSTENS)
                .flatMap(zeile -> zeile.texte().stream())
                .toList();
    }

    private static Auskunft auskunft(Text text, List<Zeile> zeilen) {
        List<Zeile> genannte = zeilen.stream().limit(GENANNT_HOECHSTENS).toList();
        return new Auskunft(
                text,
                genannte.stream()
                        .map(zeile -> zeile.dokumente().getFirst())
                        .distinct()
                        .toList(),
                genannte.stream()
                        .flatMap(zeile -> zeile.dokumente().stream().skip(1))
                        .distinct()
                        .toList(),
                Sprungziel.VERGLEICH);
    }

    /** Die Summe und der Posten, der am stärksten abweicht: Er erklärt meist, warum. */
    private static List<Vergleichswert> wichtige(Abrechnungsvergleich vergleich) {
        Optional<Vergleichswert> summe = vergleich.wichtigster();
        Stream<Vergleichswert> posten = vergleich.werte().stream()
                .filter(wert -> wert.auffaellig() && !summe.equals(Optional.of(wert)))
                .sorted(Comparator.comparing(
                        wert -> wert.jetzt()
                                .wert()
                                .subtract(wert.vorher().wert())
                                .abs(),
                        Comparator.reverseOrder()))
                .limit(1);
        return Stream.concat(summe.stream(), posten).toList();
    }

    private static Zeile zeile(Abrechnungsvergleich vergleich, List<Vergleichswert> werte) {
        return new Zeile(
                werte.stream().map(wert -> text(vergleich, wert)).toList(),
                List.of(vergleich.dokument(), vergleich.vorgaenger()));
    }

    private static Text text(Abrechnungsvergleich vergleich, Vergleichswert wert) {
        return Text.von(
                "chat.vergleich.zeile",
                "titel",
                vergleich.dokument().titel(),
                "name",
                wert.name(),
                "jetzt",
                menge(wert.jetzt(), wert.einheit()),
                "vorher",
                menge(wert.vorher(), wert.einheit()),
                "aenderung",
                aenderung(wert.prozent()),
                "prozent",
                wert.prozent() == null ? 0 : Math.abs(wert.prozent()),
                "verschiedenLang",
                Boolean.toString(vergleich.verschiedenLang()),
                "dokument",
                Long.toString(wert.jetzt().dokument()),
                "vorgaenger",
                Long.toString(wert.vorher().dokument()));
    }

    private static Zeile zeile(Preiserhoehung preis) {
        return new Zeile(
                List.of(Text.von(
                        "chat.vergleich.preis",
                        "name",
                        preis.name(),
                        "jetzt",
                        menge(preis.jetzt(), "EUR"),
                        "vorher",
                        menge(preis.vorher(), "EUR"),
                        "prozent",
                        preis.prozent(),
                        "quelle",
                        preis.quelle().name(),
                        "tag",
                        TAG.format(preis.seit()))),
                List.of(preis.dokument()));
    }

    private static String aenderung(@Nullable Integer prozent) {
        return prozent == null ? "OHNE" : prozent == 0 ? "GLEICH" : prozent > 0 ? "MEHR" : "WENIGER";
    }

    private static String menge(Vergleichsstelle stelle, String einheit) {
        BigDecimal wert = stelle.wert();
        return einheit.equals("EUR")
                ? String.format(Locale.GERMANY, "%,.2f €", wert)
                : String.format(Locale.GERMANY, "%,." + Math.max(0, wert.scale()) + "f %s", wert, einheit);
    }
}
