package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.einordnung.Datumsangaben;
import io.github.damaurer.wuehlmaus.texte.ERechnung;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Angabe;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import io.github.damaurer.wuehlmaus.texte.ERechnungen;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Vergleicht die Daten einer E-Rechnung mit dem, was auf ihren Seiten zu sehen ist. Beides kann auseinandergehen, durch
 * einen Fehler im Programm des Ausstellers oder weil jemand eines davon gefälscht hat.
 *
 * <p>Verglichen wird nur Text aus der Datei. Was die Texterkennung falsch abliest, sähe sonst wie ein Widerspruch aus.
 * Ein Tag, der auf den Seiten nur anders umschrieben ist, etwa als „in 14 Tagen“, ist keiner.
 */
@Component
public class Rechnungsvergleich {

    /** Von dort an ist es keine Rechnung mehr, sondern ein Anhang. */
    private static final int SEITEN_HOECHSTENS = 50;

    /**
     * @param inDaten wie in der lesbaren Ansicht
     * @param anfang Stelle im Text von {@code seite}, bis {@code ende}
     * @param aufSeite was stattdessen zu sehen ist. Fehlt, wenn sich das nicht sagen lässt
     */
    public record Widerspruch(
            Feld feld,
            String inDaten,
            int seite,
            int anfang,
            int ende,
            @Nullable Sichtbar aufSeite) {}

    /** @param anfang Stelle im Text der Seite, bis {@code ende} */
    public record Sichtbar(String wert, int seite, int anfang, int ende) {}

    private static final String BETRAG = "(?:\\d{1,3}(?:[., '’]\\d{3}){1,4}|\\d{1,9})[.,]\\d{2}(?!\\d)";

    private static final String TAG = "\\d{1,2}[./-]\\s?\\d{1,2}[./-]\\s?(?:\\d{4}|\\d{2})(?!\\d)|\\d{4}-\\d{2}-\\d{2}"
            + "|\\d{1,2}\\.?\\s?\\p{L}{3,9}\\.?\\s\\d{4}";

