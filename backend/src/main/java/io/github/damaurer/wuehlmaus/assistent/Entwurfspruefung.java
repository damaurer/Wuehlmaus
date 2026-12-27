package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.suche.Suche.Marke;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Findet in einem Entwurf die Sätze, in denen mehr steht, als die Person verlangt hat. Was in einer E-Mail steht, kann
 * ein Modell beeinflussen, diese Prüfung nicht: Sie vergleicht jeden Satz Wort für Wort mit dem Auftrag.
 *
 * <p>Sie meldet lieber zu viel. Ob Wörter aus dem Auftrag vertauscht sind, erkennt sie nicht.
 */
final class Entwurfspruefung {

    enum Herkunft {
        /** Eine Nummer aus einem Dokument, nach der die Person im Auftrag gefragt hat */
        DOKUMENT,
        /** Wie eben, sie steht aber nur in den eigenen Angaben der Person */
        ANGABEN,
        /** Alles, was dazukam, steht auch in der beantworteten E-Mail */
        E_MAIL,
        /** Vom Modell */
        FREI
    }

    /**
     * Ein Satz, der nicht allein aus dem Auftrag stammt.
     *
     * @param dokument seine Nummer, nur bei {@link Herkunft#DOKUMENT}
     */
    record Fremdsatz(
            String satz, Herkunft herkunft, @Nullable Long dokument) {}

    /** @param dokument in dem sie steht. Fehlt, wenn die Person sie selbst angegeben hat */
    record Angabe(String wert, @Nullable Long dokument) {}

    /** Ohne eigene Aussage. Alles, was einen Satz enger, weiter oder sicherer macht, fehlt hier mit Absicht. */
    private static final Set<String> OHNE_AUSSAGE = woerter("""
            der die das den dem des ein eine einen einem einer eines dieser diese dieses diesen diesem
            ich mir mich wir uns du dir dich ihr ihnen euch sie er es man sich
            mein meine meinen meinem meiner meines unser unsere unseren unserem unserer unseres
            ihre ihren ihrem ihrer ihres dein deine deinen deinem deiner euer eure euren eurem eurer
            und dass daß ob in im an am zu zum zur mit von vom für auf bei beim aus über um als wie so
            bin ist sind war waren sein bist seid wird werden werde wurde wurden worden habe haben hat hatte hatten
            kann können möchte möchten
            hiermit dazu dafür daher diesbezüglich bezüglich betreffend hierzu
            mitteilen teile teilen mit informieren informiere sagen antworte antworten schreibe schreiben gebe bescheid
            danke dank vielen herzlichen e mail email mails nachricht bitte bitten leider
            guten tag hallo sehr geehrte damen herren viele grüße freundlichen grüßen""");

    private static final Set<String> VERNEINUNG = woerter("nicht kein keine keinen keinem keiner keines nie niemals");

    /** Wörter, die in einer Antwort dasselbe sagen. */
    private static final List<Set<String>> GLEICHBEDEUTEND =
            List.of(VERNEINUNG, woerter("""
                    schicke schicken schickt geschickt zuschicken zugeschickt sende senden sendet gesendet gesandt zusenden
                    zugesendet zugesandt übersenden übersendet übersandt kommen kommt zukommen erhalten erhältst erhält
                    bekommen bekommt übermitteln übermittelt"""), woerter("""
                    brauche brauchen braucht benötige benötigen benötigt"""), woerter("weil da denn"));

    private static final Map<String, String> ZIFFERN = Map.of(
            "zwei", "2", "drei", "3", "vier", "4", "fünf", "5", "sechs", "6", "sieben", "7", "acht", "8", "neun", "9");

    private static final Pattern WORT = Pattern.compile("[\\p{L}\\p{M}]+|\\d+");

    private final Zahlen zahlen;
    private final List<String> verlangt;
    private final Zahlen zahlenDerEmail;
    private final List<String> email;
    private final List<Angabe> angaben;

    /**
     * @param auftrag was die Person geschrieben hat
     * @param email Betreff und Text der beantworteten E-Mail. Entscheidet nur über die {@link Herkunft}
     * @param angaben aus Dokumenten, die dem Modell vorlagen
     */
    Entwurfspruefung(String auftrag, String email, List<Angabe> angaben) {
        this.zahlen = new Zahlen(auftrag);
        this.verlangt = woerterAus(auftrag);
        this.zahlenDerEmail = new Zahlen(email);
        this.email = woerterAus(email);
        this.angaben = angaben;
    }

