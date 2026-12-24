package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Faktantwort;
import io.github.damaurer.wuehlmaus.fakten.Angabenpruefung;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Bestätigt oder berichtigt den Wert, den die App gerade genannt hat. */
@Component
class AngabePruefen implements Aendern {

    private static final String BEISPIEL = "Berichtige die Steuernummer in 12/345/67890.";

    private static final String ANGABE =
            "(?:(?:die|den|das|diese|diesen|meine|unsere) )?(?:" + Faktfrage.SACHE + "|nummer|angabe|wert)";

    private static final List<Pattern> BESTAETIGEN = Auftrag.muster(
            Auftrag.BITTE + "bestätigen? (?:bitte )?" + ANGABE,
            "(?:ja,? )?" + ANGABE + " (?:stimmt|ist (?:richtig|korrekt))(?: so)?");

    private static final List<Pattern> BERICHTIGEN = Auftrag.muster(
            Auftrag.BITTE + "(?:berichtige|korrigiere|ändere) (?:bitte )?" + ANGABE + " (?:in|auf|zu) (?<neu>.*\\d.*)",
            "(?:nein,? )?" + ANGABE + " (?:lautet|ist) (?:richtig|eigentlich) (?<neu>.*\\d.*)");

    private final Faktenauskunft fakten;
    private final Angabenpruefung pruefung;

    AngabePruefen(Faktenauskunft fakten, Angabenpruefung pruefung) {
        this.fakten = fakten;
        this.pruefung = pruefung;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL, "Bestätige die Steuernummer", "Die Nummer stimmt so", "Korrigiere die IBAN auf DE12 3456");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        String neu = null;
        if (!auftrag.passtZu(BESTAETIGEN)) {
            neu = BERICHTIGEN.stream()
                    .map(muster -> muster.matcher(auftrag.text()))
                    .filter(Matcher::matches)
                    .map(treffer -> Dokumentbezug.ohneZitat(treffer.group("neu")))
                    .findFirst()
                    .orElse(null);
            if (neu == null) {
                return null;
            }
        }
        List<Faktantwort> genannte = auftrag.vorige() == null
                ? List.of()
                : auftrag.vorige().fakten().stream()
                        .filter(fakt -> !fakt.weiterer())
                        .toList();
        if (genannte.size() != 1) {
            return new Vorbereitung(Text.von("chat.angabe.welche"), null, List.of());
        }
        Fund fund = fakten.fund(auftrag.ich(), genannte.getFirst().angabe());
        if (fund == null) {
            return new Vorbereitung(Text.von("chat.angabe.welche"), null, List.of());
        }
        try {
            return new Vorbereitung(
                    Text.von("chat.vorbereitet"),
                    pruefung.plane(fund, neu == null ? fund.angabe().wert() : neu),
                    List.of(fund.dokument()));
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.text(), null, List.of(fund.dokument()));
        }
    }
}
