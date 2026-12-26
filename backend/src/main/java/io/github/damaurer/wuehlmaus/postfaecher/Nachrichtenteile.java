package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Anhang;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Antwortangaben;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Inhalt;
import jakarta.mail.Address;
import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimePart;
import jakarta.mail.internet.MimeUtility;
import jakarta.mail.util.SharedFileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jspecify.annotations.Nullable;

/**
 * Zerlegt eine Nachricht im {@link Abholer}. Alles darin sind nur Daten: Nichts wird ausgeführt, kein Link geöffnet und
 * kein Bild nachgeladen.
 */
final class Nachrichtenteile implements AutoCloseable {

    /** Endungen, deren Inhalt das Modul {@code texte} lesen kann. */
    private static final Set<String> LESBAR = Set.of(
            "pdf", "doc", "docx", "odt", "rtf", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "txt", "csv", "xml", "eml",
            "jpg", "jpeg", "png", "tif", "tiff", "heic", "heif", "webp", "bmp", "gif", "jp2");

    /** Beiwerk: Unterschriften, Termine und Visitenkarten. */
    private static final Set<String> BEIWERK =
            Set.of("p7s", "p7m", "p7c", "asc", "sig", "pgp", "gpg", "ics", "vcf", "vcs");

    /** Fehlt der Name oder seine Endung, sagt das Format, was es ist. */
    private static final Map<String, String> ENDUNGEN = Map.ofEntries(
            Map.entry("application/pdf", "pdf"),
            Map.entry("application/xml", "xml"),
            Map.entry("text/xml", "xml"),
            Map.entry("text/csv", "csv"),
            Map.entry("image/jpeg", "jpg"),
            Map.entry("image/png", "png"),
            Map.entry("image/tiff", "tif"),
            Map.entry("image/heic", "heic"),
            Map.entry("image/webp", "webp"),
            Map.entry("image/gif", "gif"),
            Map.entry("message/rfc822", "eml"),
            Map.entry("application/msword", "doc"),
            Map.entry("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx"),
            Map.entry("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx"),
            Map.entry("application/vnd.oasis.opendocument.text", "odt"),
            Map.entry("application/pkcs7-signature", "p7s"),
            Map.entry("application/x-pkcs7-signature", "p7s"),
            Map.entry("application/pkcs7-mime", "p7m"),
            Map.entry("application/x-pkcs7-mime", "p7m"),
            Map.entry("application/pgp-signature", "asc"),
            Map.entry("application/pgp-encrypted", "asc"),
            Map.entry("application/pgp-keys", "asc"),
            Map.entry("text/calendar", "ics"),
            Map.entry("text/vcard", "vcf"),
            Map.entry("text/x-vcard", "vcf"));

    private static final Set<String> BILDER =
            Set.of("jpg", "jpeg", "png", "tif", "tiff", "heic", "heif", "webp", "bmp", "gif", "jp2");

    private static final Set<String> MASSENSENDUNG = Set.of("bulk", "list");

    /** Kleiner sind nur Logos und Zählpixel. */
    private static final int BILD_MINDESTENS = 5 * 1024;

    private static final int TIEFE_HOECHSTENS = 20;
    private static final int TEILE_HOECHSTENS = 500;
    private static final int ANHAENGE_HOECHSTENS = 100;
    private static final int TEXT_HOECHSTENS = 200_000;
    private static final int ANGABE_HOECHSTENS = 500;
    private static final int NAME_HOECHSTENS = 200;

    /** Nur, was sich unverändert in eine Kopfzeile schreiben lässt. */
    private static final Pattern NACHRICHT_ID = Pattern.compile("<[!-;=?-~]{1,250}>");

    /** Mehr braucht kein Programm, um den Verlauf zu erkennen. */
    private static final int VERWEISE_HOECHSTENS = 20;

    static {
        // Nachrichten halten sich oft nicht genau an die Regeln. Die Bibliothek liest das nur beim Laden.
        Map.of(
                        "mail.mime.base64.ignoreerrors", "true",
                        "mail.mime.ignoreunknownencoding", "true",
                        "mail.mime.decodefilename", "true",
                        "mail.mime.decodetext.strict", "false",
                        "mail.mime.parameters.strict", "false",
                        "mail.mime.multipart.allowempty", "true")
                .forEach((name, wert) -> {
                    if (System.getProperty(name) == null) {
                        System.setProperty(name, wert);
                    }
                });
    }

