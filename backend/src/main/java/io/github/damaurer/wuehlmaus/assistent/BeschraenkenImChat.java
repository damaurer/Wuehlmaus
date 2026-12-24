package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Ordnerzeile;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtregel;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtziel;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Kategorien;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import io.github.damaurer.wuehlmaus.personen.Gruppen;
import io.github.damaurer.wuehlmaus.personen.Gruppen.Gruppe;
import io.github.damaurer.wuehlmaus.personen.Konten;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Legt fest, wer ein Dokument, einen Ordner oder die eigenen Dokumente einer Art sehen darf. */
@Component
class BeschraenkenImChat implements Chatfunktion.Aendern {

    private static final String BEISPIEL = "Nur ich soll Dokument 12 sehen.";
    private static final String ORDNERBEISPIEL = "Nur ich soll den Ordner %s sehen.";

    private static final String DUERFEN = "(?:soll|sollen|darf|dürfen|kann|können)";
    private static final String SEHEN = "(?:sehen|lesen|finden)(?: (?:dürfen|können))?";

    /** Ohne {@link Auftrag#KEINE_FRAGE}, das ein „darf“ am Anfang ausschließt, sonst wie dort. */
    private static final List<Pattern> NUR = Auftrag.muster(
            "(?:bitte )?nur (?<wer>.+?) " + DUERFEN + " (?<was>.+?) " + SEHEN,
            Auftrag.KEINE_FRAGE + "(?<was>.+?) " + DUERFEN + " (?:bitte )?nur (?<wer>.+?) " + SEHEN,
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "beschränke? (?:bitte )?(?<was>.+) auf (?<wer>.+?)(?: bitte)?",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE
                    + "(?<was>.+?)(?: bitte)? auf (?<wer>(?:(?! auf ).)+) (?:beschränken|einschränken)");

    private static final List<Pattern> ALLE = Auftrag.muster(
            "(?:bitte )?(?:wieder )?alle " + DUERFEN + " (?:wieder )?(?<was>.+?)(?: wieder)? " + SEHEN,
            Auftrag.KEINE_FRAGE + "(?<was>.+?) " + DUERFEN + " (?:wieder )?alle(?: wieder)? " + SEHEN,
            Auftrag.KEINE_FRAGE + Auftrag.BITTE
                    + "(?:hebe?|nimm) (?:bitte )?die beschränkung (?:von|vom|für|bei) (?<was>.+?) (?:wieder )?(?:auf|zurück|weg)");

    private static final Pattern TRENNER =
            Pattern.compile("\\s*,\\s*(?:und )?| und | sowie | & ", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern ICH = Pattern.compile("(?:ich|mich|mir)(?: selbst)?");

    private static final Pattern BEGLEITER = Pattern.compile("^(?:nur |die |der |den |das |gruppe )+");

    /** Danach kommt sicher ein Ordner. */
    private static final Pattern ORDNER = Pattern.compile(
            "^(?:(?:den|der|dem|das|meinen|mein|unseren|unser|alles|alle|sämtliche|dokumente|was) )*"
                    + "(?:ordner|(?:kategorie|bereich)|(?:in|im|unter|aus)(?= )(?: (?:dem|den|der))?(?: ordner)?)"
                    + "(?<ort> .+)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Andere Wörter für „Lohnabrechnung“. */
    private static final Pattern LOHN =
            Pattern.compile("(?:gehalts|lohn|verdienst|bezüge)(?:abrechnung|zettel)(?:en)?");

    /** Titel, Ordner und Namen sind kürzer. */
    private static final int TEIL_HOECHSTENS = 400;

    private static final int TITEL_GENANNT = 5;

    private record Wunsch(String was, @Nullable String wer) {}

    /** @param art wenn eine Art von Dokumenten gemeint war und kein einzelnes */
    private record Gemeint(
            List<Sichtziel> ziele,
            List<Dokument> dokumente,
            @Nullable String art) {}

    private final Dokumente dokumente;
    private final Beschraenkungen beschraenkungen;
    private final Kategorien kategorien;
    private final Zuordnungen zuordnungen;
    private final Konten konten;
    private final Gruppen gruppen;

    BeschraenkenImChat(
            Dokumente dokumente,
            Beschraenkungen beschraenkungen,
            Kategorien kategorien,
            Zuordnungen zuordnungen,
            Konten konten,
            Gruppen gruppen) {
        this.dokumente = dokumente;
        this.beschraenkungen = beschraenkungen;
        this.kategorien = kategorien;
        this.zuordnungen = zuordnungen;
        this.konten = konten;
        this.gruppen = gruppen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Nur ich soll die Gehaltsabrechnungen sehen",
                "Beschränke Dokument 12 auf mich",
                "Kannst du den Arbeitsvertrag bitte auf mich beschränken?",
                "Den Ordner Gesundheit dürfen nur ich und Max sehen",
                "Alle dürfen Dokument 12 wieder sehen",
                "Heb die Beschränkung von Dokument 12 auf");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        Wunsch wunsch = wunsch(auftrag.text());
        if (wunsch == null) {
            return null;
        }
        Sichtregel regel = Sichtregel.OFFEN;
        if (wunsch.wer() != null) {
            regel = regel(wunsch.wer(), auftrag.ich());
            if (regel == null) {
                return nurText(wenMeinstDu());
            }
        }
        Gemeint gemeint;
        List<Ordnerzeile> ordner = ordner(wunsch.was(), auftrag.ich());
        if (ordner != null) {
            if (ordner.size() != 1) {
                return nurText(welcherOrdner(ordner, auftrag.ich()));
            }
            gemeint = new Gemeint(List.of(Sichtziel.ordner(ordner.getFirst().id())), List.of(), null);
        } else {
            gemeint = derArt(wunsch.was(), auftrag.ich());
            if (gemeint == null) {
                List<Dokument> einzelne = Dokumentbezug.aus(wunsch.was()).findeEigeneZuerst(dokumente, auftrag);
                if (einzelne.isEmpty()) {
                    return nurText(Text.von("chat.beschraenken.unbekannt", "beispiel", BEISPIEL));
                }
                if (einzelne.size() > 1) {
                    return new Vorbereitung(
                            Dokumentbezug.welches(einzelne, BEISPIEL), null, Dokumentbezug.genannt(einzelne));
                }
                gemeint = new Gemeint(
                        List.of(Sichtziel.dokument(einzelne.getFirst().id())), einzelne, null);
            }
        }
        if (gemeint.ziele().isEmpty()) {
            return nurText(Text.von("chat.beschraenken.keineDieserArt", "art", gemeint.art()));
        }
        try {
            Plan<?> plan =
                    beschraenkungen.plane(auftrag.ich(), gemeint.ziele(), regel, zusatz(gemeint, regel, auftrag.ich()));
            return new Vorbereitung(Text.von("chat.vorbereitet"), plan, gemeint.dokumente());
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.text(), null, gemeint.dokumente());
        }
    }

