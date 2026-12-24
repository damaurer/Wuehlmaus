package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.suche.Suche;
import io.github.damaurer.wuehlmaus.suche.Suche.Filter;
import io.github.damaurer.wuehlmaus.suche.Suche.Marke;
import io.github.damaurer.wuehlmaus.suche.Suche.Treffer;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Stellt zusammen, was das LLM für eine Antwort bekommt, und merkt sich, aus welchen Dokumenten es stammt. */
@Component
class Grundlagen {

    private static final Logger LOG = LoggerFactory.getLogger(Grundlagen.class);

    /** Das richtige Dokument steht fast immer unter den ersten fünf, siehe docs/messungen/suche.md. */
    private static final int DOKUMENTE = 5;

    /** Mehr hilft kaum und dauert auf Geräten ohne Grafikkarte lange. */
    private static final int STELLEN_HOECHSTENS = 9_000;

    private static final int VERLAUF_HOECHSTENS = 6_000;

    /** So viele Token bleiben für die Anweisung und die Antwort frei. */
    private static final int TOKEN_FREI = 1_500;

    /** Deutsche Texte mit vielen Zahlen brauchen je Token nur so viele Zeichen. */
    private static final double ZEICHEN_JE_TOKEN = 2.5;

    private static final int MINDESTENS = 2_500;

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /** Hier ist nichts zu suchen, auch wenn „Danke“ in manchem Brief steht. */
    private static final Pattern NUR_HOEFLICH = Pattern.compile(
            "((hallo|hi|hey|moin|guten|morgen|tag|abend|danke|dank|vielen|schön|sehr|ok|okay|super|prima|ja|nein"
                    + "|bitte|tschüss)[^\\p{L}\\p{N}]*)+",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Eine frühere Frage samt ihrer Antwort. */
    record Runde(UUID antwort, String frage, String text, List<Marke> unbelegt) {}

    /**
     * @param karten die gefundenen Dokumente, ihre Nummern sind die der Vorlage
     * @param nachrichten für das LLM, zuletzt die Frage mit den Textstellen
     * @param bekannt Nummern daraus gelten in der Antwort als belegt
     */
    record Grundlage(List<Karte> karten, Vorlage vorlage, List<Message> nachrichten, String bekannt) {}

    private final JdbcClient jdbc;
    private final Suche suche;
    private final Llm llm;
    private final ZoneId zeitzone;

    Grundlagen(JdbcClient jdbc, Suche suche, Llm llm, @Value("${wuehlmaus.zeitzone}") ZoneId zeitzone) {
        this.jdbc = jdbc;
        this.suche = suche;
        this.llm = llm;
        this.zeitzone = zeitzone;
    }

    /**
     * Wirft nichts. Geht beim Suchen etwas schief, bekommt das LLM nur die Frage.
     *
     * @param frueher die älteste Runde zuerst
     */
    Grundlage ermittle(UUID ich, UUID antwort, String frage, List<Runde> frueher) {
        int zeichen =
                (int) (llm.textlaenge().orElse(Integer.MAX_VALUE) * ZEICHEN_JE_TOKEN - TOKEN_FREI * ZEICHEN_JE_TOKEN);
        zeichen = Math.clamp(zeichen, MINDESTENS, STELLEN_HOECHSTENS + VERLAUF_HOECHSTENS);
        try {
            List<Treffer> treffer = suche(ich, frage);
            Vorlage vorlage = Vorlage.aus(treffer, Math.min(STELLEN_HOECHSTENS, zeichen));
            int rest = zeichen - vorlage.alles().length();
            List<Runde> runden = letzte(frueher, Math.min(VERLAUF_HOECHSTENS, rest));
            // Erst merken, dann verwenden: Sonst ließe sich eine Antwort aus einem Dokument nicht mehr sperren.
            jdbc.sql("select merke_belege(?, ?, ?)")
                    .params(
                            antwort,
                            treffer.stream().map(t -> t.dokument().id()).toArray(UUID[]::new),
                            runden.stream().map(Runde::antwort).toArray(UUID[]::new))
                    .query((zeile, nr) -> true)
                    .list();
            return new Grundlage(
                    speichere(antwort, treffer),
                    vorlage,
                    nachrichten(ich, frage, vorlage, runden),
                    bekannt(frage, runden));
        } catch (RuntimeException e) {
            LOG.warn("Zu einer Frage ließen sich keine Dokumente suchen", e);
            return new Grundlage(List.of(), Vorlage.LEER, List.of(new UserMessage(frage)), bekannt(frage, List.of()));
        }
    }

    private List<Treffer> suche(UUID ich, String frage) {
        String gesucht = Passwortfilter.ohneErsatz(frage).strip();
        if (gesucht.length() > Suche.ZEICHEN_HOECHSTENS) {
            gesucht = gesucht.substring(0, Suche.ZEICHEN_HOECHSTENS);
        }
        return gesucht.isEmpty() || NUR_HOEFLICH.matcher(gesucht).matches()
                ? List.of()
                : suche.passende(ich, gesucht, new Filter(ich, null, null, null), DOKUMENTE);
    }

    private List<Karte> speichere(UUID antwort, List<Treffer> treffer) {
        List<Karte> karten = new ArrayList<>();
        for (Treffer t : treffer) {
            Karte karte = new Karte(
                    karten.size() + 1, t.dokument(), t.stellen().getFirst().seite(), false);
            jdbc.sql("insert into nachricht_dokument (nachricht_id, nr, dokument_id, seite) values (?, ?, ?, ?)")
                    .params(antwort, karte.nr(), karte.dokument().id(), karte.seite())
                    .update();
            karten.add(karte);
        }
        return karten;
    }

    /** Die letzten Runden, so viele ganz hineinpassen. */
    static List<Runde> letzte(List<Runde> frueher, int zeichen) {
        int ab = frueher.size();
        int laenge = 0;
        while (ab > 0) {
            Runde runde = frueher.get(ab - 1);
            laenge += runde.frage().length() + runde.text().length();
            if (laenge > zeichen) {
                break;
            }
            ab--;
        }
        return frueher.subList(ab, frueher.size());
    }

    private List<Message> nachrichten(UUID ich, String frage, Vorlage vorlage, List<Runde> runden) {
        List<Message> ergebnis = new ArrayList<>();
        for (Runde runde : runden) {
            ergebnis.add(new UserMessage(runde.frage()));
            ergebnis.add(new AssistantMessage(Quellen.entferne(runde.text())));
        }
        String name = jdbc.sql("select name from person where id = ?")
                .param(ich)
                .query(String.class)
                .single();
        String stellen = vorlage.leer()
                ? "Zu dieser Nachricht hat die Suche keine Textstelle gefunden."
                : "Textstellen aus den Dokumenten:\n\n" + vorlage.alles() + fehlendes(frage, vorlage);
        ergebnis.add(new UserMessage("Heute ist der %s. Es schreibt %s.\n\n%s\n\nNachricht von %2$s: %4$s"
                .formatted(heute(), name, stellen, frage)));
        return ergebnis;
    }

    /** Kleine Modelle nehmen sonst für 2020 gern die Abrechnung von 2022. */
    private static String fehlendes(String frage, Vorlage vorlage) {
        String fehlt = new Zahlen(vorlage.alles())
                .fehlende(frage).stream()
                        .map(marke -> frage.substring(marke.anfang(), marke.ende()))
                        .distinct()
                        .collect(Collectors.joining(", "));
        return fehlt.isEmpty() ? "" : "\n\nHinweis der App: In keiner Textstelle steht " + fehlt + ".";
    }

    /** Zahlen, die in einer früheren Antwort nicht belegt waren, sind es auch jetzt nicht. */
    private String bekannt(String frage, List<Runde> runden) {
        StringBuilder text = new StringBuilder(heute()).append('\n').append(frage);
        for (Runde runde : runden) {
            StringBuilder antwort = new StringBuilder(runde.text());
            runde.unbelegt().reversed().forEach(marke -> antwort.replace(marke.anfang(), marke.ende(), "…"));
            text.append('\n').append(runde.frage()).append('\n').append(Quellen.entferne(antwort.toString()));
        }
        return text.toString();
    }

    private String heute() {
        return LocalDate.now(zeitzone).format(TAG);
    }
}