    private record Fund(
            Part teil,
            String name,
            String endung,
            boolean gestaltung,
            @Nullable String kennung) {}

    private final SharedFileInputStream datei;
    private final List<Part> anhaenge = new ArrayList<>();
    private final Inhalt inhalt;

    private final List<Fund> funde = new ArrayList<>();
    private final Set<String> gezeigte = new HashSet<>();
    private int teile;

    private Nachrichtenteile(Path original) throws IOException {
        datei = new SharedFileInputStream(original.toFile());
        String text = "";
        int ausgelassen = 0;
        boolean newsletter = false;
        var antwortangaben = Antwortangaben.KEINE;
        try {
            var nachricht = new MimeMessage(Session.getInstance(new Properties()), datei);
            newsletter = newsletter(nachricht);
            antwortangaben = antwortangaben(nachricht);
            text = zerlege(nachricht, false, 0);
        } catch (MessagingException | IOException | RuntimeException e) {
            // Was sich nicht zerlegen lässt, bleibt als Ganzes erhalten.
            ausgelassen++;
        }
        List<Anhang> namen = new ArrayList<>();
        for (Fund fund : funde) {
            boolean bild = BILDER.contains(fund.endung());
            if (BEIWERK.contains(fund.endung())
                    || bild && (fund.gestaltung() || gezeigte.contains(String.valueOf(fund.kennung())))) {
                continue;
            }
            long groesse = groesse(fund.teil());
            if (bild && groesse >= 0 && groesse < BILD_MINDESTENS) {
                continue;
            }
            if (!LESBAR.contains(fund.endung()) || groesse <= 0 || namen.size() == ANHAENGE_HOECHSTENS) {
                ausgelassen++;
                continue;
            }
            anhaenge.add(fund.teil());
            namen.add(new Anhang(fund.name()));
        }
        inhalt = new Inhalt(gekuerzt(heil(text), TEXT_HOECHSTENS), namen, ausgelassen, newsletter, antwortangaben);
    }

    static Nachrichtenteile aus(Path original) throws IOException {
        return new Nachrichtenteile(original);
    }

    Inhalt inhalt() {
        return inhalt;
    }

    /** Der entschlüsselte Inhalt eines Anhangs, gezählt wie in {@link #inhalt()}. */
    InputStream oeffne(int nr) throws IOException {
        try {
            return strom(anhaenge.get(nr));
        } catch (MessagingException e) {
            throw new IOException(e);
        }
    }

    @Override
    public void close() throws IOException {
        datei.close();
    }

    /** Name und Adresse, wie sie dort stehen. Ob beides stimmt, weiß niemand. */
    static @Nullable String absender(MimeMessage nachricht) throws MessagingException {
        String roh;
        try {
            Address[] von = nachricht.getFrom();
            if (von == null || von.length == 0) {
                return null;
            }
            roh = von[0] instanceof InternetAddress adresse && adresse.getPersonal() != null
                    ? adresse.getPersonal() + " <" + adresse.getAddress() + ">"
                    : von[0].toString();
        } catch (jakarta.mail.internet.AddressException e) {
            return null;
        }
        String lesbar = sauber(entschluesselt(roh), ANGABE_HOECHSTENS);
        return lesbar.isEmpty() ? null : lesbar;
    }

    /** Nur die Adresse, klein geschrieben. Fehlt, wenn dort keine richtige steht. */
    static @Nullable String adresse(MimeMessage nachricht) throws MessagingException {
        try {
            return adresse(nachricht.getFrom());
        } catch (jakarta.mail.internet.AddressException e) {
            return null;
        }
    }

    private static @Nullable String adresse(Address @Nullable [] von) {
        if (von == null || von.length == 0 || !(von[0] instanceof InternetAddress adresse)) {
            return null;
        }
        String lesbar = adresse.getAddress() == null
                ? ""
                : sauber(adresse.getAddress(), ANGABE_HOECHSTENS).toLowerCase(Locale.ROOT);
        return Postfaecher.istAdresse(lesbar) ? lesbar : null;
    }

