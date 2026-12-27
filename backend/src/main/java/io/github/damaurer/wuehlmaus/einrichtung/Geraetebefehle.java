package io.github.damaurer.wuehlmaus.einrichtung;

import java.util.regex.Pattern;

/** Befehle für den Ordner {@code deploy} auf dem Gerät, zum Anzeigen. Ausführen kann die Wühlmaus sie nicht selbst. */
public final class Geraetebefehle {

    public static final String STARTE = "docker compose up --detach --wait";
    public static final String STARTE_BACKEND_NEU = "docker compose restart backend";

    /** Mit dieser Kennung läuft das Backend, siehe Dockerfile. */
    public static final String KENNUNG = "10001";

    private static final Pattern VOLUME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]*");
    private static final Pattern OHNE_ANFUEHRUNG = Pattern.compile("[A-Za-z0-9_./:-]+");

    private Geraetebefehle() {}

    public static String gibRechte(String ordner) {
        return "sudo chown " + KENNUNG + " " + inAnfuehrung(ordner);
    }

    public static String inAnfuehrung(String pfad) {
        return OHNE_ANFUEHRUNG.matcher(pfad).matches() ? pfad : "'" + pfad.replace("'", "'\\''") + "'";
    }

    /** Leer, wenn die Angabe aus der {@code .env} ein Volume von Docker nennt und keinen Ordner. */
    public static String nurOrdner(String angabe) {
        return VOLUME.matcher(angabe).matches() ? "" : angabe;
    }
}
