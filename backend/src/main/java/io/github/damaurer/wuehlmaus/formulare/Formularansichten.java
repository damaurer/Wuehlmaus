package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Fassung;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.NeueFassung;
import io.github.damaurer.wuehlmaus.dokumente.Verantwortliche;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.formulare.Formularerledigung.Fertigmeldung;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Ergebnis;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Formularwert;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Leergrund;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Wertquelle;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Wertwahl;
import io.github.damaurer.wuehlmaus.formulare.Unterschriften.Unterschriftslage;
import io.github.damaurer.wuehlmaus.formulare.Unterschriften.Unterschriftsstand;
import io.github.damaurer.wuehlmaus.formulare.Unterschriftsverwendung.Zweck;
import io.github.damaurer.wuehlmaus.modelle.Llm;
import io.github.damaurer.wuehlmaus.texte.Formulardateien;
import io.github.damaurer.wuehlmaus.texte.Formulardateien.Kopie;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Stelle;
import io.github.damaurer.wuehlmaus.versand.Fassungsversand;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Ein Formular mit den Angaben der Person, die es gerade ansieht. Was die App vorschlägt, speichert sie nirgends. So stimmt
 * es auch nach einer Änderung noch, und niemand sieht die Angaben eines anderen. Was die Person selbst einträgt, geht immer
 * vor, siehe {@link Formulareintraege}.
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
     * @param seite beginnt bei 1
     * @param wert was in der gefüllten Kopie steht. Bei einem angekreuzten Kästchen {@link Formularinhalt#ANGEKREUZT}
     * @param grund warum dort nichts steht. Fehlt, wenn es einen Wert gibt
     * @param geaendert die Person hat es selbst geändert, auch wenn es jetzt leer ist
     * @param vorschlag was dort ohne ihre Änderung stünde. Fehlt, wenn sie nichts geändert hat oder es leer wäre
     * @param andere was sonst noch in Frage kommt, etwa frühere Werte
     * @param optionen nur bei {@link Feldart#AUSWAHL}
     * @param laenge so viele Zeichen passen hinein
     * @param lage links, oben, rechts, unten in Zehntausendsteln der Seite. Fehlt bei Word und wenn die App auf einem Scan
     *     nur die Beschriftung gefunden hat. Dann steht der Wert nicht in der Kopie, bis die Person ihm einen Platz gibt
     * @param verschoben die Person hat selbst gewählt, wo es liegt
     * @param eigenes die Person hat es selbst ergänzt
     */
    record Feldansicht(
            int nr,
            int seite,
            Feldart art,
            String beschriftung,
            @Nullable Formularwert wert,
            @Nullable Leergrund grund,
            boolean geaendert,
            @Nullable Formularwert vorschlag,
            List<Wertwahl> andere,
            List<String> optionen,
            boolean mehrzeilig,
            @Nullable Integer laenge,
            @Nullable List<Integer> lage,
            boolean verschoben,
            boolean eigenes) {

        /** Ob dort die hinterlegte Unterschrift auf dem Blatt steht. */
        boolean unterschrieben() {
            return wert != null && wert.quelle() == Wertquelle.UNTERSCHRIFT && lage != null;
        }
    }

    /**
     * @param llmFehlt nur solange es wartet: Ohne LLM geht es nicht weiter
     * @param fuerMich ob es die fragende Person betrifft. Sonst fehlen die Felder, außer sie will es trotzdem ausfüllen
     * @param betroffene Namen. Leer, wenn es alle angeht
     * @param frist bis dahin will der Absender eine Antwort
     * @param unvollstaendig es gibt noch mehr Felder
     * @param ohneFelder ein Scan oder Foto. Die App hat selbst gesucht, wo etwas hingehört, und die Person kann es verschieben
     * @param unsicher dabei fehlt wahrscheinlich etwas oder liegt daneben
     * @param stand ändert sich mit jedem Wert. Damit lädt die Oberfläche die Bilder der gefüllten Seiten neu
     * @param erledigt fehlt, solange es offen ist
     * @param fassungen ausgefüllte Dateien, die schon beim Original liegen, die neueste zuerst
     * @param unterschrift ob die Person eine hinterlegt hat. Einsetzen lässt sie sich nur mit {@code fuerMich}
     * @param email mit ihr will die Person es gerade verschicken. Bis dahin ändert sie nichts mehr daran
     * @param originalVerlangt das Formular muss wohl auf Papier mit echter Unterschrift zurück
     */
    public record Formularansicht(
            Formularlage lage,
            boolean llmFehlt,
            boolean fuerMich,
            List<String> betroffene,
            @Nullable LocalDate frist,
            boolean unvollstaendig,
            boolean ohneFelder,
            boolean unsicher,
            List<Feldansicht> felder,
            String stand,
            @Nullable Fertigmeldung erledigt,
            List<Fassung> fassungen,
            Unterschriftslage unterschrift,
            @Nullable UUID email,
            boolean originalVerlangt) {

        /** So viele Felder waren leer und sind es nicht mehr. */
        public long gefuellt() {
            return felder.stream()
                    .filter(feld -> feld.wert() != null && feld.wert().quelle() != Wertquelle.ORIGINAL)
                    .count();
        }

        public long leer() {
            return felder.stream().filter(feld -> feld.wert() == null).count();
        }

        public boolean istErledigt() {
            return erledigt != null;
        }
    }

    private final Dokumente dokumente;
    private final Verantwortliche verantwortliche;
    private final Formulare formulare;
    private final Formularwerte werte;
    private final Formulardateien dateien;
    private final Fristen fristen;
    private final Llm llm;
    private final Formulareintraege eintraege;
    private final Formularstellen stellen;
    private final Formularerledigung erledigung;
    private final Fassungen fassungen;
    private final Unterschriften unterschriften;
    private final Unterschriftsregeln regeln;
    private final Unterschriftsverwendung verwendung;
    private final Fassungsversand versand;

    Formularansichten(
            Dokumente dokumente,
            Verantwortliche verantwortliche,
            Formulare formulare,
            Formularwerte werte,
            Formulardateien dateien,
            Fristen fristen,
            Llm llm,
            Formulareintraege eintraege,
            Formularstellen stellen,
            Formularerledigung erledigung,
            Fassungen fassungen,
            Unterschriften unterschriften,
            Unterschriftsregeln regeln,
            Unterschriftsverwendung verwendung,
            Fassungsversand versand) {
        this.versand = versand;
        this.unterschriften = unterschriften;
        this.regeln = regeln;
        this.verwendung = verwendung;
        this.eintraege = eintraege;
        this.stellen = stellen;
        this.erledigung = erledigung;
        this.fassungen = fassungen;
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
        Formular formular = formulare
                .zu(dokument.id())
                .map(eines -> stellen.setzeEin(ich, eines))
                .orElse(null);
        if (formular == null) {
            return new Formularansicht(
                    Formularlage.KEINES,
                    false,
                    false,
                    List.of(),
                    null,
                    false,
                    false,
                    false,
                    List.of(),
                    "",
                    null,
                    List.of(),
                    Unterschriftslage.KEINE,
                    null,
                    false);
        }
        Formularlage lage = formular.inhalt().gesperrt()
                ? Formularlage.GESPERRT
                : formular.zugeordnet() ? Formularlage.BEREIT : Formularlage.WARTET;
        boolean fuerMich = OffeneFormulare.betrifft(dokumente, ich, dokument.id());
        Unterschriftsstand unterschrift = unterschriften.stand(ich);
        List<Feldansicht> felder =
                lage == Formularlage.BEREIT && (fuerMich || trotzdem) ? felder(ich, dokument, formular) : List.of();
        return new Formularansicht(
                lage,
                lage == Formularlage.WARTET && !llm.bereit(),
                fuerMich,
                dokument.besitzer().isEmpty() ? verantwortliche.fuer(dokument.id()) : dokument.besitzer(),
                fristen.antwort(ich, nummer).orElse(null),
                formular.inhalt().unvollstaendig(),
                formular.inhalt().ohneFelder(),
                formular.inhalt().unsicher(),
                felder,
                Integer.toHexString(Objects.hash(
                        eintraege(formular, felder, true, null), unterschrieben(felder) ? unterschrift.seit() : null)),
                erledigung.zu(dokument.id(), formular.datei().sha256()).orElse(null),
                fassungen.zu(ich, dokument.id(), false),
                unterschrift.lage(),
                versand.offene(ich, dokument.id(), null).orElse(null),
                regeln.verlangtOriginal(formular));
    }

    /**
     * Zum Speichern. Das Original bleibt, wie es ist. Mit Unterschrift steht es danach im Protokoll. Felder, die noch jemand
     * prüfen soll, sind gelb.
     */
    Kopie datei(UUID ich, long nummer, boolean trotzdem) throws IOException, InterruptedException {
        Dokument dokument = dokumente.finde(ich, nummer);
        Formular formular = fuellbares(ich, dokument, trotzdem);
        List<Feldansicht> felder = felder(ich, dokument, formular);
        Kopie kopie = fuelle(formular, eintraege(formular, felder, true, bildDazu(ich, felder)));
        if (unterschrieben(felder)) {
            verwendung.vermerke(ich, dokument.id(), Zweck.GESPEICHERT);
        }
        return kopie;
    }

    /** Was zum Original kommt. Eine Fassung mit Unterschrift gibt es noch einmal ohne, für alle anderen. */
    List<NeueFassung> zumAblegen(UUID ich, long nummer, boolean trotzdem) throws IOException, InterruptedException {
        Dokument dokument = dokumente.finde(ich, nummer);
        Formular formular = fuellbares(ich, dokument, trotzdem);
        List<Feldansicht> felder = felder(ich, dokument, formular);
        List<NeueFassung> neue = new ArrayList<>();
        if (unterschrieben(felder)) {
            Kopie mit = fuelle(formular, eintraege(formular, felder, false, bildDazu(ich, felder)));
            neue.add(new NeueFassung(mit.name(), mit.mime(), mit.inhalt(), true, null));
        }
        Kopie ohne = fuelle(formular, eintraege(formular, felder, false, null));
        neue.add(new NeueFassung(ohne.name(), ohne.mime(), ohne.inhalt(), false, null));
        return neue;
    }

    private Kopie fuelle(Formular formular, List<Feldeintrag> eintraege) throws IOException, InterruptedException {
        return dateien.fuelle(
                formular.dokument(), formular.datei(), formular.inhalt().ohneFelder(), eintraege);
    }

    /**
     * Eine Seite davon als JPEG.
     *
     * @param druck ohne Gelb. Steht darauf die Unterschrift, kommt es ins Protokoll
     */
    byte[] bild(UUID ich, long nummer, int nr, boolean trotzdem, boolean druck)
            throws IOException, InterruptedException {
        Dokument dokument = dokumente.finde(ich, nummer);
        Formular formular = fuellbares(ich, dokument, trotzdem);
        List<Feldansicht> felder = felder(ich, dokument, formular);
        List<Feldansicht> hier =
                felder.stream().filter(feld -> feld.seite() == nr).toList();
        byte[] bild = dateien.zeige(
                dokument.id(),
                formular.datei(),
                formular.inhalt().ohneFelder(),
                eintraege(formular, felder, !druck, bildDazu(ich, hier)),
                nr);
        if (druck && unterschrieben(hier)) {
            verwendung.vermerke(ich, dokument.id(), Zweck.GEDRUCKT);
        }
        return bild;
    }

    /** Ob in der Kopie die Unterschrift steht. */
    private static boolean unterschrieben(List<Feldansicht> felder) {
        return felder.stream().anyMatch(Feldansicht::unterschrieben);
    }

    private byte @Nullable [] bildDazu(UUID ich, List<Feldansicht> felder) {
        return unterschrieben(felder) ? unterschriften.bild(ich) : null;
    }

    private Formular fuellbares(UUID ich, Dokument dokument, boolean trotzdem) {
        return formulare
                .zu(dokument.id())
                .filter(eines ->
                        eines.zugeordnet() && (trotzdem || OffeneFormulare.betrifft(dokumente, ich, dokument.id())))
                .map(eines -> stellen.setzeEin(ich, eines))
                .orElseThrow(NichtGefunden::new);
    }

    /**
     * Was in der Kopie anders ist als im Original.
     *
     * @param unterschrift ohne sie bleibt frei, wo die Person unterschrieben hat
     */
    private static List<Feldeintrag> eintraege(
            Formular formular, List<Feldansicht> felder, boolean markiert, byte @Nullable [] unterschrift) {
        return felder.stream()
                .filter(feld ->
                        feld.geaendert() || feld.wert() != null && feld.wert().quelle() != Wertquelle.ORIGINAL)
                .map(feld -> {
                    Formularwert wert = feld.wert();
                    List<Integer> lage = feld.lage();
                    Stelle stelle = lage == null || !formular.inhalt().ohneFelder() && !feld.unterschrieben()
                            ? null
                            : new Stelle(
                                    feld.seite(),
                                    lage,
                                    feld.art(),
                                    feld.mehrzeilig(),
                                    feld.laenge() == null ? 0 : feld.laenge());
                    return wert == null
                            ? new Feldeintrag(feld.nr(), "", false)
                            : new Feldeintrag(
                                    feld.nr(),
                                    wert.wert(),
                                    feld.optionen().indexOf(wert.wert()),
                                    markiert && wert.pruefen(),
                                    stelle,
                                    feld.unterschrieben() ? unterschrift : null);
                })
                .toList();
    }

    private List<Feldansicht> felder(UUID ich, Dokument dokument, Formular formular) {
        List<Formularfeld> alle = formular.inhalt().felder();
        Map<Integer, Ergebnis> ergebnisse = werte.setzeEin(
                ich,
                dokument.absender(),
                alle.stream().filter(feld -> feld.eingetragen() == null).toList(),
                formular.angaben());
        Map<Integer, List<Wertwahl>> andere = werte.andere(ich, dokument.absender(), alle, formular.angaben());
        Map<Integer, String> eigene = eintraege.zu(ich, formular);
        boolean darfUnterschreiben = unterschriften.stand(ich).lage() == Unterschriftslage.BEREIT
                && OffeneFormulare.betrifft(dokumente, ich, dokument.id());
        int vonSelbst = darfUnterschreiben
                ? Unterschriftsregeln.vonSelbst(dokument, formular, regeln.verlangtOriginal(formular))
                        .orElse(0)
                : 0;
        return alle.stream()
                .map(feld -> ansicht(
                        feld,
                        formular.verschoben().contains(feld.nr()),
                        feld.art() == Feldart.UNTERSCHRIFT
                                ? unterschrift(darfUnterschreiben
                                        && (feld.nr() == vonSelbst || Formularstellen.istEigenes(feld.nr())))
                                : ergebnisse.get(feld.nr()),
                        feld.art() == Feldart.UNTERSCHRIFT && !darfUnterschreiben ? null : eigene.get(feld.nr()),
                        andere.getOrDefault(feld.nr(), List.of())))
                .toList();
    }

    private static Ergebnis unterschrift(boolean eingesetzt) {
        return eingesetzt
                ? new Ergebnis(Formularwert.ohneZweifel(Formularinhalt.ANGEKREUZT, Wertquelle.UNTERSCHRIFT), null)
                : new Ergebnis(null, Leergrund.UNTERSCHRIFT);
    }

    private static Feldansicht ansicht(
            Formularfeld feld,
            boolean verschoben,
            @Nullable Ergebnis gefunden,
            @Nullable String eigener,
            List<Wertwahl> andere) {
        Formularwert vorschlag = feld.eingetragen() != null
                ? Formularwert.ohneZweifel(feld.eingetragen(), Wertquelle.ORIGINAL)
                : gefunden == null ? null : gefunden.wert();
        Leergrund grund = vorschlag != null ? null : gefunden == null ? grund(feld.art()) : gefunden.grund();
        Formularwert wert = vorschlag;
        boolean geaendert = eigener != null && Formulareintraege.gilt(feld, eigener);
        if (geaendert) {
            wert = eigener.isEmpty()
                    ? null
                    : Formularwert.ohneZweifel(
                            eigener, feld.art() == Feldart.UNTERSCHRIFT ? Wertquelle.UNTERSCHRIFT : Wertquelle.SELBST);
            grund = eigener.isEmpty() ? Leergrund.GELEERT : null;
        }
        Formularwert steht = wert;
        return new Feldansicht(
                feld.nr(),
                feld.seite(),
                feld.art(),
                feld.beschriftung().replaceFirst("\\s*:$", ""),
                steht,
                grund,
                geaendert,
                geaendert ? vorschlag : null,
                andere.stream()
                        .filter(eine -> steht == null || !steht.wert().equals(eine.wert()))
                        .filter(eine -> vorschlag == null || !vorschlag.wert().equals(eine.wert()))
                        .toList(),
                feld.optionen(),
                feld.mehrzeilig(),
                feld.laenge(),
                feld.lage(),
                verschoben,
                Formularstellen.istEigenes(feld.nr()));
    }

    private static Leergrund grund(Feldart art) {
        return switch (art) {
            case ANKREUZEN, AUSWAHL -> Leergrund.ENTSCHEIDUNG;
            case UNTERSCHRIFT -> Leergrund.UNTERSCHRIFT;
            case TEXT -> Leergrund.UNBEKANNT;
        };
    }
}
