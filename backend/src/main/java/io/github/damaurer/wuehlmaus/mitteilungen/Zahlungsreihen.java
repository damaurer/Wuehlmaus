package io.github.damaurer.wuehlmaus.mitteilungen;

import static java.util.stream.Collectors.groupingBy;

import io.github.damaurer.wuehlmaus.dokumente.Absendernamen;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Geldbewegung;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Wer laufend abbucht oder überweist. Anders als beim Preisvergleich darf der Betrag schwanken, denn hier ist einer zu viel
 * besser als einer zu wenig.
 */
final class Zahlungsreihen {

    /**
     * @param kern Name zum Vergleichen, siehe {@link Absendernamen#kern}
     * @param eingang überweist etwas, sonst geht Geld dorthin
     * @param sicher sonst ist es nur eine Vermutung
     */
    record Reihe(String kern, String name, boolean eingang, Geldbewegung letzte, List<String> zwecke, boolean sicher) {}

    private enum Abstand {
        MONATLICH(25, 36, 3),
        VIERTELJAEHRLICH(80, 100, 2),
        HALBJAEHRLICH(170, 195, 2),
        JAEHRLICH(345, 385, 2);

        private final int von;
        private final int bis;
        /** So viele mit demselben Betrag genügen */
        private final int gleiche;

        Abstand(int von, int bis, int gleiche) {
            this.von = von;
            this.bis = bis;
            this.gleiche = gleiche;
        }

        boolean passt(Geldbewegung vorher, Geldbewegung danach) {
            long tage = ChronoUnit.DAYS.between(vorher.tag(), danach.tag());
            return tage >= von && tage <= bis;
        }
    }

    /** Schwankt der Betrag, könnten zwei auch Zufall sein. */
    private static final int VERSCHIEDENE = 3;

    /** Um so viele Tage darf sich die nächste Zahlung verspäten. */
    private static final int VERSPAETUNG = 14;

    /** Reicht ein Export nicht weiter, weiß niemand, ob das noch läuft. */
    private static final int MONATE_VERALTET = 15;

    /** In so vielen der letzten sechs Monate muss etwas mit einem {@link #LAUFEND Wort} dafür abgegangen sein. */
    private static final int MONATE_MIT_WORT = 3;

    private static final int NAME_HOECHSTENS = 60;

    private static final Pattern BARGELD =
            Pattern.compile("(?iU)bargeld|geldautomat|barauszahlung|bareinzahlung|\\b(?:ga|atm)\\b");

    private static final Pattern LAUFEND =
            Pattern.compile("(?iU)beitr[aä]g|miete|abschl[aä]g|\\brate\\b|darlehen|vertrag"
                    + "|versicherung|mitglied|\\babo|gebühr|prämie|dauerauftrag|gehalt|\\blohn|entgelt|rente\\b|kindergeld|bezüge"
                    + "|unterhalt|\\bkd\\.?-?nr|kundennummer|spende");

    private static final Pattern LASTSCHRIFT = Pattern.compile("(?iU)lastschrift|mandat");

    private Zahlungsreihen() {}

    /** @param eigeneNamen wie die Person heißt. Was sie sich selbst überweist, zählt nicht */
    static List<Reihe> finde(Collection<Geldbewegung> alle, Set<String> eigeneNamen, LocalDate heute) {
        Map<String, LocalDate> bekanntBis = new HashMap<>();
        alle.forEach(eine -> bekanntBis.merge(eine.konto(), eine.tag(), (a, b) -> a.isAfter(b) ? a : b));
        Map<String, List<Geldbewegung>> jeEmpfaenger = alle.stream()
                .filter(eine -> eine.betrag().signum() != 0
                        && (eine.iban().isBlank() || !bekanntBis.containsKey(eine.iban()))
                        && !BARGELD.matcher(eine.name() + " " + eine.zweck()).find())
                .sorted(Comparator.comparing(Geldbewegung::tag))
                .collect(groupingBy(
                        eine -> eine.betrag().signum() + kern(eine), LinkedHashMap::new, Collectors.toList()));
        List<Reihe> reihen = new ArrayList<>();
        jeEmpfaenger.values().forEach(zahlungen -> {
            Geldbewegung letzte = zahlungen.getLast();
            String kern = kern(letzte);
            if (kern.isEmpty() || eigeneNamen.contains(kern)) {
                return;
            }
            LocalDate ende = bekanntBis.get(letzte.konto());
            boolean veraltet = ende.isBefore(heute.minusMonths(MONATE_VERALTET));
            laufend(zahlungen, ende)
                    .ifPresent(sicher -> reihen.add(new Reihe(
                            kern,
                            name(letzte),
                            letzte.betrag().signum() > 0,
                            letzte,
                            zahlungen.stream()
                                    .map(Geldbewegung::zweck)
                                    .distinct()
                                    .toList(),
                            sicher && !veraltet)));
        });
        return reihen;
    }

