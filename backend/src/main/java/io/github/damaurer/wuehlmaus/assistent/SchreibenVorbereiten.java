package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Springen;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Schreibenziel;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Kauf;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertrag;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertragseinzelheiten;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * „Kündige den Stromvertrag“ führt zum fertigen Entwurf. Dort prüft ihn die Person. Von hier aus wird nichts gekündigt und
 * nichts verschickt.
 */
@Component
class SchreibenVorbereiten implements Springen {

    private static final String BEISPIEL = "Kündige den Vertrag in Dokument 12";

    private static final String REKLAMATIONSBEISPIEL = "Schreib eine Reklamation zu Dokument 12";

    private static final String AENDERUNGSBEISPIEL = "Schreib eine Änderungsmitteilung zu Dokument 12";

    private static final String BITTE = Auftrag.KEINE_FRAGE + Auftrag.BITTE;

    /** Hier muss die Bitte dastehen. „Bis wann kann ich den Vertrag kündigen“ ist eine Frage. */
    private static final String AUSDRUECKLICH =
            "(?:kannst du|könntest du|würdest du|ich möchte|ich will|bitte)(?: bitte)? ";

    private static final String WAS = "(?<was>(?!ich\\b|mir\\b|wissen\\b)[^,:?]{1,100}?)";

    private static final String VERFASSE =
            "(?:schreibe?|erstelle?|verfasse?|mache?|bereite?|formuliere?|setze?)(?: mir| uns)?(?: bitte)? "
                    + "(?:(?:eine|die|meine) )?";

    private static final String WOZU =
            "(?: (?:für|zu|zur|zum|von|vom|des|der|wegen|gegen|an|in|bei) " + WAS + ")?(?: vor| auf)?";

    private static final Map<Schreibenart, List<Pattern>> MUSTER = new EnumMap<>(Map.of(
            Schreibenart.KUENDIGUNG,
            Auftrag.muster(
                    BITTE + "kündige?(?: bitte)? " + WAS + "(?: bitte)?",
                    AUSDRUECKLICH + WAS + " kündigen",
                    BITTE + VERFASSE + "kündigung" + WOZU),
            Schreibenart.REKLAMATION,
            Auftrag.muster(
                    BITTE + "(?:reklamiere?|beanstande?)(?: bitte)? " + WAS + "(?: bitte)?",
                    AUSDRUECKLICH + WAS + " (?:reklamieren|beanstanden)",
                    BITTE + VERFASSE + "(?:reklamation|beanstandung|beschwerde)" + WOZU),
            Schreibenart.AENDERUNG,
            Auftrag.muster(
                    BITTE + "(?:teile?|melde?)(?: bitte)? " + WAS
                            + " (?:meine|unsere) neue (?:anschrift|adresse|bankverbindung|iban|kontonummer)(?: mit)?",
                    BITTE + VERFASSE + "(?:änderungsmitteilung|adressänderung|anschriftenänderung)" + WOZU)));

    /** „den Vertrag in Dokument 12“ */
    private static final Pattern IN_DOKUMENT = Pattern.compile(
            "(?:.{0,80} )?(?:in|aus|zu|von) ((?:dem )?(?:dokument|notiz) .{1,20})", Pattern.CASE_INSENSITIVE);

    /** Sagt nichts darüber, welcher Vertrag gemeint ist. */
    private static final Pattern FUELLWORT = Pattern.compile(
            "(?iU)(?:der|die|das|dem|den|des|mein\\w{0,2}|unser\\w{0,2}|dies\\w{0,2}|es|ihn|sie|bei|beim|mit|von|vom|für|zu|zum"
                    + "|zur|an|in|und|firma|vertrag|vertrags|vertrages|verträge|abo|abonnement)");

    private static final Pattern VERTRAGSWORT = Pattern.compile("(?iU)(?<=\\p{L}{3})s?-?(?:vertrags?|abo|abonnement)$");

    private final Vertraege vertraege;
    private final Dokumente dokumente;
    private final Kaufbezug kaeufe;

