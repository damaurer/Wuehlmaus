package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Kategorien;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Ziel;
import io.github.damaurer.wuehlmaus.personen.Konten;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Legt ein Dokument in einen anderen Ordner. */
@Component
class VerschiebenImChat implements Chatfunktion.Aendern {

    private static final String BEISPIEL = "Verschiebe Dokument 12 zu Versicherung.";

    /** Danach muss ein Ort kommen. Kennt ihn die App nicht, fragt sie nach. */
    private static final List<Pattern> EINDEUTIG = Auftrag.muster(
            Auftrag.KEINE_FRAGE + Auftrag.BITTE + "(?:verschiebe?|sortiere?|ordne) (?:bitte )?(?<rest>.+?)"
                    + "(?: (?:ein|zu|um))?(?: bitte)?",
            Auftrag.KEINE_FRAGE + Auftrag.BITTE
                    + "(?<rest>.+) (?:verschieben|einordnen|einsortieren|umsortieren|zuordnen)(?: bitte)?");

    /** Kann auch etwas anderes heißen und gilt nur mit einem bekannten Ort. */
    private static final List<Pattern> VIELLEICHT = Auftrag.muster(
            Auftrag.KEINE_FRAGE + Auftrag.BITTE
                    + "(?:lege?|packe?|schiebe?) (?:bitte )?(?<rest>.+?)(?: ab)?(?: bitte)?",
            Auftrag.KEINE_FRAGE + "(?<rest>.+ gehört (?!.{0,40}steuermappe$).+)");

    /** Trennt das Dokument vom Ort. */
    private static final Pattern FUGE = Pattern.compile(
            " (?:gehört(?: (?:zu|zum|zur|nach|in|unter))?|nach|zu|zum|zur|in|unter|bei|der kategorie|dem ordner) ",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern PAPIERKORB =
            Pattern.compile(" (?:in den|aus dem) papierkorb\\b", Pattern.CASE_INSENSITIVE);

    /** Titel und Ordner sind kürzer. */
    private static final int REST_HOECHSTENS = 400;

    private record Wunsch(String dokument, Ortsangabe ort) {}

    private final Dokumente dokumente;
    private final Kategorien kategorien;
    private final Konten konten;
    private final Verschieben verschieben;

    VerschiebenImChat(Dokumente dokumente, Kategorien kategorien, Konten konten, Verschieben verschieben) {
        this.dokumente = dokumente;
        this.kategorien = kategorien;
        this.konten = konten;
        this.verschieben = verschieben;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Verschiebe das zu Versicherung",
                "Ordne Dokument 12 der Kategorie Steuern zu",
                "Kannst du den Bescheid bitte nach Steuern 2024 verschieben?",
                "Leg es unter Gemeinsam / Wohnen ab",
                "Das gehört zu Energie");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        if (NummerUmhaengen.meint(auftrag)) {
            return null; // „Die IBAN gehört Max“ meint nicht das Dokument.
        }
        if (PAPIERKORB.matcher(auftrag.text()).find()) {
            return null; // Darum kümmern sich LoeschenImChat und EinstellungenOeffnen.
        }
        String rest = rest(EINDEUTIG, auftrag.text());
        boolean eindeutig = rest != null && FUGE.matcher(rest).find();
        if (!eindeutig) {
            rest = rest(VIELLEICHT, auftrag.text());
        }
        if (rest == null || rest.length() > REST_HOECHSTENS) {
            return null;
        }
        List<String> alle = kategorien.alle();
        Wunsch wunsch = wunsch(rest, auftrag.ich(), alle);
        if (wunsch == null) {
            return eindeutig
                    ? new Vorbereitung(
                            Text.von(
                                    "chat.verschieben.wohin",
                                    "beispiel",
                                    BEISPIEL,
                                    "kategorien",
                                    String.join(", ", alle)),
                            null,
                            List.of())
                    : null;
        }
        Dokumentbezug bezug = Dokumentbezug.aus(wunsch.dokument());
        List<Dokument> gemeint = bezug.findeEigeneZuerst(dokumente, auftrag);
        if (gemeint.isEmpty() && !eindeutig && bezug.titel() != null) {
            return null; // „Das Auto gehört Max“ ist kein Auftrag.
        }
        if (gemeint.isEmpty()) {
            return new Vorbereitung(Dokumentbezug.unbekannt(BEISPIEL), null, List.of());
        }
        if (gemeint.size() > 1) {
            return new Vorbereitung(Dokumentbezug.welches(gemeint, BEISPIEL), null, Dokumentbezug.genannt(gemeint));
        }
        try {
            return new Vorbereitung(
                    Text.von("chat.vorbereitet"),
                    verschieben.plane(auftrag.ich(), gemeint.getFirst(), ziel(wunsch.ort())),
                    gemeint);
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.text(), null, gemeint);
        }
    }

    private Ziel ziel(Ortsangabe ort) {
        return new Ziel(
                ort.gemeinsam() ? new Besitz(null) : ort.besitzer() == null ? null : new Besitz(ort.besitzer()),
                ort.kategorie() == null
                        ? null
                        : kategorien.finde(ort.kategorie()).orElseThrow(),
                ort.jahr());
    }

    /**
     * Teilt am ersten „nach“, „zu“ oder Ähnlichem, hinter dem nur noch ein Ort steht. Auch im Titel kann so ein
     * Wort vorkommen. Erst wenn das nirgends geht, zählen auch Wörter, die eine Kategorie nur umschreiben.
     */
    private @Nullable Wunsch wunsch(String rest, UUID ich, List<String> alle) {
        Map<UUID, String> personen = konten.mitglieder().stream().collect(toMap(Mitglied::id, Mitglied::name));
        for (Function<String, List<String>> aehnliche :
                List.<Function<String, List<String>>>of(wort -> List.of(), kategorien::aehnliche)) {
            Matcher fuge = FUGE.matcher(rest);
            for (int ab = 0; fuge.find(ab); ab = fuge.start() + 1) {
                Ortsangabe ort = Ortsangabe.aus(rest.substring(fuge.end()), ich, personen, alle, aehnliche);
                if (ort != null) {
                    return new Wunsch(rest.substring(0, fuge.start()), ort);
                }
            }
        }
        return null;
    }

    private static @Nullable String rest(List<Pattern> muster, String text) {
        return muster.stream()
                .map(eines -> eines.matcher(text))
                .filter(Matcher::matches)
                .map(treffer -> treffer.group("rest"))
                .findFirst()
                .orElse(null);
    }
}