    private static Antwortangaben antwortangaben(MimeMessage nachricht) throws MessagingException {
        List<String> eigene = nachrichtIds(nachricht, "Message-ID");
        List<String> verweise = nachrichtIds(nachricht, "References");
        if (verweise.isEmpty()) {
            // Nennt sie mehrere, ist nicht klar, welche davor kam (RFC 5322, 3.6.4).
            List<String> vorige = nachrichtIds(nachricht, "In-Reply-To");
            verweise = vorige.size() == 1 ? vorige : List.of();
        }
        if (verweise.size() > VERWEISE_HOECHSTENS) {
            // Die erste hält den Verlauf zusammen, die letzten sagen, wo darin die Nachricht steht.
            List<String> gekuerzt = new ArrayList<>(List.of(verweise.getFirst()));
            gekuerzt.addAll(verweise.subList(verweise.size() - VERWEISE_HOECHSTENS + 1, verweise.size()));
            verweise = List.copyOf(gekuerzt);
        }
        String adresse = null;
        try {
            // Ohne eigene Angabe nennt die Bibliothek hier den Absender.
            adresse = nachricht.getHeader("Reply-To") == null ? null : adresse(nachricht.getReplyTo());
        } catch (jakarta.mail.internet.AddressException e) {
            // Dann geht die Antwort an den Absender.
        }
        return new Antwortangaben(eigene.isEmpty() ? null : eigene.getFirst(), verweise, adresse);
    }

    private static List<String> nachrichtIds(MimeMessage nachricht, String kopfzeile) throws MessagingException {
        String inhalt = nachricht.getHeader(kopfzeile, " ");
        return inhalt == null
                ? List.of()
                : NACHRICHT_ID.matcher(inhalt).results().map(MatchResult::group).toList();
    }

    /** Ein Abmeldelink (RFC 2369), der Name eines Verteilers (RFC 2919) oder der Hinweis auf eine Massensendung. */
    private static boolean newsletter(MimeMessage nachricht) throws MessagingException {
        String[] vorrang = nachricht.getHeader("Precedence");
        return nachricht.getHeader("List-Unsubscribe") != null
                || nachricht.getHeader("List-Id") != null
                || vorrang != null && MASSENSENDUNG.contains(vorrang[0].strip().toLowerCase(Locale.ROOT));
    }

    static @Nullable String betreff(MimeMessage nachricht) throws MessagingException {
        String betreff = nachricht.getSubject();
        String lesbar = betreff == null ? "" : sauber(betreff, ANGABE_HOECHSTENS);
        return lesbar.isEmpty() ? null : lesbar;
    }

    /**
     * @param gestaltung der Teil gehört zu einer Seite, die ihn selbst zeigt
     * @return der Text zum Lesen
     */
    private String zerlege(MimePart teil, boolean gestaltung, int tiefe) throws MessagingException, IOException {
        if (tiefe > TIEFE_HOECHSTENS || ++teile > TEILE_HOECHSTENS) {
            throw new MessagingException("Zu verschachtelt");
        }
        if (!teil.isMimeType("multipart/*")) {
            return blatt(teil, gestaltung);
        }
        var mehrere = new MimeMultipart(teil.getDataHandler().getDataSource());
        boolean auswahl = teil.isMimeType("multipart/alternative");
        boolean seite = gestaltung || teil.isMimeType("multipart/related");
        List<String> texte = new ArrayList<>();
        for (int nr = 0; nr < mehrere.getCount(); nr++) {
            String text = zerlege((MimePart) mehrere.getBodyPart(nr), seite, tiefe + 1);
            if (!text.isBlank() && (!auswahl || texte.isEmpty())) {
                texte.add(text);
            }
        }
        return String.join("\n\n", texte);
    }

