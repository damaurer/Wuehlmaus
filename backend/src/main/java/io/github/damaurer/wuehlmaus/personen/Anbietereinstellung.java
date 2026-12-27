package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Text;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Ein fremder Anmeldedienst (OpenID Connect), etwa Keycloak. Die Angaben kommen nur beim Start aus der Umgebung.
 *
 * @param adresse des Dienstes, ohne Schrägstrich am Ende
 * @param name steht auf dem Knopf
 * @param eigeneAdresse unter der die Wühlmaus im Browser aufgerufen wird, ohne Pfad
 */
record Anbietereinstellung(URI adresse, String kennung, String geheimnis, String name, URI eigeneAdresse) {

    /** Beides fehlt, wenn gar kein Dienst angegeben ist. */
    record Gelesen(
            @Nullable Anbietereinstellung einstellung,
            @Nullable Text fehler) {}

    /** Trifft nur mit vollständigen Angaben zu. Sonst gibt es die Adressen dafür nicht. */
    static class Vollstaendig implements Condition {

        @Override
        public boolean matches(ConditionContext kontext, AnnotatedTypeMetadata angaben) {
            return lies(kontext.getEnvironment()).einstellung() != null;
        }
    }

    private static final String VORSATZ = "wuehlmaus.anbieter.";
    private static final int NAME_HOECHSTENS = 40;

    /** Je Angabe die Zeile in der {@code .env}. */
    private static final Map<String, String> PFLICHT = new LinkedHashMap<>();

    static {
        PFLICHT.put("adresse", "WUEHLMAUS_ANBIETER_ADRESSE");
        PFLICHT.put("kennung", "WUEHLMAUS_ANBIETER_KENNUNG");
        PFLICHT.put("geheimnis", "WUEHLMAUS_ANBIETER_GEHEIMNIS");
        PFLICHT.put("eigene-adresse", "WUEHLMAUS_EIGENE_ADRESSE");
    }

    static Gelesen lies(Environment umgebung) {
        List<String> fehlend = new ArrayList<>();
        PFLICHT.forEach((angabe, zeile) -> {
            if (wert(umgebung, angabe).isEmpty()) {
                fehlend.add(zeile);
            }
        });
        if (fehlend.size() == PFLICHT.size()) {
            return new Gelesen(null, null);
        }
        if (!fehlend.isEmpty()) {
            return new Gelesen(null, Text.von("anbieter.fehlt", "zeilen", String.join(", ", fehlend)));
        }
        URI adresse = webadresse(wert(umgebung, "adresse"));
        if (adresse == null) {
            return ungueltig("adresse");
        }
        URI eigene = webadresse(wert(umgebung, "eigene-adresse"));
        if (eigene == null || !eigene.getRawPath().isEmpty()) {
            return ungueltig("eigene-adresse");
        }
        String name = wert(umgebung, "name");
        return new Gelesen(
                new Anbietereinstellung(
                        adresse,
                        wert(umgebung, "kennung"),
                        wert(umgebung, "geheimnis"),
                        name.isEmpty()
                                ? adresse.getHost()
                                : name.substring(0, Math.min(name.length(), NAME_HOECHSTENS)),
                        eigene),
                null);
    }

    /** Hierhin schickt der Dienst den Browser zurück. Dort muss genau diese Adresse erlaubt sein. */
    URI ruecksprung() {
        return URI.create(eigeneAdresse + "/api/anmeldung/anbieter/antwort");
    }

    /** Ob der Browser die Wühlmaus gerade so aufruft wie angegeben. Nur dann kommt sein Cookie beim Rücksprung an. */
    boolean istEigene(@Nullable String host) {
        return host == null || host.equalsIgnoreCase(eigeneAdresse.getRawAuthority());
    }

    /** Das Geheimnis gehört in keine Ausgabe. */
    @Override
    public String toString() {
        return "Anbietereinstellung[" + adresse + "]";
    }

    private static String wert(Environment umgebung, String angabe) {
        return umgebung.getProperty(VORSATZ + angabe, "").strip();
    }

    private static Gelesen ungueltig(String angabe) {
        return new Gelesen(null, Text.von("anbieter.ungueltig", "zeile", PFLICHT.get(angabe)));
    }

    /** Ohne Schrägstrich am Ende und ohne den Port, den der Browser ohnehin weglässt. */
    private static @Nullable URI webadresse(String text) {
        try {
            URI uri = new URI(text.replaceFirst("/+$", ""));
            String art = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!art.equals("https") && !art.equals("http")
                    || uri.getHost() == null
                    || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                return null;
            }
            int port = uri.getPort() == (art.equals("https") ? 443 : 80) ? -1 : uri.getPort();
            return new URI(art + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (port == -1 ? "" : ":" + port)
                    + uri.getRawPath());
        } catch (URISyntaxException e) {
            return null;
        }
    }
}
