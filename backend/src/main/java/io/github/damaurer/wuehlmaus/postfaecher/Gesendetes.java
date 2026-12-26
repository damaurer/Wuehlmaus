package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Fund;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Nachsehauftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Versandproblem;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.search.MessageIDTerm;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;

/**
 * Sucht im {@link Abholer} eine verschickte Nachricht im Postfach und legt ihre Kopie unter „Gesendet“, falls sie dort
 * fehlt. Das ist das Einzige, was die Wühlmaus in ein Postfach schreibt. Weil sie immer erst sucht, entsteht auch nach
 * einem abgebrochenen Versuch keine zweite.
 */
final class Gesendetes {

    /** Manche Server nennen den Zweck eines Ordners nicht. Dann bleibt nur der Name. */
    private static final Pattern GESENDET = Pattern.compile(
            "sent( items| messages| mail|-mail)?|gesendet(e (objekte|elemente|nachrichten))?|envoyés|enviados|inviati"
                    + "|éléments envoyés",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final Nachsehauftrag auftrag;
    private final Socket leitung;
    private final DataInputStream ein;
    private final DataOutputStream aus;

    Gesendetes(Nachsehauftrag auftrag, Socket leitung, DataInputStream ein, DataOutputStream aus) {
        this.auftrag = auftrag;
        this.leitung = leitung;
        this.ein = ein;
        this.aus = aus;
    }

    /** Meldet auch, warum es nicht ging. Wirft nur, wenn das Backend nicht mehr zuhört. */
    void siehNach() throws IOException {
        Path nachricht = Files.createTempFile("versand", ".eml");
        try {
            if (auftrag.ablegen()) {
                try (InputStream inhalt = Abrufsprache.liesStuecke(ein)) {
                    Files.copy(inhalt, nachricht, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            boolean da = suche(nachricht);
            aus.writeByte(Abrufsprache.FERTIG);
            Abrufsprache.schreibe(aus, new Fund(da));
        } catch (SSLException e) {
            melde(Versandfehler.VERSCHLUESSELUNG);
        } catch (AuthenticationFailedException e) {
            melde(Versandfehler.ANMELDUNG);
        } catch (MessagingException e) {
            melde(Versandfehler.ABGEBROCHEN);
        } finally {
            Files.deleteIfExists(nachricht);
        }
    }

    private void melde(Versandfehler fehler) throws IOException {
        aus.writeByte(Abrufsprache.FEHLER);
        Abrufsprache.schreibe(aus, new Versandproblem(fehler));
    }

    private boolean suche(Path nachricht) throws MessagingException, IOException {
        Session sitzung = Session.getInstance(
                Mailverbindung.ueber(leitung, "imap", auftrag.rechner(), auftrag.port(), auftrag.verschluesselung()));
        try (var postfach = (IMAPStore) sitzung.getStore("imap")) {
            postfach.connect(auftrag.rechner(), auftrag.port(), auftrag.benutzer(), auftrag.passwort());
            List<IMAPFolder> gesendet = gesendete(postfach);
            List<IMAPFolder> alle = new ArrayList<>(gesendet);
            // Wer sich selbst schreibt, findet sie auch dort.
            alle.add((IMAPFolder) postfach.getFolder("INBOX"));
            for (IMAPFolder ordner : alle) {
                if (liegtIn(ordner)) {
                    return true;
                }
            }
            if (!auftrag.ablegen() || gesendet.isEmpty()) {
                return false;
            }
            try (InputStream inhalt = new BufferedInputStream(Files.newInputStream(nachricht))) {
                var kopie = new MimeMessage(sitzung, inhalt);
                kopie.setFlag(Flags.Flag.SEEN, true);
                gesendet.getFirst().appendMessages(new Message[] {kopie});
            }
            return true;
        }
    }

    private boolean liegtIn(IMAPFolder ordner) throws MessagingException {
        ordner.open(Folder.READ_ONLY);
        try {
            return ordner.search(new MessageIDTerm(auftrag.nachrichtId())).length > 0;
        } finally {
            ordner.close(false);
        }
    }

    /** Zuerst die, von denen der Server es selbst sagt. */
    private static List<IMAPFolder> gesendete(IMAPStore postfach) throws MessagingException {
        List<IMAPFolder> mitZweck = new ArrayList<>();
        List<IMAPFolder> demNamenNach = new ArrayList<>();
        for (Folder einer : postfach.getDefaultFolder().list("*")) {
            var ordner = (IMAPFolder) einer;
            if ((ordner.getType() & Folder.HOLDS_MESSAGES) == 0) {
                continue;
            }
            if (Arrays.stream(ordner.getAttributes()).anyMatch("\\Sent"::equalsIgnoreCase)) {
                mitZweck.add(ordner);
            } else if (GESENDET.matcher(ordner.getName().strip()).matches()) {
                demNamenNach.add(ordner);
            }
        }
        mitZweck.addAll(demNamenNach);
        return mitZweck;
    }
}
