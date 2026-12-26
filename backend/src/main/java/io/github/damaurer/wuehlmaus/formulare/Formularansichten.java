package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Verantwortliche;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Ergebnis;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Formularwert;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Leergrund;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.texte.Formulardateien;
import io.github.damaurer.wuehlmaus.texte.Formulardateien.Kopie;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Ein Formular mit den Angaben der Person, die es gerade ansieht. Gespeichert werden die Werte nirgends. So stimmen sie
 * auch nach einer Änderung noch, und niemand sieht die eines anderen.
 */
@Component
public class Formularansichten {

    public enum Formularlage {
        /** Das Dokument hat keine Felder zum Ausfüllen */
        KEINES,
        /** Was in welches Feld gehört, steht noch nicht fest */
        WARTET,
        BEREIT,
        /** Schon unterschrieben, oder die Datei verbietet das Ausfüllen */
        GESPERRT
    }

    /**
     * Ein Feld, das im Original leer ist.
     *
     * @param wert was in der gefüllten Kopie steht
     * @param grund warum dort nichts steht. Fehlt, wenn es einen Wert gibt
     */
    record Feldansicht(
            int nr,
            Feldart art,
            String beschriftung,
            @Nullable Formularwert wert,
            @Nullable Leergrund grund) {}

    /**
     * @param llmFehlt nur solange es wartet: Ohne LLM geht es nicht weiter
     * @param fuerMich ob es die fragende Person betrifft. Sonst fehlen die Felder, außer sie will es trotzdem ausfüllen
     * @param betroffene Namen. Leer, wenn es alle angeht
     * @param frist bis dahin will der Absender eine Antwort
     * @param unvollstaendig es gibt noch mehr Felder
     */
    public record Formularansicht(
            Formularlage lage,
            boolean llmFehlt,
            boolean fuerMich,
            List<String> betroffene,
            @Nullable LocalDate frist,
            boolean unvollstaendig,
            List<Feldansicht> felder) {

        public long gefuellt() {
            return felder.stream().filter(feld -> feld.wert() != null).count();
        }
    }

    private final Dokumente dokumente;
    private final Verantwortliche verantwortliche;
    private final Formulare formulare;
    private final Formularwerte werte;
    private final Formulardateien dateien;
    private final Fristen fristen;
    private final Llm llm;

    Formularansichten(
            Dokumente dokumente,
            Verantwortliche verantwortliche,
            Formulare formulare,
            Formularwerte werte,
            Formulardateien dateien,
            Fristen fristen,
            Llm llm) {
        this.dokumente = dokumente;
        this.verantwortliche = verantwortliche;
        this.formulare = formulare;
        this.werte = werte;
        this.dateien = dateien;
        this.fristen = fristen;
        this.llm = llm;
    }

    /**
     * Läuft mit {@code Zugriff.alsPerson}.
     *
     * @param trotzdem mit den Angaben der fragenden Person, auch wenn es andere betrifft
     */
    public Formularansicht zu(UUID ich, long nummer, boolean trotzdem) {
        Dokument dokument = dokumente.finde(ich, nummer);
        Formular formular = formulare.zu(dokument.id()).orElse(null);
        if (formular == null) {
            return new Formularansicht(Formularlage.KEINES, false, false, List.of(), null, false, List.of());
        }
        Formularlage lage = formular.inhalt().gesperrt()
                ? Formularlage.GESPERRT
                : formular.zugeordnet() ? Formularlage.BEREIT : Formularlage.WARTET;
        boolean fuerMich = betrifft(ich, dokument);
        return new Formularansicht(
                lage,
                lage == Formularlage.WARTET && !llm.bereit(),
                fuerMich,
                dokument.besitzer().isEmpty() ? verantwortliche.fuer(dokument.id()) : dokument.besitzer(),
                fristen.antwort(ich, nummer).orElse(null),
                formular.inhalt().unvollstaendig(),
                lage == Formularlage.BEREIT && (fuerMich || trotzdem) ? felder(ich, dokument, formular) : List.of());
    }

    /** Das Original bleibt, wie es ist. */
    Kopie datei(UUID ich, long nummer, boolean trotzdem) throws IOException, InterruptedException {
        Dokument dokument = dokumente.finde(ich, nummer);
        Formular formular = formulare
                .zu(dokument.id())
                .filter(eines -> eines.zugeordnet() && (trotzdem || betrifft(ich, dokument)))
                .orElseThrow(NichtGefunden::new);
        List<Feldeintrag> eintraege = felder(ich, dokument, formular).stream()
                .filter(feld -> feld.wert() != null)
                .map(feld -> new Feldeintrag(
                        feld.nr(), feld.wert().wert(), feld.wert().pruefen()))
                .toList();
        return dateien.fuelle(dokument.id(), formular.datei(), eintraege);
    }

    /** Wem das Dokument gehört, sonst wer sich darum kümmert. */
    private boolean betrifft(UUID ich, Dokument dokument) {
        Vorfilter vorfilter = dokument.besitzer().isEmpty() ? Vorfilter.FUER_MICH : Vorfilter.von(ich);
        return !dokumente.finde(ich, List.of(dokument.id()), vorfilter).isEmpty();
    }

    private List<Feldansicht> felder(UUID ich, Dokument dokument, Formular formular) {
        List<Formularfeld> leere = formular.inhalt().felder().stream()
                .filter(feld -> feld.eingetragen() == null)
                .toList();
        Map<Integer, Ergebnis> ergebnisse = werte.setzeEin(ich, dokument.absender(), leere, formular.angaben());
        return leere.stream()
                .map(feld -> {
                    Ergebnis ergebnis = ergebnisse.get(feld.nr());
                    return new Feldansicht(
                            feld.nr(),
                            feld.art(),
                            feld.beschriftung().replaceFirst("\\s*:$", ""),
                            ergebnis == null ? null : ergebnis.wert(),
                            ergebnis == null ? grund(feld.art()) : ergebnis.grund());
                })
                .toList();
    }

    private static Leergrund grund(Feldart art) {
        return switch (art) {
            case ANKREUZEN, AUSWAHL -> Leergrund.ENTSCHEIDUNG;
            case UNTERSCHRIFT -> Leergrund.UNTERSCHRIFT;
            case TEXT -> Leergrund.UNBEKANNT;
        };
    }
}