    private static Vorbereitung nurText(Text text) {
        return new Vorbereitung(text, null, List.of());
    }

    private static @Nullable Wunsch wunsch(String text) {
        for (Pattern muster : ALLE) {
            Matcher treffer = muster.matcher(text);
            if (treffer.matches() && treffer.group("was").length() <= TEIL_HOECHSTENS) {
                return new Wunsch(treffer.group("was"), null);
            }
        }
        for (Pattern muster : NUR) {
            Matcher treffer = muster.matcher(text);
            if (treffer.matches()
                    && treffer.group("was").length() <= TEIL_HOECHSTENS
                    && treffer.group("wer").length() <= TEIL_HOECHSTENS) {
                return new Wunsch(treffer.group("was"), treffer.group("wer"));
            }
        }
        return null;
    }

    /** @return {@code null}, wenn jemand darin unbekannt oder nicht eindeutig ist */
    private @Nullable Sichtregel regel(String wer, UUID ich) {
        Map<String, UUID> namen =
                Ortsangabe.namen(konten.mitglieder().stream().collect(toMap(Mitglied::id, Mitglied::name)));
        Map<String, UUID> alleGruppen =
                gruppen.zurWahl().stream().collect(toMap(gruppe -> klein(gruppe.name()), Gruppe::id, (a, b) -> a));
        List<UUID> personen = new ArrayList<>();
        List<UUID> gemeinte = new ArrayList<>();
        for (String einer : TRENNER.split(klein(wer))) {
            String name = BEGLEITER.matcher(einer.strip()).replaceFirst("");
            if (ICH.matcher(name).matches()) {
                personen.add(ich);
            } else if (alleGruppen.containsKey(name) && (einer.contains("gruppe ") || !namen.containsKey(name))) {
                gemeinte.add(alleGruppen.get(name));
            } else if (namen.containsKey(name)) {
                personen.add(namen.get(name));
            } else {
                return null;
            }
        }
        return new Sichtregel(true, personen, gemeinte);
    }

    private Text wenMeinstDu() {
        return Text.von(
                "chat.beschraenken.wer",
                "beispiel",
                BEISPIEL,
                "namen",
                Stream.concat(
                                konten.mitglieder().stream().map(Mitglied::name),
                                gruppen.zurWahl().stream().map(Gruppe::name))
                        .toList());
    }

