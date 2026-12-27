package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristfund;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Merkmal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * Eine Frist als Kalendereintrag nach RFC 5545: ein ganzer Tag mit einer Erinnerung einige Tage vorher. Ein Einspruch
 * steht schon einige Tage vor dem Ende im Kalender. Er enthält nur
 * Angaben aus dem Dokument und keine eigenen Sätze, denn die Sprache der Person kennt nur die Oberfläche.
 */
@Component
class Kalenderdatei {

    static final String TYP = "text/calendar;charset=UTF-8";

    /** Eine Kündigung muss oft noch mit der Post ankommen. */
    private static final int TAGE_VOR_KUENDIGUNG = 14;

    private static final int TAGE_VORHER = 3;
    private static final int UHRZEIT = 9;

    /** Längere Zeilen gehen in der nächsten weiter, die mit einem Leerzeichen beginnt. */
    private static final int BYTES_JE_ZEILE = 75;

    private static final DateTimeFormatter TAG = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter AUSGESCHRIEBEN = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter ZEITPUNKT =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private final Clock uhr;

    Kalenderdatei(Clock uhr) {
        this.uhr = uhr;
    }

    /** @param adresse unter der die Wühlmaus gerade geöffnet ist, zum Beispiel {@code https://wuehlmaus.local} */
    String schreibe(Fristfund fund, String adresse) {
        Frist frist = fund.frist();
        LocalDate tag = kalendertag(frist);
        Instant jetzt = uhr.instant();
        String link = adresse + "/dokumente/" + frist.dokument().nummer();
        String beschreibung = Stream.of(
                        frist.dokument().absender(),
                        frist.betrag() == null ? null : frist.betrag().wert(),
                        link)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
        return Stream.of(
                        "BEGIN:VCALENDAR",
                        "VERSION:2.0",
                        "PRODID:-//Wuehlmaus//Fristen//DE",
                        "BEGIN:VEVENT",
                        "UID:" + kennung(fund.merkmal()),
                        // Nach einer Berichtigung soll der Kalender den Eintrag ändern statt behalten.
                        "SEQUENCE:" + jetzt.getEpochSecond() / 60,
                        "DTSTAMP:" + ZEITPUNKT.format(jetzt),
                        beginn(frist, tag),
                        ende(frist, tag),
                        "SUMMARY:" + text(titel(frist)),
                        "DESCRIPTION:" + text(beschreibung),
                        "URL:" + link,
                        "TRANSP:TRANSPARENT",
                        "BEGIN:VALARM",
                        "ACTION:DISPLAY",
                        "DESCRIPTION:" + text(titel(frist)),
                        "TRIGGER:" + erinnerung(frist),
                        "END:VALARM",
                        "END:VEVENT",
                        "END:VCALENDAR")
                .map(Kalenderdatei::umbrochen)
                .collect(Collectors.joining("\r\n", "", "\r\n"));
    }

    private String beginn(Frist frist, LocalDate tag) {
        return hatUhrzeit(frist)
                ? "DTSTART:" + ZEITPUNKT.format(zeitpunkt(frist, tag))
                : "DTSTART;VALUE=DATE:" + TAG.format(tag);
    }

    /** Wie lange ein Termin dauert, steht selten dabei. */
    private String ende(Frist frist, LocalDate tag) {
        return hatUhrzeit(frist)
                ? "DTEND:" + ZEITPUNKT.format(zeitpunkt(frist, tag).plus(Duration.ofHours(1)))
                : "DTEND;VALUE=DATE:" + TAG.format(tag.plusDays(1));
    }

    private Instant zeitpunkt(Frist frist, LocalDate tag) {
        return tag.atTime(LocalTime.parse(Objects.requireNonNull(frist.uhrzeit())))
                .atZone(uhr.getZone())
                .toInstant();
    }

    /** Eine Frist gilt für den ganzen Tag, auch wenn eine Uhrzeit dabeisteht. */
    private static boolean hatUhrzeit(Frist frist) {
        return frist.art() == Fristart.TERMIN && frist.uhrzeit() != null;
    }

    private static LocalDate kalendertag(Frist frist) {
        return frist.rechenweg() == null ? frist.tag() : frist.rechenweg().kalendertag();
    }

    private static String titel(Frist frist) {
        if (frist.rechenweg() != null) {
            // Der Eintrag steht einige Tage vorher, deshalb gehört das Ende in den Titel. So heißt der Rechtsbehelf in
            // jeder Sprache.
            return "Einspruch bis " + AUSGESCHRIEBEN.format(frist.tag()) + ": "
                    + frist.dokument().titel();
        }
        String was = frist.angabe().bezeichnung();
        String titel = frist.dokument().titel();
        return frist.ausVertrag() ? "Kündigung: " + titel : was == null ? titel : was + ": " + titel;
    }

    /** Dieselbe Frist hat immer dieselbe Kennung, sonst stünde sie nach dem zweiten Mal doppelt im Kalender. */
    private static String kennung(Merkmal merkmal) {
        String alles = merkmal.dokument() + " " + merkmal.art() + " " + String.join(" ", merkmal.gelesen());
        return UUID.nameUUIDFromBytes(alles.getBytes(StandardCharsets.UTF_8)) + "@wuehlmaus";
    }

    /** Am Morgen einige Tage vorher, bei einem Einspruch am Tag des Eintrags, gerechnet vom Beginn des Tages. Ist es dafür zu spät, so bald wie möglich. */
    private static String erinnerung(Frist frist) {
        if (frist.rechenweg() != null) {
            return "PT" + UHRZEIT + "H";
        }
        if (hatUhrzeit(frist)) {
            return frist.tage() > 1 ? "-PT24H" : "-PT2H";
        }
        int tage = Math.clamp(
                frist.tage() - 1L,
                0,
                switch (frist.art()) {
                    case KUENDIGUNG -> TAGE_VOR_KUENDIGUNG;
                    case TERMIN -> 1;
                    default -> TAGE_VORHER;
                });
        return tage == 0 ? "PT" + UHRZEIT + "H" : "-PT" + (tage * 24 - UHRZEIT) + "H";
    }

    private static String text(String wert) {
        return wert.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replaceAll("\\R", "\\\\n")
                .replaceAll("\\p{Cntrl}", " ");
    }

    private static String umbrochen(String zeile) {
        StringBuilder ergebnis = new StringBuilder();
        int bytes = 0;
        for (int zeichen : zeile.codePoints().toArray()) {
            String einzeln = Character.toString(zeichen);
            int laenge = einzeln.getBytes(StandardCharsets.UTF_8).length;
            if (bytes + laenge > BYTES_JE_ZEILE) {
                ergebnis.append("\r\n ");
                bytes = 1;
            }
            ergebnis.append(einzeln);
            bytes += laenge;
        }
        return ergebnis.toString();
    }
}