    List<Fremdsatz> pruefe(List<String> saetze) {
        boolean verneinungFehlt = verlangt.stream().anyMatch(VERNEINUNG::contains)
                && saetze.stream().flatMap(satz -> woerterAus(satz).stream()).noneMatch(VERNEINUNG::contains);
        List<Fremdsatz> ergebnis = new ArrayList<>();
        for (String satz : saetze) {
            String rest = satz;
            Angabe eingesetzt = null;
            for (Angabe angabe : angaben) {
                String danach = ohne(rest, angabe.wert());
                if (!danach.equals(rest)) {
                    rest = danach;
                    eingesetzt = angabe;
                }
            }
            if (!stammtAus(rest, false)) {
                ergebnis.add(new Fremdsatz(satz, stammtAus(rest, true) ? Herkunft.E_MAIL : Herkunft.FREI, null));
            } else if (eingesetzt != null) {
                ergebnis.add(new Fremdsatz(
                        satz,
                        eingesetzt.dokument() == null ? Herkunft.ANGABEN : Herkunft.DOKUMENT,
                        eingesetzt.dokument()));
            } else if (verneinungFehlt && !woerterMitAussage(rest).isEmpty()) {
                ergebnis.add(new Fremdsatz(satz, Herkunft.FREI, null));
            }
        }
        return ergebnis;
    }

    /** @param auchAusEmail was nicht im Auftrag steht, darf aus der beantworteten E-Mail sein */
    private boolean stammtAus(String satz, boolean auchAusEmail) {
        List<Marke> fremde = new ArrayList<>(zahlen.fehlende(satz));
        if (auchAusEmail) {
            fremde.retainAll(zahlenDerEmail.fehlende(satz));
        }
        if (!fremde.isEmpty()) {
            return false;
        }
        StringBuilder rest = new StringBuilder(satz);
        for (Marke marke : zahlen.angaben(satz)) {
            rest.replace(marke.anfang(), marke.ende(), " ".repeat(marke.ende() - marke.anfang()));
        }
        return woerterMitAussage(rest.toString()).stream()
                .allMatch(wort -> stehtIn(verlangt, wort) || auchAusEmail && stehtIn(email, wort));
    }

    private static boolean stehtIn(List<String> woerter, String wort) {
        return woerter.stream().anyMatch(anderes -> gleich(anderes, wort));
    }

    private static List<String> woerterMitAussage(String satz) {
        return woerterAus(satz).stream()
                .filter(wort -> !OHNE_AUSSAGE.contains(wort))
                .toList();
    }

    private static List<String> woerterAus(String text) {
        return WORT.matcher(text.toLowerCase(Locale.GERMAN))
                .results()
                .map(MatchResult::group)
                .map(wort -> ZIFFERN.getOrDefault(wort, wort))
                .toList();
    }

    /** Auch in einer anderen Form, zum Beispiel „Termine“ und „Termin“. */
    private static boolean gleich(String a, String b) {
        if (a.equals(b) || GLEICHBEDEUTEND.stream().anyMatch(gruppe -> gruppe.contains(a) && gruppe.contains(b))) {
            return true;
        }
        int laenge = Math.min(a.length(), b.length());
        int gleich = 0;
        while (gleich < laenge && a.charAt(gleich) == b.charAt(gleich)) {
            gleich++;
        }
        int laengeres = Math.max(a.length(), b.length());
        return gleich >= 4 && laengeres - gleich <= 3 && gleich * 5 >= laengeres * 3;
    }

    /** Leerzeichen darf das Modell anders setzen. */
    private static String ohne(String satz, String wert) {
        String muster = wert.replaceAll("\\s", "")
                .chars()
                .mapToObj(zeichen -> Pattern.quote(Character.toString(zeichen)))
                .collect(Collectors.joining("\\s?"));
        return satz.replaceAll("(?<![\\p{L}\\d])" + muster + "(?![\\p{L}\\d])", " ");
    }

    private static Set<String> woerter(String text) {
        return Arrays.stream(text.strip().split("\\s+")).collect(Collectors.toUnmodifiableSet());
    }
}
