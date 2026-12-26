package io.github.damaurer.wuehlmaus.erwartungen;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Die Tage, an denen gleichartige Dokumente kamen, und was daran fehlt.
 *
 * <p>Verglichen wird immer nur der Abstand zum vorigen Dokument, nicht ein fester Tag im Monat. Stellt eine Bank ihre
 * Auszüge irgendwann am 15. statt am 1. aus, geht es von dort aus weiter.
 */
final class Zeitreihe {

    /** Was länger her ist, hat für die Frage, wie oft etwas kommt, nichts mehr zu sagen. */
    private static final int FUER_DEN_RHYTHMUS = 12;

    /** Anteil der Abstände, die zum Rhythmus passen müssen */
    private static final double PASSEND = 0.8;

    /** Anteil des Erwarteten, der da sein muss */
    private static final double VOLLSTAENDIG = 0.75;

    /** Anteil des Vorhandenen, der nicht außer der Reihe kommt. Sonst wären es eher Einkäufe als Auszüge. */
    private static final double IN_DER_REIHE = 0.7;

    /** Passt ein Abstand nicht genau, fehlt erst etwas, wenn er deutlich zu groß ist. */
    private static final double IM_ZWEIFEL_DA = 0.35;

    /**
     * @param fehlt an diesen Tagen etwa wäre eines zu erwarten gewesen, der früheste zuerst
     * @param naechstes etwa dann kommt das nächste
     */
    record Luecken(List<LocalDate> fehlt, LocalDate naechstes) {}

    /** Ohne solche, die außer der Reihe kamen */
    private final List<LocalDate> kette;

    private final List<LocalDate> tage;
    private final Rhythmus rhythmus;

    private Zeitreihe(List<LocalDate> tage, Rhythmus rhythmus) {
        this.tage = tage;
        this.rhythmus = rhythmus;
        this.kette = kette();
    }

    /** Leer, wenn die Dokumente nicht regelmäßig kommen oder seit langem keines mehr kam. */
    static Optional<Rhythmus> erkenne(Collection<LocalDate> tage, LocalDate heute) {
        List<LocalDate> sortiert = sortiert(tage);
        return Arrays.stream(Rhythmus.values())
                .filter(rhythmus -> sortiert.size() >= rhythmus.mindestens())
                .filter(rhythmus -> new Zeitreihe(sortiert, rhythmus).istRegelmaessig(heute))
                .findFirst();
    }

    /** @param tage mindestens einer */
    static Luecken luecken(Collection<LocalDate> tage, Rhythmus rhythmus, LocalDate heute) {
        Zeitreihe reihe = new Zeitreihe(sortiert(tage), rhythmus);
        List<LocalDate> fehlt = new ArrayList<>();
        for (int i = 1; i < reihe.kette.size(); i++) {
            LocalDate vorher = reihe.kette.get(i - 1);
            LocalDate nachher = reihe.kette.get(i);
            int anzahl = reihe.ausgefallen(vorher, nachher);
            long abstand = ChronoUnit.DAYS.between(vorher, nachher);
            for (int nr = 1; nr <= anzahl; nr++) {
                fehlt.add(vorher.plusDays(Math.round((double) abstand * nr / (anzahl + 1))));
            }
        }
        List<LocalDate> amEnde = reihe.amEnde(heute);
        fehlt.addAll(amEnde);
        return new Luecken(fehlt, reihe.erwartet(amEnde.size() + 1));
    }

    /** Ab diesem Tag gilt es als ausgeblieben. */
    static LocalDate faellig(LocalDate erwartet, Rhythmus rhythmus) {
        return erwartet.plusDays(rhythmus.karenz());
    }

    /** Ob beide Tage dasselbe erwartete Dokument meinen. */
    static boolean istDasselbe(LocalDate einer, LocalDate anderer, Rhythmus rhythmus) {
        return Math.abs(monate(einer, anderer)) <= rhythmus.monate() / 2.0;
    }

