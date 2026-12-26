package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Verschluesselung;
import jakarta.mail.MessagingException;
import java.io.IOException;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.util.Properties;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Verschlüsselt im {@link Abholer} die Leitung zum Mailserver und prüft dabei sein Zertifikat. */
final class Mailverbindung {

    static final int GEDULD_MILLIS = 60_000;

    private Mailverbindung() {}

    /**
     * Für die Bibliothek. Sie bekommt genau diese Leitung und kann selbst keine aufbauen.
     *
     * @param protokoll {@code imap} oder {@code smtp}, auch bei TLS von Anfang an
     */
    static Properties ueber(
            Socket leitung, String protokoll, String rechner, int port, Verschluesselung verschluesselung)
            throws IOException {
        leitung.setSoTimeout(GEDULD_MILLIS);
        SSLSocketFactory tls = tls();
        Socket verbindung =
                verschluesselung == Verschluesselung.STARTTLS ? leitung : verschluesselt(tls, leitung, rechner, port);
        String mail = "mail." + protokoll + ".";
        var angaben = new Properties();
        angaben.put(mail + "socketFactory", Leitungssocket.fuer(verbindung));
        angaben.put(mail + "socketFactory.fallback", "false");
        angaben.put(mail + "ssl.socketFactory", tls);
        angaben.put(mail + "ssl.checkserveridentity", "true");
        if (verschluesselung == Verschluesselung.STARTTLS) {
            angaben.put(mail + "starttls.enable", "true");
            angaben.put(mail + "starttls.required", "true");
        }
        angaben.put(mail + "timeout", String.valueOf(GEDULD_MILLIS));
        return angaben;
    }

    /** Ob es an der Verschlüsselung lag. */
    static boolean unverschluesselt(MessagingException fehler) {
        for (Throwable grund = fehler; grund != null; grund = grund.getCause()) {
            if (grund instanceof SSLException
                    || String.valueOf(grund.getMessage()).contains("STARTTLS")) {
                return true;
            }
        }
        return false;
    }

    private static SSLSocketFactory tls() throws SSLException {
        try {
            return SSLContext.getDefault().getSocketFactory();
        } catch (GeneralSecurityException e) {
            throw new SSLException(e);
        }
    }

    /** Das Zertifikat passt zum Namen des Rechners. */
    private static Socket verschluesselt(SSLSocketFactory tls, Socket leitung, String rechner, int port)
            throws IOException {
        var sicher = (SSLSocket) tls.createSocket(leitung, rechner, port, true);
        SSLParameters regeln = sicher.getSSLParameters();
        regeln.setEndpointIdentificationAlgorithm("HTTPS");
        sicher.setSSLParameters(regeln);
        try {
            sicher.startHandshake();
        } catch (IOException e) {
            throw e instanceof SSLException tlsFehler ? tlsFehler : new SSLException(e);
        }
        return sicher;
    }
}
