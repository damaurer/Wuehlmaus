package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Abheften;
import io.github.damaurer.wuehlmaus.dokumente.Abheften.Abheftliste;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalzustand;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** „Ich habe die drei Briefe abgeheftet“: Das Papier liegt dort, wohin es gehört, oder es ist vernichtet. */
@Component
class AbheftenImChat implements Chatfunktion.Aendern {

    private static final String BEISPIEL = "Ich habe Dokument 12 abgeheftet.";

    /** Womit jemand mehrere Blätter meint. */
    static final String PAPIER =
            "(?:briefe?|dokumente?|papiere?|blatt|blätter|unterlagen?|schreiben|sachen|originale?|scans?)";

    private static final String JETZT = "(?:(?:jetzt|schon|gerade|eben|heute|alle|bereits|inzwischen) )*";
    private static final String TAT =
            "(?:(?<abgeheftet>abgeheftet|eingeheftet|abgelegt|einsortiert)" + "|vernichtet|geschreddert|weggeworfen)";

    /** Das sagt niemand über etwas anderes als Papier. */
    private static final Pattern EINDEUTIG = Pattern.compile("abgeheftet|eingeheftet", Pattern.CASE_INSENSITIVE);

    private static final List<Pattern> MUSTER = Auftrag.muster(
            "(?:(?:ich|wir) hab(?:e|en)?|hab(?:e|en)? (?!ich |wir |du )) ?" + JETZT + "(?<was>.+?) " + JETZT + TAT,
            Auftrag.KEINE_FRAGE + "(?<was>.+?) (?:ist|sind) " + JETZT + TAT);

    /** Alles, was in der Liste steht. */
    private static final Pattern ALLES = Pattern.compile("(?:alles|sie alle|(?:alle|sämtliche)(?: " + PAPIER + ")?)");

    /** „Die drei Briefe“, „beide“, „die Briefe“, „sie“ */
    private static final Pattern MEHRERE = Pattern.compile(
            "(?:(?:die|alle|diese|meine) )?(?:(?<zahl>beiden?|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|\\d{1,3})(?: "
                    + PAPIER
                    + ")?|(?<ohne>briefe|dokumente|papiere|blätter|unterlagen|originale|scans))|(?<sie>sie|die)");

    private static final Map<String, Integer> ZAHLEN = Map.ofEntries(
            Map.entry("beide", 2),
            Map.entry("beiden", 2),
            Map.entry("zwei", 2),
            Map.entry("drei", 3),
            Map.entry("vier", 4),
            Map.entry("fünf", 5),
            Map.entry("sechs", 6),
            Map.entry("sieben", 7),
            Map.entry("acht", 8),
            Map.entry("neun", 9),
            Map.entry("zehn", 10));

    /** Mehr passt nicht auf eine Karte, die noch jemand liest. */
    private static final int KARTE_HOECHSTENS = 20;

    private final Dokumente dokumente;
    private final Abheften abheften;