    private static List<LocalDate> sortiert(Collection<LocalDate> tage) {
        return tage.stream().distinct().sorted().toList();
    }

    private boolean istRegelmaessig(LocalDate heute) {
        List<LocalDate> neueste = kette.subList(Math.max(0, kette.size() - FUER_DEN_RHYTHMUS), kette.size());
        int abstaende = neueste.size() - 1;
        if (neueste.size() < rhythmus.mindestens()) {
            return false;
        }
        int passende = 0;
        int ausgefallen = 0;
        for (int i = 1; i <= abstaende; i++) {
            passende += passt(neueste.get(i - 1), neueste.get(i)) ? 1 : 0;
            ausgefallen += ausgefallen(neueste.get(i - 1), neueste.get(i));
        }
        long seitDem =
                tage.stream().filter(tag -> !tag.isBefore(neueste.getFirst())).count();
        return passende >= PASSEND * abstaende
                && abstaende >= VOLLSTAENDIG * (abstaende + ausgefallen)
                && neueste.size() >= IN_DER_REIHE * seitDem
                && amEnde(heute).size() <= rhythmus.ausfaelle();
    }

    /** Ein Dokument außer der Reihe, etwa eine Korrektur, verschiebt nicht, wann das nächste zu erwarten ist. */
    private List<LocalDate> kette() {
        List<LocalDate> ergebnis = new ArrayList<>();
        ergebnis.add(tage.getFirst());
        for (int i = 1; i < tage.size(); i++) {
            LocalDate voriges = ergebnis.getLast();
            LocalDate tag = tage.get(i);
            if (passt(voriges, tag) || schritte(voriges, tag) >= 0.5 && !kommtNochEinPassendes(voriges, i + 1)) {
                ergebnis.add(tag);
            }
        }
        return ergebnis;
    }

    private boolean kommtNochEinPassendes(LocalDate voriges, int ab) {
        return tage.stream()
                .skip(ab)
                .takeWhile(tag -> schritte(voriges, tag) <= 2.5)
                .anyMatch(tag -> passt(voriges, tag));
    }

    private boolean passt(LocalDate vorher, LocalDate nachher) {
        double schritte = schritte(vorher, nachher);
        return schritte > 0.5 && Math.abs(schritte - Math.round(schritte)) <= rhythmus.toleranz();
    }

    /** So viele Dokumente fehlen zwischen diesen beiden. */
    private int ausgefallen(LocalDate vorher, LocalDate nachher) {
        double schritte = schritte(vorher, nachher);
        long gekommen = passt(vorher, nachher) ? Math.round(schritte) : (long) (schritte + IM_ZWEIFEL_DA);
        return (int) Math.max(0, gekommen - 1);
    }

    private List<LocalDate> amEnde(LocalDate heute) {
        List<LocalDate> fehlt = new ArrayList<>();
        while (!faellig(erwartet(fehlt.size() + 1), rhythmus).isAfter(heute)) {
            fehlt.add(erwartet(fehlt.size() + 1));
        }
        return fehlt;
    }

    /** @param nr 1 für das erste nach dem letzten vorhandenen */
    private LocalDate erwartet(int nr) {
        return kette.getLast().plusMonths((long) nr * rhythmus.monate());
    }

    private double schritte(LocalDate vorher, LocalDate nachher) {
        return monate(vorher, nachher) / rhythmus.monate();
    }

    /** So sind vom 31. Januar bis zum 28. Februar und von dort bis zum 31. März jeweils ziemlich genau ein Monat. */
    private static double monate(LocalDate von, LocalDate bis) {
        return stelle(bis) - stelle(von);
    }

    private static double stelle(LocalDate tag) {
        return tag.getYear() * 12.0 + tag.getMonthValue() + (tag.getDayOfMonth() - 1.0) / tag.lengthOfMonth();
    }
}
