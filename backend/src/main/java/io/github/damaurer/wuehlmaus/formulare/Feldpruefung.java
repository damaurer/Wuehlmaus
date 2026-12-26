package io.github.damaurer.wuehlmaus.formulare;

import static io.github.damaurer.wuehlmaus.formulare.Formularangabe.*;

import io.github.damaurer.wuehlmaus.formulare.Formularzeile.Marke;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Sagt, was in welches Feld gehört, an dem, was daneben und darüber steht. Ein leeres Feld füllt die Person selbst aus,
 * ein falsch gefülltes übersieht sie vielleicht. Deshalb bleibt im Zweifel alles leer. Um wen es geht, muss außerdem das
 * LLM bestätigen, siehe {@link Feldzuordnung}.
 */
final class Feldpruefung {

    /** Um jemand anderen geht es, oder um etwas, das nicht mehr oder noch nicht gilt. */
    private static final Pattern FREMD = muster("(mit|groß|stief|pflege|enkel)?kind(es|er|ern|s)?\\b|\\b(sohn|tochter)"
            + "|\\behe(leute|gatt|partner|frau|mann)|partner(in|s)?\\b|mitversichert|(?<!staats)angehörig|\\barbeitgeber"
            + "|\\b(ver|unter)?mieter|\\b(ver)?käufer|\\b(vater|mutter|eltern)|erziehungsberechtigt|betreuer|bevollmächtigt"
            + "|vertreter|\\b(haus)?(arzt|ärztin)|(zweite|dritte|weitere|andere|2\\.|3\\.)[rn]? (person|antragstell)"
            + "|personen|mitantragstell|mitglieder|verstorben|erblasser|empfänger|gläubiger|\\bfirma|unternehmen"
            + "|ansprechpartner|sachbearbeite|notfall|bisherig|früher|vorherig|\\balte|\\bneue|abweichend|vom amt|behörde"
            + "|vermerk|nicht ausfüllen|(spouse|child|employer|landlord)");

    /** Hier geht es wieder um die Person selbst. */
    private static final Pattern EIGEN = muster("antragstell|\\bihre\\b|\\bmeine\\b|persönliche|eigene|bankverbindung"
            + "|versicherte[rn]?\\b|zu (ihrer|meiner) person|applicant");

    /** So beginnt der Titel eines Formulars, oder es ist der Name des Absenders. */
    private static final Pattern TITEL =
            muster("^(antrag|anmeldung|formular|merkblatt|änderungs|fragebogen)|amt\\b|kasse\\b");

    private static final Pattern EIN_KIND = muster("\\b(ihre?s?|des|das|dem|mein|meines) (kind|sohn|tochter)");

    private static final Pattern NUMMERIERT =
            Pattern.compile("^\\W?(\\d{1,2}|[A-Z]|[IVX]+)(?:[.)]|\\s)[\\d.) ]*(\\p{Lu}.*)");

    private static final Pattern IN_KLAMMERN = Pattern.compile("\\([^)]*\\)?");

    /** Länger sind nur Sätze und keine Überschriften. */
    private static final int UEBERSCHRIFT_HOECHSTENS = 80;

    /** Solche Felder füllt nur die Person selbst aus. */
    private static final Pattern NIE = muster(
            "geburtsname|mädchenname|künstlername|kontoinhaber|kreditinstitut|\\bbank\\b"
                    + "|\\bbic\\b|fax|unterschrift|\\bort, ?datum|datum, ?ort|benutzer|(kenn|pass)wort|dienstlich|geschäftlich"
                    + "|(name|anschrift|adresse|telefon\\w*|ort) de[rs] (?!antrag|versicherten|unterzeichn)|ausgestellt|gültig");

    private static final Pattern VOR = muster("vorname|\\bvor- ?(und|/|&)|rufname|(first|given) name");
    private static final Pattern NACH = muster("(nach|familien|zu)name|surname|(last|family) name");
    private static final Pattern IRGENDEIN_NAME = muster("\\bnamen?\\b");
    /** Sagt nur dann, dass ein Name gemeint ist, wenn sonst nichts dabeisteht. */
    private static final Pattern NUR_PERSON =
            muster("^\\W*(ich|antragstell\\w+|(der|die|dem|den)? ?unterzeichn\\w+|versicherte[rn]?)\\W*$");

    private static final Pattern WOHNUNG = muster("anschrift|(?<!mail-|mail|internet)adresse|wohnhaft|\\baddress");
    private static final Pattern STR = muster("stra(ß|ss)e\\b|\\bstr\\b|street");
    private static final Pattern HAUS = muster("haus-?(nummer|nr)|^\\W*(nr|nummer)\\W*$");
    private static final Pattern POST = muster("\\bplz\\b|postleitzahl|\\bzip\\b|postcode");
    private static final Pattern STADT = muster("(?<!-)\\b(wohn)?ort\\b|\\bstadt\\b|\\bcity\\b");

