package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.texte.Kontoexport;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Macht aus den Zeilen einer CSV-Tabelle Umsätze. Wie Tage und Beträge geschrieben sind, ergibt sich je Spalte aus allen
 * Zeilen, denn {@code 1.234} und {@code 03/04/2026} sind für sich allein mehrdeutig.
 */
final class Tabellenleser {

    /** @param uebersprungen Zeilen ohne lesbaren Tag oder Betrag und solche, die nur vorgemerkt sind */
    record Gelesen(List<Umsatz> umsaetze, int uebersprungen) {}

    private static final Pattern VORGEMERKT =
            Pattern.compile("(?iu)(?:umsatz )?vorgemerkt|pending|reverted|declined|storniert");
    private static final Pattern TAG = Pattern.compile("(\\d{1,4})[./-](\\d{1,2})[./-](\\d{4}|\\d{2})(?!\\d).*");
    private static final Pattern MIT_KOMMASTELLEN = Pattern.compile(".*([.,])\\d{1,2}");
    private static final Pattern WAEHRUNG = Pattern.compile("[A-Z]{3}");
    private static final Pattern WAEHRUNG_IM_KOPF = Pattern.compile("(?:\\(| in )([A-Z]{3})\\)?");
    private static final String EURO = "EUR";

    private final Kontoexport export;
    private final Spaltenwahl wahl;
    private final char komma;
    private final boolean monatZuerst;

    private Tabellenleser(Kontoexport export, Spaltenwahl wahl) {
        this.export = export;
        this.wahl = wahl;
        this.komma = komma();
        this.monatZuerst = monatZuerst();
    }

    static Gelesen lies(Kontoexport export, Spaltenwahl wahl) {
        return new Tabellenleser(export, wahl).lies();
    }

    private Gelesen lies() {
        List<Umsatz> umsaetze = new ArrayList<>();
        List<List<String>> zeilen = zeilen();
        for (List<String> zeile : zeilen) {
            umsatz(zeile).ifPresent(umsaetze::add);
        }
        return new Gelesen(umsaetze, zeilen.size() - umsaetze.size());
    }

    private Optional<Umsatz> umsatz(List<String> zeile) {
        LocalDate tag = tag(zeile.get(wahl.tag()));
        BigDecimal betrag = betrag(zeile);
        if (tag == null
                || betrag == null
                || zeile.stream().anyMatch(zelle -> VORGEMERKT.matcher(zelle).matches())) {
            return Optional.empty();
        }
        String konto = ohneLeerzeichen(zelle(zeile, wahl.konto()));
        return Optional.of(new Umsatz(
                konto.isEmpty() ? export.konto() : konto,
                tag,
                betrag,
                waehrung(zeile),
                zelle(zeile, betrag.signum() > 0 && wahl.zahler() != null ? wahl.zahler() : wahl.name()),
                ohneLeerzeichen(zelle(zeile, wahl.iban())),
                wahl.zweck().stream()
                        .map(zeile::get)
                        .filter(text -> !text.isEmpty())
                        .collect(Collectors.joining(" ")),
                ""));
    }

    private List<List<String>> zeilen() {
        return export.zeilen().subList(1, export.zeilen().size());
    }

    private static String zelle(List<String> zeile, @Nullable Integer spalte) {
        return spalte == null ? "" : zeile.get(spalte);
    }

    private static String ohneLeerzeichen(String iban) {
        return iban.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
    }

    private String waehrung(List<String> zeile) {
        String wert = zelle(zeile, wahl.waehrung()).toUpperCase(Locale.ROOT);
        if (WAEHRUNG.matcher(wert).matches()) {
            return wert;
        }
        Matcher imKopf = WAEHRUNG_IM_KOPF.matcher(export.zeilen().getFirst().get(wahl.betrag()));
        return imKopf.find() ? imKopf.group(1) : EURO;
    }

    private @Nullable BigDecimal betrag(List<String> zeile) {
        BigDecimal betrag = zahl(zeile.get(wahl.betrag()));
        if (wahl.haben() != null) {
            BigDecimal haben = zahl(zeile.get(wahl.haben()));
            boolean einnahme = haben != null && haben.signum() != 0;
            // Ausgaben stehen in ihrer Spalte mit oder ohne Minus.
            return einnahme ? haben.abs() : betrag == null ? null : betrag.abs().negate();
        }
        if (betrag == null || wahl.richtung() == null) {
            return betrag;
        }
        String richtung = zeile.get(wahl.richtung()).toUpperCase(Locale.ROOT);
        return richtung.startsWith("S") || richtung.startsWith("D")
                ? betrag.abs().negate()
                : richtung.startsWith("H") || richtung.startsWith("C") ? betrag.abs() : null;
    }

    private @Nullable BigDecimal zahl(String zelle) {
        String wert = roh(zelle);
        boolean negativ = wert.startsWith("-") || wert.endsWith("-");
        String ziffern = wert.replaceAll("^[+-]|[+-]$", "")
                .replace(komma == ',' ? "." : ",", "")
                .replace(komma, '.');
        if (!ziffern.matches("\\d{1,12}(?:\\.\\d+)?|\\.\\d+")) {
            return null;
        }
        BigDecimal zahl = new BigDecimal(ziffern);
        return negativ ? zahl.negate() : zahl;
    }

    /** Ohne Währung und ohne Zeichen, die nur Tausender trennen. */
    private static String roh(String zelle) {
        return zelle.replace('\u2212', '-').replaceAll("[\\s'’€$£]|\\p{L}", "");
    }

    /** Was in den meisten Zeilen vor einer oder zwei letzten Ziffern steht. Sonst schreibt es die Bank wie hier üblich. */
    private char komma() {
        int punkte = 0;
        int kommas = 0;
        for (List<String> zeile : zeilen()) {
            Matcher treffer =
                    MIT_KOMMASTELLEN.matcher(roh(zeile.get(wahl.betrag())).replaceAll("[+-]$", ""));
            if (treffer.matches()) {
                if (treffer.group(1).equals(",")) {
                    kommas++;
                } else {
                    punkte++;
                }
            }
        }
        return punkte > kommas ? '.' : ',';
    }

    /** Nur, wenn sonst mancher Tag keiner wäre. */
    private boolean monatZuerst() {
        return zeilen().stream()
                .map(zeile -> TAG.matcher(zeile.get(wahl.tag())))
                .anyMatch(tag -> tag.matches()
                        && tag.group(1).length() <= 2
                        && Integer.parseInt(tag.group(1)) <= 12
                        && Integer.parseInt(tag.group(2)) > 12);
    }

    private @Nullable LocalDate tag(String zelle) {
        Matcher tag = TAG.matcher(zelle);
        if (!tag.matches()) {
            return null;
        }
        int erste = Integer.parseInt(tag.group(1));
        int zweite = Integer.parseInt(tag.group(2));
        int dritte = Integer.parseInt(tag.group(3));
        try {
            if (tag.group(1).length() == 4) {
                return LocalDate.of(erste, zweite, dritte);
            }
            int jahr = tag.group(3).length() == 2 ? 2000 + dritte : dritte;
            return monatZuerst ? LocalDate.of(jahr, erste, zweite) : LocalDate.of(jahr, zweite, erste);
        } catch (DateTimeException e) {
            return null;
        }
    }
}
