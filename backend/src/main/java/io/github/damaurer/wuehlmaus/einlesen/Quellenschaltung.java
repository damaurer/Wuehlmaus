package io.github.damaurer.wuehlmaus.einlesen;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.einlesen.Quellen.Quelle;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Schaltet eine Quelle nach einer Bestätigungskarte an oder ab. Das darf nur der Verwalter. */
@Component
public class Quellenschaltung implements Aktionsart<Quellenschaltung.Angaben> {

    record Angaben(UUID quelle, boolean aktiv) {}

    private final JdbcClient jdbc;
    private final Quellenverzeichnis verzeichnis;

    Quellenschaltung(JdbcClient jdbc, Quellenverzeichnis verzeichnis) {
        this.jdbc = jdbc;
        this.verzeichnis = verzeichnis;
    }

    /** Wirft {@link Abgelehnt}, wenn die Person das nicht darf oder die Quelle schon so steht. */
    public Plan<?> plane(UUID ich, Quelle quelle, boolean aktiv) {
        if (!istVerwalter(ich)) {
            throw new Abgelehnt(HttpStatus.FORBIDDEN, Text.von("quellen.fehler.nurVerwalter"));
        }
        if (quelle.aktiv() == aktiv) {
            throw schonSo(aktiv);
        }
        Text an = Text.von("quellen.an");
        Text ab = Text.von("quellen.ab");
        return new Plan<>(
                this,
                new Angaben(quelle.id(), aktiv),
                new Vorschau(
                        aktiv ? Text.von("aktion.quelleEinschalten") : Text.von("aktion.quelleAbschalten"),
                        List.of(new Aenderung(
                                Text.von("allgemein.wortlaut", "text", quelle.name()),
                                aktiv ? ab : an,
                                aktiv ? an : ab)),
                        aktiv ? null : Text.von("aktion.quelleAbschalten.hinweis")),
                Set.of());
    }

    @Override
    public String name() {
        return "quelle_schalten";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        schalte(ich, angaben.quelle(), angaben.aktiv());
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        schalte(ich, angaben.quelle(), !angaben.aktiv());
    }

    private void schalte(UUID ich, UUID quelle, boolean aktiv) {
        if (!istVerwalter(ich)) {
            throw new NichtGefunden();
        }
        if (!verzeichnis.schalte(ich, quelle, aktiv)) {
            throw schonSo(aktiv);
        }
    }

    private boolean istVerwalter(UUID person) {
        return jdbc.sql("select exists (select from person where id = ? and rolle = 'verwalter' and aktiv)")
                .param(person)
                .query(Boolean.class)
                .single();
    }

    private static Abgelehnt schonSo(boolean aktiv) {
        return new Abgelehnt(
                HttpStatus.CONFLICT, aktiv ? Text.von("quellen.fehler.schonAn") : Text.von("quellen.fehler.schonAb"));
    }
}
