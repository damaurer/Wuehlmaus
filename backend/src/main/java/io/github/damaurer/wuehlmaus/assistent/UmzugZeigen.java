package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsempfaenger;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsliste;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Sagt, wer von einem Umzug oder einer neuen Bankverbindung noch nichts weiß. Schreiben entstehen nur auf der Seite. */
@Component
class UmzugZeigen implements Lesen {

    /** Die übrigen stehen auf der Seite. */
    private static final int GENANNT_HOECHSTENS = 8;

    private static final String ANGABE =
            "(?:neue[rn]? )?(?:anschrift|adresse|bankverbindung|iban|kontonummer|bankdaten|kontodaten)";
    private static final String WANN = "(?: (?:bald|demnächst|jetzt|nächsten? (?:woche|monat|jahr)|im \\p{L}+))?";
    private static final String MITTEILEN = "(?: alles| noch)*(?: (?:mitteilen|sagen|melden|geben|schicken))";

    private static final List<Pattern> ZEIGEN = Auftrag.muster(
            "(?:ich ziehe|wir ziehen)" + WANN + " um",
            "(?:ich bin|wir sind)" + WANN + " umgezogen",
            "(?:ich habe|ich bekomme|wir haben)" + WANN
                    + " eine neue (?:anschrift|adresse|bankverbindung|iban|kontonummer)",
            "(?:ich habe|ich bekomme)" + WANN + " ein neues (?:giro)?konto",
            "wem (?:muss|soll|sollte) ich (?:alles |noch )*(?:(?:meine|die) " + ANGABE
                    + "|(?:meinen|den|vom|von meinem) umzug|von (?:meiner|der) " + ANGABE + ")" + MITTEILEN,
            "wer muss (?:alles |noch )*(?:von |über )(?:(?:meinem|meinen|dem|den) umzug|(?:meiner|meine|der|die) "
                    + ANGABE + ") (?:erfahren|wissen|bescheid wissen|informiert werden)",
            "wer (?:weiß|kennt) (?:noch |bisher )?(?:nichts? |nicht )?(?:von )?(?:meinem umzug|(?:meiner|meine) "
                    + ANGABE + ")(?: noch)?(?: nicht)?",
            Auftrag.BITTE + "(?:öffne|zeige?)(?: mir)?(?: bitte)? (?:die |meine )?umzugsliste(?: an)?",
            "(?:meine |die )?umzugsliste");

    private final Mitteilungen mitteilungen;

    UmzugZeigen(Mitteilungen mitteilungen) {
        this.mitteilungen = mitteilungen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Ich ziehe um",
                "Ich habe eine neue Bankverbindung",
                "Wem muss ich meine neue Adresse mitteilen?",
                "Wer muss von meinem Umzug erfahren?",
                "Wer weiß noch nichts von meiner neuen Bankverbindung?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        if (!auftrag.passtZu(ZEIGEN)) {
            return null;
        }
        return new Auskunft(antwort(mitteilungen.zeige(auftrag.ich())), List.of(), List.of(), Sprungziel.UMZUG);
    }

    private static Text antwort(Mitteilungsliste liste) {
        if (liste.wechsel() == null) {
            return Text.von("chat.umzug.keiner");
        }
        List<Mitteilungsempfaenger> offene =
                liste.empfaenger().stream().filter(Mitteilungsempfaenger::offen).toList();
        List<Text> sichere = offene.stream()
                .filter(Mitteilungsempfaenger::sicher)
                .map(einer -> Text.von("chat.umzug.empfaenger", "name", einer.name()))
                .toList();
        int vermutete = offene.size() - sichere.size();
        if (sichere.isEmpty()) {
            return Text.von("chat.umzug.alle", "vielleicht", vermutete);
        }
        return Text.von(
                "chat.umzug.offen",
                "anzahl",
                sichere.size(),
                "zeilen",
                sichere.stream().limit(GENANNT_HOECHSTENS).toList(),
                "weitere",
                Math.max(0, sichere.size() - GENANNT_HOECHSTENS),
                "vielleicht",
                vermutete);
    }
}
