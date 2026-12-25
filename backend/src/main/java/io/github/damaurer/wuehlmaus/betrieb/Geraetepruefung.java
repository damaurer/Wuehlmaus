package io.github.damaurer.wuehlmaus.betrieb;

import static io.github.damaurer.wuehlmaus.einrichtung.Geraetebefehle.KENNUNG;
import static io.github.damaurer.wuehlmaus.einrichtung.Geraetebefehle.STARTE;
import static io.github.damaurer.wuehlmaus.einrichtung.Geraetebefehle.STARTE_BACKEND_NEU;
import static io.github.damaurer.wuehlmaus.einrichtung.Geraetebefehle.gibRechte;
import static io.github.damaurer.wuehlmaus.einrichtung.Geraetebefehle.inAnfuehrung;

import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.betrieb.Zugriffssperre.Abgelehnt;
import io.github.damaurer.wuehlmaus.betrieb.Zugriffssperre.Grund;
import io.github.damaurer.wuehlmaus.betrieb.Zugriffssperre.Stand;
import io.github.damaurer.wuehlmaus.einlesen.Bestandsueberwachung;
import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsschritt;
import io.github.damaurer.wuehlmaus.einrichtung.Geraetebefehle;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.util.List;
import java.util.Optional;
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
        ARCHIV,
        BESTAND,
        HAUPTSCHLUESSEL,
        ZUGRIFF,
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

    private static final String ABLAGE_BEISPIEL = "/mnt/nas/wuehlmaus";
    private static final String ARCHIV_BEISPIEL = "/mnt/nas/archiv";
    private static final String BESTAND_BEISPIEL = "/mnt/nas/dokumente";

    private final Dateiablage dateiablage;
    private final Bestandsueberwachung bestand;
    private final Zugaenge zugaenge;
    private final Zugriffssperre sperre;
    private final String ablageOrdner;
    private final String archivOrdner;
    private final String bestandOrdner;
    private final String schluesselOrdner;

    /** Die Ordner heißen hier so wie auf dem Gerät, nicht wie im Container. Leer, wenn sie nicht eingestellt sind. */
    Geraetepruefung(
            Dateiablage dateiablage,
            Bestandsueberwachung bestand,
            Zugaenge zugaenge,
            Zugriffssperre sperre,
            @Value("${wuehlmaus.auf-dem-geraet.ablage}") String ablageOrdner,
            @Value("${wuehlmaus.auf-dem-geraet.archiv}") String archivOrdner,
            @Value("${wuehlmaus.auf-dem-geraet.bestand}") String bestandOrdner,
            @Value("${wuehlmaus.auf-dem-geraet.schluessel}") String schluesselOrdner) {
        this.dateiablage = dateiablage;
        this.bestand = bestand;
        this.zugaenge = zugaenge;
        this.sperre = sperre;
        this.ablageOrdner = Geraetebefehle.nurOrdner(ablageOrdner);
        this.archivOrdner = Geraetebefehle.nurOrdner(archivOrdner);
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
        return List.of(ablage(), archiv(), bestand(), hauptschluessel(), zugriff(), verschluesselung(verschluesselt));
    }

    private Befund ablage() {
        Optional<Text> problem = dateiablage.hinweis().filter(text -> !betrifftArchiv(text));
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

    private static boolean betrifftArchiv(Text problem) {
        return problem.schluessel().startsWith("ablage.archiv");
    }

    /** Der eigene Ordner für das offene Archiv. */
    private Befund archiv() {
        Optional<Text> problem = dateiablage.hinweis().filter(Geraetepruefung::betrifftArchiv);
        if (problem.isPresent()) {
            List<String> befehle = switch (problem.get().schluessel()) {
                case "ablage.archivKeineRechte" ->
                    archivOrdner.isEmpty() ? List.of() : List.of(gibRechte(archivOrdner));
                case "ablage.archivFehlt", "ablage.archivLeer" -> List.of(STARTE_BACKEND_NEU);
                case "ablage.archivNichtEingestellt" -> List.of(STARTE);
                default -> List.of();
            };
            return new Befund(
                    Punkt.ARCHIV,
                    Ergebnis.FEHLT,
                    problem.get(),
                    archivOrdner.isEmpty() ? null : "WUEHLMAUS_ARCHIV=" + archivOrdner,
                    befehle);
        }
        if (!archivOrdner.isEmpty()) {
            return gut(Punkt.ARCHIV, Text.von("geraetepruefung.archivOrdner", "ordner", archivOrdner));
        }
        return new Befund(
                Punkt.ARCHIV,
                Ergebnis.FREIWILLIG,
                Text.von("geraetepruefung.archivFehlt"),
                "WUEHLMAUS_ARCHIV=" + ARCHIV_BEISPIEL,
                List.of("sudo mkdir -p " + ARCHIV_BEISPIEL, gibRechte(ARCHIV_BEISPIEL), STARTE));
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

    private Befund zugriff() {
        Stand stand = sperre.stand().orElse(null);
        if (stand == null) {
            return freiwillig(Punkt.ZUGRIFF, Text.von("geraetepruefung.zugriffUnbekannt"));
        }
        if (!stand.ungueltig().isEmpty()) {
            Text text = Text.von("geraetepruefung.zugriffUngueltig", "angaben", String.join(", ", stand.ungueltig()));
            return new Befund(Punkt.ZUGRIFF, Ergebnis.FEHLT, text, null, List.of(STARTE));
        }
        if (stand.dockerErlaubt()) {
            return freiwillig(Punkt.ZUGRIFF, Text.von("geraetepruefung.zugriffDocker"));
        }
        Text text = Text.von("geraetepruefung.zugriff");
        Abgelehnt verdeckt = stand.abgelehnt().get(Grund.VERDECKT);
        if (verdeckt != null) {
            text = text.dann(Text.von("geraetepruefung.zugriffVerdeckt", "anzahl", verdeckt.anzahl()));
        }
        Abgelehnt name = stand.abgelehnt().get(Grund.NAME);
        if (name != null) {
            text = text.dann(Text.von("geraetepruefung.zugriffName", "anzahl", name.anzahl()));
        }
        return gut(Punkt.ZUGRIFF, text);
    }

    private static Befund verschluesselung(boolean verschluesselt) {
        return verschluesselt
                ? gut(Punkt.VERSCHLUESSELUNG, Text.von("geraetepruefung.verschluesselt"))
                : freiwillig(Punkt.VERSCHLUESSELUNG, Text.von("geraetepruefung.unverschluesselt"));
    }

    private static Befund freiwillig(Punkt punkt, Text text) {
        return new Befund(punkt, Ergebnis.FREIWILLIG, text, null, List.of());
    }

    private static Befund gut(Punkt punkt, Text text) {
        return new Befund(punkt, Ergebnis.GUT, text, null, List.of());
    }
}