    /**
     * Alle Ordner, die gemeint sein können und von denen die Person wissen darf.
     *
     * @return {@code null}, wenn gar kein Ordner gemeint ist
     */
    private @Nullable List<Ordnerzeile> ordner(String was, UUID ich) {
        Matcher sicher = ORDNER.matcher(was);
        boolean genannt = sicher.matches();
        Map<UUID, String> personen = konten.mitglieder().stream().collect(toMap(Mitglied::id, Mitglied::name));
        Ortsangabe ort = Ortsangabe.aus(
                genannt ? (was.toLowerCase(Locale.GERMAN).startsWith("mein") ? "mein" : "") + sicher.group("ort") : was,
                ich,
                personen,
                kategorien.alle(),
                genannt ? kategorien::aehnliche : wort -> List.of());
        if (ort == null || !genannt && ort.kategorie() == null) {
            return genannt ? List.of() : null;
        }
        // Der Ordner einer Person behält ihren früheren Namen, deshalb zählt die Id.
        return beschraenkungen.ordner(ich).stream()
                .filter(zeile -> passt(zeile, ort))
                .toList();
    }

    private static boolean passt(Ordnerzeile zeile, Ortsangabe ort) {
        List<String> pfad = zeile.pfad();
        int tiefe = ort.jahr() != null ? 3 : ort.kategorie() != null ? 2 : 1;
        return pfad.size() == tiefe
                && (ort.besitzer() == null || ort.besitzer().equals(zeile.besitzer()))
                && (!ort.gemeinsam() || zeile.besitzer() == null)
                && (ort.kategorie() == null || klein(pfad.get(1)).equals(klein(ort.kategorie())))
                && (ort.jahr() == null || pfad.get(2).equals(ort.jahr().toString()));
    }

    private Text welcherOrdner(List<Ordnerzeile> gemeint, UUID ich) {
        List<Ordnerzeile> zurWahl = gemeint.isEmpty()
                ? beschraenkungen.ordner(ich).stream()
                        .filter(zeile -> zeile.pfad().size() == 2)
                        .toList()
                : gemeint;
        if (zurWahl.isEmpty()) {
            return Text.von("chat.beschraenken.unbekannt", "beispiel", BEISPIEL);
        }
        return Text.von(
                "chat.beschraenken.welcherOrdner",
                "beispiel",
                ORDNERBEISPIEL.formatted(String.join(" / ", zurWahl.getFirst().pfad())),
                "ordner",
                zurWahl.stream()
                        .map(zeile -> "– " + String.join(" / ", zeile.pfad()))
                        .toList());
    }

    /** „Die Gehaltsabrechnungen“ und „alle meine Verträge“, aber nicht „den Vertrag“. */
    private @Nullable Gemeint derArt(String was, UUID ich) {
        String wort = klein(was).replaceFirst("^(?:(?:alle|sämtliche|die|meine|meiner) )+", "");
        if (LOHN.matcher(wort).matches() && !wort.endsWith("abrechnung")) {
            wort = "lohnabrechnungen";
        }
        String gesucht = ohneUmlaute(wort);
        for (String art : zuordnungen.arten()) {
            String name = ohneUmlaute(klein(art));
            boolean mehrere = !wort.equals(klein(art)) && gesucht.matches(Pattern.quote(name) + "(?:e|en|n|er|s)?");
            if (mehrere) {
                List<UUID> ids = beschraenkungen.eigeneDerArt(ich, art);
                return new Gemeint(ids.stream().map(Sichtziel::dokument).toList(), List.of(), art);
            }
        }
        // Von dieser Art gibt es noch keine, und das ist kein Titel.
        return wort.equals("lohnabrechnungen") ? new Gemeint(List.of(), List.of(), was) : null;
    }

    /** Sagt, welche es sind und dass die Regel nicht für künftige gilt. */
    private @Nullable Text zusatz(Gemeint gemeint, Sichtregel regel, UUID ich) {
        if (gemeint.art() == null) {
            return null;
        }
        List<String> titel = dokumente
                .finde(ich, gemeint.ziele().stream().map(Sichtziel::dokument).toList())
                .stream()
                .map(dokument -> "„" + dokument.titel() + "“")
                .sorted()
                .toList();
        Text welche = Text.von(
                "chat.beschraenken.dieseDokumente",
                "titel",
                String.join(", ", titel.subList(0, Math.min(titel.size(), TITEL_GENANNT))),
                "weitere",
                Math.max(0, titel.size() - TITEL_GENANNT));
        return regel.beschraenkt() ? welche.dann(Text.von("chat.beschraenken.nurJetzige")) : welche;
    }

    private static String klein(String text) {
        return text.strip().toLowerCase(Locale.GERMAN);
    }

    private static String ohneUmlaute(String text) {
        return text.replace('ä', 'a').replace('ö', 'o').replace('ü', 'u');
    }
}