    /** Zwischen Beschriftung und Wert stehen höchstens ein paar Zeichen, oft ein Zeilenende. */
    private static final Pattern NUMMER_DAVOR = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:rechnungs?[- ]?(?:nummer|nr\\.?)|rechnung nr\\.?|invoice (?:number|no\\.?))(?!\\p{L})"
                    + "[^\\p{L}\\d]{0,10}([\\p{L}\\d][\\p{L}\\d/._-]{0,40})");

    private static final Pattern BETRAG_DAVOR = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:rechnungs(?:betrag|summe)|gesamt(?:betrag|summe)|end(?:betrag|summe)|brutto(?:betrag|summe)?"
                    + "|zahlbetrag|zu zahlen(?:der betrag)?|grand total|total amount)(?!\\p{L})[^\\d]{0,30}("
                    + BETRAG
                    + ")");

    private static final Pattern DATUM_DAVOR = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:rechnungsdatum|datum der rechnung|invoice date)(?!\\p{L})[^\\d]{0,20}(" + TAG + ")");

    private static final Pattern FAELLIG_DAVOR = Pattern.compile(
            "(?iu)(?<!\\p{L})(?:zahlbar bis|fällig(?:keit|keitsdatum)?|zahlungsziel|zahlungsfrist|spätestens"
                    + "|due date)(?!\\p{L})[^\\d]{0,20}("
                    + TAG
                    + ")");

    private record Zeile(int nr, String text, boolean vomBild) {}

    private final JdbcClient jdbc;
    private final Dokumente dokumente;
    private final ERechnungen rechnungen;

    Rechnungsvergleich(JdbcClient jdbc, Dokumente dokumente, ERechnungen rechnungen) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
        this.rechnungen = rechnungen;
    }

    /** Leer, wenn alles zusammenpasst oder es nichts zu vergleichen gibt. */
    public List<Widerspruch> widersprueche(UUID ich, long nummer) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        ERechnung rechnung = rechnungen.zu(dokument).orElse(null);
        if (rechnung == null) {
            return List.of();
        }
        List<Zeile> seiten = jdbc.sql("""
                        select nr, text, gewinnung is distinct from 'textebene' as vom_bild from seite
                         where dokument_id = ? and nr <> ? order by nr limit ?
                        """)
                .params(dokument, rechnung.seite(), SEITEN_HOECHSTENS)
                .query(Zeile.class)
                .list();
        // Auf einer abgelesenen Seite könnte gerade stehen, was auf den anderen fehlt.
        return seiten.stream().anyMatch(Zeile::vomBild)
                ? List.of()
                : vergleiche(
                        rechnung,
                        seiten.stream()
                                .map(seite -> new Seite(seite.nr(), seite.text()))
                                .toList());
    }

    static List<Widerspruch> vergleiche(ERechnung rechnung, List<Seite> seiten) {
        String text = seiten.stream().map(Seite::text).collect(Collectors.joining("\n"));
        if (text.isBlank()) {
            return List.of();
        }
        List<Widerspruch> ergebnis = new ArrayList<>();
        rechnung.erste(Feld.RECHNUNGSNUMMER)
                .filter(nummer -> !Werte.zeichen(text).contains(Werte.zeichen(nummer.wert())))
                .map(nummer -> widerspruch(rechnung, nummer, suche(NUMMER_DAVOR, seiten)))
                .ifPresent(ergebnis::add);
        rechnung.erste(Feld.RECHNUNGSDATUM)
                .flatMap(tag -> tag(rechnung, tag, DATUM_DAVOR, text, seiten))
                .ifPresent(ergebnis::add);
        rechnung.erste(Feld.RECHNUNGSBETRAG)
                .filter(betrag -> !nennt(betrag, text))
                .map(betrag -> widerspruch(rechnung, betrag, suche(BETRAG_DAVOR, seiten)))
                .ifPresent(ergebnis::add);
        // Was noch offen ist, steht nicht auf jeder Rechnung. Fällt es gar nicht auf, wenn schon alles bezahlt ist.
        rechnung.erste(Feld.ZAHLBETRAG)
                .filter(betrag -> !betrag.vergleichswert().equals("0.00")
                        && rechnung.erste(Feld.RECHNUNGSBETRAG)
                                .filter(brutto -> brutto.vergleichswert().equals(betrag.vergleichswert()))
                                .isEmpty()
                        && !nennt(betrag, text))
                .map(betrag -> widerspruch(rechnung, betrag, Optional.empty()))
                .ifPresent(ergebnis::add);
        Stream.of(Feld.FAELLIG, Feld.ABBUCHUNG)
                .flatMap(feld -> rechnung.erste(feld).stream())
                .flatMap(tag -> tag(rechnung, tag, FAELLIG_DAVOR, text, seiten).stream())
                .forEach(ergebnis::add);
        iban(rechnung, seiten).ifPresent(ergebnis::add);
        return ergebnis;
    }

    /** Nur wenn auf den Seiten ausdrücklich ein anderer Tag dafür steht. */
    private static Optional<Widerspruch> tag(
            ERechnung rechnung, Angabe tag, Pattern davor, String text, List<Seite> seiten) {
        return Datumsangaben.in(text).stream().anyMatch(da -> da.toString().equals(tag.vergleichswert()))
                ? Optional.empty()
                : suche(davor, seiten)
                        .filter(da -> Datumsangaben.in(da.wert()).size() == 1)
                        .map(da -> widerspruch(rechnung, tag, Optional.of(da)));
    }

    /** Nur wenn auf den Seiten Konten stehen und keines davon in den Daten. */
    private static Optional<Widerspruch> iban(ERechnung rechnung, List<Seite> seiten) {
        List<Angabe> inDaten = Stream.of(Feld.IBAN, Feld.IBAN_ABBUCHUNG)
                .flatMap(rechnung::alle)
                .toList();
        List<Fakt> aufSeiten = seiten.stream()
                .flatMap(seite -> Muster.in(seite.nr(), seite.text()).stream())
                .filter(fakt -> fakt.art() == Faktart.IBAN && fakt.pruefzifferStimmt())
                .toList();
        Set<String> bekannte =
                inDaten.stream().map(iban -> Werte.zeichen(iban.wert())).collect(Collectors.toSet());
        return inDaten.isEmpty()
                        || aufSeiten.isEmpty()
                        || aufSeiten.stream().anyMatch(iban -> bekannte.contains(iban.vergleichswert()))
                ? Optional.empty()
                : Optional.of(aufSeiten.getFirst())
                        .map(iban -> new Sichtbar(iban.wert(), iban.seite(), iban.anfang(), iban.ende()))
                        .map(iban -> widerspruch(rechnung, inDaten.getFirst(), Optional.of(iban)));
    }

    /** Egal, wie Tausender und Nachkommastellen getrennt sind. Ganze Beträge stehen oft ohne Nachkommastellen da. */
    private static boolean nennt(Angabe betrag, String text) {
        String[] teile = betrag.vergleichswert().replace("-", "").split("\\.");
        String ganze = teile[0].replaceAll("(?<=\\d)(?=(\\d{3})+$)", "[., '’]?");
        String rest = teile[1].equals("00") ? "(?:[.,](?:00|-{1,2}|–))?" : "[.,]" + teile[1];
        return Pattern.compile("(?<![\\d.,])" + ganze + rest + "(?!\\d|[.,]\\d)")
                .matcher(text)
                .find();
    }

    private static Optional<Sichtbar> suche(Pattern davor, List<Seite> seiten) {
        for (Seite seite : seiten) {
            Matcher treffer = davor.matcher(seite.text());
            if (treffer.find()) {
                return Optional.of(new Sichtbar(treffer.group(1), seite.nr(), treffer.start(1), treffer.end(1)));
            }
        }
        return Optional.empty();
    }

    private static Widerspruch widerspruch(ERechnung rechnung, Angabe angabe, Optional<Sichtbar> aufSeite) {
        return new Widerspruch(
                angabe.feld(), angabe.wert(), rechnung.seite(), angabe.anfang(), angabe.ende(), aufSeite.orElse(null));
    }
}
