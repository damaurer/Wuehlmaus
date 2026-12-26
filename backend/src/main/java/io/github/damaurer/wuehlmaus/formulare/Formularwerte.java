package io.github.damaurer.wuehlmaus.formulare;

import static io.github.damaurer.wuehlmaus.formulare.Formularangabe.*;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.fakten.Faktart;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Faktangabe;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Gesucht;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.AktuelleAngabe;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.Angabenwert;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Setzt die Angaben einer Person in ein Formular ein, wörtlich und nie ohne zu sagen, woher sie kommen. */
@Component
class Formularwerte {

    /** Woher ein Wert kommt. */
    enum Wertquelle {
        /** Der Name des Kontos */
        KONTO,
        /** Selbst eingetragen oder bestätigt, unter „Meine Angaben“ */
        ANGABE,
        DOKUMENT
    }

    /** Warum ein Feld leer bleibt. */
    enum Leergrund {
        /** Kästchen und Listen. Das entscheidet nur die Person selbst */
        ENTSCHEIDUNG,
        UNTERSCHRIFT,
        /** Die App weiß nicht, was hineingehört */
        UNBEKANNT,
        /** Sie weiß es, kennt aber keinen Wert dafür */
        FEHLT,
        /** Der Name des Kontos besteht nicht aus genau zwei Wörtern */
        NAME_UNKLAR,
        /** Länger als das Feld */
        PASST_NICHT
    }

    /**
     * @param fakt wo er steht. Nur bei Werten aus Dokumenten
     * @param hinweis was dagegen spricht, dass er noch stimmt
     * @param pruefen von einem Bild abgelesen oder nicht eindeutig. So ein Feld ist im Formular gelb
     */
    record Formularwert(
            String wert,
            Wertquelle quelle,
            @Nullable Faktangabe fakt,
            @Nullable Text hinweis,
            boolean pruefen) {

        private Formularwert mit(String anderer) {
            return new Formularwert(anderer, quelle, fakt, hinweis, pruefen);
        }
    }

    /** Genau eines von beiden ist da. */
    record Ergebnis(@Nullable Formularwert wert, @Nullable Leergrund grund) {}

    /** Was sich nicht so schreibt, trennt die App nicht. */
    private static final Pattern ANSCHRIFTFORM = Pattern.compile(
            "(?<strasse>[^,]*\\p{L}[^,]*?) (?<haus>\\d+(?: ?\\p{L})?(?: ?[-/+] ?\\d+(?: ?\\p{L})?)?), (?<plz>\\d{5}) (?<ort>\\p{L}[^,\\d]*)");

    private static final Pattern NACHNAME_ZUERST =
            Pattern.compile("(?iu)(name|namen)\\b.*\\b(vorname|vornamen|rufname)\\b");

    private static final Pattern LEERES = Pattern.compile("[\\s./-]");

    /** So viele Felder weiter kann das für die Hausnummer stehen. */
    private static final int NAHE_FELDER = 2;

    private final JdbcClient jdbc;
    private final AktuelleAngaben angaben;
    private final Faktenauskunft fakten;

    Formularwerte(JdbcClient jdbc, AktuelleAngaben angaben, Faktenauskunft fakten) {
        this.jdbc = jdbc;
        this.angaben = angaben;
        this.fakten = fakten;
    }

    /**
     * Läuft mit {@code Zugriff.alsPerson}, damit nur zählt, was die Person sehen darf.
     *
     * @param absender von dem das Formular kommt. Kundennummern gelten nur bei ihm
     * @return zu jedem Feld, für das eine Angabe feststeht
     */
    Map<Integer, Ergebnis> setzeEin(
            UUID ich, @Nullable String absender, List<Formularfeld> felder, Map<Integer, Formularangabe> zuordnung) {
        String name = jdbc.sql("select name from person where id = ?")
                .param(ich)
                .query(String.class)
                .single()
                .strip();
        Map<Stammdatenart, Optional<Formularwert>> bekannte = new EnumMap<>(Stammdatenart.class);
        Map<Formularangabe, Optional<Formularwert>> nummern = new EnumMap<>(Formularangabe.class);
        TreeMap<Integer, Formularangabe> geordnet = new TreeMap<>(zuordnung);
        Map<Integer, Ergebnis> ergebnisse = new HashMap<>();
        for (Formularfeld feld : felder) {
            Formularangabe angabe = zuordnung.get(feld.nr());
            if (angabe == null) {
                continue;
            }
            Stammdatenart art = angabe.art();
            Ergebnis ergebnis;
            if (Set.of(VORNAME, NACHNAME, NAME).contains(angabe)) {
                ergebnis = name(name, angabe, feld.beschriftung());
            } else if (art == null) {
                ergebnis = gefunden(nummern.computeIfAbsent(angabe, eine -> nummer(ich, eine, absender)));
            } else {
                boolean mitHausnummer = !geordnet.subMap(feld.nr(), false, feld.nr() + NAHE_FELDER, true)
                        .containsValue(HAUSNUMMER);
                ergebnis = gefunden(bekannte.computeIfAbsent(art, eine -> bekannt(ich, eine))
                        .flatMap(wert -> teil(wert, angabe, mitHausnummer)));
            }
            ergebnisse.put(feld.nr(), passendGemacht(ergebnis, feld));
        }
        return ergebnisse;
    }