    private String blatt(MimePart teil, boolean gestaltung) throws MessagingException, IOException {
        String art = art(teil);
        String name = teil.getFileName();
        boolean angehaengt = Part.ATTACHMENT.equalsIgnoreCase(disposition(teil)) || name != null;
        if (!angehaengt && (art.equals("text/plain") || art.equals("text/html"))) {
            String text = text(teil);
            if (art.equals("text/plain")) {
                return text;
            }
            var seite = Jsoup.parse(text);
            seite.select("img[src^=cid:]")
                    .forEach(bild -> gezeigte.add(bild.attr("src").substring(4)));
            return seite.wholeText()
                    .replaceAll("[ \\t\\x0B\\f\\r\\u00a0]+", " ")
                    .replaceAll("( ?\\n ?)+", "\n")
                    .strip();
        }
        if (!angehaengt && art.startsWith("text/")) {
            return ""; // zum Beispiel eine zweite Fassung für einzelne Programme
        }
        String endung = endung(name);
        if (!LESBAR.contains(endung) && !BEIWERK.contains(endung) && ENDUNGEN.containsKey(art)) {
            endung = ENDUNGEN.get(art);
            name = (name == null ? "Anhang" : name) + "." + endung;
        }
        String kennung = teil.getContentID();
        funde.add(new Fund(
                teil,
                sauber(name == null ? "Anhang" : name, NAME_HOECHSTENS),
                endung,
                gestaltung && !Part.ATTACHMENT.equalsIgnoreCase(disposition(teil)),
                kennung == null ? null : kennung.replaceAll("^<|>$", "")));
        return "";
    }

    private static String art(Part teil) {
        try {
            return new ContentType(teil.getContentType()).getBaseType().toLowerCase(Locale.ROOT);
        } catch (MessagingException e) {
            return "application/octet-stream";
        }
    }

    private static @Nullable String disposition(Part teil) {
        try {
            return teil.getDisposition();
        } catch (MessagingException e) {
            return null;
        }
    }

    private static String text(Part teil) throws MessagingException, IOException {
        Charset zeichensatz = StandardCharsets.UTF_8;
        try {
            String genannt = new ContentType(teil.getContentType()).getParameter("charset");
            if (genannt != null) {
                zeichensatz = Charset.forName(MimeUtility.javaCharset(genannt));
            }
        } catch (MessagingException | IllegalArgumentException e) {
            // Dann ist es am ehesten UTF-8.
        }
        try (InputStream inhalt = strom(teil)) {
            return new String(inhalt.readNBytes(4 * TEXT_HOECHSTENS), zeichensatz);
        }
    }

    /** @return -1, wenn sich der Anhang nicht lesen lässt */
    private static long groesse(Part teil) {
        try (InputStream inhalt = strom(teil)) {
            return inhalt.transferTo(OutputStream.nullOutputStream());
        } catch (MessagingException | IOException | RuntimeException e) {
            return -1;
        }
    }

    /** Eine angehängte E-Mail ist selbst eine Datei, ihr Inhalt steht ohne Umwandlung da. */
    private static InputStream strom(Part teil) throws MessagingException, IOException {
        return teil.getInputStream();
    }

    private static String endung(@Nullable String name) {
        int punkt = name == null ? -1 : name.lastIndexOf('.');
        return punkt < 0 ? "" : name.substring(punkt + 1).strip().toLowerCase(Locale.ROOT);
    }

    private static String entschluesselt(String roh) {
        try {
            return MimeUtility.decodeText(roh);
        } catch (IOException e) {
            return roh;
        }
    }

    /** Eine Zeile ohne Steuerzeichen. */
    static String sauber(String text, int hoechstens) {
        return gekuerzt(heil(text).replaceAll("[\\s\\p{Cc}\\p{Z}]+", " ").strip(), hoechstens);
    }

    /** Ohne halbe Zeichen, die sich nicht weitergeben lassen. */
    private static String heil(String text) {
        return new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    static String gekuerzt(String text, int hoechstens) {
        if (text.length() <= hoechstens) {
            return text;
        }
        // Nie mitten in einem Zeichen, das aus zweien besteht
        return text.substring(0, Character.isHighSurrogate(text.charAt(hoechstens - 1)) ? hoechstens - 1 : hoechstens);
    }
}
