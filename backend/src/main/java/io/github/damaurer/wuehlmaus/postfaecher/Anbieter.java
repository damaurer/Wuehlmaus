package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Verschluesselung;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Mailserver verbreiteter Anbieter, damit Adresse und Passwort genügen. */
enum Anbieter {
    GMX(
            "imap.gmx.net",
            false,
            "gmx.net",
            "gmx.de",
            "gmx.at",
            "gmx.ch",
            "gmx.eu",
            "gmx.biz",
            "gmx.org",
            "gmx.info",
            "mein.gmx",
            "mail.gmx",
            "email.gmx"),
    WEB_DE("imap.web.de", true, "web.de"),
    GMAIL("imap.gmail.com", false, "gmail.com", "googlemail.com"),
    TELEKOM("secureimap.t-online.de", false, "t-online.de", "magenta.de"),
    FREENET("mx.freenet.de", false, "freenet.de"),
    ICLOUD("imap.mail.me.com", true, "icloud.com", "me.com", "mac.com"),
    YAHOO("imap.mail.yahoo.com", false, "yahoo.com", "yahoo.de", "ymail.com", "rocketmail.com"),
    AOL("imap.aol.com", false, "aol.com", "aol.de", "aim.com"),
    POSTEO("posteo.de", false, "posteo.de", "posteo.net", "posteo.org", "posteo.at", "posteo.ch", "posteo.eu"),
    MAILBOX_ORG("imap.mailbox.org", false, "mailbox.org");

    record Server(String rechner, int port, Verschluesselung verschluesselung, String benutzer) {}

    /** Nehmen seit 2024 keine Passwörter mehr an, auch keine App-Passwörter. */
    private static final Set<String> NUR_OAUTH = Set.of("outlook", "hotmail", "live", "msn", "windowslive");

    private final String rechner;
    private final boolean ohneEndung;
    private final Set<String> endungen;

    /** @param ohneEndung der Benutzer ist nur, was vor dem @ steht */
    Anbieter(String rechner, boolean ohneEndung, String... endungen) {
        this.rechner = rechner;
        this.ohneEndung = ohneEndung;
        this.endungen = Set.of(endungen);
    }

    static Optional<Server> server(String adresse) {
        String endung = endung(adresse);
        for (Anbieter anbieter : values()) {
            if (anbieter.endungen.contains(endung)) {
                return Optional.of(new Server(
                        anbieter.rechner,
                        993,
                        Verschluesselung.TLS,
                        anbieter.ohneEndung ? adresse.substring(0, adresse.lastIndexOf('@')) : adresse));
            }
        }
        return Optional.empty();
    }

    static boolean nurOauth(String adresse, String rechner) {
        String endung = endung(adresse);
        return rechner.isEmpty() && NUR_OAUTH.contains(endung.substring(0, Math.max(0, endung.indexOf('.'))))
                || rechner.equals("outlook.office365.com")
                || rechner.equals("imap-mail.outlook.com");
    }

    private static String endung(String adresse) {
        return adresse.substring(adresse.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
    }
}
