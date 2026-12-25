package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Aelterestand;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Anhang;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Antwort;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Auftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Fehler;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Fehlerart;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Gewuenscht;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Inhalt;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Kopf;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Ordnername;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Ordnerstand;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

/**
 * Lässt den {@link Abholer} arbeiten. Zum Mailserver kommt nur das Backend, über den {@link Ausgang}. Es reicht die
 * verschlüsselten Bytes durch, ohne sie zu verstehen.
 *
 * <p>Ohne die Angabe {@code wuehlmaus.abholer.adresse} läuft er im Backend mit, zum Entwickeln und für die Tests.
 */
@Component
class Abholung implements DisposableBean {

    private static final int GEDULD_MILLIS = 10_000;

    /** Der Abholer wartet selbst höchstens eine Minute auf den Mailserver. */
    private static final int STILLE_MILLIS = 5 * 60 * 1000;

    /** Bekommt der Reihe nach, was der Abholer findet. Wirft er etwas, endet der Abruf damit. */
    interface Empfaenger {

        /** Ob die ganze Nachricht gebraucht wird. */
        Antwort will(Kopf kopf) throws InterruptedException;

        void nimm(Kopf kopf, Nachricht nachricht) throws IOException, InterruptedException;

        /** Der Mailserver nennt die Nachricht, gibt ihren Inhalt aber nicht heraus. */
        void unlesbar(Kopf kopf);

        /** Eine gewünschte Nachricht liegt in keinem Ordner mehr. */
        void nichtGefunden(Gewuenscht gewuenscht);

        /** Der Ordner ist bis hierhin gelesen. */
        void stand(Ordnerstand stand);

        /** Den Ordner gibt es, oder es gab ihn gerade noch, aber er ließ sich nicht öffnen. */
        void ordnerFehlt(String name);

        void aeltere(Aelterestand stand);
    }

    /** Eine Datei, die nur während {@link Empfaenger#nimm} da ist. */
    record Teil(String name, Path datei, Pruefsumme inhalt, long groesse) {}

    record Nachricht(String text, int ausgelassen, boolean newsletter, Teil original, List<Teil> anhaenge) {}

    static final class Gescheitert extends Exception {

        private final Fehlerart art;

        Gescheitert(Fehlerart art, @Nullable Throwable grund) {
            super(art.name(), grund);
            this.art = art;
        }

        Fehlerart art() {
            return art;
        }
    }

    private final Ausgang ausgang;
    private final String rechner;
    private final int port;
    private final @Nullable Abholer eigener;

    /** @param adresse Rechner und Port des Abholers, leer für einen eigenen */
    Abholung(Ausgang ausgang, @Value("${wuehlmaus.abholer.adresse}") String adresse) throws IOException {
        this.ausgang = ausgang;
        if (adresse.isEmpty()) {
            eigener = new Abholer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            rechner = InetAddress.getLoopbackAddress().getHostAddress();
            port = eigener.port();
            Thread.ofVirtual().name("abholer").start(eigener::laufe);
        } else {
            String[] teile = adresse.split(":");
            eigener = null;
            rechner = teile[0];
            port = Integer.parseInt(teile[1]);
        }
    }

    @Override
    public void destroy() throws IOException {
        if (eigener != null) {
            eigener.close();
        }
    }

    void rufeAb(Auftrag auftrag, Empfaenger empfaenger) throws Gescheitert, InterruptedException {
        String kennung = UUID.randomUUID().toString();
        try (Socket mail = verbindeMail(auftrag);
                Socket leitung = verbindeAbholer(Abrufsprache.LEITUNG, kennung);
                Socket gespraech = verbindeAbholer(Abrufsprache.AUFTRAG, kennung)) {
            gibWeiter(mail, leitung);
            gibWeiter(leitung, mail);
            var ein = new DataInputStream(new BufferedInputStream(gespraech.getInputStream()));
            var aus = new DataOutputStream(new BufferedOutputStream(gespraech.getOutputStream()));
            gespraech.setSoTimeout(STILLE_MILLIS);
            Abrufsprache.schreibe(aus, auftrag);
            aus.flush();
            hoereZu(ein, aus, empfaenger);
        } catch (IOException e) {
            throw new Gescheitert(Fehlerart.ABGEBROCHEN, e);
        }
    }

    private Socket verbindeMail(Auftrag auftrag) throws Gescheitert {
        var mail = new Socket(ausgang.proxy());
        try {
            // Den Namen löst der Ausgang auf.
            mail.setTcpNoDelay(true);
            mail.connect(InetSocketAddress.createUnresolved(auftrag.rechner(), auftrag.port()), GEDULD_MILLIS);
            return mail;
        } catch (IOException e) {
            schliesse(mail);
            throw new Gescheitert(Ausgang.unbekannt(e) ? Fehlerart.UNBEKANNT : Fehlerart.NICHT_ERREICHBAR, e);
        }
    }

