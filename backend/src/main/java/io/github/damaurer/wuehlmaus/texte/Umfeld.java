package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import io.github.damaurer.wuehlmaus.texte.Textsammler.Rohwort;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/** Was auf einer Seite um die Felder eines Formulars herum steht. Alle Maße in Zehntausendsteln der Seite. */
final class Umfeld {

    /** Weiter als so viele Zehntausendstel der Seite steht keine Beschriftung von ihrem Feld entfernt. */
    private static final int DARUEBER = 280;

    /** Mit einer Beschriftung weiter links zählt darüber nur, was so nah steht. */
    private static final int DICHT_DARUEBER = 120;

    private static final int DARUNTER = 200;

    /** Steht links etwas so nah, gehört es sicher zum Feld. Sonst geht vor, was dicht darüber steht. */
    private static final int LINKS_NAH = 400;

    /** @param knopf ein Kästchen oder ein Kreis, was daneben steht, gehört zu ihm */
    record Kasten(int[] lage, boolean knopf) {}

    /**
     * Ein Wort oder ein Feld auf einer Seite.
     *
     * @param stelle die wievielte Sache es ist, wenn es kein Wort ist
     */
    record Teil(int[] lage, @Nullable String wort, int stelle) {

        static Teil aus(Rohwort wort) {
            return new Teil(wort.lage(), wort.text(), -1);
        }

        int mitte() {
            return (lage[1] + lage[3]) / 2;
        }

        int hoehe() {
            return lage[3] - lage[1];
        }
    }

    private Umfeld() {}

    /** In der Reihenfolge, in der man sie liest. */
    static <T> List<T> ordne(List<T> sachen, Function<T, int[]> lage) {
        return zeilen(IntStream.range(0, sachen.size())
                        .mapToObj(i -> new Teil(lage.apply(sachen.get(i)), null, i))
                        .toList())
                .stream()
                .flatMap(List::stream)
                .map(teil -> sachen.get(teil.stelle()))
                .toList();
    }

    /**
     * Hängt den Text der Seite an, mit einer Marke an der Stelle jedes Feldes.
     *
     * @param felder jedes mit seiner Lage
     */
    static void schreibe(List<Teil> woerter, List<Formularfeld> felder, StringBuilder text) {
        List<Teil> teile = new ArrayList<>(woerter);
        for (int i = 0; i < felder.size(); i++) {
            List<Integer> lage = felder.get(i).lage();
            if (lage != null) {
                teile.add(new Teil(lage.stream().mapToInt(Integer::intValue).toArray(), null, i));
            }
        }
        for (List<Teil> zeile : zeilen(teile)) {
            text.append(zeile.stream()
                            .map(teil -> teil.wort() == null
                                    ? Formularinhalt.marke(felder.get(teil.stelle()))
                                    : Formularinhalt.bereinige(teil.wort()))
                            .filter(wort -> !wort.isEmpty())
                            .collect(Collectors.joining(" ")))
                    .append('\n');
        }
        text.append('\n');
    }

    /** Was ungefähr auf einer Höhe steht, von links nach rechts, die oberste Zeile zuerst. */
    static List<List<Teil>> zeilen(List<Teil> teile) {
        List<List<Teil>> zeilen = new ArrayList<>();
        for (Teil teil :
                teile.stream().sorted(Comparator.comparingInt(Teil::mitte)).toList()) {
            Teil erster = zeilen.isEmpty() ? null : zeilen.getLast().getFirst();
            if (erster != null && teil.mitte() - erster.mitte() <= Math.min(teil.hoehe(), erster.hoehe()) / 2) {
                zeilen.getLast().add(teil);
            } else {
                zeilen.add(new ArrayList<>(List.of(teil)));
            }
        }
        zeilen.forEach(zeile -> zeile.sort(Comparator.comparingInt(teil -> teil.lage()[0])));
        return zeilen;
    }