    AbheftenImChat(Dokumente dokumente, Abheften abheften) {
        this.dokumente = dokumente;
        this.abheften = abheften;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Ich habe die drei Briefe abgeheftet",
                "Ich habe alles abgeheftet",
                "Die Briefe sind abgeheftet",
                "Dokument 12 ist jetzt abgeheftet",
                "Ich habe Dokument 12 geschreddert");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                Originalzustand zustand =
                        treffer.group("abgeheftet") == null ? Originalzustand.VERNICHTET : Originalzustand.BESTAETIGT;
                String was = treffer.group("was");
                return ALLES.matcher(klein(was)).matches()
                                || MEHRERE.matcher(klein(was)).matches()
                        ? ausDerListe(auftrag, klein(was), zustand)
                        : einzelnes(auftrag, was, zustand);
            }
        }
        return null;
    }

    /** Zuerst zählt, was die App gerade gezeigt hat. Passt die Zahl nicht, fragt sie nach, statt zu raten. */
    private Vorbereitung ausDerListe(Auftrag auftrag, String was, Originalzustand zustand) {
        Abheftliste liste = abheften.liste(auftrag.ich(), Vorfilter.FUER_MICH);
        List<Dokument> offen = liste.dokumente();
        if (offen.isEmpty()) {
            return nurText(Text.von("chat.abheften.nichts"));
        }
        List<Dokument> gezeigt = new Dokumentbezug(null, null)
                .finde(dokumente, auftrag.ich(), auftrag.ich(), auftrag.vorige()).stream()
                        .filter(AbheftenImChat::fehltNoch)
                        .toList();
        List<Dokument> gemeint = offen;
        if (!ALLES.matcher(was).matches()) {
            Matcher mehrere = MEHRERE.matcher(was);
            String zahl = mehrere.matches() ? mehrere.group("zahl") : null;
            if (zahl != null) {
                int anzahl = ZAHLEN.containsKey(zahl) ? ZAHLEN.get(zahl) : Integer.parseInt(zahl);
                gemeint = gezeigt.size() == anzahl ? gezeigt : liste.anzahl() == anzahl ? offen : List.of();
            } else if (!gezeigt.isEmpty()) {
                gemeint = gezeigt;
            }
        }
        if (gemeint.isEmpty()) {
            return welche(auftrag);
        }
        if (gemeint == offen && liste.anzahl() > KARTE_HOECHSTENS || gemeint.size() > KARTE_HOECHSTENS) {
            return nurText(Text.von("chat.abheften.zuViele", "anzahl", liste.anzahl()));
        }
        return karte(gemeint, zustand);
    }

    private @Nullable Vorbereitung einzelnes(Auftrag auftrag, String was, Originalzustand zustand) {
        Dokumentbezug bezug =
                Dokumentbezug.aus(was.replaceFirst("(?i)^(?:das )?(?:original|papier) (?:von |vom )", ""));
        List<Dokument> gemeint = bezug.findeEigeneZuerst(dokumente, auftrag).stream()
                .filter(dokument -> dokument.notiz() == null)
                .toList();
        if (gemeint.isEmpty()) {
            if (bezug.titel() == null) {
                return nurText(Dokumentbezug.unbekannt(BEISPIEL));
            }
            // „Ich habe die Prüfung abgelegt“ meint kein Papier, „beide Kontoauszüge abgeheftet“ schon.
            return EINDEUTIG.matcher(auftrag.text()).find() ? welche(auftrag) : null;
        }
        if (gemeint.size() > 1) {
            List<Dokument> offene =
                    gemeint.stream().filter(AbheftenImChat::fehltNoch).toList();
            if (offene.size() != 1) {
                return new Vorbereitung(Dokumentbezug.welches(gemeint, BEISPIEL), null, Dokumentbezug.genannt(gemeint));
            }
            gemeint = offene;
        }
        Dokument dokument = gemeint.getFirst();
        Originalzustand jetzt = dokument.original().zustand();
        if (jetzt == zustand) {
            return new Vorbereitung(Papieroriginale.satz(dokument.titel(), dokument.original()), null, gemeint);
        }
        if (zustand == Originalzustand.BESTAETIGT && !fehltNoch(dokument)) {
            return new Vorbereitung(Text.von("chat.abheften.ohneOrt", "titel", dokument.titel()), null, gemeint);
        }
        return karte(gemeint, zustand);
    }

    /** Sagt, wie viele es sind, und bittet um die Nummer. */
    private Vorbereitung welche(Auftrag auftrag) {
        long anzahl = abheften.liste(auftrag.ich(), Vorfilter.FUER_MICH).anzahl();
        return nurText(
                anzahl == 0
                        ? Dokumentbezug.unbekannt(BEISPIEL)
                        : Text.von("chat.abheften.andereAnzahl", "anzahl", anzahl, "beispiel", BEISPIEL));
    }

    private Vorbereitung karte(List<Dokument> gemeint, Originalzustand zustand) {
        return new Vorbereitung(Text.von("chat.vorbereitet"), abheften.plane(gemeint, zustand), gemeint);
    }

    /** Es gehört an einen Ort, und niemand hat gesagt, dass es dort liegt. */
    private static boolean fehltNoch(Dokument dokument) {
        Originalzustand zustand = dokument.original().zustand();
        return zustand == Originalzustand.VORGESCHLAGEN || zustand == Originalzustand.ZUGEWIESEN;
    }

    private static Vorbereitung nurText(Text text) {
        return new Vorbereitung(text, null, List.of());
    }

    private static String klein(String text) {
        return text.strip().toLowerCase(Locale.GERMAN);
    }
}
