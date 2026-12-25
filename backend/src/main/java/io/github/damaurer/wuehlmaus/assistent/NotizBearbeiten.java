package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Notizaktionen;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Ändert den Text einer Notiz oder löscht sie. Dokumente mit Datei fasst diese Funktion nicht an. */
@Component
class NotizBearbeiten implements Aendern {

    private static final String LOESCHBEISPIEL = "Lösche Notiz 12.";
    private static final String AENDERUNGSBEISPIEL = "Ändere Notiz 12 in: Der Fahrzeugbrief liegt bei der Bank.";

    private static final String NOTIZ = "(?:die |der |meine |diese |unsere )?notiz";

    /** Eine Nummer, der Titel in Anführungszeichen oder nach „über“, sonst die Notiz aus der vorigen Antwort. */
    private static final String WELCHE =
            NOTIZ + "(?<welche> (?:nr\\.? ?|nummer )?\\d{1,15}|(?: mit dem titel| über| zu| zum| zur)?" + " "
                    + Dokumentbezug.ZITAT + "| (?:über|zu|zum|zur) .+?)?";

    private static final List<Pattern> MUSTER_LOESCHEN = Auftrag.muster(
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "(?:lösche?|entferne?|vergiss) (?:bitte )?" + WELCHE
                    + "(?: bitte| wieder)*",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + WELCHE + " (?:bitte |wieder )?(?:löschen|entfernen|vergessen)");

    private static final Pattern MUSTER_AENDERN = Pattern.compile(
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "(?:ändere?|korrigiere?|berichtige?) (?:bitte )?" + WELCHE
                    + "(?:\\s*:\\s*|\\s+(?:in|auf|zu)(?:\\s*:\\s*|\\s+))(?<neu>.+)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);

    private final Dokumente dokumente;
    private final Notizaktionen.Aendern aendern;
    private final Notizaktionen.Loeschen loeschen;

    NotizBearbeiten(Dokumente dokumente, Notizaktionen.Aendern aendern, Notizaktionen.Loeschen loeschen) {
        this.dokumente = dokumente;
        this.aendern = aendern;
        this.loeschen = loeschen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                LOESCHBEISPIEL,
                AENDERUNGSBEISPIEL,
                "Lösche die Notiz",
                "Kannst du die Notiz „Fahrzeugbrief“ löschen?",
                "Vergiss die Notiz über den Fahrzeugbrief");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        for (Pattern muster : MUSTER_LOESCHEN) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                return bereiteVor(
                        auftrag,
                        treffer.group("welche"),
                        LOESCHBEISPIEL,
                        notiz -> loeschen.plane(auftrag.ich(), notiz));
            }
        }
        Matcher treffer = MUSTER_AENDERN.matcher(auftrag.wortlaut());
        if (!treffer.matches()) {
            return null;
        }
        String neu = Dokumentbezug.ohneZitat(treffer.group("neu").strip());
        if (neu.contains(Passwortfilter.ERSATZ)) {
            return new Vorbereitung(Text.von("chat.notiz.passwort"), null, List.of());
        }
        return bereiteVor(auftrag, treffer.group("welche"), AENDERUNGSBEISPIEL, notiz -> aendern.plane(notiz, neu));
    }

    private Vorbereitung bereiteVor(
            Auftrag auftrag, @Nullable String welche, String beispiel, Function<Dokument, Plan<?>> planen) {
        List<Dokument> gemeint = bezug(welche).findeEigeneZuerst(dokumente, auftrag).stream()
                .filter(dokument -> dokument.notiz() != null)
                .toList();
        if (gemeint.isEmpty()) {
            return new Vorbereitung(Text.von("chat.notiz.unbekannt", "beispiel", beispiel), null, List.of());
        }
        if (gemeint.size() > 1) {
            return new Vorbereitung(Dokumentbezug.welches(gemeint, beispiel), null, Dokumentbezug.genannt(gemeint));
        }
        try {
            // Ohne Karte der Notiz, denn die Änderung zeigt schon den ganzen Text. Nach dem Löschen verschwände mit ihr
            // auch die Nachricht.
            return new Vorbereitung(Text.von("chat.vorbereitet"), planen.apply(gemeint.getFirst()), List.of());
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.text(), null, gemeint);
        }
    }

    private static Dokumentbezug bezug(@Nullable String welche) {
        if (welche == null) {
            return Dokumentbezug.aus(null);
        }
        String angabe = welche.strip();
        return angabe.matches(".*\\d") && !angabe.contains(" ")
                ? Dokumentbezug.aus("Nr. " + angabe)
                : Dokumentbezug.aus(angabe.replaceFirst("(?i)^(?:mit dem titel|über|zu|zum|zur) ", ""));
    }
}