    /** Was in derselben Zeile bis zum nächsten Feld folgt. */
    static String rechts(int[] feld, List<Teil> woerter, List<int[]> felder) {
        int bis = felder.stream()
                .filter(anderes -> anderes[0] >= feld[2] && anderes[1] < feld[3] && anderes[3] > feld[1])
                .mapToInt(anderes -> anderes[0])
                .min()
                .orElse(Integer.MAX_VALUE);
        return satz(woerter.stream()
                .filter(wort -> wort.mitte() >= feld[1] && wort.mitte() <= feld[3])
                .filter(wort -> mitteX(wort) > feld[2] && mitteX(wort) < bis)
                .toList());
    }

    /**
     * Leer, wenn nichts in der Nähe steht.
     *
     * @param darauf alle Felder der Seite
     */
    static String beschriftung(int[] feld, boolean ankreuzen, List<Teil> woerter, List<Kasten> darauf) {
        List<Teil> zeile = woerter.stream()
                .filter(wort -> wort.mitte() >= feld[1] && wort.mitte() <= feld[3])
                .toList();
        if (ankreuzen) {
            // Was anzukreuzen ist, steht meistens rechts vom Kästchen.
            String rechts =
                    rechts(feld, woerter, darauf.stream().map(Kasten::lage).toList());
            if (!rechts.isEmpty()) {
                return rechts;
            }
        }
        Kasten voriges = darauf.stream()
                .filter(anderes -> anderes.lage()[2] <= feld[0])
                .filter(anderes -> anderes.lage()[1] < feld[3] && anderes.lage()[3] > feld[1])
                .max(Comparator.comparingInt(anderes -> anderes.lage()[2]))
                .orElse(null);
        int ab = voriges == null ? 0 : voriges.lage()[2];
        List<Teil> davor = zeile.stream()
                .filter(wort -> mitteX(wort) < feld[0] && mitteX(wort) >= ab)
                .toList();
        String links = satz(davor);
        int abstand =
                davor.stream().mapToInt(wort -> feld[0] - wort.lage()[2]).min().orElse(Integer.MAX_VALUE);
        if (!links.isEmpty() && (abstand <= LINKS_NAH || links.endsWith(":"))) {
            return links;
        }
        if (voriges != null && voriges.knopf()) {
            // Das gehört zum Kästchen davor.
            links = "";
        }
        int darueber = links.isEmpty() ? DARUEBER : DICHT_DARUEBER;
        int mitte = (feld[1] + feld[3]) / 2;
        String oben = satz(naechsteZeile(woerter.stream()
                .filter(wort -> wort.lage()[2] > feld[0] && wort.lage()[0] < feld[2])
                .filter(wort -> wort.mitte() < mitte && feld[1] - wort.lage()[3] <= darueber)
                .sorted(Comparator.comparingInt(Teil::mitte).reversed())
                .toList()));
        if (!oben.isEmpty()) {
            return oben;
        }
        // Unter der Linie, wie oft bei „Ort, Datum“. Nur, wenn dort nicht das nächste Feld beginnt.
        return links.isEmpty()
                ? satz(naechsteZeile(woerter.stream()
                        .filter(wort -> wort.lage()[2] > feld[0] && wort.lage()[0] < feld[2])
                        .filter(wort -> wort.mitte() > feld[3] && wort.lage()[1] - feld[3] <= DARUNTER)
                        .sorted(Comparator.comparingInt(Teil::mitte))
                        .toList()))
                : links;
    }

    /** @param woerter die dem Feld nächsten zuerst */
    private static List<Teil> naechsteZeile(List<Teil> woerter) {
        return woerter.isEmpty()
                ? woerter
                : woerter.stream()
                        .filter(wort ->
                                Math.abs(wort.mitte() - woerter.getFirst().mitte())
                                        <= woerter.getFirst().hoehe() / 2)
                        .toList();
    }

    static String satz(List<Teil> woerter) {
        return Formularinhalt.bereinige(woerter.stream()
                .sorted(Comparator.comparingInt(Umfeld::mitteX))
                .map(Teil::wort)
                .collect(Collectors.joining(" ")));
    }

    private static int mitteX(Teil wort) {
        return (wort.lage()[0] + wort.lage()[2]) / 2;
    }
}
