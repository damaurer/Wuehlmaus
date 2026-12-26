package io.github.damaurer.wuehlmaus.zahlungen;

import io.github.damaurer.wuehlmaus.fakten.Faktart;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Betragswahl;
import io.github.damaurer.wuehlmaus.texte.ERechnung;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Feld;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Frage;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Wertstelle;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Was ein Dokument über seine Bezahlung sagt. Im Zweifel fragt die App nach, statt sich etwas auszusuchen.
 *
 * @param funde IBAN, Beträge, Fristen und Nummern des Dokuments
 * @param erechnung fehlt, wenn es keine E-Rechnung ist
 * @param rechnung ob das Dokument eine Rechnung oder Mahnung ist
 */
record Zahlungsvorschlag(
        List<Fund> funde,
        List<Textseite> seiten,
        @Nullable String absender,
        @Nullable ERechnung erechnung,
        boolean rechnung) {

    /** @param vomBild die Texterkennung hat ihn abgelesen */
    record Textseite(int nr, String text, boolean vomBild) {}

    /** Wer das Konto führt, heißt oft anders als der Absender. */
    private static final Pattern KONTOINHABER = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:kontoinhaber(?:in)?|zahlungsempfänger(?:in)?|begünstigter?)[ \\t]*:[ \\t]*(\\S[^\\n\\r]{1,68}\\S)");

    private static final Pattern ABBUCHUNG = Pattern.compile(
            "(?iu)lastschrift|abgebucht|abbuch|buchen wir|einzugsermächtigung|sepa-mandat|mandatsreferenz"
                    + "|(?:ziehen|zieht)\\b[^.]{0,120}\\bein\\b|(?:wird|werden)\\b[^.]{0,120}\\beingezogen");

    private static final Pattern RECHNUNGSNUMMER = Pattern.compile("(?iu)rechnungs?-?\\s?(?:nummer|nr)");

    /** Was zuerst passt, gilt. */
    private static final List<Pattern> ZWECK = List.of(
            Pattern.compile("(?iu)verwendungszweck|zahlungsreferenz|kassenzeichen|buchungszeichen"),
            RECHNUNGSNUMMER,
            Pattern.compile("(?iu)(?:kunden|vertrags|mitglieds)-?\\s?(?:nummer|nr)|aktenzeichen"));

    private static final Pattern EURO = Pattern.compile("(?iu)€|eur");
    private static final Pattern WAEHRUNG = Pattern.compile("[\\p{L}\\p{Sc}]");

    boolean abbuchung() {
        return erechnung != null
                        && (erechnung.erste(ERechnung.Feld.ABBUCHUNG).isPresent()
                                || erechnung
                                        .erste(ERechnung.Feld.IBAN_ABBUCHUNG)
                                        .isPresent())
                || seiten.stream()
                        .anyMatch(seite -> ABBUCHUNG.matcher(seite.text()).find());
    }

    boolean schonBezahlt() {
        List<Fund> betraege = Fristen.zahlbetrag(funde, rechnung).moegliche();
        return !betraege.isEmpty() && betraege.stream().allMatch(betrag -> !istOffen(betrag));
    }

    Feld iban() {
        List<Fund> alle = funde.stream()
                .filter(fund -> fund.kennung().art() == Faktart.IBAN
                        // Das eigene Konto steht hier, wenn abgebucht wird.
                        && !Boolean.FALSE.equals(fund.angabe().fremd()))
                .toList();
        List<Fund> gueltige = alle.stream()
                .filter(fund -> fund.angabe().pruefung() != Pruefstand.OFFEN)
                .toList();
        if (gueltige.isEmpty()) {
            return alle.isEmpty() ? Feld.FEHLT : feld(alle, Frage.PRUEFZIFFER);
        }
        if (erechnung != null) {
            List<String> inDaten = erechnung
                    .alle(ERechnung.Feld.IBAN)
                    .map(angabe -> ohneLeerzeichen(angabe.wert()))
                    .toList();
            List<Fund> genannte = gueltige.stream()
                    .filter(fund -> inDaten.contains(fund.vergleichswert()))
                    .toList();
            if (!genannte.isEmpty()) {
                return feld(genannte, null);
            }
        }
        return feld(gueltige, gueltige.getFirst().angabe().fremd() == null ? Frage.UNGEKLAERT : null);
    }

    Feld betrag() {
        Betragswahl wahl = Fristen.zahlbetrag(funde, rechnung);
        List<Fund> offene =
                wahl.moegliche().stream().filter(Zahlungsvorschlag::istOffen).toList();
        List<Fund> inEuro = offene.stream()
                .filter(fund -> EURO.matcher(fund.angabe().wert()).find()
                        || !WAEHRUNG.matcher(fund.angabe().wert()).find())
                .toList();
        if (inEuro.isEmpty()) {
            return offene.isEmpty() ? Feld.FEHLT : new Feld("", stelle(offene.getFirst()), Frage.WAEHRUNG, List.of());
        }
        Feld feld = feld(inEuro, wahl.tage() > 1 ? Frage.RATEN : null);
        return inEuro.size() < offene.size() ? feld.mitFrage(Frage.WAEHRUNG) : feld;
    }

    List<String> rechnungsnummern() {
        return nummern(List.of(RECHNUNGSNUMMER));
    }

    /** Alle, die als Verwendungszweck infrage kommen. */
    List<String> nummern() {
        return nummern(ZWECK);
    }

    private List<String> nummern(List<Pattern> namen) {
        return funde.stream()
                .filter(fund -> fund.kennung().art() == Faktart.NUMMER
                        && fund.angabe().bezeichnung() != null
                        && namen.stream()
                                .anyMatch(name -> name.matcher(fund.angabe().bezeichnung())
                                        .find()))
                .map(fund -> einzeilig(fund.angabe().wert()))
                .distinct()
                .toList();
    }

    /** Ohne Angabe im Dokument schlägt die App keinen vor, dann fehlt sonst dem Empfänger die Zuordnung. */
    Feld zweck() {
        for (Pattern name : ZWECK) {
            List<Fund> passende = funde.stream()
                    .filter(fund -> fund.kennung().art() == Faktart.NUMMER
                            && fund.angabe().bezeichnung() != null
                            && name.matcher(fund.angabe().bezeichnung()).find()
                            && fund.angabe().wert().length() <= GiroCode.ZWECK_HOECHSTENS)
                    .toList();
            if (!passende.isEmpty()) {
                return feld(passende, null);
            }
        }
        return Feld.FEHLT;
    }

    Feld empfaenger() {
        if (erechnung != null) {
            Feld aussteller = erechnung
                    .erste(ERechnung.Feld.AUSSTELLER)
                    .map(angabe -> new Feld(
                            gekuerzt(angabe.wert()),
                            new Wertstelle(erechnung.seite(), angabe.anfang(), angabe.ende()),
                            null,
                            List.of()))
                    .orElse(null);
            if (aussteller != null) {
                return aussteller;
            }
        }
        for (Textseite seite : seiten) {
            Matcher inhaber = KONTOINHABER.matcher(seite.text());
            if (inhaber.find()) {
                return ausText(gekuerzt(inhaber.group(1)), seite, inhaber.start(1), inhaber.end(1));
            }
        }
        if (absender == null) {
            return Feld.FEHLT;
        }
        Pattern name = Pattern.compile(
                Pattern.quote(absender).replaceAll(" +", "\\\\E\\\\s+\\\\Q"),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        for (Textseite seite : seiten) {
            Matcher treffer = name.matcher(seite.text());
            if (treffer.find()) {
                return ausText(gekuerzt(absender), seite, treffer.start(), treffer.end());
            }
        }
        return new Feld(gekuerzt(absender), null, Frage.NICHT_IM_TEXT, List.of());
    }

    /** Wo ein bestätigter Wert im Dokument steht. */
    static @Nullable Wertstelle stelle(List<Fund> funde, Faktart art, String vergleichswert) {
        return funde.stream()
                .filter(fund -> fund.kennung().art() == art)
                .filter(fund -> wert(fund).equals(vergleichswert))
                .map(Zahlungsvorschlag::stelle)
                .findFirst()
                .orElse(null);
    }

    private static Feld ausText(String wert, Textseite seite, int anfang, int ende) {
        return new Feld(
                wert, new Wertstelle(seite.nr(), anfang, ende), seite.vomBild() ? Frage.ABGELESEN : null, List.of());
    }

    /**
     * @param funde alle, die passen, der wahrscheinlichste zuerst
     * @param frage auch dann, wenn nur einer passt
     */
    private static Feld feld(List<Fund> funde, @Nullable Frage frage) {
        Fund erster = funde.getFirst();
        List<String> weitere = funde.stream()
                .map(Zahlungsvorschlag::wert)
                .distinct()
                .filter(Predicate.not(wert(erster)::equals))
                .toList();
        return new Feld(
                wert(erster),
                stelle(erster),
                Optional.ofNullable(frage)
                        .or(() -> weitere.isEmpty() ? Optional.empty() : Optional.of(Frage.MEHRERE))
                        .or(() -> erster.angabe().pruefung() == Pruefstand.OFFEN
                                ? Optional.of(Frage.ABGELESEN)
                                : Optional.empty())
                        .orElse(null),
                weitere);
    }

    private static String wert(Fund fund) {
        return fund.kennung().art() == Faktart.NUMMER ? gekuerzt(fund.angabe().wert()) : fund.vergleichswert();
    }

    private static @Nullable Wertstelle stelle(Fund fund) {
        return new Wertstelle(
                fund.angabe().seite(), fund.angabe().anfang(), fund.angabe().ende());
    }

    private static boolean istOffen(Fund betrag) {
        return new BigDecimal(betrag.vergleichswert()).signum() > 0;
    }

    static String ohneLeerzeichen(@Nullable String iban) {
        return Objects.requireNonNullElse(iban, "")
                .replaceAll("[^\\p{L}\\d]", "")
                .toUpperCase(java.util.Locale.ROOT);
    }

    /** In einer Zeile, denn im Code trennt das Zeilenende die Angaben. */
    static String einzeilig(@Nullable String text) {
        return Objects.requireNonNullElse(text, "")
                .replaceAll("[\\p{Cntrl}\\p{Cf}\\s]+", " ")
                .strip();
    }

    private static String gekuerzt(String name) {
        String zeile = einzeilig(name);
        return zeile.length() <= GiroCode.NAME_HOECHSTENS
                ? zeile
                : zeile.substring(0, GiroCode.NAME_HOECHSTENS).strip();
    }
}
