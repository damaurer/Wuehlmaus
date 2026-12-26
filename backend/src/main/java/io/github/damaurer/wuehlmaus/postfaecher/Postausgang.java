package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Nachsehauftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Versandauftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Verschluesselung;
import io.github.damaurer.wuehlmaus.postfaecher.Anbieter.Server;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.io.IOException;
import java.io.InputStream;
import java.net.IDN;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Übergibt fertige Nachrichten dem Mailserver eines Postfachs. Ob jemand sie bestätigt hat und dass jede nur einmal
 * hierherkommt, sichert das Modul {@code versand}. Alles nur mit {@code Zugriff.alsDienst}.
 */
@Component
public class Postausgang {

    /** Eine Nachricht für den Mailserver. Den Stream schließt, wer ihn öffnet. */
    public interface Inhaltsquelle {
        InputStream oeffne() throws IOException;
    }

    /** Merkt sich, dass der Mailserver die Nachricht jeden Augenblick haben kann. Erst danach bekommt er sie. */
    public interface Uebergabe {
        /** @return ob sie noch hinausgehen soll */
        boolean beginnt();
    }

    /** Sie ging sicher nicht hinaus. */
    public static final class NichtVerschickt extends Exception {

        private final Versandfehler art;

        NichtVerschickt(Versandfehler art, @Nullable Throwable grund) {
            super(art.name(), grund);
            this.art = art;
        }

        public Versandfehler art() {
            return art;
        }
    }

    /** @param erlaubt ob die Person das Senden für dieses Postfach eingeschaltet hat */
    public record Absender(String adresse, boolean erlaubt) {}

    private record Zugang(Server lesen, @Nullable Server senden, String adresse, String passwort) {}

    private final JdbcClient jdbc;
    private final Abholung abholung;
    private final Zugaenge zugaenge;

    Postausgang(JdbcClient jdbc, Abholung abholung, Zugaenge zugaenge) {
        this.jdbc = jdbc;
        this.abholung = abholung;
        this.zugaenge = zugaenge;
    }

    /** Leer, wenn der Person das Postfach nicht gehört oder es getrennt ist. */
    public Optional<Absender> absender(UUID ich, UUID postfach) {
        return jdbc.sql("""
                        select q.name as adresse, p.senden_erlaubt as erlaubt from postfach p join quelle q on q.id = p.id
                         where p.id = ? and q.person_id = ? and p.zugang_id is not null
                        """).params(postfach, ich).query(Absender.class).optional();
    }

    /** Woher eine eigene E-Mail kam. Leer, wenn es sie nicht gibt oder kein Absender darin steht. */
    public Optional<String> absenderDerNachricht(UUID ich, UUID email) {
        return jdbc.sql("select adresse from email where id = ? and person_id = ? and adresse is not null")
                .params(email, ich)
                .query(String.class)
                .optional();
    }

    /** Ob die Person von dieser Adresse schon einmal eine E-Mail bekommen hat oder es ihre eigene ist. */
    public boolean bekannt(UUID ich, String adresse) {
        return jdbc.sql("""
                        select exists (select from email where person_id = :ich and adresse = lower(:adresse))
                            or exists (select from quelle where person_id = :ich and art = 'postfach'
                                                            and lower(name) = lower(:adresse))
                        """)
                .param("ich", ich)
                .param("adresse", adresse)
                .query(Boolean.class)
                .single();
    }

    /**
     * Versucht es genau einmal.
     *
     * @return ob der Mailserver sie angenommen hat. Falsch heißt, dass es sich nicht feststellen lässt
     * @throws NichtVerschickt wenn sie sicher nicht hinausging
     */
    public boolean verschicke(UUID postfach, String empfaenger, Inhaltsquelle nachricht, Uebergabe uebergabe)
            throws NichtVerschickt, InterruptedException {
        Zugang zugang = zugang(postfach);
        Server server = zugang.senden();
        if (server == null) {
            throw new NichtVerschickt(Versandfehler.NICHT_ERLAUBT, null);
        }
        return abholung.verschicke(
                new Versandauftrag(
                        server.rechner(),
                        server.port(),
                        server.verschluesselung(),
                        server.benutzer(),
                        zugang.passwort(),
                        zugang.adresse(),
                        empfaenger,
                        false),
                nachricht,
                uebergabe);
    }

