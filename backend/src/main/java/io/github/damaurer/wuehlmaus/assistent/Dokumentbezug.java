package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Nachricht;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Welches Dokument die Person meint. Fehlen beide Angaben, ist es das aus der vorigen Antwort.
 *
 * @param nummer wenn sie genannt ist
 * @param titel Wörter daraus
 */
record Dokumentbezug(@Nullable Long nummer, @Nullable String titel) {

    /** So viele nennt eine Rückfrage höchstens. */
    private static final int GENANNT_HOECHSTENS = 5;

    private static final String AUF = "[„“”\"»«‚‘']";
    static final String ZITAT = AUF + "[^„“”\"»«]+" + AUF;

    private static final Pattern NUMMER = Pattern.compile(
            "(?:(?:das|dem|des|die|der) )?(?:dokuments?|notiz|nr\\.?|nummer|#)(?:[ #]*(?:nr\\.?|nummer))?[ #]*(\\d{1,15})",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern VORIGES = Pattern.compile(
            "es|sie|ihn|das|dies|(?:das|dieses|dem|diesem|des|diesen|dieser|dies|den|die) (?:dokuments?|datei|notiz)",
            Pattern.CASE_INSENSITIVE);

    /** Davor steht nichts vom Titel. */
    private static final Pattern BEGLEITER = Pattern.compile(
            "^(?:(?:das|die|den|dem|der|des|mein\\w{0,2}|unser\\w{0,2}|dokument|datei|notiz|mit dem titel) )+",
            Pattern.CASE_INSENSITIVE);

    /** @param angabe fehlt, wenn die Person kein Dokument nennt */
    static Dokumentbezug aus(@Nullable String angabe) {
        if (angabe == null || VORIGES.matcher(angabe).matches()) {
            return new Dokumentbezug(null, null);
        }
        Matcher nummer = NUMMER.matcher(angabe);
        return nummer.matches()
                ? new Dokumentbezug(Long.valueOf(nummer.group(1)), null)
                : new Dokumentbezug(null, ohneZitat(BEGLEITER.matcher(angabe).replaceFirst("")));
    }

    static String ohneZitat(String text) {
        return text.matches(ZITAT) ? text.substring(1, text.length() - 1).strip() : text;
    }

    /**
     * Alle, die gemeint sein können und die die Person sehen darf.
     *
     * @param besitzer für Titel, wie bei {@link Dokumente#liste}
     */
    List<Dokument> finde(Dokumente dokumente, UUID ich, @Nullable UUID besitzer, @Nullable Nachricht vorige) {
        if (nummer != null) {
            try {
                return List.of(dokumente.finde(ich, nummer));
            } catch (NichtGefunden e) {
                return List.of();
            }
        }
        if (titel != null) {
            // Eines mehr, damit auffällt, dass es noch weitere gibt.
            return dokumente.mitTitel(ich, besitzer, titel, GENANNT_HOECHSTENS + 1);
        }
        List<Karte> karten = vorige == null ? List.of() : vorige.karten();
        List<Karte> quellen = karten.stream().filter(Karte::quelle).toList();
        return (quellen.isEmpty() ? karten : quellen)
                .stream().map(Karte::dokument).toList();
    }

    /** Titel gelten zuerst bei den eigenen Dokumenten und nur, wenn dort nichts passt, bei allen. */
    List<Dokument> findeEigeneZuerst(Dokumente dokumente, Auftrag auftrag) {
        List<Dokument> gemeint = finde(dokumente, auftrag.ich(), auftrag.ich(), auftrag.vorige());
        return gemeint.isEmpty() && titel != null ? finde(dokumente, auftrag.ich(), null, auftrag.vorige()) : gemeint;
    }

    static List<Dokument> genannt(List<Dokument> gemeint) {
        return gemeint.subList(0, Math.min(gemeint.size(), GENANNT_HOECHSTENS));
    }

    /** Nennt {@link #genannt}, damit sich die Person entscheiden kann. */
    static Text welches(List<Dokument> gemeint, String beispiel) {
        List<Text> dokumente = new ArrayList<>();
        for (Dokument dokument : genannt(gemeint)) {
            String nummer = Long.toString(dokument.nummer());
            dokumente.add(
                    dokument.pfad() == null
                            ? Text.von("chat.dokument.zeile", "nummer", nummer, "titel", dokument.titel())
                            : Text.von(
                                    "chat.dokument.zeileMitDatei",
                                    "nummer",
                                    nummer,
                                    "titel",
                                    dokument.titel(),
                                    "pfad",
                                    dokument.pfad()));
        }
        if (gemeint.size() > GENANNT_HOECHSTENS) {
            dokumente.add(Text.von("chat.dokument.weitere"));
        }
        return Text.von("chat.dokument.welches", "beispiel", beispiel, "dokumente", dokumente);
    }

    static Text unbekannt(String beispiel) {
        return Text.von("chat.dokument.unbekannt", "beispiel", beispiel);
    }
}
