package io.github.damaurer.wuehlmaus.einordnung;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Was das LLM geantwortet hat, noch ungeprüft. Was fehlt, ist leer. */
record Angaben(
        String art,
        String absender,
        String datum,
        String titel,
        String besitzer,
        String stelle,
        String kategorie,
        String alternative,
        String jahr,
        boolean sicher) {

    static final Angaben KEINE = new Angaben("", "", "", "", "", "", "", "", "", false);

    private static final JsonMapper JSON = new JsonMapper();

    /**
     * Bei einer E-Rechnung stehen Aussteller und Datum in ihren Daten. Dagegen zählt die Antwort des LLM nicht.
     *
     * @param datum fehlt, wenn es sich nicht lesen ließ
     */
    Angaben mitRechnung(String art, String aussteller, @Nullable String datum) {
        return new Angaben(
                art,
                aussteller.isEmpty() ? absender : aussteller,
                datum == null ? this.datum : datum,
                titel,
                besitzer,
                stelle,
                kategorie,
                alternative,
                jahr,
                sicher);
    }

    /** Manche Server erzwingen kein Format. Dann steht oft noch etwas um das JSON herum. */
    static Optional<Angaben> lies(String antwort) {
        int anfang = antwort.indexOf('{');
        int ende = antwort.lastIndexOf('}');
        if (anfang < 0 || ende < anfang) {
            return Optional.empty();
        }
        try {
            JsonNode werte = JSON.readTree(antwort.substring(anfang, ende + 1));
            return Optional.of(new Angaben(
                    wert(werte, "art"),
                    wert(werte, "absender"),
                    wert(werte, "datum"),
                    wert(werte, "titel"),
                    wert(werte, "besitzer"),
                    wert(werte, "stelle"),
                    wert(werte, "kategorie"),
                    wert(werte, "alternative"),
                    wert(werte, "jahr"),
                    werte.path("sicher").asBoolean(false)));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    /** Eine Zeile ohne Steuerzeichen */
    private static String wert(JsonNode werte, String feld) {
        return werte.path(feld).asString("").replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
    }
}
