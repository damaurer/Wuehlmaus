package io.github.damaurer.wuehlmaus.einordnung;

import static java.util.function.Predicate.not;

import io.github.damaurer.wuehlmaus.dokumente.Kategorien.Kategorie;
import io.github.damaurer.wuehlmaus.dokumente.Regeln.Vorgabe;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Grund;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Grundart;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Quellenbesitz;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Vorschlag;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Ziel;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import io.github.damaurer.wuehlmaus.suche.Bestaetigte.Aehnliches;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Macht aus den Angaben des LLM einen Vorschlag und übernimmt nur, was die Regeln zulassen.
 *
 * <p>Das LLM hat fremden Text gelesen, seine Antwort ist deshalb genauso wenig vertrauenswürdig. Alles muss
 * im Dokument stehen oder zu etwas Vorhandenem passen. Fehlt etwas, gibt es trotzdem immer ein Ziel.
 *
 * @param auszug was das LLM gelesen hat
 * @param heute in der eingestellten Zeitzone
 * @param quellenbesitz fehlt, wenn der Inhalt entscheidet, wem es gehört
 */
record Pruefung(
        Auszug auszug,
        Haushalt haushalt,
        List<String> arten,
        List<Kategorie> kategorien,
        LocalDate heute,
        @Nullable Quellenbesitz quellenbesitz) {

    /** Manche Briefe tragen ein etwas späteres Datum. */
    private static final int TAGE_VORAUS = 31;

    private static final int AELTESTES_JAHR = 1900;
    private static final int TITEL_HOECHSTENS = 100;
    private static final int ABSENDER_HOECHSTENS = 120;
    private static final int STELLE_MINDESTENS = 4;
    private static final int STELLE_HOECHSTENS = 160;

    /** So ähnlich sind fast nur Dokumente derselben Reihe, etwa Abrechnungen. Dann gilt auch der Besitzer. */
    private static final double SELBE_REIHE_AB = 0.9;

    /** Von den ähnlichsten müssen so viele am selben Ort liegen, sofern es so viele gibt. */
    private static final int EINIG = 3;

    private static final String SONSTIGES = "Sonstiges";

    private static final Pattern KEIN_WORT = Pattern.compile("[^\\p{L}\\d]+");
    private static final Set<String> OHNE_AUSSAGE =
            Set.of("der", "die", "das", "und", "für", "von", "vom", "zur", "zum", "gmbh", "mbh");

    private record Besitz(@Nullable UUID person, @Nullable UUID moeglich) {}

    /** Ob mit den Angaben etwas anzufangen ist. Ohne Kategorie lohnt ein zweiter Versuch. */
    boolean brauchbar(Angaben angaben) {
        return kategorie(angaben.kategorie()).isPresent();
    }

    /** @param vorgabe was die Regeln zu diesem Absender sagen. Das zählt mehr als alles andere */
    Vorschlag vorschlag(Angaben angaben, List<Aehnliches> aehnliche, Vorgabe vorgabe) {
        List<Grund> gruende = new ArrayList<>();
        List<Grund> zweifel = new ArrayList<>();
        if (auszug.mitAnweisung()) {
            zweifel.add(new Grund(Grundart.ANWEISUNG, null));
        }
        if (!brauchbar(angaben)) {
            zweifel.add(new Grund(Grundart.OHNE_LLM, null));
        } else if (!angaben.sicher()) {
            zweifel.add(new Grund(Grundart.LLM_UNSICHER, null));
        }

        Besitz besitz = besitz(angaben, gruende, zweifel);
        UUID kategorie = kategorie(angaben.kategorie())
                .or(() -> kategorie(SONSTIGES))
                .orElseThrow(() -> new IllegalStateException("Es gibt keine Kategorie für den Rest"));
        stelle(angaben.stelle()).ifPresent(text -> gruende.addFirst(new Grund(Grundart.TEXTSTELLE, text)));

        Ziel ziel = new Ziel(besitz.person(), kategorie);
        List<Ziel> alternativen = new ArrayList<>();
        Optional<Ziel> bestaetigt = bestaetigt(ziel, aehnliche).map(this::mitQuellenbesitz);
        if (bestaetigt.isPresent() && !bestaetigt.get().equals(ziel)) {
            alternativen.add(ziel);
            ziel = bestaetigt.get();
        }
        Optional<Ziel> geregelt = geregelt(ziel, vorgabe)
                .filter(ort -> quellenbesitz == null || vorgabe.kategorie() != null)
                .map(this::mitQuellenbesitz);
        if (geregelt.isPresent()) {
            alternativen.addFirst(ziel);
            ziel = geregelt.get();
            gruende.add(new Grund(Grundart.REGEL, null));
        }
        if (bestaetigt.equals(Optional.of(ziel))) {
            gruende.add(new Grund(Grundart.AEHNLICHE, null));
        }
        UUID besitzer = ziel.besitzer();
        kategorie(angaben.alternative()).ifPresent(andere -> alternativen.add(new Ziel(besitzer, andere)));
        if (besitz.moeglich() != null) {
            alternativen.add(new Ziel(besitz.moeglich(), ziel.kategorie()));
        }

        LocalDate datum = datum(angaben.datum()).orElse(null);
        if (datum == null || !Datumsangaben.in(auszug.text()).contains(datum)) {
            zweifel.add(new Grund(Grundart.DATUM_UNKLAR, null));
        }
        Integer jahr = jahr(angaben.jahr()).orElse(null);
        if (jahr == null && nachJahr(ziel.kategorie())) {
            zweifel.add(new Grund(Grundart.JAHR_UNKLAR, null));
        }
        gruende.addAll(zweifel);
        Ziel endgueltig = ziel;
        return new Vorschlag(
                art(angaben.art()).orElse(null),
                absender(angaben.absender()).orElse(null),
                datum,
                jahr,
                titel(angaben).orElse(null),
                endgueltig,
                alternativen.stream().filter(not(endgueltig::equals)).distinct().toList(),
                !zweifel.isEmpty(),
                auszug.teilweise(),
                List.copyOf(gruende));
    }

    /** Einer Person gehört nur, was sie auch nennt und was nicht an mehrere gerichtet ist. */
    private Besitz besitz(Angaben angaben, List<Grund> gruende, List<Grund> zweifel) {
        if (quellenbesitz != null) {
            gruende.add(new Grund(Grundart.QUELLE, quellenbesitz.quelle()));
            return new Besitz(quellenbesitz.person(), null);
        }
        List<Person> genannte = haushalt.genannte(auszug.text());
        Person einzige = genannte.size() == 1 ? genannte.getFirst() : null;
        Person gewaehlt = haushalt.person(angaben.besitzer()).orElse(null);
        if (gewaehlt != null && !genannte.contains(gewaehlt)) {
            zweifel.add(new Grund(Grundart.PERSON_FEHLT, gewaehlt.name()));
            gewaehlt = einzige;
        } else if (gewaehlt == null && !brauchbar(angaben)) {
            gewaehlt = einzige;
        }
        if (haushalt.gemeinsamGenannt(auszug.text())) {
            gruende.add(new Grund(Grundart.AN_MEHRERE, null));
            return new Besitz(null, id(gewaehlt));
        }
        if (gewaehlt != null && gewaehlt.equals(einzige)) {
            gruende.add(new Grund(Grundart.NENNT_PERSON, gewaehlt.name()));
        }
        return new Besitz(id(gewaehlt), gewaehlt == null ? id(einzige) : null);
    }

    private static @Nullable UUID id(@Nullable Person person) {
        return person == null ? null : person.id();
    }

    /** Dagegen kommt keine Regel an, nur ein Mensch. */
    private Ziel mitQuellenbesitz(Ziel ziel) {
        return quellenbesitz == null ? ziel : new Ziel(quellenbesitz.person(), ziel.kategorie());
    }

    /**
     * Wo ein Mensch ähnliche Dokumente haben wollte. Das zählt mehr als die Meinung des LLM, aber nur, wenn
     * sie alle am selben Ort liegen und der Besitzer zu diesem Text passt.
     */
    private Optional<Ziel> bestaetigt(Ziel ziel, List<Aehnliches> aehnliche) {
        List<Person> genannte = haushalt.genannte(auszug.text());
        List<Ziel> orte = aehnliche.stream()
                .filter(a -> new Ziel(a.besitzer(), ziel.kategorie()).equals(ziel)
                        || a.aehnlichkeit() >= SELBE_REIHE_AB
                                && (a.besitzer() == null
                                        ? genannte.size() != 1
                                        : genannte.stream()
                                                .anyMatch(person -> person.id().equals(a.besitzer()))))
                .limit(EINIG)
                .map(a -> new Ziel(a.besitzer(), a.kategorie()))
                .distinct()
                .toList();
        return orte.size() == 1 ? Optional.of(orte.getFirst()) : Optional.empty();
    }

    /** Einer Person gehört auch nach einer Regel nichts, was nur andere aus dem Haushalt nennt. Leer ohne Regel. */
    private Optional<Ziel> geregelt(Ziel ziel, Vorgabe vorgabe) {
        UUID kategorie = vorgabe.kategorie() == null ? ziel.kategorie() : vorgabe.kategorie();
        List<Person> genannte = haushalt.genannte(auszug.text());
        boolean besitzPasst = vorgabe.besitzer() != null
                && (vorgabe.besitzer().person() == null
                        || genannte.isEmpty()
                        || genannte.stream()
                                .anyMatch(person ->
                                        person.id().equals(vorgabe.besitzer().person())));
        return vorgabe.kategorie() != null || besitzPasst
                ? Optional.of(new Ziel(besitzPasst ? vorgabe.besitzer().person() : ziel.besitzer(), kategorie))
                : Optional.empty();
    }

    /** Nur eine vorhandene. */
    Optional<String> art(String angabe) {
        return arten.stream().filter(art -> art.equalsIgnoreCase(angabe)).findFirst();
    }

    private Optional<UUID> kategorie(String name) {
        return kategorien.stream()
                .filter(k -> k.name().equalsIgnoreCase(name))
                .map(Kategorie::id)
                .findFirst();
    }

    private boolean nachJahr(UUID kategorie) {
        return kategorien.stream().anyMatch(k -> k.id().equals(kategorie) && k.nachBetroffenemJahr());
    }

    /** Hat die Texterkennung sich beim Tag verlesen, genügt das Jahr. Der Zweifel daran bleibt vermerkt. */
    private Optional<LocalDate> datum(String angabe) {
        try {
            LocalDate datum = LocalDate.parse(angabe);
            boolean moeglich = datum.getYear() >= AELTESTES_JAHR && !datum.isAfter(heute.plusDays(TAGE_VORAUS));
            boolean belegt = Datumsangaben.in(auszug.text()).contains(datum) || nennt(datum.getYear());
            return moeglich && belegt ? Optional.of(datum) : Optional.empty();
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private Optional<Integer> jahr(String angabe) {
        return angabe.matches("\\d{4}")
                ? Optional.of(Integer.valueOf(angabe))
                        .filter(jahr -> jahr >= AELTESTES_JAHR && jahr <= heute.getYear() + 1)
                        .filter(this::nennt)
                : Optional.empty();
    }

    private boolean nennt(int jahr) {
        return Pattern.compile("(?<!\\d)" + jahr + "(?!\\d)")
                .matcher(auszug.text())
                .find();
    }

    /** Mindestens die Hälfte der Wörter muss im Dokument stehen. */
    Optional<String> absender(String angabe) {
        return Optional.of(angabe)
                .filter(name -> name.length() <= ABSENDER_HOECHSTENS)
                .filter(name -> anteilImText(name) >= 0.5);
    }

    /** Sonst bleibt der Name der Datei. Zahlen müssen alle stimmen, Wörter dürfen anders gebeugt sein. */
    private Optional<String> titel(Angaben angaben) {
        String titel = angaben.titel();
        List<String> imText = woerter(auszug.text());
        boolean zahlenStimmen =
                woerter(titel).stream().filter(wort -> wort.matches(".*\\d.*")).allMatch(imText::contains);
        return titel.length() <= TITEL_HOECHSTENS && zahlenStimmen && anteilImText(titel) >= 0.5
                ? Optional.of(titel)
                : Optional.empty();
    }

    /** Nur wörtlich, denn die Oberfläche zeigt sie als Zitat. */
    private Optional<String> stelle(String angabe) {
        String eineZeile = auszug.text().replaceAll("\\s+", " ");
        return angabe.length() >= STELLE_MINDESTENS
                        && angabe.length() <= STELLE_HOECHSTENS
                        && eineZeile.contains(angabe)
                ? Optional.of(angabe)
                : Optional.empty();
    }

    private double anteilImText(String angabe) {
        List<String> woerter = woerter(angabe).stream()
                .filter(wort -> wort.length() >= 3 && !OHNE_AUSSAGE.contains(wort))
                .toList();
        String text = " " + String.join(" ", woerter(auszug.text()));
        return woerter.stream()
                .mapToInt(wort -> text.contains(" " + stamm(wort)) ? 1 : 0)
                .average()
                .orElse(0);
    }

    /** Grob, damit „Kündigung“ auch zu „Kündigungen“ passt und „neuer“ zu „neue“. */
    private static String stamm(String wort) {
        return wort.length() > 5 ? wort.substring(0, wort.length() - 2) : wort;
    }

    private static List<String> woerter(String text) {
        return KEIN_WORT
                .splitAsStream(text.toLowerCase(Locale.GERMAN))
                .filter(not(String::isEmpty))
                .toList();
    }
}