    private static final Map<Formularangabe, Pattern> UEBRIGE = Map.ofEntries(
            Map.entry(
                    GEBURTSDATUM,
                    muster("^(?!.*ort\\b).*(geburts(datum|tag)|\\bgeboren|\\bgeb\\b|(date of birth|birth ?date))")),
            Map.entry(GEBURTSORT, muster("^(?!.*(datum|tag\\b)).*(geburtsort|geboren in|place of birth)")),
            Map.entry(TELEFON, muster("telefon|\\btel\\b|handy|mobil|\\bphone|rufnummer|erreichbar unter")),
            Map.entry(EMAIL, muster("e-?mail")),
            Map.entry(IBAN, muster("\\biban\\b")),
            Map.entry(STEUER_ID, muster("steuer-?id|steuerliche id|identifikationsnummer|\\bid-?nr")),
            Map.entry(STEUERNUMMER, muster("steuer-?(nummer|nr)")),
            Map.entry(SOZIALVERSICHERUNGSNUMMER, muster("sozialvers|rentenvers|\\bsv-?n")),
            Map.entry(KRANKENVERSICHERTENNUMMER, muster("krankenvers|versichertennummer|versicherten-?nr|\\bkvnr")),
            Map.entry(AUSWEISNUMMER, muster("^(?!.*behindert).*ausweis")),
            Map.entry(KUNDENNUMMER, muster("kunden-?(nummer|nr)|customer")),
            Map.entry(VERTRAGSNUMMER, muster("vertrags-?(nummer|nr)")));

    /** So viele Felder weiter kann stehen, was von einer Anschrift noch fehlt. */
    private static final int NAHE_FELDER = 3;

    private final Map<Integer, Formularfeld> felder;
    private final TreeMap<Integer, Formularangabe> gut = new TreeMap<>();

    private boolean fremd;
    /** Die Nummer vor der letzten Überschrift */
    private @Nullable String abschnitt;
    /** Die Nummer vor der Überschrift, ab der es um jemand anderen geht */
    private @Nullable String fremderAbschnitt;

    private Feldpruefung(List<Formularfeld> felder) {
        this.felder = felder.stream().collect(Collectors.toMap(Formularfeld::nr, Function.identity()));
    }

    /** @param felder nur leere, in die man schreibt. Zurück kommen die, bei denen nichts dagegen spricht */
    static Map<Integer, Formularangabe> vermute(List<Formularfeld> felder, String text) {
        Feldpruefung pruefung = new Feldpruefung(felder);
        String vorige = "";
        for (Formularzeile zeile : Formularzeile.aus(text)) {
            pruefung.lies(zeile, vorige);
            if (!zeile.text().isBlank()) {
                vorige = zeile.felder().isEmpty() ? zeile.text().strip() : "";
            }
        }
        return pruefung.gut;
    }

    /**
     * Was am Ende gilt, wenn feststeht, welche Felder die Person selbst betreffen.
     *
     * @param eigene aus {@link #vermute}, ohne die anderer
     */
    static Map<Integer, Formularangabe> entscheide(
            List<Formularfeld> felder, String text, Map<Integer, Formularangabe> eigene) {
        Feldpruefung pruefung = new Feldpruefung(felder);
        pruefung.gut.putAll(eigene);
        Formularzeile.aus(text).forEach(pruefung::entferneNebeneinander);
        pruefung.passeAn();
        pruefung.entferneDoppelte();
        return pruefung.gut;
    }

    /** Dann stehen zwei Personen nebeneinander, oder ein Wert verteilt sich auf mehrere Kästchen. */
    private void entferneNebeneinander(Formularzeile zeile) {
        Map<Formularangabe, List<Integer>> inDerZeile = zeile.felder().stream()
                .map(Marke::nr)
                .filter(gut::containsKey)
                .collect(Collectors.groupingBy(gut::get));
        inDerZeile.values().stream()
                .filter(nummern -> nummern.size() > 1)
                .forEach(nummern -> nummern.forEach(gut::remove));
    }

    private void lies(Formularzeile zeile, String vorige) {
        if (zeile.felder().isEmpty()) {
            liesUeberschrift(zeile.text().strip());
            return;
        }
        for (Marke marke : zeile.felder()) {
            Formularfeld feld = felder.get(marke.nr());
            if (feld == null) {
                continue;
            }
            String beschriftung = beschriftung(feld, marke, vorige);
            String wer = ohneKlammern(beschriftung + " | " + marke.davor());
            if (FREMD.matcher(wer).find()) {
                fremd = true;
                fremderAbschnitt = abschnitt;
            } else if (EIGEN.matcher(wer).find()) {
                fremd = false;
            }
            Formularangabe angabe = fremd ? null : bedeutung(beschriftung);
            if (angabe != null) {
                gut.put(feld.nr(), angabe);
            }
        }
    }