    SchreibenVorbereiten(Vertraege vertraege, Dokumente dokumente, Kaufbezug kaeufe) {
        this.kaeufe = kaeufe;
        this.vertraege = vertraege;
        this.dokumente = dokumente;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Kündige den Stromvertrag",
                "Ich möchte meinen Handyvertrag kündigen",
                "Bereite die Kündigung für das Fitnessstudio vor",
                REKLAMATIONSBEISPIEL,
                "Reklamiere die Rechnung vom Baumarkt",
                "Teile den Stadtwerken meine neue Anschrift mit",
                "Schreib eine Änderungsmitteilung an die Versicherung");
    }

    @Override
    public @Nullable Hinweis zeigeWeg(Auftrag auftrag) {
        for (var eines : MUSTER.entrySet()) {
            for (Pattern muster : eines.getValue()) {
                Matcher treffer = muster.matcher(auftrag.text());
                if (treffer.matches()) {
                    return zeigeWeg(auftrag, eines.getKey(), treffer.group("was"));
                }
            }
        }
        return null;
    }

    private Hinweis zeigeWeg(Auftrag auftrag, Schreibenart art, @Nullable String gesagt) {
        String was = gesagt;
        if (gesagt != null) {
            Matcher dokument = IN_DOKUMENT.matcher(gesagt);
            was = dokument.matches() ? dokument.group(1) : gesagt;
        }
        UUID ich = auftrag.ich();
        Dokumentbezug bezug = Dokumentbezug.aus(was);
        List<String> woerter = was == null || bezug.nummer() != null ? List.of() : woerter(was);
        List<Dokument> gemeint;
        if (bezug.nummer() != null || woerter.isEmpty()) {
            gemeint = bezug.nummer() != null || auftrag.vorige() != null
                    ? new Dokumentbezug(bezug.nummer(), null).findeEigeneZuerst(dokumente, auftrag)
                    : List.of();
        } else {
            // „Reklamiere die Waschmaschine“ meint ihren Beleg und nicht die Anleitung.
            gemeint = art == Schreibenart.REKLAMATION && was != null
                    ? kaeufe.finde(auftrag, was).stream().map(Kauf::beleg).toList()
                    : List.of();
            if (gemeint.isEmpty()) {
                gemeint = passendeVertraege(ich, woerter);
            }
            if (gemeint.isEmpty() && art != Schreibenart.KUENDIGUNG) {
                gemeint = bezug.findeEigeneZuerst(dokumente, auftrag);
            }
        }
        if (art == Schreibenart.KUENDIGUNG) {
            gemeint = gemeint.stream()
                    .flatMap(dokument -> vertraege.finde(ich, dokument.nummer()).stream())
                    .map(Vertragseinzelheiten::vertrag)
                    .filter(Vertrag::laeuft)
                    .map(Vertrag::dokument)
                    .distinct()
                    .toList();
        }
        if (gemeint.isEmpty()) {
            return art == Schreibenart.KUENDIGUNG
                    ? new Hinweis(Text.von("chat.schreiben.keinVertrag", "beispiel", BEISPIEL), Sprungziel.VERTRAEGE)
                    : new Hinweis(Text.von("chat.schreiben.keinDokument"), null);
        }
        if (gemeint.size() > 1) {
            return new Hinweis(
                    Dokumentbezug.welches(
                            gemeint,
                            switch (art) {
                                case KUENDIGUNG -> BEISPIEL;
                                case REKLAMATION -> REKLAMATIONSBEISPIEL;
                                case AENDERUNG -> AENDERUNGSBEISPIEL;
                            }),
                    null,
                    null,
                    Dokumentbezug.genannt(gemeint));
        }
        Dokument dokument = gemeint.getFirst();
        return new Hinweis(
                Text.von("chat.schreiben.bereit", "art", art.text(), "titel", dokument.titel()),
                Sprungziel.SCHREIBEN,
                new Schreibenziel(dokument.nummer(), art),
                List.of(dokument));
    }

    /** Die eigenen zuerst, und nur, wenn dort nichts passt, alle. */
    private List<Dokument> passendeVertraege(UUID ich, List<String> woerter) {
        for (Vorfilter vorfilter : List.of(Vorfilter.von(ich), Vorfilter.ALLE)) {
            List<Dokument> passende = vertraege.laufende(ich, vorfilter).stream()
                    .filter(vertrag -> passt(vertrag, woerter))
                    .map(Vertrag::dokument)
                    .toList();
            if (!passende.isEmpty()) {
                return passende;
            }
        }
        return List.of();
    }

    private static boolean passt(Vertrag vertrag, List<String> woerter) {
        String alles = (vertrag.name() + " " + vertrag.dokument().titel() + " "
                        + (vertrag.dokument().absender() == null
                                ? ""
                                : vertrag.dokument().absender()))
                .toLowerCase(Locale.GERMAN);
        return woerter.stream().allMatch(alles::contains);
    }

    /** „den Stromvertrag bei den Stadtwerken“ wird zu „strom“ und „stadtwerke“. */
    private static List<String> woerter(String was) {
        return Pattern.compile("[^\\p{L}\\d&.+-]+")
                .splitAsStream(was)
                .filter(wort -> !wort.isEmpty() && !FUELLWORT.matcher(wort).matches())
                .map(wort -> VERTRAGSWORT.matcher(wort).replaceFirst(""))
                .map(wort -> wort.length() < 6 ? wort : wort.replaceFirst("(?:en|n|s)$", ""))
                .map(wort -> wort.toLowerCase(Locale.GERMAN))
                .toList();
    }
}
