package io.github.damaurer.wuehlmaus.zugaenge;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;

/**
 * Verbindungen nach außen. Sie gehen alle über {@link #proxy()}, und der lässt nur Ziele durch, die
 * eine {@link Zielquelle} nennt.
 *
 * <p>Im Betrieb läuft der Proxy in einem eigenen Container, und das Backend hat keinen anderen Weg.
 * Ohne die Angabe {@code wuehlmaus.ausgang.proxy} startet er im Backend mit, zum Entwickeln und für
 * die Tests.
 */
@Component
public class Ausgang implements SmartInitializingSingleton, DisposableBean {

    private static final Logger LOG = LoggerFactory.getLogger(Ausgang.class);
    private static final int GEDULD_MILLIS = 10_000;

    private final List<Zielquelle> quellen;
    private final String rechner;
    private final int port;
    private final Zieldatei datei;
    private final @Nullable Ausgangsproxy eigener;

    private volatile List<Ziel> ziele = List.of();
    private volatile boolean gestoert;

    /** @param adresse Rechner und Port des Proxys, leer für einen eigenen */
    Ausgang(
            List<Zielquelle> quellen,
            @Value("${wuehlmaus.ausgang.proxy}") String adresse,
            @Value("${wuehlmaus.ausgang.ziele}") Path datei)
            throws IOException {
        this.quellen = quellen;
        if (adresse.isEmpty()) {
            Path eigene = Files.createTempDirectory("wuehlmaus-ausgang").resolve("ziele");
            this.datei = new Zieldatei(eigene);
            eigener = new Ausgangsproxy(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), eigene);
            rechner = InetAddress.getLoopbackAddress().getHostAddress();
            port = eigener.port();
            Thread.ofVirtual().name("ausgang").start(eigener::laufe);
        } else {
            String[] teile = adresse.split(":");
            this.datei = new Zieldatei(datei);
            eigener = null;
            rechner = teile[0];
            port = Integer.parseInt(teile[1]);
        }
    }

    /** Gibt die gespeicherten Ziele frei, bevor das erste Modul eine Verbindung braucht. */
    @Override
    public void afterSingletonsInstantiated() {
        aktualisiere();
    }

    @Override
    public void destroy() throws IOException {
        if (eigener != null) {
            eigener.close();
        }
    }

    /**
     * Für jede Verbindung nach außen. Ein nicht eingestelltes Ziel scheitert mit einer {@code
     * SocketException}, siehe {@link #abgelehnt}.
     */
    public Proxy proxy() {
        // Ohne aufgelösten Namen: Nach einem Neustart hat der Container womöglich eine andere Adresse.
        return new Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(rechner, port));
    }

    /** Der Fehler heißt, dass der Proxy das Ziel nicht zulässt. */
    public static boolean abgelehnt(Throwable fehler) {
        // Java unterscheidet die Antworten eines SOCKS-Proxys nur im Text.
        return fehler.getMessage() != null && fehler.getMessage().contains("not allowed by ruleset");
    }

    /** Der Fehler heißt, dass der Proxy den Namen in der Adresse nicht auflösen kann. */
    public static boolean unbekannt(Throwable fehler) {
        return fehler.getMessage() != null && fehler.getMessage().contains("SOCKS: Host unreachable");
    }

    /** Der Fehler heißt, dass es den Rechner gibt, aber dort nichts lauscht. */
    public static boolean abgewiesen(Throwable fehler) {
        return fehler.getMessage() != null && fehler.getMessage().contains("Connection refused");
    }

    /** Übernimmt die eingestellten Ziele. Nach jeder Änderung aufrufen, wenn die Transaktion zu Ende ist. */
    public synchronized void aktualisiere() {
        List<Ziel> neu = Zugriff.alsDienst(() ->
                quellen.stream().flatMap(quelle -> quelle.ziele().stream()).toList());
        ziele = neu;
        try {
            datei.schreibe(neu);
            gestoert = false;
        } catch (IOException e) {
            gestoert = true;
            LOG.error("Die erlaubten Ziele ließen sich nicht an den Ausgang weitergeben", e);
        }
    }

    public Optional<Text> hinweis() {
        return gestoert ? Optional.of(Text.von("ziel.nichtWeitergegeben")) : Optional.empty();
    }

    /** Alle Ziele, die mit Bestätigung des Verwalters außerhalb des Heimnetzes liegen dürfen. */
    @PreAuthorize("hasRole('VERWALTER')")
    public List<Ziel> ausserhalb() {
        return ziele.stream().filter(Ziel::ausserhalbErlaubt).toList();
    }

    /**
     * Wo ein Rechner steht. Zählt zum Heimnetz nur, wenn alle seine Adressen dort liegen.
     *
     * <p>Namen kennt das Backend im Betrieb nicht selbst, deshalb fragt es den Proxy.
     */
    public Lage lage(String rechner) {
        Optional<InetAddress> ip = Heimnetz.alsIp(rechner);
        if (ip.isPresent()) {
            return lage(ip.get());
        }
        byte[] name = rechner.getBytes(StandardCharsets.US_ASCII);
        if (name.length == 0 || name.length > 255) {
            return Lage.UNBEKANNT;
        }
        try (Socket proxy = new Socket(Proxy.NO_PROXY)) {
            proxy.setSoTimeout(GEDULD_MILLIS);
            proxy.connect(new InetSocketAddress(this.rechner, port), GEDULD_MILLIS);
            proxy.getOutputStream()
                    .write(ByteBuffer.allocate(10 + name.length)
                            .put(new byte[] {Ausgangsproxy.VERSION, 1, 0})
                            .put(new byte[] {Ausgangsproxy.VERSION, (byte) Ausgangsproxy.LOESE_AUF, 0})
                            .put((byte) Ausgangsproxy.NAME)
                            .put((byte) name.length)
                            .put(name)
                            .putShort((short) 0)
                            .array());
            var ein = new DataInputStream(proxy.getInputStream());
            ein.readUnsignedShort(); // Version und Anmeldung
            ein.readUnsignedByte(); // Version
            int ergebnis = ein.readUnsignedByte();
            ein.readUnsignedByte(); // frei
            InetAddress adresse = Ausgangsproxy.liesIp(ein, ein.readUnsignedByte());
            return ergebnis == Ausgangsproxy.GELUNGEN ? lage(adresse) : Lage.UNBEKANNT;
        } catch (IOException e) {
            return Lage.UNBEKANNT;
        }
    }

    private static Lage lage(InetAddress adresse) {
        return Heimnetz.privat(adresse) ? Lage.HEIMNETZ : Lage.AUSSERHALB;
    }
}