    private void liesUeberschrift(String zeile) {
        if (zeile.isEmpty()
                || zeile.length() > UEBERSCHRIFT_HOECHSTENS
                || zeile.endsWith(".")
                || Character.isLowerCase(zeile.charAt(0))
                || zeile.contains("[")) {
            return;
        }
        String kern = ohneKlammern(zeile);
        Matcher nummeriert = NUMMERIERT.matcher(kern);
        String neuer = nummeriert.matches() ? nummeriert.group(1) : null;
        if (FREMD.matcher(kern).find()
                && (!TITEL.matcher(kern).find() || EIN_KIND.matcher(kern).find())) {
            fremd = true;
            fremderAbschnitt = neuer;
            return;
        }
        // „8 Geburtsdatum“ nach „7 Name des Kindes“ ist keiner.
        boolean neuerAbschnitt = neuer != null && bedeutung(nummeriert.group(2)) == null;
        if (neuerAbschnitt) {
            abschnitt = neuer;
        }
        if (EIGEN.matcher(kern).find()
                || neuerAbschnitt && fremderAbschnitt != null && !neuer.equals(fremderAbschnitt)) {
            fremd = false;
        }
    }

    private static String beschriftung(Formularfeld feld, Marke marke, String vorige) {
        return List.of(feld.beschriftung(), marke.davor(), vorige).stream()
                .filter(text -> text.codePoints().anyMatch(Character::isLetter))
                .findFirst()
                .orElse("");
    }

    /** Fehlt, wenn die Beschriftung nichts oder mehreres nennt. */
    private static @Nullable Formularangabe bedeutung(String beschriftung) {
        if (NIE.matcher(beschriftung).find()) {
            return null;
        }
        List<Formularangabe> alle = Stream.concat(
                        Stream.of(name(beschriftung), anschrift(beschriftung)).filter(Objects::nonNull),
                        UEBRIGE.entrySet().stream()
                                .filter(eine ->
                                        eine.getValue().matcher(beschriftung).find())
                                .map(Map.Entry::getKey))
                .toList();
        if (alle.isEmpty() && NUR_PERSON.matcher(beschriftung).find()) {
            return NAME;
        }
        return alle.size() == 1 ? alle.getFirst() : null;
    }

    private static @Nullable Formularangabe name(String beschriftung) {
        boolean vor = VOR.matcher(beschriftung).find();
        boolean nach = NACH.matcher(beschriftung).find();
        boolean name = IRGENDEIN_NAME.matcher(beschriftung).find();
        if (vor) {
            return nach || name ? NAME : VORNAME;
        }
        return nach ? NACHNAME : name ? NAME : null;
    }

    private static @Nullable Formularangabe anschrift(String beschriftung) {
        boolean strasse = STR.matcher(beschriftung).find();
        boolean plz = POST.matcher(beschriftung).find();
        boolean ort = STADT.matcher(beschriftung).find();
        if (strasse || plz || ort) {
            return strasse && (plz || ort) ? ANSCHRIFT : strasse ? STRASSE : plz && ort ? PLZ_ORT : plz ? PLZ : ORT;
        }
        return HAUS.matcher(beschriftung).find()
                ? HAUSNUMMER
                : WOHNUNG.matcher(beschriftung).find() ? ANSCHRIFT : null;
    }

    /** Was ein Feld bedeutet, hängt auch von denen daneben ab. */
    private void passeAn() {
        for (Integer nr : List.copyOf(gut.keySet())) {
            switch (gut.get(nr)) {
                case NAME -> {
                    if (!VOR.matcher(felder.get(nr).beschriftung()).find()
                            && (gut.get(nr - 1) == VORNAME || gut.get(nr + 1) == VORNAME)) {
                        gut.put(nr, NACHNAME);
                    }
                }
                case ANSCHRIFT -> {
                    String beschriftung = felder.get(nr).beschriftung();
                    boolean ortExtra = gut.subMap(nr, false, nr + NAHE_FELDER, true).values().stream()
                            .anyMatch(Set.of(PLZ, ORT, PLZ_ORT)::contains);
                    if (ortExtra && !STADT.matcher(beschriftung).find()) {
                        gut.put(nr, STRASSE);
                    }
                }
                // „Nr.“ allein kann alles heißen.
                case HAUSNUMMER -> {
                    if (gut.get(nr - 1) != STRASSE) {
                        gut.remove(nr);
                    }
                }
                default -> {}
            }
        }
    }

    private void entferneDoppelte() {
        Set<Formularangabe> gesehen = new HashSet<>();
        Set<Formularangabe> doppelt = gut.values().stream()
                .filter(angabe -> EINMALIG.contains(angabe) && !gesehen.add(angabe))
                .collect(Collectors.toSet());
        gut.values().removeIf(doppelt::contains);
    }

    private static String ohneKlammern(String text) {
        return IN_KLAMMERN.matcher(text).replaceAll(" ").strip();
    }

    private static Pattern muster(String muster) {
        return Pattern.compile("(?iu)" + muster, Pattern.UNICODE_CHARACTER_CLASS);
    }
}
