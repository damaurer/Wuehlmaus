package io.github.damaurer.wuehlmaus.vergleiche;

import io.github.damaurer.wuehlmaus.vergleiche.Abrechnungsabfrage.Textseite;
import io.github.damaurer.wuehlmaus.vergleiche.Posten.Art;
import io.github.damaurer.wuehlmaus.vergleiche.Posten.Spalte;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Vergleichsstelle;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Vergleichswert;
import io.github.damaurer.wuehlmaus.vergleiche.Vorgaengersuche.Abrechnung;
import io.github.damaurer.wuehlmaus.vergleiche.Vorgaengersuche.Paar;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Welche Werte in zwei Abrechnungen stehen und wie sehr sie sich unterscheiden. */
final class Gegenueberstellung {

    /** Ab hier fällt eine Abweichung auf, nach oben und nach unten. */
    private static final int PROZENT = 10;

    /** Bei kleinen Beträgen sind viele Prozent wenig Geld. */
    private static final BigDecimal EURO = new BigDecimal(20);

    private Gegenueberstellung() {}

    /** Leer, wenn es außer Abschlägen und Nachzahlungen nichts zu vergleichen gibt. */
    static List<Vergleichswert> vergleiche(Paar paar, List<Textseite> neue, List<Textseite> vorige) {
        Map<String, Posten> jetzt = lies(paar.neue(), neue);
        Map<String, Posten> vorher = lies(paar.vorige(), vorige);
        List<Posten> gemeinsame = jetzt.values().stream()
                .filter(einer -> vorher.containsKey(einer.schluessel()))
                .filter(einer -> einer.wert().signum() != 0
                        || vorher.get(einer.schluessel()).wert().signum() != 0)
                .toList();
        if (gemeinsame.stream().allMatch(einer -> einer.art() == Art.VERRECHNUNG)) {
            return List.of();
        }
        Posten hauptwert = gemeinsame.stream()
                .filter(einer -> einer.art() == Art.GESAMT)
                .findFirst()
                .or(() -> gemeinsame.stream()
                        .filter(einer -> einer.art() == Art.SUMME)
                        .reduce((erste, letzte) -> letzte))
                .orElse(null);
        List<Vergleichswert> ergebnis = new ArrayList<>();
        for (Posten einer : gemeinsame) {
            ergebnis.add(vergleiche(paar, einer, vorher.get(einer.schluessel()), einer == hauptwert));
        }
        return ergebnis;
    }

    private static Map<String, Posten> lies(Abrechnung abrechnung, List<Textseite> seiten) {
        return Posten.lies(
                seiten.stream().map(Textseite::text).toList(),
                abrechnung.absender().contains("finanzamt") ? Spalte.ERSTE : Spalte.LETZTE);
    }

    private static Vergleichswert vergleiche(Paar paar, Posten jetzt, Posten vorher, boolean hauptwert) {
        boolean verschiedenLang = Vorgaengersuche.verschiedenLang(
                paar.neue().zeitraum(), paar.vorige().zeitraum());
        Integer prozent = verschiedenLang
                ? prozent(
                        vorher.wert()
                                .multiply(BigDecimal.valueOf(
                                        paar.neue().zeitraum().tage())),
                        jetzt.wert()
                                .multiply(BigDecimal.valueOf(
                                        paar.vorige().zeitraum().tage())))
                : prozent(vorher.wert(), jetzt.wert());
        boolean auffaellig = prozent != null
                && !verschiedenLang
                && jetzt.art() != Art.VERRECHNUNG
                && Math.abs(prozent) >= PROZENT
                && (!jetzt.einheit().equals(Posten.EURO)
                        || jetzt.wert().subtract(vorher.wert()).abs().compareTo(EURO) >= 0);
        return new Vergleichswert(
                jetzt.name(),
                jetzt.einheit(),
                stelle(paar.neue(), jetzt),
                stelle(paar.vorige(), vorher),
                prozent,
                hauptwert,
                auffaellig);
    }

    /** Auf ganze Prozent, sonst sähe es genauer aus, als es für einen Vergleich nötig ist. */
    static @Nullable Integer prozent(BigDecimal vorher, BigDecimal jetzt) {
        return vorher.signum() <= 0 || jetzt.signum() < 0
                ? null
                : jetzt.subtract(vorher)
                        .multiply(BigDecimal.valueOf(100))
                        .divide(vorher, 0, RoundingMode.HALF_UP)
                        .intValue();
    }

    private static Vergleichsstelle stelle(Abrechnung abrechnung, Posten posten) {
        return new Vergleichsstelle(abrechnung.nummer(), posten.seite(), posten.anfang(), posten.ende(), posten.wert());
    }

    static Optional<Vergleichswert> auffaelligster(List<Vergleichswert> werte) {
        return werte.stream()
                .filter(Vergleichswert::auffaellig)
                .max(Comparator.comparing(Vergleichswert::hauptwert).thenComparing(wert -> Math.abs(wert.prozent())));
    }
}
