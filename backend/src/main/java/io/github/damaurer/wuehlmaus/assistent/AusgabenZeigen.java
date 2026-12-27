package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.joining;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Kontosumme;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Kontouebersicht;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobuchung;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Sagt, wie viel jemand an einen Empfänger gezahlt hat. Die Summe rechnet die Datenbank aus den Kontobewegungen, das LLM
 * verrechnet sich zu leicht. Steht dort nichts, bleibt es eine Frage an die Dokumente.
 */
@Component
class AusgabenZeigen implements Lesen {

    /** So viele Schreibweisen des Empfängers stehen in der Antwort, damit eine falsche auffällt. */
    private static final int NAMEN_HOECHSTENS = 3;

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private static final List<String> MONATE = List.of(
            "januar",
            "februar",
            "märz",
            "april",
            "mai",
            "juni",
            "juli",
            "august",
            "september",
            "oktober",
            "november",
            "dezember");

    private static final String ZEIT =
            "(?:im jahr |in |im )?(?:(?:20\\d\\d)|dieses jahr|diesem jahr|letztes jahr|letzten jahr"
                    + "|vergangenes jahr|vergangenen jahr|voriges jahr|vorigen jahr|diesen monat|diesem monat|letzten monat"
                    + "|vergangenen monat|(?:" + String.join("|", MONATE) + ")(?: 20\\d\\d)?)";
    private static final String FUELLWORT = "(?: (?:denn|eigentlich|schon|bisher|insgesamt|zusammen|alles|so))*";

