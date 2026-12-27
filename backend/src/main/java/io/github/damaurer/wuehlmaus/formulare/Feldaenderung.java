package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.formulare.Formularansichten.Feldansicht;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Formularwert;
import io.github.damaurer.wuehlmaus.formulare.Formularwerte.Wertquelle;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.Angabenwert;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Ändert über eine Bestätigungskarte, was in einem Formular steht. In „Meine Angaben“ ändert sich dabei nichts. */
@Component
public class Feldaenderung implements Aktionsart<Feldaenderung.Feldangaben> {

    /** Welchen Wert die Person meint, wenn sie keinen nennt. */
    public enum Gemeint {
        AKTUELLER,
        FRUEHERER
    }

    /** @param vorher was die Person dort schon selbst eingetragen hatte */
    record Feldwechsel(int nr, String neu, @Nullable String vorher) {}

    /** @param sha256 der Datei, zu der die Nummern der Felder gehören */
    record Feldangaben(long nummer, String sha256, List<Feldwechsel> felder) {}

    private final Formularbearbeitung bearbeitung;
    private final Formularansichten ansichten;
    private final Formulareintraege eintraege;
    private final AktuelleAngaben angaben;
    private final Formularwerte werte;

    Feldaenderung(
            Formularbearbeitung bearbeitung,
            Formularansichten ansichten,
            Formulareintraege eintraege,
            AktuelleAngaben angaben,
            Formularwerte werte) {
        this.werte = werte;
        this.bearbeitung = bearbeitung;
        this.ansichten = ansichten;
        this.eintraege = eintraege;
        this.angaben = angaben;
    }

    /**
     * @param wert fehlt, wenn die App ihn selbst kennen soll
     * @throws Abgelehnt wenn es kein solches Feld gibt, sie keinen Wert kennt oder er schon dasteht
     */
    public Plan<?> plane(UUID ich, long nummer, Stammdatenart art, @Nullable String wert, Gemeint gemeint) {
        Formular formular = bearbeitung.offenes(ich, nummer);
        Map<Integer, Formularangabe> zuordnung = formular.angaben();
        List<Formularfeld> felder = formular.inhalt().felder().stream()
                .filter(feld -> feld.art() == Feldart.TEXT
                        && zuordnung.containsKey(feld.nr())
                        && zuordnung.get(feld.nr()).art() == art)
                .toList();
        if (felder.isEmpty()) {
            throw abgelehnt(Text.von("chat.formular.keinFeld", "art", art.text()));
        }
        String gesucht = wert == null ? bekannter(ich, art, gemeint) : art.bereinige(wert);
        Map<Integer, String> eigene = eintraege.zu(ich, formular);
        List<Feldansicht> jetzt = ansichten.zu(ich, nummer, true).felder();
        List<Feldwechsel> wechsel = new ArrayList<>();
        List<Vorschau.Aenderung> aenderungen = new ArrayList<>();
        for (Formularfeld feld : felder) {
            String neu = passend(gesucht, zuordnung, feld);
            Feldansicht ansicht = jetzt.stream()
                    .filter(eines -> eines.nr() == feld.nr())
                    .findFirst()
                    .orElseThrow();
            String steht = ansicht.wert() == null ? null : ansicht.wert().wert();
            if (!neu.equals(steht)) {
                wechsel.add(new Feldwechsel(feld.nr(), neu, eigene.get(feld.nr())));
                aenderungen.add(new Vorschau.Aenderung(
                        ansicht.beschriftung().isEmpty()
                                ? art.text()
                                : Text.von("allgemein.wortlaut", "text", ansicht.beschriftung()),
                        steht == null ? null : Text.von("allgemein.wortlaut", "text", steht),
                        Text.von("allgemein.wortlaut", "text", neu)));
            }
        }
        if (wechsel.isEmpty()) {
            throw abgelehnt(Text.von("chat.formular.stehtSchon", "wert", gesucht));
        }
        return new Plan<>(
                this,
                new Feldangaben(nummer, formular.datei().sha256(), wechsel),
                new Vorschau(
                        Text.von("aktion.formularAendern", "nummer", Long.toString(nummer)),
                        aenderungen,
                        Text.von("aktion.formularAendern.hinweis")),
                Set.of(formular.dokument()));
    }

    private String bekannter(UUID ich, Stammdatenart art, Gemeint gemeint) {
        if (gemeint == Gemeint.FRUEHERER) {
            return werte.frueherer(ich, art)
                    .orElseThrow(() -> abgelehnt(Text.von("chat.formular.keinFrueherer", "art", art.text())));
        }
        Angabenwert gilt = angaben.zu(ich, art).gilt();
        if (gilt == null) {
            throw abgelehnt(Text.von("chat.formular.unbekannt", "art", art.text()));
        }
        return gilt.wert();
    }

    private static String passend(String wert, Map<Integer, Formularangabe> zuordnung, Formularfeld feld) {
        Formularwert passend = Formularwerte.einsetzbar(
                        Formularwert.ohneZweifel(wert, Wertquelle.SELBST),
                        Objects.requireNonNull(zuordnung.get(feld.nr())),
                        feld,
                        zuordnung)
                .wert();
        if (passend == null) {
            throw abgelehnt(Text.von("chat.formular.passtNicht", "wert", wert));
        }
        return passend.wert();
    }

    @Override
    public String name() {
        return "formularfelder_aendern";
    }

    @Override
    public Class<Feldangaben> angaben() {
        return Feldangaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Feldangaben angaben) {
        Formular formular = unveraendertes(ich, angaben, false);
        angaben.felder().forEach(feld -> eintraege.setze(ich, formular, feld.nr(), feld.neu()));
    }

    @Override
    public void nimmZurueck(UUID ich, Feldangaben angaben) {
        Formular formular = unveraendertes(ich, angaben, true);
        angaben.felder().forEach(feld -> eintraege.setze(ich, formular, feld.nr(), feld.vorher()));
    }

    /** @param danach ob schon die neuen Werte dastehen müssen */
    private Formular unveraendertes(UUID ich, Feldangaben angaben, boolean danach) {
        Formular formular = bearbeitung.offenes(ich, angaben.nummer());
        Map<Integer, String> eigene = eintraege.zu(ich, formular);
        boolean gleich = formular.datei().sha256().equals(angaben.sha256())
                && angaben.felder().stream()
                        .allMatch(feld -> Objects.equals(eigene.get(feld.nr()), danach ? feld.neu() : feld.vorher()));
        if (!gleich) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("formular.fehler.geaendert"));
        }
        return formular;
    }

    private static Abgelehnt abgelehnt(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
