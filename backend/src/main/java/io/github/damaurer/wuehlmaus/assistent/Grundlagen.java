package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.assistent.Fragedeutung.Person;
import io.github.damaurer.wuehlmaus.assistent.Fragedeutung.Suchauftrag;
import io.github.damaurer.wuehlmaus.assistent.Fragedeutung.Vorher;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Gesucht;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Karte;
import io.github.damaurer.wuehlmaus.assistent.Gespraeche.Umfang;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.suche.Suche;
import io.github.damaurer.wuehlmaus.suche.Suche.Marke;
import io.github.damaurer.wuehlmaus.suche.Suche.Treffer;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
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

    /** Rund 1.500 Token. Mit mehr verliert das Ersatzmodell den Überblick und braucht zu lange. */
    private static final int ERSATZ_STELLEN = 3_750;

    /** Reicht für die vorige Runde. Worum es bei einer Nachfrage geht, sagt schon die App. */
    private static final int ERSATZ_VERLAUF = 1_000;

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private static final List<String> MONATE = List.of(
            "januar",
            "februar",
            "märz",
            "april",
            "mai",
            "juni",
            "juli",
            "august",
            "september",
            "oktober",
            "november",
            "dezember");

    private static final Pattern MONATSENDE = Pattern.compile(
            "\\bEnde (" + String.join("|", MONATE) + ") (\\d{4})\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Hier ist nichts zu suchen, auch wenn „Danke“ in manchem Brief steht. */
    private static final Pattern NUR_HOEFLICH = Pattern.compile(
            "((hallo|hi|hey|moin|guten|morgen|tag|abend|danke|dank|vielen|schön|sehr|ok|okay|super|prima|ja|nein"
                    + "|bitte|tschüss)[^\\p{L}\\p{N}]*)+",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Eine frühere Frage samt ihrer Antwort. */
    record Runde(UUID antwort, String frage, String text, List<Marke> unbelegt) {}

    /**
     * Was ein Modell zu lesen bekommt.
     *
     * @param auftrag wonach gesucht ist, fehlt bei einem Gruß
     * @param nachrichten zuletzt die Frage mit den Textstellen
     * @param bekannt Nummern daraus gelten in der Antwort als belegt
     */
    record Lesestoff(Vorlage vorlage, @Nullable Suchauftrag auftrag, List<Message> nachrichten, String bekannt) {}

    /**
     * @param karten die gefundenen Dokumente, ihre Nummern sind die der Vorlagen
     * @param ersatz kürzer, für das Ersatzmodell
     * @param gesucht fehlt, wenn es nichts zu suchen gab
     */
    record Grundlage(
            List<Karte> karten,
            Lesestoff llm,
            Lesestoff ersatz,
            @Nullable Gesucht gesucht) {}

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
     * @param vorige woran die Frage anknüpfen könnte, fehlt am Anfang eines Gesprächs
     */
    Grundlage ermittle(UUID ich, UUID antwort, String frage, List<Runde> frueher, @Nullable UUID vorige) {
        int zeichen =
                (int) (llm.textlaenge().orElse(Integer.MAX_VALUE) * ZEICHEN_JE_TOKEN - TOKEN_FREI * ZEICHEN_JE_TOKEN);
        zeichen = Math.clamp(zeichen, MINDESTENS, STELLEN_HOECHSTENS + VERLAUF_HOECHSTENS);
        try {
            Fragedeutung deutung = deutung(ich);
            Suchauftrag auftrag = deute(deutung, frage, vorige == null ? null : vorher(vorige));
            Gesucht gesucht = auftrag == null ? null : merke(ich, antwort, auftrag);
            List<Treffer> treffer = auftrag == null
                    ? List.of()
                    : suche.passende(ich, deutung.ohneNamen(auftrag), auftrag.bei(), auftrag.jahre(), DOKUMENTE);
            Vorlage vorlage = Vorlage.aus(treffer, Math.min(STELLEN_HOECHSTENS, zeichen));
            Vorlage fuerErsatz = Vorlage.aus(treffer, ERSATZ_STELLEN);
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
                    lesestoff(ich, frage, auftrag, kontext(auftrag, gesucht, vorlage), vorlage, runden),
                    lesestoff(
                            ich,
                            frage,
                            auftrag,
                            kontext(auftrag, gesucht, fuerErsatz) + monatsende(auftrag),
                            fuerErsatz,
                            letzte(runden, ERSATZ_VERLAUF)),
                    gesucht);
        } catch (RuntimeException e) {
            LOG.warn("Zu einer Frage ließen sich keine Dokumente suchen", e);
            Lesestoff nurFrage =
                    new Lesestoff(Vorlage.LEER, null, List.of(new UserMessage(frage)), bekannt(frage, List.of()));
            return new Grundlage(List.of(), nurFrage, nurFrage, null);
        }
    }

    private Lesestoff lesestoff(
            UUID ich,
            String frage,
            @Nullable Suchauftrag auftrag,
            String kontext,
            Vorlage vorlage,
            List<Runde> runden) {
        return new Lesestoff(
                vorlage, auftrag, nachrichten(ich, frage, kontext, vorlage, runden), bekannt(frage, runden));
    }

    Fragedeutung deutung(UUID ich) {
        List<Person> personen = jdbc.sql("select id, name from person order by id")
                .query(Person.class)
                .list();
        return new Fragedeutung(ich, personen, LocalDate.now(zeitzone).getYear());
    }

    /** @return {@code null}, wenn es nichts zu suchen gibt */
    @Nullable
    Suchauftrag deute(Fragedeutung deutung, String frage, @Nullable Vorher vorher) {
        String gesucht = Passwortfilter.ohneErsatz(frage).strip();
        return gesucht.isEmpty() || NUR_HOEFLICH.matcher(gesucht).matches()
                ? null
                : deutung.deute(gesucht, vorher, Suche.ZEICHEN_HOECHSTENS);
    }

    Vorher vorher(UUID antwort) {
        return jdbc.sql("""
                        select gesucht, coalesce(gesucht_bei, '{}') as bei, coalesce(nachrichtentext(id), '') as text
                          from nachricht where id = ?
                        """)
                .param(antwort)
                .query((zeile, nr) -> new Vorher(
                        zeile.getString("gesucht"),
                        Set.of((UUID[]) zeile.getArray("bei").getArray()),
                        Quellen.entferne(zeile.getString("text"))))
                .single();
    }

    /** Merkt sich, wonach für diese Antwort gesucht wird. */
    Gesucht merke(UUID ich, UUID antwort, Suchauftrag auftrag) {
        UUID[] bei = auftrag.bei().toArray(UUID[]::new);
        jdbc.sql("update nachricht set gesucht = ?, gesucht_bei = nullif(?, '{}'::uuid[]) where id = ?")
                .params(auftrag.text(), bei, antwort)
                .update();
        List<String> namen = jdbc.sql("select name from person where id = any (?) order by lower(name)")
                .param(bei)
                .query(String.class)
                .list();
        return Gesucht.aus(ich, auftrag.text(), auftrag.bei(), namen);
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

    /** Kleine Modelle verwechseln sonst, um wen und worum es geht. Steht alles in der Frage, ist er leer. */
    private static String kontext(@Nullable Suchauftrag auftrag, @Nullable Gesucht gesucht, Vorlage vorlage) {
        if (auftrag == null || gesucht == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        if (!vorlage.leer()) {
            text.append(fehlendes(auftrag.text(), vorlage));
        }
        String personen = String.join(" und ", gesucht.personen());
        if (gesucht.umfang() == Umfang.ALLE) {
            text.append("\n\nGesucht ist in den Dokumenten aller Personen. Sage dazu, wem das Dokument gehört.");
        } else if (gesucht.personen().size() > 1) {
            text.append("\n\nGefragt ist nach ").append(personen).append(". Sage bei jeder Angabe, zu wem sie gehört.");
        } else if (gesucht.umfang() == Umfang.PERSONEN || auftrag.nachfrage()) {
            text.append("\n\nGefragt ist nach ").append(personen).append(", nach niemandem sonst.");
        }
        if (auftrag.nachfrage()) {
            text.append("\n\nDie Nachricht knüpft an eine frühere an. Zusammen geht es um: ")
                    .append(auftrag.text());
        }
        return text.toString();
    }

    private List<Message> nachrichten(UUID ich, String frage, String kontext, Vorlage vorlage, List<Runde> runden) {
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
                : "Textstellen aus den Dokumenten:\n\n" + vorlage.alles();
        ergebnis.add(new UserMessage("Heute ist der %s. Es schreibt %s.\n\n%s%s\n\nNachricht von %2$s: %5$s"
                .formatted(heute(), name, stellen, kontext, frage)));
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

    /** Das Ersatzmodell nimmt sonst für Ende September gern den Kontostand vom 1. September. */
    static String monatsende(@Nullable Suchauftrag auftrag) {
        return auftrag == null
                ? ""
                : MONATSENDE
                        .matcher(auftrag.text())
                        .results()
                        .map(monat -> "\n\n%s ist der %s."
                                .formatted(
                                        monat.group(),
                                        YearMonth.of(
                                                        Integer.parseInt(monat.group(2)),
                                                        MONATE.indexOf(monat.group(1)
                                                                        .toLowerCase(Locale.GERMAN))
                                                                + 1)
                                                .atEndOfMonth()
                                                .format(TAG)))
                        .distinct()
                        .collect(Collectors.joining());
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
