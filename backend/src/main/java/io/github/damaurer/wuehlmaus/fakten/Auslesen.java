package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import io.github.damaurer.wuehlmaus.fakten.Pruefung.Ergebnis;
import io.github.damaurer.wuehlmaus.fakten.Textteil.Stelle;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmNichtBereit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Lässt das LLM ein Dokument Teil für Teil lesen. Jeder Teil ist ein eigener Auftrag, damit eine Frage im
 * Chat nur die Arbeit an einem unterbricht.
 */
@Component
class Auslesen implements Auftragsart {

    static final String NAME = "fakten_auslesen";

    private static final String FASSUNG = "fassung";
    private static final String TEIL = "teil";
    private static final String SEITE = "seite";
    private static final String ZEICHEN = "zeichen";

    private static final Logger LOG = LoggerFactory.getLogger(Auslesen.class);

    /** Zuletzt: Wohin ein Dokument gehört, ist dringender. */
    private static final int VORRANG = 6 * NeuerAuftrag.NORMALER_VORRANG;

    /** Rund 40 Seiten. Dahinter stehen meist nur noch Bedingungen, und das LLM bräuchte Stunden. */
    private static final int TEILE_HOECHSTENS = 25;

    /** Aus längeren Texten nennen kleine Modelle nicht mehr alles. */
    private static final int ZEICHEN_HOECHSTENS = 4_000;

    private static final int ZEICHEN_MINDESTENS = 1_500;

    /** So viele Token bleiben für die Anweisung und die Antwort frei. */
    private static final int TOKEN_FREI = 2_500;

    /** Deutsche Texte mit vielen Zahlen brauchen je Token nur so viele Zeichen. */
    private static final double ZEICHEN_JE_TOKEN = 2.5;

    /** Mehr stehen nur in Listen, etwa von Überweisungen. */
    private static final int NUMMERN_HOECHSTENS = 10;

    private final Fakten fakten;
    private final Rechnungsfakten rechnungsfakten;
    private final JdbcClient jdbc;
    private final Llm llm;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;

    Auslesen(
            Fakten fakten,
            Rechnungsfakten rechnungsfakten,
            JdbcClient jdbc,
            Llm llm,
            Dokumentaufnahme aufnahme,
            Auftraege auftraege) {
        this.fakten = fakten;
        this.rechnungsfakten = rechnungsfakten;
        this.jdbc = jdbc;
        this.llm = llm;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
    }

    static NeuerAuftrag beginne(UUID dokument, String fassung, boolean altbestand) {
        return teil(dokument, fassung, 1, new Stelle(1, 0), altbestand);
    }

    private static NeuerAuftrag teil(UUID dokument, String fassung, int teil, Stelle stelle, boolean altbestand) {
        return NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(
                        Mustersuche.DOKUMENT,
                        dokument.toString(),
                        FASSUNG,
                        fassung,
                        TEIL,
                        String.valueOf(teil),
                        SEITE,
                        String.valueOf(stelle.seite()),
                        ZEICHEN,
                        String.valueOf(stelle.zeichen())))
                .mitVorrang(VORRANG)
                .fuerAltbestand(altbestand);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.faktenAuslesen");
    }

    @Override
    public boolean brauchtLlm() {
        return true;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws LlmNichtBereit {
        Map<String, String> angaben = auftrag.angaben();
        UUID dokument = UUID.fromString(angaben.get(Mustersuche.DOKUMENT));
        String fassung = angaben.get(FASSUNG);
        List<Seite> seiten = fakten.seiten(dokument, fassung).orElse(List.of());
        Stelle beginn = new Stelle(Integer.parseInt(angaben.get(SEITE)), Integer.parseInt(angaben.get(ZEICHEN)));
        Textteil teil = Textteil.ab(beginn, rechnungsfakten.ohneAnsicht(dokument, seiten), zeichen());
        if (teil.stuecke().isEmpty()) {
            return Abschluss.NICHTS;
        }
        Ergebnis ergebnis = rechnungsfakten.ohneBekanntes(dokument, lies(teil, seiten, dokument, auftrag.versuch()));
        int nr = Integer.parseInt(angaben.get(TEIL));
        boolean altbestand = aufnahme.altbestand(dokument);
        return () -> {
            boolean gilt = fakten.speichere(dokument, fassung, ergebnis.fakten(), ergebnis.zugehoerigkeit());
            if (gilt && teil.weiter() != null && nr < TEILE_HOECHSTENS) {
                auftraege.stelleEin(teil(dokument, fassung, nr + 1, teil.weiter(), altbestand));
            }
        };
    }

    private Ergebnis lies(Textteil teil, List<Seite> seiten, UUID dokument, int versuch) throws LlmNichtBereit {
        String text = teil.text();
        if (text.isBlank()) {
            return new Ergebnis(List.of(), Map.of());
        }
        Haushalt haushalt = new Haushalt(jdbc.sql("select id, name from person order by id")
                .query(Person.class)
                .list());
        List<Fakt> nummern = nummern(teil);
        Anfrage anfrage = Anfrage.zu(text, haushalt, nummern);
        String antwort = llm.antworteImFormat(anfrage.anweisung(), anfrage.text(), anfrage.schema());
        List<Person> genannte =
                haushalt.genannte(seiten.stream().map(Seite::lesbar).collect(Collectors.joining("\n")));
        return new Pruefung(teil, nummern, haushalt, genannte).pruefe(antwort).orElseGet(() -> {
            if (versuch == 1) {
                throw new IllegalStateException("Das LLM hat keine brauchbare Antwort gegeben");
            }
            LOG.warn("Ein Teil von Dokument {} ist ohne Hilfe des LLM gelesen", dokument);
            return new Ergebnis(List.of(), Map.of());
        });
    }

    /** Jede nur einmal, auch wenn sie im Kopf und in der Fußzeile steht. */
    private static List<Fakt> nummern(Textteil teil) {
        return teil.stuecke().stream()
                .flatMap(stueck -> Muster.in(List.of(stueck.seite())).stream()
                        .filter(nummer -> nummer.anfang() >= stueck.anfang() && nummer.ende() <= stueck.ende()))
                .collect(Collectors.toMap(
                        nummer -> nummer.art() + nummer.vergleichswert(),
                        nummer -> nummer,
                        (erste, weitere) -> erste,
                        LinkedHashMap::new))
                .values()
                .stream()
                .limit(NUMMERN_HOECHSTENS)
                .toList();
    }

    private int zeichen() {
        double frei = (llm.textlaenge().orElse(Integer.MAX_VALUE) - (double) TOKEN_FREI) * ZEICHEN_JE_TOKEN;
        return (int) Math.clamp(frei, ZEICHEN_MINDESTENS, ZEICHEN_HOECHSTENS);
    }
}
