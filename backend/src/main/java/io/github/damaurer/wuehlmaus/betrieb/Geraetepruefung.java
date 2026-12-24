package io.github.damaurer.wuehlmaus.betrieb;

import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.einlesen.Bestandsueberwachung;
import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsschritt;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;

/**
 * Was auf dem Gerät eingerichtet sein muss, bevor die Wühlmaus startet. Ändern kann sie es nicht selbst, ein
 * Container sieht nur, was ihm die {@code .env} zuweist. Deshalb nennt sie Zeilen und Befehle dafür.
 */
@Component
class Geraetepruefung implements Einrichtungsschritt {

    enum Punkt {
        ABLAGE,
        BESTAND,
        HAUPTSCHLUESSEL,
        VERSCHLUESSELUNG
    }

    enum Ergebnis {
        GUT,
        /** Es geht auch so. */
        FREIWILLIG,
        FEHLT
    }

    /**
     * @param zeile für die {@code .env}
     * @param befehle im Ordner {@code deploy} des Geräts, in dieser Reihenfolge
     */
    record Befund(
            Punkt punkt,
            Ergebnis ergebnis,
            Text text,
            @Nullable String zeile,
            List<String> befehle) {}

    private static final String STARTE = "docker compose up --detach --wait";
    private static final String STARTE_BACKEND_NEU = "docker compose restart backend";
    /** Mit dieser Kennung läuft das Backend, siehe Dockerfile. */
    private static final String KENNUNG = "10001";