    /**
     * Sucht eine verschickte Nachricht im Postfach.
     *
     * @param kopie kommt unter „Gesendet“, wenn sie dort fehlt. Ohne wird nur nachgesehen
     * @return ob sie jetzt im Postfach liegt
     * @throws NichtVerschickt wenn sich das nicht feststellen lässt
     */
    public boolean siehNach(UUID postfach, String nachrichtId, @Nullable Inhaltsquelle kopie)
            throws NichtVerschickt, InterruptedException {
        Zugang zugang = zugang(postfach);
        // Manche Anbieter legen sie selbst dorthin, nur nicht immer sofort. Sonst läge sie dort zweimal.
        boolean ablegen = kopie != null
                && (zugang.senden() == null
                        || !Anbieter.legtGesendetesAb(zugang.senden().rechner()));
        return abholung.siehNach(
                new Nachsehauftrag(
                        zugang.lesen().rechner(),
                        zugang.lesen().port(),
                        zugang.lesen().verschluesselung(),
                        zugang.lesen().benutzer(),
                        zugang.passwort(),
                        nachrichtId,
                        ablegen),
                kopie == null ? InputStream::nullInputStream : kopie);
    }

    /**
     * So, wie ein Mailserver sie versteht: Umlaute hinter dem @ sind umgeschrieben. Die davor nimmt kaum einer an.
     *
     * @return leer, wenn es keine einzelne Adresse ist
     */
    public static Optional<String> adresse(@Nullable String eingabe) {
        String adresse = eingabe == null ? "" : eingabe.strip();
        if (!Postfaecher.istAdresse(adresse)) {
            return Optional.empty();
        }
        int at = adresse.lastIndexOf('@');
        try {
            String fertig = adresse.substring(0, at + 1) + IDN.toASCII(adresse.substring(at + 1));
            var gelesen = new InternetAddress(fertig, true);
            boolean ascii = fertig.chars().allMatch(zeichen -> zeichen > ' ' && zeichen < 127);
            return ascii && fertig.equals(gelesen.getAddress()) ? Optional.of(fertig) : Optional.empty();
        } catch (AddressException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public static Text text(Versandfehler art) {
        return switch (art) {
            case UNBEKANNT -> Text.von("versand.fehler.unbekannt");
            case NICHT_ERREICHBAR -> Text.von("versand.fehler.nichtErreichbar");
            case VERSCHLUESSELUNG -> Text.von("versand.fehler.verschluesselung");
            case KEIN_MAILSERVER -> Text.von("versand.fehler.keinMailserver");
            case ANMELDUNG -> Text.von("versand.fehler.anmeldung");
            case ABSENDER -> Text.von("versand.fehler.absender");
            case EMPFAENGER -> Text.von("versand.fehler.empfaenger");
            case ZU_GROSS -> Text.von("versand.fehler.zuGross");
            case ABGELEHNT -> Text.von("versand.fehler.abgelehnt");
            case ABGEBROCHEN -> Text.von("versand.fehler.abgebrochen");
            case OHNE_ABHOLER -> Text.von("postfach.problem.ohneAbholer");
            case OHNE_SCHLUESSEL -> Text.von("postfach.problem.ohneSchluessel");
            case NICHT_ERLAUBT -> Text.von("versand.fehler.nichtErlaubt");
            case ZU_ALT -> Text.von("versand.fehler.zuAlt");
        };
    }

    private Zugang zugang(UUID postfach) throws NichtVerschickt {
        record Zeile(UUID zugang, Server lesen, @Nullable Server senden, String adresse) {}
        Zeile zeile = jdbc.sql("""
                        select p.*, q.name from postfach p join quelle q on q.id = p.id
                         where p.id = ? and p.zugang_id is not null
                        """)
                .param(postfach)
                .query((satz, nr) -> new Zeile(
                        satz.getObject("zugang_id", UUID.class),
                        new Server(
                                satz.getString("rechner"),
                                satz.getInt("port"),
                                verschluesselung(satz.getString("verschluesselung")),
                                satz.getString("benutzer")),
                        satz.getBoolean("senden_erlaubt")
                                ? new Server(
                                        satz.getString("senden_rechner"),
                                        satz.getInt("senden_port"),
                                        verschluesselung(satz.getString("senden_verschluesselung")),
                                        satz.getString("senden_benutzer"))
                                : null,
                        satz.getString("name")))
                .optional()
                .orElseThrow(() -> new NichtVerschickt(Versandfehler.NICHT_ERLAUBT, null));
        try {
            return new Zugang(
                    zeile.lesen(),
                    zeile.senden(),
                    zeile.adresse(),
                    zugaenge.lies(zeile.zugang()).klartext());
        } catch (IllegalStateException e) {
            throw new NichtVerschickt(Versandfehler.OHNE_SCHLUESSEL, e);
        }
    }

    private static Verschluesselung verschluesselung(String gespeichert) {
        return Verschluesselung.valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }
}
