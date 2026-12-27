package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Fristart;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Kuendigung;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertrag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Nennt laufende Verträge, was sie im Monat kosten und welche sich bald kündigen lassen. */
@Component
class VertraegeZeigen implements Lesen {

    /** Die übrigen stehen in der Vertragsübersicht. */
    private static final int GENANNT_HOECHSTENS = 5;

    /** So nah ist „bald“, wie bei den Kündigungstagen aus den Dokumenten. */
    private static final int TAGE_VORAUS = 90;

    /** Wie in den Dokumenten, neben denen er steht. */
    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private static final String ALLE = "(?:(?:die|meine|unsere|alle|alle meine|alle unsere) )?(?:laufenden )?";
    private static final String VERTRAEGE = "(?:verträge|abos|abonnements)(?: und (?:verträge|abos|abonnements))?";
    private static final String IM_MONAT =
            "(?: (?:denn|so|im monat|pro monat|monatlich|jeden monat|zusammen|insgesamt))*";
    private static final String BALD = "(?: (?:denn|noch|jetzt|gerade|bald|demnächst|als nächstes|in nächster zeit))*";
    private static final String ZEIGE = Auftrag.BITTE + "(?:öffne|zeige?|nenne?)(?: mir| uns)?(?: bitte)? ";

    /** Wer „wir“ schreibt, meint alle Verträge und nicht nur die eigenen. */
    private static final Pattern WIR =
            Pattern.compile("\\b(?:wir|uns|unsere)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    private static final List<Pattern> LISTE = Auftrag.muster(
            "welche (?:laufenden )?" + VERTRAEGE + " (?:laufen|habe ich|haben wir|gibt es)" + BALD,
            ZEIGE + "(?:" + ALLE + VERTRAEGE + "|(?:die|meine|unsere) (?:vertragsübersicht|übersicht der verträge))"
                    + "(?: an)?");

    private static final List<Pattern> KOSTEN = Auftrag.muster(
            "(?:was|wie ?viel) kosten(?: mich| uns)?" + IM_MONAT + " " + ALLE + VERTRAEGE + IM_MONAT,
            "(?:was|wie ?viel)(?: geld)? (?:zahle ich|zahlen wir|bezahle ich|bezahlen wir|gebe ich|geben wir)"
                    + IM_MONAT + " für " + ALLE + VERTRAEGE + IM_MONAT + "(?: aus)?");

    private static final List<Pattern> KUENDIGEN = Auftrag.muster(
            "welche " + VERTRAEGE + " (?:kann|muss|sollte|könnte|können|müssen|sollten) (?:ich|wir)" + BALD
                    + " kündigen",
            ZEIGE + "(?:(?:die|meine|unsere|alle) )?(?:nächsten )?(?:kündigungstage|kündigungsfristen)(?: an)?");

    /** Ein Kündigungstag aus der Vertragsübersicht oder aus einem Dokument. */
    private record Tag(LocalDate tag, Dokument dokument, Text zeile) {}

    private final Vertraege vertraege;
    private final Fristen fristen;

