package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Kontoexport.Art;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Erkennt in einer CSV-Datei eine Tabelle mit Umsätzen. Welche Spalte was bedeutet, entscheidet erst die Zuordnung, die
 * jemand in der App bestätigt.
 */
final class Umsatztabelle {

    /** Mehr hat kein Export eines Kontos, auch nicht über viele Jahre. */
    private static final int BYTES_HOECHSTENS = 30_000_000;

    private static final int ZEILEN_HOECHSTENS = 100_000;
    private static final int SPALTEN_HOECHSTENS = 60;
    private static final int ZELLE_HOECHSTENS = 1_000;

    /** So viele Zeilen mit Konto, Zeitraum und Saldo stehen höchstens vor der Tabelle. */
    private static final int VORSPANN_HOECHSTENS = 40;

    private static final int GENUTZTE_SPALTEN = 3;

    private static final Pattern TAG = Pattern.compile(
            "(?iu)^(?:datum|date|valuta|wert|.*(?:buchung|buchungs(?:tag|datum)|booking date|completed date"
                    + "|wertstellung.*|valutadatum|transaction date))$");
    private static final Pattern BETRAG =
            Pattern.compile("(?iu)^(?:.*betrag.*|umsatz\\b.*|amount\\b.*|soll|netto|brutto)$");

    private static final Pattern IBAN = Pattern.compile("(?<![A-Z0-9])DE\\d{2}(?: ?\\d{4}){4} ?\\d{2}(?!\\d)");

    /** So schreiben ältere Programme der Banken. */
    private static final Charset WINDOWS = Charset.forName("windows-1252");

    private Umsatztabelle() {}

    /** @param name der Datei, manche Banken nennen darin das Konto */
    static Optional<Kontoexport> lies(Path datei, String name) throws IOException {
        if (Files.size(datei) > BYTES_HOECHSTENS) {
            return Optional.empty();
        }
        String text = text(Files.readAllBytes(datei));
        return Stream.of(';', ',', '\t')
                .map(trenner -> lies(text, name, trenner))
                .flatMap(Optional::stream)
                // Mit dem falschen Trennzeichen bleiben weniger Spalten übrig.
                .max(Comparator.comparingInt(
                        export -> export.zeilen().getFirst().size()));
    }

    private static Optional<Kontoexport> lies(String text, String name, char trenner) {
        List<List<String>> alle = zeilen(text, trenner);
        for (int i = 0; i < Math.min(alle.size(), VORSPANN_HOECHSTENS); i++) {
            List<String> kopf = alle.get(i);
            if (istKopf(kopf)) {
                String davor = Stream.concat(alle.subList(0, i).stream().flatMap(List::stream), Stream.of(name))
                        .collect(Collectors.joining("\n"));
                Matcher iban = IBAN.matcher(davor.replace('_', ' '));
                List<List<String>> zeilen = new ArrayList<>();
                for (List<String> zeile : alle.subList(i, alle.size())) {
                    if (zeile.stream().filter(zelle -> !zelle.isEmpty()).count() >= 2) {
                        zeilen.add(aufBreite(zeile, kopf.size()));
                    }
                }
                return Optional.of(
                        new Kontoexport(Art.CSV, iban.find() ? CamtLeser.ohneLeerzeichen(iban.group()) : "", zeilen));
            }
        }
        return Optional.empty();
    }

    private static boolean istKopf(List<String> zeile) {
        return zeile.size() <= SPALTEN_HOECHSTENS
                && zeile.stream().filter(zelle -> !zelle.isEmpty()).count() >= GENUTZTE_SPALTEN
                && zeile.stream().anyMatch(zelle -> TAG.matcher(zelle).matches())
                && zeile.stream().anyMatch(zelle -> BETRAG.matcher(zelle).matches());
    }

    private static List<String> aufBreite(List<String> zeile, int breite) {
        List<String> ergebnis = new ArrayList<>(zeile.subList(0, Math.min(zeile.size(), breite)));
        while (ergebnis.size() < breite) {
            ergebnis.add("");
        }
        return List.copyOf(ergebnis);
    }

    private static String text(byte[] inhalt) {
        if (inhalt.length >= 2 && (inhalt[0] == -1 && inhalt[1] == -2 || inhalt[0] == -2 && inhalt[1] == -1)) {
            return new String(inhalt, StandardCharsets.UTF_16);
        }
        try {
            String text = StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(inhalt))
                    .toString();
            return text.startsWith("\ufeff") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            return new String(inhalt, WINDOWS);
        }
    }

    /** Nach RFC 4180: In Anführungszeichen dürfen Trennzeichen und Zeilenenden stehen. */
    private static List<List<String>> zeilen(String text, char trenner) {
        List<List<String>> ergebnis = new ArrayList<>();
        List<String> zeile = new ArrayList<>();
        StringBuilder zelle = new StringBuilder();
        boolean inAnfuehrung = false;
        for (int i = 0; i <= text.length() && ergebnis.size() < ZEILEN_HOECHSTENS; i++) {
            char zeichen = i == text.length() ? '\n' : text.charAt(i);
            if (inAnfuehrung && i < text.length()) {
                if (zeichen != '"') {
                    zelle.append(zeichen);
                } else if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    zelle.append('"');
                    i++;
                } else {
                    inAnfuehrung = false;
                }
            } else if (zeichen == '"' && zelle.toString().isBlank()) {
                inAnfuehrung = true;
            } else if (zeichen == trenner || zeichen == '\n') {
                // Für Zellen, die niemand braucht, reicht es zu wissen, dass es sie gibt.
                zeile.add(zeile.size() < SPALTEN_HOECHSTENS ? sauber(zelle) : "");
                zelle.setLength(0);
                if (zeichen == '\n') {
                    ergebnis.add(zeile);
                    zeile = new ArrayList<>();
                }
            } else {
                zelle.append(zeichen);
            }
        }
        return ergebnis;
    }

    private static String sauber(StringBuilder zelle) {
        String text = Textsammler.raeumeAuf(zelle.toString())
                .replaceAll("[\\s\\p{Cf}]+", " ")
                .strip();
        return text.substring(0, Math.min(text.length(), ZELLE_HOECHSTENS));
    }
}
