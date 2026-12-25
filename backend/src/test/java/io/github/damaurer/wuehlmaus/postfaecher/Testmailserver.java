package io.github.damaurer.wuehlmaus.postfaecher;

import com.icegreen.greenmail.server.ProtocolHandler;
import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.store.StoredMessage;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import jakarta.mail.Flags;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

/** Ein echter Mailserver im Testprozess. Sein Zertifikat gilt, solange er läuft. */
final class Testmailserver implements AutoCloseable {

    static final String PASSWORT = "geheim-4711";

    private static final String SPEICHER = "changeit";

    private static final Set<String> INHALT =
            Set.of("writeTo", "getContent", "getInputStream", "getRawInputStream", "getDataHandler");

    private final GreenMail server;
    private final List<ProtocolHandler> verbindungen = new CopyOnWriteArrayList<>() {
        @Override
        public boolean add(ProtocolHandler eine) {
            // Der Testserver schickt jede Zeile einzeln. Ohne das wartet er zwischen zweien auf die Gegenseite.
            var socket = (Socket) ReflectionTestUtils.getField(eine, "socket");
            try {
                socket.setTcpNoDelay(true);
            } catch (SocketException e) {
                throw new IllegalStateException(e);
            }
            return super.add(eine);
        }
    };
    private final SSLContext bisher;

    Testmailserver(Path ordner) throws IOException, InterruptedException, GeneralSecurityException {
        Path speicher = ordner.resolve("mailserver.p12");
        Process keytool = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "keytool")
                                .toString(),
                        "-genkeypair",
                        "-alias",
                        "mailserver",
                        "-keyalg",
                        "EC",
                        "-dname",
                        "CN=localhost",
                        "-ext",
                        "san=dns:localhost",
                        "-storetype",
                        "PKCS12",
                        "-keystore",
                        speicher.toString(),
                        "-storepass",
                        SPEICHER)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
        if (keytool.waitFor() != 0) {
            throw new IOException("Ohne Zertifikat kein Mailserver");
        }
        System.setProperty("greenmail.tls.keystore.file", speicher.toString());
        System.setProperty("greenmail.tls.keystore.password", SPEICHER);
        KeyStore schluessel = KeyStore.getInstance("PKCS12");
        try (InputStream datei = Files.newInputStream(speicher)) {
            schluessel.load(datei, SPEICHER.toCharArray());
        }
        KeyStore bekannte = KeyStore.getInstance("PKCS12");
        bekannte.load(null, null);
        bekannte.setCertificateEntry("mailserver", schluessel.getCertificate("mailserver"));
        var vertrauen = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        vertrauen.init(bekannte);
        SSLContext eigener = SSLContext.getInstance("TLS");
        eigener.init(null, vertrauen.getTrustManagers(), null);
        bisher = SSLContext.getDefault();
        SSLContext.setDefault(eigener);
        server = new GreenMail(new ServerSetup[] {
            new ServerSetup(0, "localhost", ServerSetup.PROTOCOL_IMAPS),
            new ServerSetup(0, "localhost", ServerSetup.PROTOCOL_IMAP)
        });
        server.start(); // Erst jetzt gibt es die Dienste.
        ReflectionTestUtils.setField(server.getImaps(), "handlers", verbindungen);
    }

    /** Vertraut dem Zertifikat nicht mehr, bis die Arbeit getan ist. */
    void ohneVertrauen(Runnable arbeit) throws GeneralSecurityException {
        SSLContext eigener = SSLContext.getDefault();
        SSLContext.setDefault(bisher);
        try {
            arbeit.run();
        } finally {
            SSLContext.setDefault(eigener);
        }
    }

    /** Der Testserver bemerkt sonst nicht, dass die Gegenseite weg ist, und lastet einen Prozessorkern aus. */
    void trenneAlle() {
        verbindungen.forEach(ProtocolHandler::close);
    }

    int port() {
        return server.getImaps().getPort();
    }

    int offenerPort() {
        return server.getImap().getPort();
    }

    @Override
    public void close() {
        server.stop();
        SSLContext.setDefault(bisher);
    }

    GreenMailUser konto(String adresse) {
        return server.setUser(adresse, PASSWORT);
    }

    MailFolder ordner(GreenMailUser konto, String name) throws Exception {
        var verwaltung = server.getManagers().getImapHostManager();
        MailFolder ordner = name.equals("INBOX") ? verwaltung.getInbox(konto) : verwaltung.getFolder(konto, name);
        return ordner == null ? verwaltung.createMailbox(konto, name) : ordner;
    }

    void loesche(GreenMailUser konto, String ordner) throws Exception {
        server.getManagers().getImapHostManager().deleteMailbox(konto, ordner);
    }

    static long lege(MailFolder ordner, String nachricht) throws MessagingException {
        return lege(ordner, nachricht, Instant.now(), new Flags());
    }

    static long lege(MailFolder ordner, String nachricht, Instant ankunft, Flags kennzeichen)
            throws MessagingException {
        return ordner.appendMessage(nachricht(nachricht), kennzeichen, Date.from(ankunft));
    }

    /** Kopfzeilen und Größe nennt der Server, den Inhalt nicht. */
    static void legeKaputte(MailFolder ordner, String nachricht, Instant ankunft) throws MessagingException {
        long uid = lege(ordner, nachricht, ankunft, new Flags());
        StoredMessage gespeichert = ordner.getMessages().stream()
                .filter(eine -> eine.getUid() == uid)
                .findFirst()
                .orElseThrow();
        MimeMessage heil = gespeichert.getMimeMessage();
        Object kaputt = Mockito.mock(heil.getClass(), aufruf -> {
            if (INHALT.contains(aufruf.getMethod().getName())) {
                throw new MessagingException("Beschädigt");
            }
            return aufruf.getMethod().invoke(heil, aufruf.getArguments());
        });
        ReflectionTestUtils.setField(gespeichert, "mimeMessage", kaputt);
    }

    static void loesche(MailFolder ordner, long uid) throws Exception {
        ordner.setFlags(new Flags(Flags.Flag.DELETED), true, uid, null, true);
        ordner.expunge();
    }

    static MimeMessage nachricht(String text) throws MessagingException {
        return new MimeMessage(
                Session.getInstance(new Properties()),
                new ByteArrayInputStream(text.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8)));
    }

    /** Alles, was ein Abruf verändern könnte. */
    static String abbild(List<MailFolder> ordner) {
        return ordner.stream()
                .map(einer -> einer.getFullName() + ": "
                        + einer.getMessages().stream()
                                .map(nachricht -> nachricht.getUid()
                                        + Arrays.toString(nachricht.getFlags().getSystemFlags())
                                        + nachricht.isSet(Flags.Flag.SEEN)
                                        + nachricht.isSet(Flags.Flag.DELETED)
                                        + nachricht.isSet(Flags.Flag.RECENT))
                                .collect(Collectors.joining(", ")))
                .collect(Collectors.joining("\n"));
    }
}