    private static Ergebnis gefunden(Optional<Formularwert> wert) {
        return new Ergebnis(wert.orElse(null), wert.isPresent() ? null : Leergrund.FEHLT);
    }

    private static Ergebnis name(String name, Formularangabe angabe, String beschriftung) {
        String[] teile = name.split("\\s+");
        // „Anna“ allein ist kein ganzer Name, und bei drei Wörtern ist offen, wo der Nachname beginnt.
        if (teile.length < 2 || teile.length > 2 && angabe != NAME) {
            return new Ergebnis(null, Leergrund.NAME_UNKLAR);
        }
        String wert = switch (angabe) {
            case VORNAME -> teile[0];
            case NACHNAME -> teile[1];
            default ->
                teile.length == 2 && NACHNAME_ZUERST.matcher(beschriftung).find() ? teile[1] + ", " + teile[0] : name;
        };
        return new Ergebnis(new Formularwert(wert, Wertquelle.KONTO, null, null, false), null);
    }

    private Optional<Formularwert> bekannt(UUID ich, Stammdatenart art) {
        AktuelleAngabe angabe = angaben.zu(ich, art);
        Angabenwert gilt = angabe.gilt();
        if (gilt == null) {
            return Optional.empty();
        }
        Fund fund = gilt.fund();
        if (!gilt.bestaetigt() && fund == null) {
            throw new IllegalStateException("Ein Wert ohne Herkunft");
        }
        Text hinweis = angabe.hinweistext();
        return Optional.of(new Formularwert(
                gilt.wert(),
                gilt.bestaetigt() ? Wertquelle.ANGABE : Wertquelle.DOKUMENT,
                gilt.bestaetigt() || fund == null ? null : fund.angabe(),
                hinweis,
                gilt.ungeprueft() || hinweis != null));
    }

    private Optional<Formularwert> nummer(UUID ich, Formularangabe angabe, @Nullable String absender) {
        if (absender == null) {
            return Optional.empty();
        }
        List<Fund> funde = fakten
                .schlageNach(
                        ich,
                        new Gesucht(
                                Faktart.NUMMER,
                                angabe == KUNDENNUMMER ? "kundennummer" : "vertragsnummer",
                                Set.of(ich),
                                true))
                .aktuelle()
                .stream()
                .filter(fund -> absender.equals(fund.dokument().absender()))
                .toList();
        if (funde.size() != 1) {
            return Optional.empty();
        }
        Faktangabe fakt = funde.getFirst().angabe();
        return Optional.of(
                new Formularwert(fakt.wert(), Wertquelle.DOKUMENT, fakt, null, fakt.pruefung() == Pruefstand.OFFEN));
    }

    /** Leer, wenn sich die Anschrift nicht sicher trennen lässt. */
    private static Optional<Formularwert> teil(Formularwert wert, Formularangabe angabe, boolean mitHausnummer) {
        if (angabe.art() != Stammdatenart.ANSCHRIFT || angabe == ANSCHRIFT) {
            return Optional.of(wert);
        }
        Matcher anschrift = ANSCHRIFTFORM.matcher(wert.wert());
        if (!anschrift.matches()) {
            return Optional.empty();
        }
        String strasse = anschrift.group("strasse");
        String haus = anschrift.group("haus");
        return Optional.of(wert.mit(
                switch (angabe) {
                    case STRASSE -> mitHausnummer ? strasse + " " + haus : strasse;
                    case HAUSNUMMER -> haus;
                    case PLZ -> anschrift.group("plz");
                    case ORT -> anschrift.group("ort");
                    default -> anschrift.group("plz") + " " + anschrift.group("ort");
                }));
    }

    /** Nummern stehen notfalls ohne Leerzeichen und Punkte da, abgeschnitten wird nichts. */
    private static Ergebnis passendGemacht(Ergebnis ergebnis, Formularfeld feld) {
        Formularwert wert = ergebnis.wert();
        Integer laenge = feld.laenge();
        if (wert == null || laenge == null || wert.wert().length() <= laenge) {
            return ergebnis;
        }
        String dicht = LEERES.matcher(wert.wert()).replaceAll("");
        boolean nummer =
                dicht.codePoints().anyMatch(Character::isDigit) && wert.wert().indexOf(',') < 0;
        return nummer && dicht.length() <= laenge
                ? new Ergebnis(wert.mit(dicht), null)
                : new Ergebnis(null, Leergrund.PASST_NICHT);
    }
}
