package io.github.damaurer.wuehlmaus.betrieb;

import io.github.damaurer.wuehlmaus.api.Text;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Was nginx an Zugriffen ablehnt, bevor sie das Backend erreichen. Entschieden und gezählt wird im Frontend
 * ({@code zugriff.sh}), hier wird dessen Datei nur gelesen. Beim Entwickeln gibt es sie nicht.
 */
@Component
class Zugriffssperre {

    enum Grund {
        /** Die Absenderadresse liegt außerhalb von Heimnetz und VPN. */
        FREMD,
        /** Docker hat den Absender durch eine eigene Adresse ersetzt. */
        VERDECKT,
        /** In der Adresszeile stand kein eigener Name. */
        NAME
    }

    record Abgelehnt(long anzahl, Instant zuletzt) {}

    /**
     * @param abgelehnt nur Gründe, die es in letzter Zeit gab
     * @param dockerErlaubt auch Zugriffe mit verdecktem Absender kommen durch, die Sperre wirkt dann kaum
     * @param ungueltig Angaben aus der {@code .env}, die niemand versteht und die deshalb nicht gelten
     */
    record Stand(Map<Grund, Abgelehnt> abgelehnt, boolean dockerErlaubt, List<String> ungueltig) {}

    /** Danach ist die Ursache vermutlich behoben. Auch {@code zugriff.sh} zählt dann neu. */
    private static final Duration AKTUELL = Duration.ofDays(7);

    private final Path datei;
    private final Clock uhr;

    Zugriffssperre(@Value("${wuehlmaus.zugriff.stand}") String datei, Clock uhr) {
        this.datei = Path.of(datei);
        this.uhr = uhr;
    }

    /** Leer, wenn kein Frontend mit Sperre davor läuft. */
    Optional<Stand> stand() {
        if (!Files.isRegularFile(datei)) {
            return Optional.empty();
        }
        Map<Grund, Abgelehnt> abgelehnt = new EnumMap<>(Grund.class);
        boolean dockerErlaubt = false;
        List<String> ungueltig = new ArrayList<>();
        try {
            for (String zeile : Files.readAllLines(datei)) {
                String[] teile = zeile.split(" ");
                switch (teile[0]) {
                    case "fremd" -> merke(abgelehnt, Grund.FREMD, teile);
                    case "verdeckt" -> merke(abgelehnt, Grund.VERDECKT, teile);
                    case "name" -> merke(abgelehnt, Grund.NAME, teile);
                    case "docker" -> dockerErlaubt = teile[1].equals("ja");
                    case "ungueltig" -> ungueltig.add(teile[1]);
                    default -> {}
                }
            }
        } catch (IOException e) {
            return Optional.empty();
        }
        return Optional.of(new Stand(abgelehnt, dockerErlaubt, ungueltig));
    }

    /** Zugriffe von außerhalb. Gibt es sie, hat der Router die App vermutlich freigegeben. */
    Optional<Abgelehnt> vonAussen() {
        return stand().map(stand -> stand.abgelehnt().get(Grund.FREMD));
    }

    /** Nur für den Verwalter. */
    Optional<Text> hinweis() {
        return vonAussen().map(fremd -> Text.von("zugriff.vonAussen", "anzahl", fremd.anzahl()));
    }

    private void merke(Map<Grund, Abgelehnt> abgelehnt, Grund grund, String[] teile) {
        long anzahl = Long.parseLong(teile[1]);
        Instant zuletzt = Instant.ofEpochSecond(Long.parseLong(teile[2]));
        if (anzahl > 0 && zuletzt.plus(AKTUELL).isAfter(uhr.instant())) {
            abgelehnt.put(grund, new Abgelehnt(anzahl, zuletzt));
        }
    }
}
