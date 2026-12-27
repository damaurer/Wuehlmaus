package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.einordnung.KiAnweisungen;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.modelle.LlmNichtBereit;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Lässt das LLM sagen, in welchen Feldern es um die Person selbst geht. Gefragt ist es nur nach denen, für die {@link
 * Feldpruefung} eine Bedeutung kennt. Lange Formulare gehen in Teilen, jeder ist ein eigener Auftrag, damit
 * eine Frage im Chat nur die Arbeit an einem unterbricht.
 */
@Component
class Feldzuordnung implements Auftragsart {

    static final String NAME = "formular_zuordnen";

    private static final String DATEI = "datei";
    private static final String AB = "ab";

    private static final Logger LOG = LoggerFactory.getLogger(Feldzuordnung.class);

    /** Nach der Einordnung, vor den übrigen Angaben. */
    private static final int VORRANG = 5 * NeuerAuftrag.NORMALER_VORRANG;

    private static final int ZEICHEN_HOECHSTENS = 4_000;

    private static final int ZEICHEN_MINDESTENS = 1_000;

    /** So viele Token bleiben für die Anweisung, das Schema und die Antwort frei. */
    private static final int TOKEN_FREI = 2_500;

    private static final double ZEICHEN_JE_TOKEN = 2.5;

    private final Formulare formulare;
    private final Llm llm;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;

    Feldzuordnung(Formulare formulare, Llm llm, Dokumentaufnahme aufnahme, Auftraege auftraege) {
        this.formulare = formulare;
        this.llm = llm;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
    }

    static NeuerAuftrag ab(UUID dokument, Pruefsumme datei, int feld, boolean altbestand) {
        return NeuerAuftrag.fuer(NAME)
                .mitAngaben(Map.of(
                        Formularlesung.DOKUMENT, dokument.toString(), DATEI, datei.sha256(), AB, String.valueOf(feld)))
                .mitVorrang(VORRANG)
                .fuerAltbestand(altbestand);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.formularZuordnen");
    }

    @Override
    public boolean brauchtLlm() {
        return true;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws LlmNichtBereit {
        UUID dokument = UUID.fromString(auftrag.angaben().get(Formularlesung.DOKUMENT));
        Pruefsumme datei = new Pruefsumme(auftrag.angaben().get(DATEI));
        Formular formular = formulare.zu(dokument).orElse(null);
        if (formular == null || formular.zugeordnet() || !formular.datei().equals(datei)) {
            return Abschluss.NICHTS;
        }
        String text = formular.inhalt().text();
        List<Formularfeld> leere = formular.leereTextfelder();
        Map<Integer, Formularangabe> vermutet = Feldpruefung.vermute(leere, text);
        Feldanfrage anfrage = Feldanfrage.ab(
                        Integer.parseInt(auftrag.angaben().get(AB)),
                        leere.stream()
                                .filter(feld -> vermutet.containsKey(feld.nr()))
                                .toList(),
                        KiAnweisungen.ueberdecke(text),
                        zeichen())
                .orElse(null);
        Map<Integer, Formularangabe> neue = new HashMap<>();
        if (anfrage != null) {
            frage(anfrage, dokument, auftrag.versuch()).forEach(nr -> neue.put(nr, vermutet.get(nr)));
        }
        boolean altbestand = aufnahme.altbestand(dokument);
        return () -> {
            if (!formulare.merkeVor(dokument, datei, neue)) {
                return;
            }
            if (anfrage != null && anfrage.weiter() != null) {
                auftraege.stelleEin(ab(dokument, datei, anfrage.weiter(), altbestand));
                return;
            }
            Map<Integer, Formularangabe> eigene = new HashMap<>(formular.angaben());
            eigene.putAll(neue);
            formulare.ordneZu(dokument, Feldpruefung.entscheide(leere, text, eigene));
        };
    }

    private Set<Integer> frage(Feldanfrage anfrage, UUID dokument, int versuch) throws LlmNichtBereit {
        return anfrage.lies(llm.antworteImFormat(Feldanfrage.ANWEISUNG, anfrage.text(), anfrage.schema()))
                .orElseGet(() -> {
                    if (versuch == 1) {
                        throw new IllegalStateException("Das LLM hat keine brauchbare Antwort gegeben");
                    }
                    LOG.warn("Ein Teil des Formulars in Dokument {} bleibt leer", dokument);
                    return Set.of();
                });
    }

    private int zeichen() {
        double frei = (llm.textlaenge().orElse(Integer.MAX_VALUE) - (double) TOKEN_FREI) * ZEICHEN_JE_TOKEN;
        return (int) Math.clamp(frei, ZEICHEN_MINDESTENS, ZEICHEN_HOECHSTENS);
    }
}