    private static final String ABLAGE_BEISPIEL = "/mnt/nas/wuehlmaus";
    private static final String BESTAND_BEISPIEL = "/mnt/nas/dokumente";
    private static final Pattern VOLUME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]*");
    private static final Pattern OHNE_ANFUEHRUNG = Pattern.compile("[A-Za-z0-9_./:-]+");

    private final Dateiablage dateiablage;
    private final Bestandsueberwachung bestand;
    private final Zugaenge zugaenge;
    private final String ablageOrdner;
    private final String bestandOrdner;
    private final String schluesselOrdner;

    /** Die Ordner heißen hier so wie auf dem Gerät, nicht wie im Container. Leer, wenn sie nicht eingestellt sind. */
    Geraetepruefung(
            Dateiablage dateiablage,
            Bestandsueberwachung bestand,
            Zugaenge zugaenge,
            @Value("${wuehlmaus.auf-dem-geraet.ablage}") String ablageOrdner,
            @Value("${wuehlmaus.auf-dem-geraet.bestand}") String bestandOrdner,
            @Value("${wuehlmaus.auf-dem-geraet.schluessel}") String schluesselOrdner) {
        this.dateiablage = dateiablage;
        this.bestand = bestand;
        this.zugaenge = zugaenge;
        this.ablageOrdner = VOLUME.matcher(ablageOrdner).matches() ? "" : ablageOrdner;
        this.bestandOrdner = bestandOrdner;
        this.schluesselOrdner = schluesselOrdner;
    }

    @Override
    public Art art() {
        return Art.GERAET;
    }

    @Override
    public boolean erledigt() {
        return pruefe(true).stream().noneMatch(befund -> befund.ergebnis() == Ergebnis.FEHLT);
    }

    /** @param verschluesselt ob der Browser über HTTPS kommt */
    @PreAuthorize("hasRole('VERWALTER')")
    List<Befund> befunde(boolean verschluesselt) {
        return pruefe(verschluesselt);
    }

    private List<Befund> pruefe(boolean verschluesselt) {
        return List.of(ablage(), bestand(), hauptschluessel(), verschluesselung(verschluesselt));
    }

    private Befund ablage() {
        Optional<Text> problem = dateiablage.hinweis();
        if (problem.isPresent()) {
            List<String> befehle = switch (problem.get().schluessel()) {
                case "ablage.keineRechte" -> ablageOrdner.isEmpty() ? List.of() : List.of(gibRechte(ablageOrdner));
                case "ablage.ordnerFehlt" -> List.of(STARTE_BACKEND_NEU);
                default -> List.of();
            };
            return new Befund(
                    Punkt.ABLAGE,
                    Ergebnis.FEHLT,
                    problem.get(),
                    ablageOrdner.isEmpty() ? null : "WUEHLMAUS_ABLAGE=" + ablageOrdner,
                    befehle);
        }
        if (!ablageOrdner.isEmpty()) {
            return gut(Punkt.ABLAGE, Text.von("geraetepruefung.ablageOrdner", "ordner", ablageOrdner));
        }
        return new Befund(
                Punkt.ABLAGE,
                Ergebnis.GUT,
                Text.von("geraetepruefung.ablageVolume"),
                "WUEHLMAUS_ABLAGE=" + ABLAGE_BEISPIEL,
                List.of("sudo mkdir -p " + ABLAGE_BEISPIEL, gibRechte(ABLAGE_BEISPIEL), STARTE));
    }

    private Befund bestand() {
        if (bestandOrdner.isEmpty()) {
            return new Befund(
                    Punkt.BESTAND,
                    Ergebnis.FREIWILLIG,
                    Text.von("geraetepruefung.bestandFehlt"),
                    "WUEHLMAUS_BESTAND=" + BESTAND_BEISPIEL,
                    List.of(STARTE));
        }
        return bestand.hinweis()
                .map(problem -> new Befund(
                        Punkt.BESTAND,
                        Ergebnis.FEHLT,
                        problem,
                        "WUEHLMAUS_BESTAND=" + bestandOrdner,
                        switch (problem.schluessel()) {
                            // Nur Leserechte und nur für das Backend, die übrigen Rechte bleiben, wie sie sind.
                            case "bestand.nichtLesbar", "bestand.unterordnerNichtLesbar" ->
                                List.of("sudo setfacl -R -m u:" + KENNUNG + ":rX " + inAnfuehrung(bestandOrdner));
                            case "bestand.leer" -> List.of(STARTE, STARTE_BACKEND_NEU);
                            default -> List.of();
                        }))
                .orElseGet(() -> gut(Punkt.BESTAND, Text.von("geraetepruefung.bestand", "ordner", bestandOrdner)));
    }

    private Befund hauptschluessel() {
        String datei =
                inAnfuehrung((schluesselOrdner.isEmpty() ? "schluessel" : schluesselOrdner.replaceFirst("/+$", ""))
                        + "/hauptschluessel");
        Optional<Text> problem = zugaenge.hinweis();
        if (problem.isEmpty()) {
            return gut(Punkt.HAUPTSCHLUESSEL, Text.von("geraetepruefung.hauptschluessel"));
        }
        List<String> befehle = switch (zugaenge.abhilfe()) {
            case ANLEGEN ->
                List.of(
                        "(set -C; umask 077; echo \"1:$(openssl rand -base64 32)\" > " + datei + ")",
                        "sudo chown " + KENNUNG + " " + datei,
                        STARTE_BACKEND_NEU);
            case RECHTE -> List.of("sudo chown " + KENNUNG + " " + datei, STARTE_BACKEND_NEU);
            case VON_HAND -> List.of();
        };
        return new Befund(Punkt.HAUPTSCHLUESSEL, Ergebnis.FEHLT, problem.get(), null, befehle);
    }

    private static Befund verschluesselung(boolean verschluesselt) {
        return verschluesselt
                ? gut(Punkt.VERSCHLUESSELUNG, Text.von("geraetepruefung.verschluesselt"))
                : new Befund(
                        Punkt.VERSCHLUESSELUNG,
                        Ergebnis.FREIWILLIG,
                        Text.von("geraetepruefung.unverschluesselt"),
                        null,
                        List.of());
    }

    private static Befund gut(Punkt punkt, Text text) {
        return new Befund(punkt, Ergebnis.GUT, text, null, List.of());
    }

    private static String gibRechte(String ordner) {
        return "sudo chown " + KENNUNG + " " + inAnfuehrung(ordner);
    }

    private static String inAnfuehrung(String pfad) {
        return OHNE_ANFUEHRUNG.matcher(pfad).matches() ? pfad : "'" + pfad.replace("'", "'\\''") + "'";
    }
}
