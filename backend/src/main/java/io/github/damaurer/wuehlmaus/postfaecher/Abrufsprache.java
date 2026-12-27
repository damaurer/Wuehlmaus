package io.github.damaurer.wuehlmaus.postfaecher;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Was Backend und {@link Abholer} einander schicken.
 *
 * <p>Für jeden Abruf baut das Backend zwei Verbindungen zum Abholer auf, beide mit derselben Kennung. Über die eine
 * ({@link #LEITUNG}) reicht es nur Bytes vom und zum Mailserver durch, denn der Abholer kommt selbst nirgends hin. Über
 * die andere ({@link #AUFTRAG}) schickt es einen {@link Auftrag} und bekommt der Reihe nach:
 *
 * <ul>
 *   <li>{@link #NACHRICHT} mit einem {@link Kopf}. Das Backend sagt mit einer {@link Antwort}, ob es sie will. Dann
 *       folgt, ob der Mailserver sie herausgibt, und wenn ja {@link Inhalt}, die Originalnachricht und jeder Anhang,
 *       jeweils in Stücken
 *   <li>{@link #NICHT_GEFUNDEN}: Eine {@link Gewuenscht gewünschte} Nachricht liegt in keinem Ordner mehr
 *   <li>{@link #STAND}: Bis hierhin ist ein Ordner gelesen
 *   <li>{@link #ORDNER_FEHLT}: Ein Ordner ließ sich nicht öffnen
 *   <li>{@link #AELTERE}: So weit zurück sind ältere Nachrichten gelesen
 *   <li>zuletzt {@link #FERTIG} oder {@link #FEHLER}
 * </ul>
 *
 * <p>Zum Verschicken heißt die zweite Verbindung {@link #VERSAND} und beginnt mit einem {@link Versandauftrag}, auf den die
 * Nachricht in Stücken folgt. Bevor der Abholer sie dem Mailserver überlässt, fragt er mit {@link #ERLAUBNIS} und wartet
 * auf ein Ja. Danach folgt {@link #FERTIG} oder {@link #FEHLER} mit einem {@link Versandproblem}. Beginnt sie mit {@link
 * #NACHSEHEN} und einem {@link Nachsehauftrag}, sucht er eine verschickte Nachricht im Postfach und antwortet mit einem
 * {@link Fund} oder {@link #FEHLER}.
 */
final class Abrufsprache {

    static final int AUFTRAG = 1;
    static final int LEITUNG = 2;
    static final int VERSAND = 3;
    static final int NACHSEHEN = 4;

    static final int NACHRICHT = 'N';
    static final int NICHT_GEFUNDEN = 'G';
    static final int STAND = 'S';
    static final int ORDNER_FEHLT = 'O';
    static final int AELTERE = 'A';
    static final int FERTIG = 'F';
    static final int FEHLER = 'X';
    static final int ERLAUBNIS = 'E';

    /** So groß darf eine Nachricht samt Anhängen sein. Kein üblicher Anbieter nimmt so große an. */
    static final long NACHRICHT_HOECHSTENS = 150L * 1024 * 1024;

    private static final int ANGABEN_HOECHSTENS = 8 * 1024 * 1024;
    private static final int STUECK = 64 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Steht kleingeschrieben in der Datenbank. */
    enum Verschluesselung {
        /** Von Anfang an, üblich mit Port 993 */
        TLS,
        /** Beginnt offen und wechselt vor der Anmeldung, üblich mit Port 143. Weigert sich der Server, endet der Abruf */
        STARTTLS
    }

    /** Warum ein Abruf nicht geklappt hat. Steht kleingeschrieben in der Datenbank. */
    enum Fehlerart {
        /** Den Rechner gibt es nicht */
        UNBEKANNT,
        NICHT_ERREICHBAR,
        /** Er spricht nicht verschlüsselt, oder sein Zertifikat gilt nicht */
        VERSCHLUESSELUNG,
        KEIN_POSTFACH,
        ANMELDUNG,
        ABGEBROCHEN,
        /** Der Abholer läuft nicht */
        OHNE_ABHOLER,
        /** Die Wühlmaus konnte nicht speichern, was ankam */
        NICHT_GESPEICHERT,
        /** Der Hauptschlüssel fehlt, mit dem die Anmeldung verschlüsselt ist */
        OHNE_SCHLUESSEL
    }

    /** Was mit einer Nachricht geschehen soll. */
    enum Antwort {
        /** Das Backend braucht den Inhalt */
        HOLEN,
        /** Übersprungen, ohne den Inhalt zu kennen */
        UEBERSPRINGEN,
        /** Die gab es schon */
        BEKANNT
    }

    /**
     * @param ab was der Server davor bekommen hat, ist nicht neu
     * @param ordner wie weit sie schon gelesen sind
     * @param gewuenschte kommen zuerst, auch wenn ihr Ordner schon weiter gelesen ist
     * @param aeltereBis nach allem anderen kommt ein Schub älterer Nachrichten, von hier an zurück. Fehlt, wenn keine
     *     gebraucht werden
     * @param nurPruefen nur anmelden und nichts lesen
     */
    record Auftrag(
            String rechner,
            int port,
            Verschluesselung verschluesselung,
            String benutzer,
            String passwort,
            Instant ab,
            List<Ordnerstand> ordner,
            List<Gewuenscht> gewuenschte,
            @Nullable Instant aeltereBis,
            boolean nurPruefen) {

        /** Ohne die Anmeldung. */
        @Override
        public String toString() {
            return "Auftrag";
        }
    }

    /**
     * @param gueltigkeit ändert sie sich, zählt der Server neu, und {@code letzteUid} sagt nichts mehr
     * @param letzteUid bis hierhin ist alles gelesen
     */
    record Ordnerstand(String name, long gueltigkeit, long letzteUid) {}

    record Ordnername(String name) {}

    /**
     * @param bis alles, was danach ankam, ist gelesen. Was genau dann ankam, vielleicht nicht
     * @param gesehen so viele kamen seit der letzten Meldung dazu
     * @param gesamt so viele Nachrichten liegen in allen Ordnern
     * @param fertig es gibt keine älteren mehr
     */
    record Aelterestand(Instant bis, long gesehen, long gesamt, boolean fertig) {}

    /**
     * Eine übersprungene Nachricht, die doch eingelesen werden soll.
     *
     * @param fundort wo sie zuletzt lag, mit ihrer eigenen UID
     * @param nachrichtId findet sie wieder, wenn sie dort nicht mehr liegt
     */
    record Gewuenscht(
            String schluessel,
            Ordnerstand fundort,
            @Nullable String nachrichtId) {}

    /**
     * @param schluessel für dieselbe Nachricht immer gleich, auch in einem anderen Ordner
     * @param nachrichtId die Message-ID. Eindeutig ist sie nicht immer
     * @param adresse die des Absenders, klein geschrieben
     * @param stand gilt, sobald diese Nachricht verarbeitet ist. Bei gewünschten und älteren ist es nur der Fundort
     * @param groesse in Byte, wie sie der Server nennt
     * @param aelter gehört zu einem Schub älterer Nachrichten
     */
    record Kopf(
            String schluessel,
            @Nullable String nachrichtId,
            Ordnerstand stand,
            @Nullable String absender,
            @Nullable String adresse,
            @Nullable String betreff,
            @Nullable Instant gesendetAm,
            long groesse,
            boolean aelter) {}

    /**
     * @param text was man beim Öffnen liest, ohne Gestaltung und höchstens der Anfang
     * @param anhaenge die sich lesen lassen, ohne Bilder, die zur Gestaltung gehören
     * @param ausgelassen so viele weitere, deren Format die Wühlmaus nicht liest
     * @param newsletter trägt Kennzeichen, die Newsletter und Verteiler setzen. Rechnungen tragen sie manchmal auch
     */
    record Inhalt(
            String text, List<Anhang> anhaenge, int ausgelassen, boolean newsletter, Antwortangaben antwortangaben) {}

    /**
     * Was eine Antwort auf die Nachricht braucht.
     *
     * @param nachrichtId die Message-ID samt spitzer Klammern. Fehlt, wenn dort keine richtige steht
     * @param verweise die Nachrichten davor im Verlauf, die älteste zuerst
     * @param adresse wohin der Absender die Antwort haben möchte, wenn er das eigens sagt
     */
    record Antwortangaben(
            @Nullable String nachrichtId,
            List<String> verweise,
            @Nullable String adresse) {

        static final Antwortangaben KEINE = new Antwortangaben(null, List.of(), null);
    }

    record Anhang(String name) {}

    record Fehler(Fehlerart art) {}

    /** @param nurPruefen nur anmelden und nichts verschicken. Dann folgt keine Nachricht */
    record Versandauftrag(
            String rechner,
            int port,
            Verschluesselung verschluesselung,
            String benutzer,
            String passwort,
            String absender,
            String empfaenger,
            boolean nurPruefen) {

        /** Ohne die Anmeldung. */
        @Override
        public String toString() {
            return "Versandauftrag";
        }
    }

    record Versandproblem(Versandfehler art) {}

    /**
     * @param nachrichtId die Message-ID
     * @param ablegen fehlt sie, kommt sie unter „Gesendet“. Dann folgt die Nachricht in Stücken
     */
    record Nachsehauftrag(
            String rechner,
            int port,
            Verschluesselung verschluesselung,
            String benutzer,
            String passwort,
            String nachrichtId,
            boolean ablegen) {

        /** Ohne die Anmeldung. */
        @Override
        public String toString() {
            return "Nachsehauftrag";
        }
    }

    /** Ob die Nachricht im Postfach liegt, vielleicht erst seit eben. */
    record Fund(boolean da) {}

    private Abrufsprache() {}

    static void schreibe(DataOutputStream aus, Object angaben) throws IOException {
        byte[] json = JSON.writeValueAsBytes(angaben);
        aus.writeInt(json.length);
        aus.write(json);
    }

    static <T> T lies(DataInputStream ein, Class<T> art) throws IOException {
        int laenge = ein.readInt();
        if (laenge < 0 || laenge > ANGABEN_HOECHSTENS) {
            throw new IOException("Unerwartet lange Angaben");
        }
        byte[] json = new byte[laenge];
        ein.readFully(json);
        try {
            return JSON.readValue(json, art);
        } catch (JacksonException e) {
            throw new IOException("Unverständliche Angaben", e);
        }
    }

    /** In Stücken, denn wie lang ein Anhang ist, zeigt sich erst am Ende. */
    static void schreibeStuecke(DataOutputStream aus, InputStream inhalt) throws IOException {
        byte[] stueck = new byte[STUECK];
        for (int n = inhalt.readNBytes(stueck, 0, STUECK); n > 0; n = inhalt.readNBytes(stueck, 0, STUECK)) {
            aus.writeInt(n);
            aus.write(stueck, 0, n);
        }
        aus.writeInt(0);
    }

    /** Endet mit dem letzten Stück und muss bis dahin gelesen werden, bevor etwas anderes folgt. */
    static InputStream liesStuecke(DataInputStream ein) {
        return new InputStream() {

            private int rest;
            private long gesamt;
            private boolean zuEnde;

            @Override
            public int read() throws IOException {
                byte[] eines = new byte[1];
                return read(eines, 0, 1) == -1 ? -1 : eines[0] & 0xff;
            }

            @Override
            public int read(byte[] ziel, int ab, int laenge) throws IOException {
                if (laenge == 0) {
                    return 0;
                }
                if (rest == 0 && !zuEnde) {
                    rest = ein.readInt();
                    gesamt += rest;
                    zuEnde = rest == 0;
                    if (rest < 0 || rest > STUECK || gesamt > NACHRICHT_HOECHSTENS) {
                        throw new IOException("Unerwartet viele Daten");
                    }
                }
                if (zuEnde) {
                    return -1;
                }
                int gelesen = ein.read(ziel, ab, Math.min(laenge, rest));
                if (gelesen == -1) {
                    throw new IOException("Mitten in den Daten zu Ende");
                }
                rest -= gelesen;
                return gelesen;
            }
        };
    }
}
