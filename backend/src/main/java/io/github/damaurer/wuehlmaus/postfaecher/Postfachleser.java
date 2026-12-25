package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Aelterestand;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Antwort;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Auftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Fehler;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Fehlerart;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Gewuenscht;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Kopf;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Ordnername;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Ordnerstand;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Verschluesselung;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.FetchProfile;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.UIDFolder;
import jakarta.mail.search.AndTerm;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.MessageIDTerm;
import jakarta.mail.search.ReceivedDateTerm;
import jakarta.mail.search.SearchTerm;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPMessage;
import org.eclipse.angus.mail.imap.IMAPStore;
import org.jspecify.annotations.Nullable;

/**
 * Ein einzelner Abruf im {@link Abholer}.
 *
 * <p>Am Postfach ändert er nichts: Ordner öffnet er nur lesend (EXAMINE), und Nachrichten holt er so, dass sie ungelesen
 * bleiben (BODY.PEEK).
 */
final class Postfachleser {

    private static final int GEDULD_MILLIS = 60_000;
    private static final int NACHRICHT_ID_HOECHSTENS = 1000;

    /** So viele Kopfzeilen kommen auf einmal. */
    private static final int STAPEL = 100;

    /** Danach endet ein Schub älterer Nachrichten, damit neue nicht lange warten. Bekannte zählen nicht mit. */
    private static final int SCHUB_NACHRICHTEN = 200;

    private static final long SCHUB_BYTES = 50L * 1024 * 1024;
    private static final Duration SCHUB_DAUER = Duration.ofMinutes(2);

    /** So weit zurück sucht ein Schub zuerst. Liegt dort wenig, sucht er danach weiter. */
    private static final int TAGE_ZUERST = 30;

    private static final int TAGE_HOECHSTENS = 3650;