    private Socket verbindeAbholer(int art, String kennung) throws Gescheitert {
        var abholer = new Socket(Proxy.NO_PROXY);
        try {
            abholer.setTcpNoDelay(true);
            abholer.connect(new InetSocketAddress(rechner, port), GEDULD_MILLIS);
            var aus = new DataOutputStream(abholer.getOutputStream());
            aus.writeByte(art);
            aus.writeUTF(kennung);
            aus.flush();
            return abholer;
        } catch (IOException e) {
            schliesse(abholer);
            throw new Gescheitert(Fehlerart.OHNE_ABHOLER, e);
        }
    }

    private static void hoereZu(DataInputStream ein, DataOutputStream aus, Empfaenger empfaenger)
            throws IOException, Gescheitert, InterruptedException {
        while (true) {
            int was = ein.readUnsignedByte();
            switch (was) {
                case Abrufsprache.NACHRICHT -> {
                    Kopf kopf = Abrufsprache.lies(ein, Kopf.class);
                    Antwort antwort = gespeichert(() -> empfaenger.will(kopf));
                    aus.writeByte(antwort.ordinal());
                    aus.flush();
                    if (antwort != Antwort.HOLEN) {
                        continue;
                    }
                    if (ein.readBoolean()) {
                        nimm(kopf, ein, empfaenger);
                    } else {
                        gespeichert(() -> {
                            empfaenger.unlesbar(kopf);
                            return null;
                        });
                    }
                }
                case Abrufsprache.NICHT_GEFUNDEN -> {
                    Gewuenscht gewuenscht = Abrufsprache.lies(ein, Gewuenscht.class);
                    gespeichert(() -> {
                        empfaenger.nichtGefunden(gewuenscht);
                        return null;
                    });
                }
                case Abrufsprache.STAND -> {
                    Ordnerstand stand = Abrufsprache.lies(ein, Ordnerstand.class);
                    gespeichert(() -> {
                        empfaenger.stand(stand);
                        return null;
                    });
                }
                case Abrufsprache.ORDNER_FEHLT -> {
                    Ordnername ordner = Abrufsprache.lies(ein, Ordnername.class);
                    gespeichert(() -> {
                        empfaenger.ordnerFehlt(ordner.name());
                        return null;
                    });
                }
                case Abrufsprache.AELTERE -> {
                    Aelterestand stand = Abrufsprache.lies(ein, Aelterestand.class);
                    gespeichert(() -> {
                        empfaenger.aeltere(stand);
                        return null;
                    });
                }
                case Abrufsprache.FERTIG -> {
                    return;
                }
                case Abrufsprache.FEHLER ->
                    throw new Gescheitert(Abrufsprache.lies(ein, Fehler.class).art(), null);
                default -> throw new IOException("Unverständliche Antwort");
            }
        }
    }

    private static void nimm(Kopf kopf, DataInputStream ein, Empfaenger empfaenger)
            throws IOException, Gescheitert, InterruptedException {
        Inhalt inhalt = Abrufsprache.lies(ein, Inhalt.class);
        Path ordner = Files.createTempDirectory("wuehlmaus-email");
        try {
            Teil original = spule(ein, ordner.resolve("original"), "");
            // Aus einer Nachricht lässt sich nie mehr herausholen, als darin steckt.
            long rest = original.groesse();
            List<Teil> anhaenge = new ArrayList<>();
            for (Anhang anhang : inhalt.anhaenge()) {
                Teil teil = spule(ein, ordner.resolve(String.valueOf(anhaenge.size())), anhang.name());
                rest -= teil.groesse();
                if (rest < 0) {
                    throw new IOException("Unerwartet viele Daten");
                }
                anhaenge.add(teil);
            }
            gespeichert(() -> {
                empfaenger.nimm(
                        kopf,
                        new Nachricht(inhalt.text(), inhalt.ausgelassen(), inhalt.newsletter(), original, anhaenge));
                return null;
            });
        } finally {
            FileSystemUtils.deleteRecursively(ordner);
        }
    }

    private static Teil spule(DataInputStream ein, Path datei, String name) throws IOException {
        try (InputStream daten = Abrufsprache.liesStuecke(ein);
                OutputStream ziel = Files.newOutputStream(datei)) {
            Pruefsumme inhalt = Pruefsumme.uebertrage(daten, ziel);
            return new Teil(name, datei, inhalt, Files.size(datei));
        }
    }

    private interface Arbeit<T> {
        T erledige() throws IOException, InterruptedException;
    }

    /** Was hier schiefgeht, liegt nicht am Postfach. */
    private static <T> T gespeichert(Arbeit<T> arbeit) throws Gescheitert, InterruptedException {
        try {
            return arbeit.erledige();
        } catch (IOException | RuntimeException e) {
            throw new Gescheitert(Fehlerart.NICHT_GESPEICHERT, e);
        }
    }

    private static void gibWeiter(Socket von, Socket nach) {
        Thread.ofVirtual().name("postfach-leitung").start(() -> {
            try {
                von.getInputStream().transferTo(nach.getOutputStream());
                nach.shutdownOutput();
            } catch (IOException e) {
                // Eine Seite ist weg, dann nützt auch die andere nichts mehr.
                schliesse(von);
                schliesse(nach);
            }
        });
    }

    private static void schliesse(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // Mehr lässt sich nicht tun.
        }
    }
}