    /**
     * @param zahlungen an denselben Empfänger, die älteste zuerst
     * @return ob es sicher ist. Leer, wenn es nicht nach etwas Laufendem aussieht
     */
    private static Optional<Boolean> laufend(List<Geldbewegung> zahlungen, LocalDate ende) {
        boolean mitWort = LAUFEND.matcher(
                        zahlungen.getLast().name() + " " + zahlungen.getLast().zweck())
                .find();
        boolean vielleicht = false;
        Map<BigDecimal, List<Geldbewegung>> jeBetrag = zahlungen.stream().collect(groupingBy(Geldbewegung::betrag));
        List<Geldbewegung> jeTag = jeTag(zahlungen);
        for (Abstand abstand : Abstand.values()) {
            for (List<Geldbewegung> gleiche : jeBetrag.values()) {
                if (laeuftNoch(gleiche.getLast(), abstand, ende)) {
                    int laenge = laengste(gleiche, abstand);
                    if (laenge >= abstand.gleiche) {
                        return Optional.of(true);
                    }
                    vielleicht |= laenge > 1;
                }
            }
            if (laeuftNoch(jeTag.getLast(), abstand, ende)) {
                int laenge = amStueck(jeTag, abstand);
                if (laenge >= VERSCHIEDENE || laenge > 1 && mitWort) {
                    return Optional.of(true);
                }
                vielleicht |= laenge > 1;
            }
        }
        long monate = zahlungen.stream()
                .filter(eine -> eine.tag().isAfter(ende.minusMonths(6)))
                .map(eine -> eine.tag().withDayOfMonth(1))
                .distinct()
                .count();
        if (mitWort && monate >= MONATE_MIT_WORT) {
            return Optional.of(true);
        }
        // Ein Jahresbeitrag steht in einem Export über zwölf Monate nur einmal.
        boolean imLetztenJahr = zahlungen.getLast().tag().isAfter(ende.minusMonths(13));
        boolean lastschrift = LASTSCHRIFT.matcher(zahlungen.getLast().zweck()).find();
        return vielleicht || imLetztenJahr && (mitWort || lastschrift && monate >= MONATE_MIT_WORT)
                ? Optional.of(false)
                : Optional.empty();
    }

    private static boolean laeuftNoch(Geldbewegung letzte, Abstand abstand, LocalDate ende) {
        return !letzte.tag().plusDays(abstand.bis + VERSPAETUNG).isBefore(ende);
    }

    /** Mehrere an einem Tag sind eine. */
    private static List<Geldbewegung> jeTag(List<Geldbewegung> zahlungen) {
        Map<LocalDate, Geldbewegung> tage = new LinkedHashMap<>();
        zahlungen.forEach(eine -> tage.putIfAbsent(eine.tag(), eine));
        return List.copyOf(tage.values());
    }

    /** Die letzten Zahlungen, solange zwischen zweien der Abstand passt. */
    private static int amStueck(List<Geldbewegung> zahlungen, Abstand abstand) {
        int laenge = 1;
        for (int i = zahlungen.size() - 1; i > 0 && abstand.passt(zahlungen.get(i - 1), zahlungen.get(i)); i--) {
            laenge++;
        }
        return laenge;
    }

    /** Dazwischen dürfen andere liegen, denn eine Firma kann mehrere Verträge mit demselben Betrag abbuchen. */
    private static int laengste(List<Geldbewegung> zahlungen, Abstand abstand) {
        int[] laengen = new int[zahlungen.size()];
        for (int i = 0; i < laengen.length; i++) {
            laengen[i] = 1;
            for (int j = i - 1;
                    j >= 0
                            && ChronoUnit.DAYS.between(
                                            zahlungen.get(j).tag(),
                                            zahlungen.get(i).tag())
                                    <= abstand.bis;
                    j--) {
                if (abstand.passt(zahlungen.get(j), zahlungen.get(i))) {
                    laengen[i] = Math.max(laengen[i], laengen[j] + 1);
                }
            }
        }
        return laengen[laengen.length - 1];
    }

    private static String kern(Geldbewegung eine) {
        String name = name(eine);
        return name.isEmpty() ? "" : Absendernamen.kern(name);
    }

    /** Manche Bank nennt den Empfänger nur im Verwendungszweck. Dort zählen die Wörter, Nummern wechseln. */
    private static String name(Geldbewegung eine) {
        String name = eine.name().isBlank()
                ? eine.zweck().replaceAll("[^\\p{L} ]+", " ").replaceAll("\\s+", " ")
                : eine.name();
        String kurz = name.strip();
        return kurz.length() > NAME_HOECHSTENS
                ? kurz.substring(0, NAME_HOECHSTENS).strip()
                : kurz;
    }
}
