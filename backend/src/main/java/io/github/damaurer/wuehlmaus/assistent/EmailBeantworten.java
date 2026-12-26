package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Springen;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Antwortziel;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.postfaecher.Posteingang;
import io.github.damaurer.wuehlmaus.postfaecher.Posteingang.Empfangen;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * „Antworte der Versicherung, dass …“ sucht die passende E-Mail und führt zu ihrer Antwort. Dort entsteht der Entwurf,
 * verschickt wird erst nach der Bestätigung.
 */
@Component
class EmailBeantworten implements Springen {

    private static final String ANFANG = "^" + Auftrag.KEINE_FRAGE + Auftrag.BITTE;

    private static final String EMAIL = "(?:e-?mail|mail|nachricht|email)";

    /** Beginnt nach einem Komma, einem Doppelpunkt oder mit „dass“. */
    private static final String INHALT = "(?:(?:\\s*:\\s*|,?\\s+(?=(?:dass|daß|ob)\\b)|,\\s+)(?<inhalt>.+))?$";

    private static final List<Pattern> MUSTER = Stream.of(
                    "(?:antworte?|erwidere?)(?: bitte)?(?: (?<wem>[^,:]{1,100}?))?",
                    "schreibe?(?: bitte)? (?<wem>[^,:]{1,100}?) zurück",
                    "(?<wem>[^,:]{1,100}?) (?:antworten|zurückschreiben)",
                    "beantworte?(?: bitte)? (?<wem>(?:die|diese|meine) (?:letzte |neueste )?" + EMAIL
                            + "[^,:]{0,100}?)")
            .map(muster -> Pattern.compile(
                    ANFANG + muster + INHALT, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL))
            .toList();

    private static final Pattern AUF_EMAIL = Pattern.compile(
            "^(?:auf )?(?:die|diese|der|dieser|meine) (?:letzte[nr]? |neueste[nr]? )?" + EMAIL + "(?: |$)",
            Pattern.CASE_INSENSITIVE);

    /** Meint die E-Mail, um die es gerade ging. */
    private static final Pattern VORIGE =
            Pattern.compile("(?:darauf|ihm|ihr|ihnen|denen|dem|dort)?", Pattern.CASE_INSENSITIVE);

    private static final Pattern BEGLEITER = Pattern.compile(
            "^(?:(?:von|vom|der|die|das|dem|den|des|an|zu|zum|zur|meine[mnrs]?|unsere?[mnrs]?|herrn?|frau) )+",
            Pattern.CASE_INSENSITIVE);

    /** „Antworte mir auf Englisch“ meint die Wühlmaus. */
    private static final Set<String> SELBST = Set.of("mir", "uns");

    private static final int GENANNT_HOECHSTENS = 5;

    private final Posteingang posteingang;
    private final Dokumente dokumente;