    private static final Pattern FRAGE = Pattern.compile(
            "^(?:was|wie ?viel)(?: geld)? (?:habe?|haben) (?<wir>ich|wir)" + FUELLWORT + "(?: (?<vorn>" + ZEIT + "))?"
                    + FUELLWORT + " (?:an|bei|beim) (?<wer>\\S.{0,80}?)(?: (?<hinten>" + ZEIT + "))?" + FUELLWORT
                    + " (?:gezahlt|bezahlt|überwiesen|ausgegeben)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern ARTIKEL = Pattern.compile(
            "^(?:die|der|den|dem|das|mein(?:e|en|em|er)?|unser(?:e|en|em|er)?)\\s+",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern JAHR = Pattern.compile("20\\d\\d");

    /** @param bis einschließlich */
    private record Zeitraum(
            @Nullable LocalDate von, @Nullable LocalDate bis) {

        static Zeitraum jahr(int jahr) {
            return new Zeitraum(LocalDate.of(jahr, 1, 1), LocalDate.of(jahr, 12, 31));
        }

        static Zeitraum monat(YearMonth monat) {
            return new Zeitraum(monat.atDay(1), monat.atEndOfMonth());
        }
    }

    private final Kontobewegungen kontobewegungen;
    private final Clock uhr;

    AusgabenZeigen(Kontobewegungen kontobewegungen, Clock uhr) {
        this.kontobewegungen = kontobewegungen;
        this.uhr = uhr;
    }

    /** {@code FunktionskatalogTest} legt dafür eine Buchung an die Stadtwerke an. */
    @Override
    public List<String> beispiele() {
        return List.of(
                "Was habe ich 2026 an die Stadtwerke gezahlt?",
                "Wie viel habe ich an die Stadtwerke überwiesen?",
                "Wie viel Geld habe ich insgesamt bei den Stadtwerken im November 2026 ausgegeben?",
                "Was haben wir im Jahr 2026 an unsere Stadtwerke bezahlt?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        Matcher frage = FRAGE.matcher(auftrag.text());
        if (!frage.matches() || frage.group("vorn") != null && frage.group("hinten") != null) {
            return null;
        }
        String wer = ARTIKEL.matcher(frage.group("wer")).replaceFirst("");
        Zeitraum zeitraum = zeitraum(frage.group("vorn") == null ? frage.group("hinten") : frage.group("vorn"));
        Vorfilter vorfilter =
                frage.group("wir").equalsIgnoreCase("wir") ? Vorfilter.ALLE : Vorfilter.von(auftrag.ich());
        Kontouebersicht treffer =
                kontobewegungen.uebersicht(auftrag.ich(), vorfilter, wer, zeitraum.von(), zeitraum.bis());
        List<Kontosumme> summen = treffer.summen().stream()
                .filter(summe -> summe.anzahlAusgaben() > 0)
                .toList();
        if (summen.isEmpty()) {
            return null;
        }
        List<String> namen = treffer.buchungen().stream()
                .filter(buchung ->
                        buchung.betrag().signum() < 0 && !buchung.name().isEmpty())
                .map(Kontobuchung::name)
                .distinct()
                .toList();
        List<Kontosumme> erstattet = treffer.summen().stream()
                .filter(summe -> summe.anzahlEinnahmen() > 0)
                .toList();
        return new Auskunft(
                Text.von(
                        "chat.konten.ausgaben",
                        "summe",
                        summen.stream()
                                .map(summe -> betrag(summe.ausgaben(), summe.waehrung()))
                                .collect(joining(" + ")),
                        "anzahl",
                        summen.stream().mapToLong(Kontosumme::anzahlAusgaben).sum(),
                        "mitZeitraum",
                        Boolean.toString(zeitraum.von() != null),
                        "von",
                        zeitraum.von() == null ? "" : TAG.format(zeitraum.von()),
                        "bis",
                        zeitraum.bis() == null ? "" : TAG.format(zeitraum.bis()),
                        "weitereNamen",
                        Math.max(0, namen.size() - NAMEN_HOECHSTENS),
                        "namen",
                        namen.isEmpty()
                                ? List.of(wer)
                                : namen.stream().limit(NAMEN_HOECHSTENS).toList(),
                        "erstattungen",
                        erstattet.stream()
                                .mapToLong(Kontosumme::anzahlEinnahmen)
                                .sum(),
                        "erstattet",
                        erstattet.stream()
                                .map(summe -> betrag(summe.einnahmen(), summe.waehrung()))
                                .collect(joining(" + ")),
                        "exporteVon",
                        TAG.format(treffer.von()),
                        "exporteBis",
                        TAG.format(treffer.bis())),
                List.of(),
                treffer.exporte().stream()
                        .filter(stand -> stand.anzahl() > 0)
                        .map(stand -> stand.dokument())
                        .toList(),
                Sprungziel.KONTOBEWEGUNGEN);
    }

    private Zeitraum zeitraum(@Nullable String angabe) {
        if (angabe == null) {
            return new Zeitraum(null, null);
        }
        String zeit = angabe.toLowerCase(Locale.GERMAN);
        YearMonth jetzt = YearMonth.now(uhr);
        Matcher jahr = JAHR.matcher(zeit);
        boolean mitJahr = jahr.find();
        for (int i = 0; i < MONATE.size(); i++) {
            if (zeit.contains(MONATE.get(i))) {
                // Ohne Jahr ist der letzte gemeint, der schon begonnen hat.
                YearMonth monat = mitJahr
                        ? YearMonth.of(Integer.parseInt(jahr.group()), i + 1)
                        : jetzt.getMonthValue() > i
                                ? jetzt.withMonth(i + 1)
                                : jetzt.minusYears(1).withMonth(i + 1);
                return Zeitraum.monat(monat);
            }
        }
        if (mitJahr) {
            return Zeitraum.jahr(Integer.parseInt(jahr.group()));
        }
        boolean dieses = zeit.contains("dies");
        return zeit.endsWith("monat")
                ? Zeitraum.monat(dieses ? jetzt : jetzt.minusMonths(1))
                : Zeitraum.jahr(dieses ? jetzt.getYear() : jetzt.getYear() - 1);
    }

    private static String betrag(BigDecimal betrag, String waehrung) {
        return String.format(Locale.GERMANY, "%,.2f %s", betrag, waehrung.equals("EUR") ? "€" : waehrung);
    }
}
