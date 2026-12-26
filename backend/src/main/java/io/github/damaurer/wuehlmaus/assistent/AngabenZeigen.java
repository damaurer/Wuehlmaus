package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.AktuelleAngabe;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.Angabenwert;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Angabenstand;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Nennt die eigenen Angaben, etwa die Anschrift. Nach Nummern fragt {@link Sofortantwort} die Dokumente, dort steht
 * auch die Fundstelle.
 */
@Component
class AngabenZeigen implements Lesen {

    private static final String ANGABEN = "(?:angaben|stammdaten|persönlichen (?:angaben|daten))";

    private static final List<Pattern> ALLE = Auftrag.muster(
            Auftrag.BITTE + "(?:öffne|zeige?|nenne?)(?: mir)?(?: bitte)? meine " + ANGABEN + "(?: an)?",
            "welche (?:persönlichen )?(?:angaben|daten) (?:hast du|kennst du|gibt es) (?:von|über|zu) mir",
            "(?:was|wo) (?:sind|stehen|finde ich) meine " + ANGABEN);

    private static final List<Pattern> EINE = Auftrag.muster(
            "(?:wie|was) (?:lautet|ist|heißt) (?:noch ?mal |nochmal )?meine? (?:aktuelle |neue )?" + Angabenwort.SACHE,
            Auftrag.BITTE + "(?:zeige?|nenne?|sage?|gib)(?: mir)?(?: bitte)? meine?n? (?:aktuelle |neue )?"
                    + Angabenwort.SACHE + "(?: an)?");

    private final Stammdaten stammdaten;
    private final AktuelleAngaben angaben;

    AngabenZeigen(Stammdaten stammdaten, AktuelleAngaben angaben) {
        this.stammdaten = stammdaten;
        this.angaben = angaben;
    }

    @Override
    public List<String> beispiele() {
        return List.of("Zeig mir meine Angaben", "Öffne meine Stammdaten", "Welche Angaben hast du von mir?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        if (auftrag.passtZu(ALLE)) {
            List<Angabenstand> bekannt = stammdaten.stand(auftrag.ich()).stream()
                    .filter(stand -> stand.aktuell() != null)
                    .toList();
            return auskunft(
                    bekannt.isEmpty()
                            ? Text.von("chat.stammdaten.nichts")
                            : Text.von(
                                    "chat.stammdaten.liste",
                                    "zeilen",
                                    bekannt.stream().map(AngabenZeigen::zeile).toList()),
                    bekannt);
        }
        Stammdatenart art = EINE.stream()
                .map(muster -> muster.matcher(auftrag.text()))
                .filter(Matcher::matches)
                .map(treffer -> Angabenwort.art(treffer.group("sache")))
                .findFirst()
                .orElse(null);
        if (art == null || Faktfrage.aus(auftrag.text()) != null) {
            return null;
        }
        return eine(angaben.zu(auftrag.ich(), art));
    }

    private static @Nullable Auskunft eine(AktuelleAngabe angabe) {
        Angabenwert gilt = angabe.gilt();
        Text hinweis = angabe.hinweistext();
        if (gilt == null) {
            // Vielleicht findet die Suche mehr.
            return hinweis == null ? null : new Auskunft(hinweis, List.of(), dokumente(angabe), Sprungziel.ANGABEN);
        }
        Text text = gilt.bestaetigt()
                ? zeile(angabe.art(), gilt.wert(), false)
                : Text.von(
                        "chat.stammdaten.ausDokument",
                        "was",
                        angabe.art().text(),
                        "wert",
                        gilt.wert(),
                        "ungeprueft",
                        gilt.ungeprueft() ? "ja" : "nein");
        return new Auskunft(
                hinweis == null ? text : text.dann(hinweis),
                gilt.fund() == null ? List.of() : List.of(gilt.fund().dokument()),
                dokumente(angabe),
                Sprungziel.ANGABEN);
    }

    /** Woher die Werte im Hinweis stammen. */
    private static List<Dokument> dokumente(AktuelleAngabe angabe) {
        return angabe.andere().stream()
                .map(Angabenwert::fund)
                .filter(Objects::nonNull)
                .map(Fund::dokument)
                .distinct()
                .toList();
    }

    private static Auskunft auskunft(Text text, List<Angabenstand> genannt) {
        List<Dokument> dokumente = genannt.stream()
                .map(stand -> Objects.requireNonNull(stand.aktuell()).dokument())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        return new Auskunft(text, List.of(), dokumente, Sprungziel.ANGABEN);
    }

    private static Text zeile(Angabenstand stand) {
        return zeile(stand.art(), Objects.requireNonNull(stand.aktuell()).wert(), stand.abgelaufen());
    }

    private static Text zeile(Stammdatenart art, String wert, boolean abgelaufen) {
        return Text.von(
                "chat.stammdaten.zeile", "was", art.text(), "wert", wert, "abgelaufen", abgelaufen ? "ja" : "nein");
    }
}