    VertraegeZeigen(Vertraege vertraege, Fristen fristen) {
        this.vertraege = vertraege;
        this.fristen = fristen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Welche Verträge habe ich?",
                "Zeig mir unsere Verträge und Abos",
                "Öffne die Vertragsübersicht",
                "Was kosten meine Verträge im Monat?",
                "Wie viel zahlen wir monatlich für Abos?",
                "Welche Verträge kann ich bald kündigen?",
                "Zeig mir die Kündigungsfristen");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        UUID ich = auftrag.ich();
        Vorfilter vorfilter = WIR.matcher(auftrag.text()).find() ? Vorfilter.ALLE : Vorfilter.von(ich);
        if (auftrag.passtZu(KUENDIGEN)) {
            return kuendigen(ich, vorfilter);
        }
        boolean nachKosten = auftrag.passtZu(KOSTEN);
        if (!nachKosten && !auftrag.passtZu(LISTE)) {
            return null;
        }
        List<Vertrag> laufende = vertraege.laufende(ich, vorfilter);
        if (laufende.isEmpty()) {
            return auskunft(Text.von("chat.vertraege.nichts"), List.of());
        }
        // Gefragt ist nach den Kosten: Dann stehen die teuersten oben.
        List<Vertrag> genannt = (nachKosten
                        ? laufende.stream()
                                .sorted(Comparator.comparing(
                                        Vertrag::imMonat, Comparator.nullsLast(Comparator.reverseOrder())))
                        : laufende.stream())
                .limit(GENANNT_HOECHSTENS)
                .toList();
        BigDecimal summe = laufende.stream()
                .map(Vertrag::imMonat)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        long ohneKosten = laufende.stream()
                .filter(vertrag -> vertrag.imMonat() == null && vertrag.einnahme() == null)
                .count();
        return auskunft(
                Text.von(
                        "chat.vertraege.liste",
                        "anzahl",
                        laufende.size(),
                        "summe",
                        betrag(summe),
                        "ohneKosten",
                        ohneKosten,
                        "vertraege",
                        genannt.stream().map(VertraegeZeigen::zeile).toList()),
                genannt.stream().map(Vertrag::dokument).toList());
    }

    private Auskunft kuendigen(UUID ich, Vorfilter vorfilter) {
        // An den Kündigungstag des Arbeitsvertrags muss niemand erinnert werden.
        List<Vertrag> laufende = vertraege.laufende(ich, vorfilter).stream()
                .filter(vertrag -> vertrag.einnahme() == null)
                .toList();
        List<Tag> tage = new ArrayList<>();
        for (Vertrag vertrag : laufende) {
            Kuendigung kuendigung = vertrag.kuendigung();
            if (kuendigung != null
                    && !kuendigung.jederzeit()
                    && kuendigung.bis() != null
                    && kuendigung.tage() <= TAGE_VORAUS) {
                tage.add(new Tag(kuendigung.bis(), vertrag.dokument(), zeile(vertrag)));
            }
        }
        Set<UUID> bekannt =
                laufende.stream().map(vertrag -> vertrag.dokument().id()).collect(toSet());
        fristen.liste(ich, vorfilter, Fristart.KUENDIGUNG).fristen().stream()
                .filter(frist -> !bekannt.contains(frist.dokument().id()) && frist.tage() >= 0)
                .map(frist -> new Tag(
                        frist.tag(),
                        frist.dokument(),
                        Text.von(
                                "chat.vertraege.ausDokument",
                                "nummer",
                                Long.toString(frist.dokument().nummer()),
                                "titel",
                                frist.dokument().titel(),
                                "was",
                                frist.was(),
                                "tag",
                                TAG.format(frist.tag()))))
                .forEach(tage::add);
        tage.sort(Comparator.comparing(Tag::tag));
        long jederzeit = laufende.stream()
                .map(Vertrag::kuendigung)
                .filter(kuendigung -> kuendigung != null && kuendigung.jederzeit())
                .count();
        long offen = laufende.stream()
                .filter(vertrag -> vertrag.kuendigung() == null && vertrag.ende() == null)
                .count();
        List<Tag> genannt = tage.stream().limit(GENANNT_HOECHSTENS).toList();
        return auskunft(
                Text.von(
                        "chat.vertraege.kuendigen",
                        "anzahl",
                        tage.size(),
                        "tage",
                        genannt.stream().map(Tag::zeile).toList(),
                        "jederzeit",
                        jederzeit,
                        "offen",
                        offen),
                genannt.stream().map(Tag::dokument).toList());
    }

    private static Auskunft auskunft(Text text, List<Dokument> dokumente) {
        return new Auskunft(text, dokumente.stream().distinct().toList(), List.of(), Sprungziel.VERTRAEGE);
    }

    private static Text zeile(Vertrag vertrag) {
        Kuendigung kuendigung = vertrag.kuendigung();
        String lage = vertrag.ende() != null
                ? "ENDET"
                : kuendigung == null ? "OFFEN" : kuendigung.jederzeit() ? "JEDERZEIT" : "BIS";
        LocalDate tag = vertrag.ende() != null
                ? vertrag.ende()
                : kuendigung == null || kuendigung.jederzeit() ? null : kuendigung.bis();
        return Text.von(
                "chat.vertraege.zeile",
                "nummer",
                Long.toString(vertrag.dokument().nummer()),
                "name",
                vertrag.name(),
                "hatKosten",
                Boolean.toString(vertrag.imMonat() != null),
                "kosten",
                vertrag.imMonat() == null ? "" : betrag(vertrag.imMonat()),
                "lage",
                lage,
                "tag",
                tag == null ? "" : TAG.format(tag));
    }

    /** Wie in den Dokumenten, neben denen er steht. */
    private static String betrag(BigDecimal betrag) {
        return String.format(Locale.GERMANY, "%,.2f €", betrag);
    }
}
