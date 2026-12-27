package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Versandauftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Versandproblem;
import jakarta.mail.Address;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import javax.net.ssl.SSLException;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.eclipse.angus.mail.smtp.SMTPTransport;
import org.jspecify.annotations.Nullable;

/**
 * Übergibt im {@link Abholer} eine fertige Nachricht einem Mailserver, höchstens einmal.
 *
 * <p>Bei SMTP nimmt der Server sie erst an, wenn nach ihr ein einzelner Punkt kommt. Bis dahin ist sicher nichts
 * hinausgegangen, danach lässt es sich ohne seine Antwort nicht mehr wissen. Vor diesem Punkt fragt der Abholer deshalb das
 * Backend, das sich den Augenblick merkt, bevor es Ja sagt.
 */
final class Postversand {

    /** So lange darf ein Server eine Nachricht prüfen, bevor er antwortet (RFC 5321, 4.5.3.2.6). */
    private static final int ANNAHME_MILLIS = 10 * 60 * 1000;

    private final Versandauftrag auftrag;
    private final Socket leitung;
    private final DataInputStream ein;
    private final DataOutputStream aus;

    Postversand(Versandauftrag auftrag, Socket leitung, DataInputStream ein, DataOutputStream aus) {
        this.auftrag = auftrag;
        this.leitung = leitung;
        this.ein = ein;
        this.aus = aus;
    }

    /** Meldet auch, warum es nicht ging. Wirft nur, wenn das Backend nicht mehr zuhört. */
    void verschicke() throws IOException {
        Path nachricht = Files.createTempFile("versand", ".eml");
        try {
            if (!auftrag.nurPruefen()) {
                try (InputStream inhalt = Abrufsprache.liesStuecke(ein)) {
                    Files.copy(inhalt, nachricht, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Versandfehler fehler = uebergib(nachricht);
            if (fehler == null) {
                aus.writeByte(Abrufsprache.FERTIG);
            } else {
                aus.writeByte(Abrufsprache.FEHLER);
                Abrufsprache.schreibe(aus, new Versandproblem(fehler));
            }
        } finally {
            Files.deleteIfExists(nachricht);
        }
    }

    private @Nullable Versandfehler uebergib(Path nachricht) throws IOException {
        boolean angemeldet = false;
        Properties angaben;
        try {
            angaben = Mailverbindung.ueber(
                    leitung, "smtp", auftrag.rechner(), auftrag.port(), auftrag.verschluesselung());
        } catch (SSLException e) {
            return Versandfehler.VERSCHLUESSELUNG;
        }
        angaben.put("mail.smtp.auth", "true");
        // Sonst nennt sich die Bibliothek mit dem Namen des Containers.
        angaben.put("mail.smtp.localhost", "[127.0.0.1]");
        Session sitzung = Session.getInstance(angaben);
        var mailserver = new Uebergabe(sitzung);
        try {
            mailserver.connect(auftrag.rechner(), auftrag.port(), auftrag.benutzer(), auftrag.passwort());
            angemeldet = true;
            if (!auftrag.nurPruefen()) {
                try (InputStream inhalt = new BufferedInputStream(Files.newInputStream(nachricht))) {
                    mailserver.sendMessage(
                            new MimeMessage(sitzung, inhalt),
                            new Address[] {new InternetAddress(auftrag.empfaenger(), true)});
                }
            }
            return null;
        } catch (AuthenticationFailedException e) {
            return Versandfehler.ANMELDUNG;
        } catch (MessagingException e) {
            return grund(e, angemeldet);
        } finally {
            try {
                mailserver.close();
            } catch (MessagingException e) {
                // Das Ergebnis steht schon fest.
            }
        }
    }

    /** Ohne eine eindeutige Absage des Servers heißt es {@link Versandfehler#ABGEBROCHEN}. */
    private static Versandfehler grund(MessagingException fehler, boolean angemeldet) {
        if (!angemeldet) {
            return Mailverbindung.unverschluesselt(fehler)
                    ? Versandfehler.VERSCHLUESSELUNG
                    : Versandfehler.KEIN_MAILSERVER;
        }
        for (Exception grund = fehler;
                grund != null;
                grund = grund instanceof MessagingException einer ? einer.getNextException() : null) {
            int antwort = switch (grund) {
                case SMTPAddressFailedException adresse -> adresse.getReturnCode();
                case SMTPSenderFailedException absender -> absender.getReturnCode();
                case SMTPSendFailedException nachricht -> nachricht.getReturnCode();
                default -> 0;
            };
            if (antwort == 552) {
                return Versandfehler.ZU_GROSS;
            }
            if (antwort >= 400) {
                return switch (grund) {
                    case SMTPAddressFailedException _ -> Versandfehler.EMPFAENGER;
                    case SMTPSenderFailedException _ -> Versandfehler.ABSENDER;
                    case SMTPSendFailedException nachricht
                    when nachricht.getCommand().startsWith("MAIL") -> Versandfehler.ABSENDER;
                    default -> Versandfehler.ABGELEHNT;
                };
            }
        }
        return Versandfehler.ABGEBROCHEN;
    }

    /** Hält vor dem letzten Punkt an. */
    private final class Uebergabe extends SMTPTransport {

        Uebergabe(Session sitzung) {
            super(sitzung, null);
        }

        @Override
        protected void finishData() throws IOException, MessagingException {
            aus.writeByte(Abrufsprache.ERLAUBNIS);
            aus.flush();
            if (!ein.readBoolean()) {
                // Bei einer IOException schließt die Bibliothek die Verbindung sofort, der Punkt kommt nie an.
                throw new IOException("Das Backend erlaubt es nicht");
            }
            leitung.setSoTimeout(ANNAHME_MILLIS);
            super.finishData();
        }
    }
}
