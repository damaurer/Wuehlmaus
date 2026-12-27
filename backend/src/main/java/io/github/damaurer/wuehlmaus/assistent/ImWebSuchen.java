package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Nachschlagen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.websuche.Websuche;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Macht aus „Suche im Web nach …“ eine Karte mit dem Suchtext. Er entsteht nur aus den Worten der Person. Nennt sie ein
 * Dokument, kommen dessen Art und Kategorie dazu und sonst nichts daraus.
 */
@Component
class ImWebSuchen implements Nachschlagen {

    private static final String BEISPIEL = "Suche im Web nach Elterngeld";

    private static final String DOKUMENT_BEISPIEL = "Suche im Web nach Einspruch zu Dokument 12";

    private static final String IM_WEB = "(?:im|in dem|ins|in das|übers?) (?:internet|web|netz)";
    private static final String HOEFLICH = "(?: (?:mir|uns|doch|bitte|mal|einmal|kurz|nochmal|noch mal))*";
    private static final String SUCHE =
            "(?:suche?|such|schaue?|schau|sieh|recherchiere?|finde?|gucke?|guck|schlage?|schlag)" + HOEFLICH;
    private static final String SUCHEN =
            "(?:suchen|nachschlagen|nachsehen|nachschauen|recherchieren|schauen|finden|gucken|nachgucken)";
    private static final String NACH = "(?::|(?: (?:nach|zu|zum|zur|über|wegen))?)";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            // Suche im Web nach …
            Auftrag.BITTE + SUCHE + " " + IM_WEB + "(?: nach)?(?:" + NACH + " (?<was>.+))?",
            Auftrag.BITTE + SUCHE + " online(?:: ?| (?:nach|zu|über|wegen) )(?<was>.+)",
            // Suche … im Web, Schlag … im Internet nach
            Auftrag.BITTE + SUCHE + "(?: (?:nach|zu|über))? (?<was>.+?) (?:" + IM_WEB + "|online)(?: nach)?",
            // Kannst du … im Internet nachschlagen
            Auftrag.BITTE + "(?:mir |uns |bitte |mal )*(?:(?:nach|zu|über) )?(?<was>.+?) (?:" + IM_WEB + "|online) "
                    + SUCHEN,
            // Kannst du im Internet nach … suchen
            Auftrag.BITTE + "(?:mir |uns |bitte |mal )*(?:" + IM_WEB + "|online)(?: (?:nach|zu|über))? (?<was>.+) "
                    + SUCHEN,
            Auftrag.BITTE + "goog(?:le|el|ele)" + HOEFLICH + NACH + " (?<was>.+)",
            Auftrag.BITTE + "(?:mir |bitte |mal )*(?<was>.+?) googeln",
            "web-?suche(?:: ?| (?:nach|zu|über) )(?<was>.+)",
            "was (?:steht|findest du|findet man|findet sich) " + IM_WEB + " (?:zu|zum|zur|über) (?<was>.+)",
            "was sagt das (?:internet|web|netz) (?:zu|zum|zur|über) (?<was>.+)");

    /** Dann geht es um die vorige Frage. */
    private static final Pattern VORIGES =
            Pattern.compile("(?iu)(?:das|es|dies|danach|dazu|darüber|davon|die (?:letzte |vorige )?frage)");

    private static final Pattern ZU_DOKUMENT =
            Pattern.compile("(?iu)(?:(?<was>.*?) )?(?:zu|zum|zur|für|über|aus|von|nach)? ?"
                    + "(?<dokument>(?:(?:das|dem|des|der) )?(?:dokuments?|notiz)(?: nr\\.?| nummer)?[ #]*\\d{1,15}"
                    + "|(?:dieses|diesem|dieser|dem|das) (?:dokuments?|notiz|datei))");

    private record Art(@Nullable String art, @Nullable String kategorie) {}

    private final Websuche websuche;
    private final Dokumente dokumente;
    private final JdbcClient jdbc;

    ImWebSuchen(Websuche websuche, Dokumente dokumente, JdbcClient jdbc) {
        this.websuche = websuche;
        this.dokumente = dokumente;
        this.jdbc = jdbc;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Suche das im Web",
                "Such im Internet nach der Kündigungsfrist für Mietwohnungen",
                "Kannst du die Öffnungszeiten vom Wertstoffhof im Internet nachschlagen?",
                "Kannst du im Internet nach Fördermitteln für Wärmepumpen suchen?",
                "Schlag das bitte im Internet nach",
                "Google mal Pendlerpauschale 2026",
                "Websuche: Zählerstand melden",
                "Was steht im Internet über Rundfunkbeitrag?",
                "Suche online nach Kindergeld");
    }

    @Override
    public @Nullable Websuchvorschlag schlageVor(Auftrag auftrag) {
        String was = gesucht(auftrag.text());
        if (was == null) {
            return null;
        }
        if (!websuche.eingerichtet()) {
            boolean verwalter = jdbc.sql("select rolle = 'verwalter' from person where id = ?")
                    .param(auftrag.ich())
                    .query(Boolean.class)
                    .single();
            return verwalter
                    ? new Websuchvorschlag(
                            Text.von("chat.websuche.nichtEingerichtet"), null, Sprungziel.WEBSUCHE, List.of())
                    : nurText(Text.von("chat.websuche.nichtEingerichtetVerwalter"), List.of());
        }
        if (was.isEmpty() || VORIGES.matcher(was).matches()) {
            was = auftrag.vorigeFrage() == null ? "" : Auftrag.einzeilig(auftrag.vorigeFrage());
            String davor = gesucht(was);
            was = davor == null ? was : VORIGES.matcher(davor).matches() ? "" : davor;
        }
        List<Dokument> genannt = List.of();
        Matcher zu = ZU_DOKUMENT.matcher(was);
        if (zu.matches()) {
            genannt = Dokumentbezug.aus(zu.group("dokument")).findeEigeneZuerst(dokumente, auftrag);
            if (genannt.size() != 1) {
                return genannt.isEmpty()
                        ? nurText(Dokumentbezug.unbekannt(DOKUMENT_BEISPIEL), List.of())
                        : nurText(Dokumentbezug.welches(genannt, DOKUMENT_BEISPIEL), Dokumentbezug.genannt(genannt));
            }
            was = zu.group("was") == null ? "" : zu.group("was");
            was = (VORIGES.matcher(was).matches() ? "" : was) + " " + artUndKategorie(genannt.getFirst());
        }
        was = Passwortfilter.ohneErsatz(was).replaceAll("\\s+", " ").strip();
        return was.isEmpty()
                ? nurText(Text.von("chat.websuche.was", "beispiel", BEISPIEL), genannt)
                : new Websuchvorschlag(Text.von("chat.websuche.karte"), was, null, genannt);
    }

    /** @return leer, wenn die Nachricht nicht sagt, wonach, und {@code null}, wenn sie etwas anderes will */
    private static @Nullable String gesucht(String nachricht) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(nachricht);
            if (treffer.matches()) {
                return treffer.group("was") == null
                        ? ""
                        : Dokumentbezug.ohneZitat(treffer.group("was").strip());
            }
        }
        return null;
    }

    /** Nicht der Titel, der Absender oder der Text: Darin steht oft, um wen es geht. */
    private String artUndKategorie(Dokument dokument) {
        Art art = jdbc.sql("""
                        select t.name as art, k.name as kategorie
                          from dokument d left join dokumenttyp t on t.id = d.dokumenttyp_id
                          left join kategorie k on k.id = d.kategorie_id
                         where d.id = ?
                        """).param(dokument.id()).query(Art.class).single();
        return (art.art() == null ? "" : art.art()) + " " + (art.kategorie() == null ? "" : art.kategorie());
    }

    private static Websuchvorschlag nurText(Text text, List<Dokument> genannt) {
        return new Websuchvorschlag(text, null, null, genannt);
    }
}