    EmailBeantworten(Posteingang posteingang, Dokumente dokumente) {
        this.posteingang = posteingang;
        this.dokumente = dokumente;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Antworte der Versicherung, dass die Unterlagen nächste Woche kommen",
                "Antworte auf die E-Mail von den Stadtwerken: Der Zählerstand ist 4711",
                "Kannst du der Hausverwaltung antworten, dass der Termin passt?",
                "Schreib der Versicherung zurück, dass ich einverstanden bin",
                "Beantworte die E-Mail vom Vermieter");
    }

    @Override
    public @Nullable Hinweis zeigeWeg(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                String wem = treffer.group("wem") == null ? "" : treffer.group("wem");
                return zeigeWeg(auftrag, wem, treffer.group("inhalt"));
            }
        }
        return null;
    }

    private @Nullable Hinweis zeigeWeg(Auftrag auftrag, String wem, @Nullable String inhalt) {
        String rest = AUF_EMAIL.matcher(wem).replaceFirst("");
        boolean nenntEmail = !rest.equals(wem);
        List<Empfangen> gefunden;
        if (nenntEmail && rest.isEmpty() || !nenntEmail && VORIGE.matcher(rest).matches()) {
            gefunden = zuVoriger(auftrag);
            if (gefunden.isEmpty()) {
                // „Antworte, ob …“ kann auch eine Frage an die Wühlmaus sein.
                return nenntEmail || !rest.isEmpty() ? new Hinweis(Text.von("chat.antworten.welche"), null) : null;
            }
        } else {
            String gesucht = BEGLEITER.matcher(rest).replaceFirst("");
            // Namen beginnen groß oder haben einen Artikel. „Antworte kurz“ und „auf Englisch“ meinen keinen.
            boolean name = nenntEmail
                    || !gesucht.equals(rest)
                    || gesucht.contains("@")
                    || !gesucht.isEmpty() && Character.isUpperCase(gesucht.codePointAt(0));
            if (!name || SELBST.contains(gesucht.toLowerCase(Locale.GERMAN).split(" ")[0])) {
                return null;
            }
            gefunden = suche(auftrag, gesucht);
            if (gefunden.isEmpty()) {
                return new Hinweis(Text.von("chat.antworten.keine", "wer", gesucht), null);
            }
        }
        var jeAbsender = gefunden.stream()
                .collect(groupingBy(email -> String.valueOf(email.adresse()), LinkedHashMap::new, toList()));
        if (jeAbsender.size() > 1) {
            List<Empfangen> neueste =
                    jeAbsender.values().stream().map(List::getFirst).toList();
            List<Empfangen> genannt = neueste.subList(0, Math.min(neueste.size(), GENANNT_HOECHSTENS));
            return new Hinweis(
                    Text.von(
                            "chat.antworten.mehrere",
                            "emails",
                            genannt.stream()
                                    .map(email -> Text.von(
                                            "chat.antworten.zeile",
                                            "absender",
                                            absender(email),
                                            "betreff",
                                            betreff(email)))
                                    .toList(),
                            "adresse",
                            genannt.getFirst().adresse()),
                    null,
                    null,
                    genannt.stream()
                            .flatMap(email -> dokumente.finde(auftrag.ich(), email.dokumente()).stream())
                            .toList());
        }
        Empfangen email = gefunden.getFirst();
        return new Hinweis(
                Text.von("chat.antworten.bereit", "absender", absender(email), "betreff", betreff(email)),
                Sprungziel.ANTWORT,
                new Antwortziel(email.id(), inhalt == null ? "" : inhalt),
                dokumente.finde(auftrag.ich(), email.dokumente()));
    }

    private List<Empfangen> zuVoriger(Auftrag auftrag) {
        if (auftrag.vorige() == null) {
            return List.of();
        }
        List<Karte> karten = auftrag.vorige().karten();
        List<Karte> quellen = karten.stream().filter(Karte::quelle).toList();
        return posteingang.zuDokumenten(
                auftrag.ich(),
                (quellen.isEmpty() ? karten : quellen)
                        .stream().map(karte -> karte.dokument().id()).toList());
    }

    private List<Empfangen> suche(Auftrag auftrag, String gesucht) {
        List<String> woerter = Pattern.compile("[^\\p{L}\\d.@_+-]+")
                .splitAsStream(gesucht)
                .map(wort -> wort.replaceAll("^[.-]+|[.-]+$", ""))
                .filter(wort -> !wort.isEmpty())
                .toList();
        if (woerter.isEmpty()) {
            return List.of();
        }
        List<Empfangen> genau = posteingang.suche(auftrag.ich(), woerter);
        return genau.isEmpty()
                // „den Stadtwerken“ steht im Absender als „Stadtwerke“.
                ? posteingang.suche(
                        auftrag.ich(),
                        woerter.stream()
                                .map(wort -> wort.length() < 6 ? wort : wort.replaceFirst("(?:en|n|s)$", ""))
                                .toList())
                : genau;
    }

    private static String absender(Empfangen email) {
        return email.absender() == null ? email.adresse() : email.absender();
    }

    private static Text betreff(Empfangen email) {
        return email.betreff() == null || email.betreff().isBlank()
                ? Text.von("chat.antworten.ohneBetreff")
                : Text.von("allgemein.wortlaut", "text", email.betreff());
    }
}
