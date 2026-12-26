package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.einordnung.Datumsangaben;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Kauf;
import io.github.damaurer.wuehlmaus.kaeufe.Kaufaktion;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** „Die Garantie für die Waschmaschine läuft bis 16.02.2027“ und „Dokument 12 ist kein Kauf“. */
@Component
class KaufImChat implements Chatfunktion.Aendern {

    private static final String BEISPIEL = "Die Garantie für Dokument 12 läuft bis 16.02.2027.";

    private static final String KAEUFE = "(?:(?:die|den|meine|meinen|unsere|unseren) )?käufen?";
    private static final String BIS = " (?:bis|auf|am) (?:zum |den )?(?<tag>[\\d.]*\\d[^,]{0,20}?)";

    private static final List<Pattern> GARANTIE = Auftrag.muster(
            Auftrag.KEINE_FRAGE + "die garantie (?:für|auf|von|zu) (?<was>.+?) (?:läuft|geht|gilt|endet|ist)(?: noch)?"
                    + BIS + "(?: ab)?",
            Auftrag.KEINE_FRAGE + "(?:auf )?(?<was>.+?) (?:hat|haben wir|habe ich)(?: noch)? garantie" + BIS,
            Auftrag.BITTE
                    + "(?:trage?|notiere?|setze?|ändere?) (?:die |das |den )?garantie(?:ende)? (?:für|auf|von|bei|zu) "
                    + "(?<was>.+?)" + BIS + "(?: ein)?",
            Auftrag.BITTE + "(?:trage?|notiere?|setze?) (?:für|bei|zu) (?<was>.+?) (?:die |das )?garantie(?:ende)?"
                    + BIS + "(?: ein)?");

    private static final List<Pattern> HINEIN = Auftrag.muster(
            Auftrag.BITTE + "(?:nimm|nehme?) (?<was>.+?) (?:in|zu|bei) " + KAEUFE + " auf",
            Auftrag.BITTE + "füge? (?<was>.+?) (?:zu )?" + KAEUFE + " hinzu",
            Auftrag.KEINE_FRAGE + "(?<was>.+?) ist (?:doch )?ein kauf");

    private static final List<Pattern> HERAUS = Auftrag.muster(
            Auftrag.BITTE + "(?:nimm|nehme?|entferne?|lösche?|streiche?) (?<was>.+?) (?:wieder )?aus " + KAEUFE
                    + "(?: raus| heraus)?",
            Auftrag.KEINE_FRAGE + "(?<was>.+?) ist kein kauf",
            Auftrag.KEINE_FRAGE + "(?<was>.+?) gehört nicht zu " + KAEUFE);

    private final Dokumente dokumente;
    private final Kaufbezug kaeufe;
    private final Kaufaktion aktion;

    KaufImChat(Dokumente dokumente, Kaufbezug kaeufe, Kaufaktion aktion) {
        this.dokumente = dokumente;
        this.kaeufe = kaeufe;
        this.aktion = aktion;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Trag die Garantie für Dokument 12 bis 16.02.2027 ein",
                "Dokument 12 hat noch Garantie bis 16.02.2027",
                "Nimm Dokument 12 in die Käufe auf",
                "Dokument 12 ist kein Kauf",
                "Nimm Dokument 12 aus den Käufen");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        Matcher garantie = treffer(auftrag, GARANTIE);
        if (garantie != null) {
            Set<LocalDate> tage = Datumsangaben.in(garantie.group("tag"));
            if (tage.size() != 1) {
                return new Vorbereitung(Text.von("fakt.fehler.datum"), null, List.of());
            }
            LocalDate bis = tage.iterator().next();
            return bereiteVor(auftrag, garantie.group("was"), beleg -> aktion.planeGarantie(beleg, bis));
        }
        Matcher heraus = treffer(auftrag, HERAUS);
        if (heraus != null) {
            return bereiteVor(auftrag, heraus.group("was"), beleg -> aktion.planeKauf(beleg, false));
        }
        Matcher hinein = treffer(auftrag, HINEIN);
        return hinein == null ? null : bereiteVor(auftrag, hinein.group("was"), beleg -> aktion.planeKauf(beleg, true));
    }

    private static @Nullable Matcher treffer(Auftrag auftrag, List<Pattern> alle) {
        return alle.stream()
                .map(muster -> muster.matcher(auftrag.text()))
                .filter(Matcher::matches)
                .findFirst()
                .orElse(null);
    }

    private Vorbereitung bereiteVor(Auftrag auftrag, String was, Function<Dokument, Plan<?>> plan) {
        Dokumentbezug bezug = Dokumentbezug.aus(was);
        List<Dokument> gemeint = bezug.titel() == null
                ? List.of()
                : kaeufe.finde(auftrag, was).stream().map(Kauf::beleg).toList();
        if (gemeint.isEmpty()) {
            gemeint = bezug.findeEigeneZuerst(dokumente, auftrag);
        }
        if (gemeint.isEmpty()) {
            return new Vorbereitung(Dokumentbezug.unbekannt(BEISPIEL), null, List.of());
        }
        if (gemeint.size() > 1) {
            return new Vorbereitung(Dokumentbezug.welches(gemeint, BEISPIEL), null, Dokumentbezug.genannt(gemeint));
        }
        try {
            return new Vorbereitung(Text.von("chat.vorbereitet"), plan.apply(gemeint.getFirst()), gemeint);
        } catch (Abgelehnt e) {
            return new Vorbereitung(Text.von("kauf.fehler.tag"), null, gemeint);
        }
    }
}
