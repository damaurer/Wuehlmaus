package io.github.damaurer.wuehlmaus.versand;

import io.github.damaurer.wuehlmaus.dokumente.Namen;
import jakarta.activation.DataHandler;
import jakarta.activation.FileDataSource;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.jspecify.annotations.Nullable;

/** Macht aus einer Karte die Nachricht, die Byte für Byte so hinausgeht. */
final class Nachrichtenbau {

    record Datei(String name, Path inhalt) {}

    /**
     * Woran E-Mail-Programme den Verlauf erkennen, in den die Nachricht gehört.
     *
     * @param nachrichtId die Message-ID der beantworteten
     * @param verweise was schon in deren Verlauf stand
     */
    record Verlauf(String nachrichtId, List<String> verweise) {}

    /** Der Rest geht ohne Angabe, was es ist. Die Endung sagt es dem Empfänger auch. */
    private static final Map<String, String> ARTEN = Map.of(
            "pdf", "application/pdf",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "png", "image/png",
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "xml", "application/xml");

    private Nachrichtenbau() {}

    /**
     * @param nachrichtId die Message-ID, daran findet die Wühlmaus sie im Postfach wieder
     * @param verlauf fehlt, wenn sie keine Antwort ist
     */
    static void schreibe(
            Path ziel,
            String nachrichtId,
            @Nullable Verlauf verlauf,
            Instant zeitpunkt,
            String absender,
            String empfaenger,
            String betreff,
            String text,
            List<Datei> anhaenge)
            throws IOException {
        try {
            var nachricht = new MimeMessage(Session.getInstance(new Properties())) {
                @Override
                protected void updateMessageID() throws MessagingException {
                    setHeader("Message-ID", nachrichtId);
                }
            };
            nachricht.setFrom(new InternetAddress(absender, true));
            nachricht.setRecipient(Message.RecipientType.TO, new InternetAddress(empfaenger, true));
            nachricht.setSubject(betreff, StandardCharsets.UTF_8.name());
            nachricht.setSentDate(Date.from(zeitpunkt));
            if (verlauf != null) {
                List<String> verweise = new ArrayList<>(verlauf.verweise());
                verweise.add(verlauf.nachrichtId());
                nachricht.setHeader("In-Reply-To", verlauf.nachrichtId());
                nachricht.setHeader("References", String.join("\r\n ", verweise));
            }
            String zeilen = text.replace("\n", "\r\n") + "\r\n";
            if (anhaenge.isEmpty()) {
                nachricht.setText(zeilen, StandardCharsets.UTF_8.name());
            } else {
                var teile = new MimeMultipart();
                var anschreiben = new MimeBodyPart();
                anschreiben.setText(zeilen, StandardCharsets.UTF_8.name());
                teile.addBodyPart(anschreiben);
                for (Datei datei : anhaenge) {
                    teile.addBodyPart(anhang(datei));
                }
                nachricht.setContent(teile);
            }
            nachricht.saveChanges();
            try (OutputStream aus = new BufferedOutputStream(Files.newOutputStream(ziel))) {
                nachricht.writeTo(aus);
            }
        } catch (MessagingException e) {
            throw new IOException("Die Nachricht lässt sich nicht zusammenstellen", e);
        }
    }

    private static MimeBodyPart anhang(Datei datei) throws MessagingException {
        String art = ARTEN.getOrDefault(Namen.endung(datei.name()), "application/octet-stream");
        var teil = new MimeBodyPart();
        teil.setDataHandler(new DataHandler(new FileDataSource(datei.inhalt().toFile()) {
            @Override
            public String getContentType() {
                return art;
            }
        }));
        teil.setFileName(datei.name());
        teil.setDisposition(Part.ATTACHMENT);
        teil.setHeader("Content-Transfer-Encoding", "base64");
        return teil;
    }
}