    /** Manche Server nennen den Zweck eines Ordners nicht. Dann bleibt nur der Name, auch in den Sprachen der Anbieter. */
    private static final Pattern UNGELESEN = Pattern.compile(
            "spam.*|.*junk.*|unerwünscht.*|unbekannt|trash|deleted( items| messages)?|bin|papierkorb|gelöscht.*"
                    + "|drafts?|entwürfe?",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Set<String> UNGELESENE_ZWECKE = Set.of("\\junk", "\\trash", "\\drafts");

    private final Auftrag auftrag;
    private final Socket leitung;
    private final DataInputStream ein;
    private final DataOutputStream aus;
    private boolean angemeldet;

    /** Was dieser Schub älterer Nachrichten bisher gelesen hat. */
    private int schubNachrichten;

    private long schubBytes;

    /** So viele Nachrichten lagen zuletzt in allen Ordnern. */
    private long gesamt;

    Postfachleser(Auftrag auftrag, Socket leitung, DataInputStream ein, DataOutputStream aus) {
        this.auftrag = auftrag;
        this.leitung = leitung;
        this.ein = ein;
        this.aus = aus;
    }

    /** Meldet auch, warum es nicht ging. Wirft nur, wenn das Backend nicht mehr zuhört. */
    void lies() throws IOException {
        Fehlerart fehler = null;
        try {
            liesAlles();
        } catch (AuthenticationFailedException e) {
            // Mit diesem Kennzeichen sagt ein Server, dass er gerade überlastet ist (RFC 5530).
            fehler = String.valueOf(e.getMessage()).contains("[UNAVAILABLE]")
                    ? Fehlerart.ABGEBROCHEN
                    : Fehlerart.ANMELDUNG;
        } catch (SSLException e) {
            fehler = Fehlerart.VERSCHLUESSELUNG;
        } catch (MessagingException e) {
            fehler = angemeldet ? Fehlerart.ABGEBROCHEN : ohneAnmeldung(e);
        }
        if (fehler == null) {
            aus.writeByte(Abrufsprache.FERTIG);
        } else {
            aus.writeByte(Abrufsprache.FEHLER);
            Abrufsprache.schreibe(aus, new Fehler(fehler));
        }
    }

    private static Fehlerart ohneAnmeldung(MessagingException fehler) {
        for (Throwable grund = fehler; grund != null; grund = grund.getCause()) {
            if (grund instanceof SSLException
                    || String.valueOf(grund.getMessage()).contains("STARTTLS")) {
                return Fehlerart.VERSCHLUESSELUNG;
            }
        }
        return Fehlerart.KEIN_POSTFACH;
    }

    private void liesAlles() throws MessagingException, IOException {
        leitung.setSoTimeout(GEDULD_MILLIS);
        SSLSocketFactory tls = tls();
        var angaben = new Properties();
        angaben.put("mail.imap.socketFactory", Leitungssocket.fuer(verbindung(tls)));
        angaben.put("mail.imap.socketFactory.fallback", "false");
        angaben.put("mail.imap.ssl.socketFactory", tls);
        angaben.put("mail.imap.ssl.checkserveridentity", "true");
        if (auftrag.verschluesselung() == Verschluesselung.STARTTLS) {
            angaben.put("mail.imap.starttls.enable", "true");
            angaben.put("mail.imap.starttls.required", "true");
        }
        angaben.put("mail.imap.timeout", String.valueOf(GEDULD_MILLIS));
        angaben.put("mail.imap.connectionpoolsize", "1");
        angaben.put("mail.imap.peek", "true");
        angaben.put("mail.imap.fetchsize", String.valueOf(1024 * 1024));
        try (var postfach = (IMAPStore) Session.getInstance(angaben).getStore("imap")) {
            postfach.connect(auftrag.rechner(), auftrag.port(), auftrag.benutzer(), auftrag.passwort());
            angemeldet = true;
            List<Folder> ordner = lesbare(postfach);
            if (auftrag.nurPruefen()) {
                return;
            }
            holeGewuenschte(postfach);
            for (Folder einer : ordner) {
                lies((IMAPFolder) einer);
            }
            if (auftrag.aeltereBis() != null) {
                liesAeltere(ordner, auftrag.aeltereBis());
            }
        }
    }

    private static SSLSocketFactory tls() throws SSLException {
        try {
            return SSLContext.getDefault().getSocketFactory();
        } catch (GeneralSecurityException e) {
            throw new SSLException(e);
        }
    }

    /** Bei TLS von Anfang an ist sie schon verschlüsselt, und das Zertifikat passt zum Namen des Rechners. */
    private Socket verbindung(SSLSocketFactory tls) throws IOException {
        if (auftrag.verschluesselung() == Verschluesselung.STARTTLS) {
            return leitung;
        }
        var sicher = (SSLSocket) tls.createSocket(leitung, auftrag.rechner(), auftrag.port(), true);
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

    /** Der Posteingang zuerst. */
    private static List<Folder> lesbare(IMAPStore postfach) throws MessagingException {
        List<Folder> ordner = new ArrayList<>();
        List<String> ungelesene = new ArrayList<>();
        for (Folder einer : postfach.getDefaultFolder().list("*")) {
            String name = einer.getFullName();
            if (ungelesen(einer.getName(), ((IMAPFolder) einer).getAttributes())) {
                ungelesene.add(name + einer.getSeparator());
            } else if ((einer.getType() & Folder.HOLDS_MESSAGES) != 0) {
                ordner.add(einer);
            }
        }
        // Was jemand in den Papierkorb zieht, kann selbst ein Ordner sein.
        ordner.removeIf(einer -> ungelesene.stream().anyMatch(einer.getFullName()::startsWith));
        ordner.sort(Comparator.comparing(einer -> !einer.getFullName().equalsIgnoreCase("INBOX")));
        return ordner;
    }

    /** Spam, Papierkorb und Entwürfe. */
    static boolean ungelesen(String name, String... kennzeichen) {
        boolean bekannt = Arrays.stream(kennzeichen)
                .map(eines -> eines.toLowerCase(Locale.ROOT))
                .anyMatch(UNGELESENE_ZWECKE::contains);
        return bekannt || UNGELESEN.matcher(name.strip()).matches();
    }

    /** Erst dort, wo sie zuletzt lagen, dann überall, auch in Spam und Papierkorb. */
    private void holeGewuenschte(IMAPStore postfach) throws MessagingException, IOException {
        List<Gewuenscht> offene = new ArrayList<>(auftrag.gewuenschte());
        for (String name : offene.stream()
                .map(gewuenscht -> gewuenscht.fundort().name())
                .distinct()
                .toList()) {
            hole((IMAPFolder) postfach.getFolder(name), offene, Postfachleser::amFundort);
        }
        for (Folder ordner :
                offene.isEmpty() ? new Folder[0] : postfach.getDefaultFolder().list("*")) {
            if (!offene.isEmpty() && (ordner.getType() & Folder.HOLDS_MESSAGES) != 0) {
                hole((IMAPFolder) ordner, offene, Postfachleser::nachId);
            }
        }
        for (Gewuenscht verschwunden : offene) {
            aus.writeByte(Abrufsprache.NICHT_GEFUNDEN);
            Abrufsprache.schreibe(aus, verschwunden);
        }
        aus.flush();
    }

    private interface Suche {
        Message[] finde(IMAPFolder ordner, Gewuenscht gewuenscht) throws MessagingException;
    }

    /** @param offene ohne die, die hier liegen */
    private void hole(IMAPFolder ordner, List<Gewuenscht> offene, Suche suche) throws MessagingException, IOException {
        if (!oeffne(ordner)) {
            return;
        }
        try {
            for (Gewuenscht gewuenscht : List.copyOf(offene)) {
                for (Message gefunden : suche.finde(ordner, gewuenscht)) {
                    if (gefunden != null && schluessel((IMAPMessage) gefunden).equals(gewuenscht.schluessel())) {
                        gibWeiter(
                                (IMAPMessage) gefunden,
                                new Ordnerstand(ordner.getFullName(), ordner.getUIDValidity(), ordner.getUID(gefunden)),
                                false);
                        offene.remove(gewuenscht);
                        break;
                    }
                }
            }
        } finally {
            ordner.close(false);
        }
    }

    private static Message[] amFundort(IMAPFolder ordner, Gewuenscht gewuenscht) throws MessagingException {
        Ordnerstand fundort = gewuenscht.fundort();
        return fundort.name().equals(ordner.getFullName()) && fundort.gueltigkeit() == ordner.getUIDValidity()
                ? new Message[] {ordner.getMessageByUID(fundort.letzteUid())}
                : new Message[0];
    }

    private static Message[] nachId(IMAPFolder ordner, Gewuenscht gewuenscht) throws MessagingException {
        return gewuenscht.nachrichtId() == null
                ? new Message[0]
                : ordner.search(new MessageIDTerm(gewuenscht.nachrichtId()));
    }

    /** @return ob es ihn noch gibt */
    private static boolean oeffne(IMAPFolder ordner) throws MessagingException {
        try {
            ordner.open(Folder.READ_ONLY);
            return true;
        } catch (MessagingException e) {
            // Gerade gelöscht oder umbenannt. Fehlt die ganze Verbindung, scheitert auch der nächste.
            if (ordner.getStore().isConnected()) {
                return false;
            }
            throw e;
        }
    }

    /** @return ob er offen ist. Sonst erfährt es auch das Backend */
    private boolean oeffneOderMelde(IMAPFolder ordner) throws MessagingException, IOException {
        if (oeffne(ordner)) {
            return true;
        }
        aus.writeByte(Abrufsprache.ORDNER_FEHLT);
        Abrufsprache.schreibe(aus, new Ordnername(ordner.getFullName()));
        aus.flush();
        return false;
    }

    private void lies(IMAPFolder ordner) throws MessagingException, IOException {
        if (!oeffneOderMelde(ordner)) {
            return;
        }
        try {
            long gueltigkeit = ordner.getUIDValidity();
            long bisher = auftrag.ordner().stream()
                    .filter(stand -> stand.name().equals(ordner.getFullName()) && stand.gueltigkeit() == gueltigkeit)
                    .mapToLong(Ordnerstand::letzteUid)
                    .findFirst()
                    .orElse(-1);
            long letzte = Math.max(bisher, Math.max(ordner.getUIDNext() - 1, 0));
            List<Message> neue = neue(ordner, bisher);
            for (Message nachricht : neue) {
                letzte = Math.max(letzte, ordner.getUID(nachricht));
            }
            gibWeiter(ordner, neue, false);
            if (letzte != bisher) {
                aus.writeByte(Abrufsprache.STAND);
                Abrufsprache.schreibe(aus, new Ordnerstand(ordner.getFullName(), gueltigkeit, letzte));
                aus.flush();
            }
        } finally {
            ordner.close(false);
        }
    }

    /**
     * Aufsteigend, damit nach einem Abbruch nichts dazwischen fehlt.
     *
     * @param bisher -1, wenn der Ordner noch nie gelesen ist oder der Server neu zählt. Dann zählt nur der Zeitpunkt
     */
    private List<Message> neue(IMAPFolder ordner, long bisher) throws MessagingException {
        Message[] gefunden = bisher < 0
                // Der Server vergleicht nur ganze Tage, und das in seiner Zeitzone.
                ? ordner.search(new ReceivedDateTerm(ComparisonTerm.GE, tag(auftrag.ab(), -1)))
                : ordner.getMessagesByUID(bisher + 1, UIDFolder.LASTUID);
        ladeAnkunft(ordner, gefunden);
        List<Message> neue = new ArrayList<>();
        for (Message nachricht : gefunden) {
            if (gemeint(nachricht)
                    // Nach „letzte + 1 bis Ende“ nennt ein Server immer mindestens die letzte.
                    && ordner.getUID(nachricht) > bisher
                    && !ankunft(nachricht).isBefore(auftrag.ab())) {
                neue.add(nachricht);
            }
        }
        neue.sort(Comparator.comparingInt(Message::getMessageNumber));
        return neue;
    }

    /** Weder gelöscht noch ein Entwurf. */
    private static boolean gemeint(@Nullable Message nachricht) throws MessagingException {
        return nachricht != null
                && !nachricht.isExpunged()
                && !nachricht.isSet(Flags.Flag.DELETED)
                && !nachricht.isSet(Flags.Flag.DRAFT);
    }

    private static void ladeAnkunft(IMAPFolder ordner, Message[] nachrichten) throws MessagingException {
        var angaben = new FetchProfile();
        angaben.add(FetchProfile.Item.FLAGS);
        angaben.add(UIDFolder.FetchProfileItem.UID);
        angaben.add(IMAPFolder.FetchProfileItem.INTERNALDATE);
        ordner.fetch(nachrichten, angaben);
    }

    private static Date tag(Instant zeitpunkt, int tageDanach) {
        return Date.from(zeitpunkt.plus(Duration.ofDays(tageDanach)));
    }

    /** @param uid gilt nur in diesem Ordner */
    private record Fundort(IMAPFolder ordner, long uid, Instant ankunft) {}

    /**
     * Ein Schub älterer Nachrichten, die neuesten zuerst, aus allen Ordnern zugleich. Es zählt, wann der Server sie
     * bekommen hat, denn das bleibt auch gleich, wenn jemand sie inzwischen verschiebt.
     */
    private void liesAeltere(List<Folder> ordner, Instant beginn) throws MessagingException, IOException {
        Instant ende = Instant.now().plus(SCHUB_DAUER);
        Instant bis = beginn;
        int tage = TAGE_ZUERST;
        while (true) {
            Instant ab = tag(bis, -tage).toInstant();
            List<Fundort> gefunden = suche(ordner, ab, bis);
            if (gefunden.isEmpty()) {
                List<Fundort> davor = suche(ordner, null, ab);
                if (davor.isEmpty()) {
                    melde(bis, 0, true);
                    return;
                }
                bis = davor.getFirst().ankunft();
                melde(bis, 0, false);
                continue;
            }
            for (int nr = 0; nr < gefunden.size(); nr += STAPEL) {
                List<Fundort> stapel = gefunden.subList(nr, Math.min(nr + STAPEL, gefunden.size()));
                liesStapel(stapel);
                // Was genau zu Beginn ankam, zählte schon im vorigen Schub.
                long gesehen = stapel.stream()
                        .filter(fund -> fund.ankunft().isBefore(beginn))
                        .count();
                bis = stapel.getLast().ankunft();
                melde(bis, gesehen, false);
                boolean genug = schubNachrichten >= SCHUB_NACHRICHTEN || schubBytes >= SCHUB_BYTES;
                // Ohne den Vergleich mit dem Beginn käme der nächste Schub vielleicht auch nicht weiter.
                if (genug || bis.isBefore(beginn) && Instant.now().isAfter(ende)) {
                    return;
                }
            }
            bis = ab;
            melde(bis, 0, false);
            if (gefunden.size() < SCHUB_NACHRICHTEN) {
                tage = Math.min(2 * tage, TAGE_HOECHSTENS);
            }
        }
    }

    private void melde(Instant bis, long gesehen, boolean fertig) throws IOException {
        aus.writeByte(Abrufsprache.AELTERE);
        Abrufsprache.schreibe(aus, new Aelterestand(bis, gesehen, gesamt, fertig));
        aus.flush();
    }

    /**
     * Die neuesten zuerst.
     *
     * @param ab ausschließlich, {@code null} für alle davor
     * @param bis einschließlich
     */
    private List<Fundort> suche(List<Folder> alle, @Nullable Instant ab, Instant bis)
            throws MessagingException, IOException {
        // Wieder nur ganze Tage in der Zeitzone des Servers
        SearchTerm wann = new ReceivedDateTerm(ComparisonTerm.LT, tag(bis, 2));
        if (ab != null) {
            wann = new AndTerm(new ReceivedDateTerm(ComparisonTerm.GE, tag(ab, -1)), wann);
        }
        List<Fundort> funde = new ArrayList<>();
        gesamt = 0;
        for (Folder einer : alle) {
            var ordner = (IMAPFolder) einer;
            if (!oeffneOderMelde(ordner)) {
                continue;
            }
            try {
                gesamt += ordner.getMessageCount();
                Message[] gefunden = ordner.search(wann);
                ladeAnkunft(ordner, gefunden);
                for (Message nachricht : gefunden) {
                    if (gemeint(nachricht)) {
                        Instant ankunft = ankunft(nachricht);
                        if (!ankunft.isAfter(bis) && (ab == null || ankunft.isAfter(ab))) {
                            funde.add(new Fundort(ordner, ordner.getUID(nachricht), ankunft));
                        }
                    }
                }
            } finally {
                ordner.close(false);
            }
        }
        funde.sort(Comparator.comparing(Fundort::ankunft).reversed());
        return funde;
    }

    private void liesStapel(List<Fundort> stapel) throws MessagingException, IOException {
        Map<IMAPFolder, List<Fundort>> jeOrdner = stapel.stream()
                .collect(Collectors.groupingBy(Fundort::ordner, LinkedHashMap::new, Collectors.toList()));
        for (var eintrag : jeOrdner.entrySet()) {
            IMAPFolder ordner = eintrag.getKey();
            if (!oeffneOderMelde(ordner)) {
                continue;
            }
            try {
                // Inzwischen verschobene fehlen hier. Sie kommen in ihrem neuen Ordner als neue dran.
                List<Message> da = new ArrayList<>();
                for (Message nachricht : ordner.getMessagesByUID(
                        eintrag.getValue().stream().mapToLong(Fundort::uid).toArray())) {
                    if (nachricht != null && !nachricht.isExpunged()) {
                        da.add(nachricht);
                    }
                }
                gibWeiter(ordner, da, true);
            } finally {
                ordner.close(false);
            }
        }
    }

    private static Instant ankunft(Message nachricht) throws MessagingException {
        Date am = nachricht.getReceivedDate();
        return am == null ? Instant.MAX : am.toInstant();
    }

    /** In dieser Reihenfolge. Von jeder steht schon fest, wann sie ankam. */
    private void gibWeiter(IMAPFolder ordner, List<Message> nachrichten, boolean aelter)
            throws MessagingException, IOException {
        var angaben = new FetchProfile();
        angaben.add(FetchProfile.Item.ENVELOPE);
        angaben.add(FetchProfile.Item.SIZE);
        angaben.add(IMAPFolder.FetchProfileItem.INTERNALDATE);
        for (int nr = 0; nr < nachrichten.size(); nr += STAPEL) {
            List<Message> stapel = nachrichten.subList(nr, Math.min(nr + STAPEL, nachrichten.size()));
            ordner.fetch(stapel.toArray(Message[]::new), angaben);
            for (Message eine : stapel) {
                var nachricht = (IMAPMessage) eine;
                gibWeiter(
                        nachricht,
                        new Ordnerstand(ordner.getFullName(), ordner.getUIDValidity(), ordner.getUID(nachricht)),
                        aelter);
                nachricht.invalidateHeaders(); // Sonst wächst der Speicher mit jeder weiteren.
            }
        }
    }

    private void gibWeiter(IMAPMessage nachricht, Ordnerstand stand, boolean aelter)
            throws MessagingException, IOException {
        aus.writeByte(Abrufsprache.NACHRICHT);
        Date gesendet = nachricht.getSentDate();
        if (gesendet == null) {
            gesendet = nachricht.getReceivedDate();
        }
        long groesse = nachricht.getSizeLong();
        Abrufsprache.schreibe(
                aus,
                new Kopf(
                        schluessel(nachricht),
                        nachrichtId(nachricht),
                        stand,
                        Nachrichtenteile.absender(nachricht),
                        Nachrichtenteile.adresse(nachricht),
                        Nachrichtenteile.betreff(nachricht),
                        gesendet == null ? null : gesendet.toInstant(),
                        groesse,
                        aelter));
        aus.flush();
        Antwort antwort = Antwort.values()[ein.readUnsignedByte()];
        if (aelter && antwort != Antwort.BEKANNT) {
            schubNachrichten++;
        }
        if (antwort != Antwort.HOLEN) {
            return;
        }
        if (aelter) {
            schubBytes += Math.max(groesse, 0);
        }
        Path original = Files.createTempFile("nachricht", ".eml");
        try {
            boolean lesbar = lade(nachricht, original);
            aus.writeBoolean(lesbar);
            if (lesbar) {
                schreibe(original);
            }
            aus.flush();
        } finally {
            Files.deleteIfExists(original);
        }
    }

    /** @return ob der Mailserver sie herausgibt. Bei sehr alten Nachrichten kann er das manchmal nicht mehr */
    private boolean lade(IMAPMessage nachricht, Path original) throws MessagingException, IOException {
        try (OutputStream datei = new BufferedOutputStream(Files.newOutputStream(original));
                InputStream inhalt = nachricht.getMimeStream()) {
            byte[] stueck = new byte[64 * 1024];
            boolean leer = true;
            while (true) {
                int gelesen;
                try {
                    gelesen = inhalt.read(stueck);
                } catch (IOException e) {
                    throw new MessagingException("Der Inhalt fehlt", e);
                }
                if (gelesen < 0) {
                    return !leer; // Manche Server schicken dann einfach nichts.
                }
                leer &= gelesen == 0;
                datei.write(stueck, 0, gelesen);
            }
        } catch (MessagingException e) {
            // Ohne Verbindung liegt es nicht an der Nachricht.
            if (nachricht.getFolder().isOpen()
                    && nachricht.getFolder().getStore().isConnected()) {
                return false;
            }
            throw e;
        }
    }

    private void schreibe(Path original) throws IOException {
        try (var teile = Nachrichtenteile.aus(original)) {
            Abrufsprache.schreibe(aus, teile.inhalt());
            try (InputStream inhalt = Files.newInputStream(original)) {
                Abrufsprache.schreibeStuecke(aus, inhalt);
            }
            for (int nr = 0; nr < teile.inhalt().anhaenge().size(); nr++) {
                try (InputStream anhang = teile.oeffne(nr)) {
                    Abrufsprache.schreibeStuecke(aus, anhang);
                }
            }
        }
    }

    /** Sehr lange sind nur Unfug. */
    private static @Nullable String nachrichtId(IMAPMessage nachricht) throws MessagingException {
        String id = nachricht.getMessageID();
        return id == null || id.length() > NACHRICHT_ID_HOECHSTENS ? null : Nachrichtenteile.sauber(id, id.length());
    }

    /**
     * Woran sich dieselbe Nachricht auch in einem anderen Ordner erkennen lässt. Die Message-ID allein genügt nicht:
     * Manche Absender vergeben immer dieselbe.
     */
    private static String schluessel(IMAPMessage nachricht) throws MessagingException {
        Date gesendet = nachricht.getSentDate();
        String merkmale = String.join(
                "\n",
                String.valueOf(nachricht.getMessageID()),
                gesendet == null ? "" : gesendet.toInstant().toString(),
                String.valueOf(Nachrichtenteile.absender(nachricht)),
                String.valueOf(nachricht.getSubject()),
                nachricht.getMessageID() == null ? String.valueOf(nachricht.getSizeLong()) : "");
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(merkmale.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
