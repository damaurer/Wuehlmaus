package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Welche E-Mails die Wühlmaus nicht eingelesen hat und warum, damit nichts Wichtiges unbemerkt verschwindet. Sie merkt
 * sich davon nur, wer sie wann mit welchem Betreff geschickt hat, und nach {@value #TAGE} Tagen auch das nicht mehr.
 *
 * <p>Wie das Postfach selbst gehen sie nur dessen Person etwas an. Wechselt selbst zu {@code Zugriff.alsDienst}.
 */
@Component
class Uebersprungene implements Auftragsart {

    private static final int TAGE = 90;
    private static final int JE_SEITE = 50;

    /** Nimmt Nachrichten aus der Liste. Übrig bleibt der Schlüssel, damit sie nicht noch einmal gelesen werden. */
    static final String VERGISS = """
            update email
               set absender = null, adresse = null, betreff = null, gesendet_am = null, nachricht_id = null,
                   ordner = null, gueltigkeit = null, uid = null, wunsch = null
             where uid is not null""";

    /** Steht kleingeschrieben in {@code email.ergebnis}. */
    enum Grund {
        /** Weder ein Anhang noch selbst ein Beleg */
        KEIN_BELEG,
        /** Trägt die Kennzeichen eines Newsletters */
        NEWSLETTER,
        /** Klingt nach Werbung */
        WERBUNG,
        /** Die Person hat es für diesen Absender so festgelegt */
        ABSENDER,
        ZU_GROSS,
        /** Der Mailserver gab ihren Inhalt nicht heraus */
        UNLESBAR,
        /** Eine Notfallmappe hängt daran, die soll nie im offenen Archiv liegen */
        NOTFALLMAPPE;

        String gespeichert() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Was aus „doch einlesen“ wurde. Ist es gelungen, steht die Nachricht nicht mehr in der Liste. */
    enum Wunsch {
        OFFEN,
        /** Sie liegt in keinem Ordner des Postfachs mehr */
        NICHT_GEFUNDEN
    }

    /** @param adresse die des Absenders. Ohne sie lässt sich für ihn nichts festlegen */
    record Uebersprungen(
            UUID id,
            @Nullable String absender,
            @Nullable String adresse,
            @Nullable String betreff,
            @Nullable Instant gesendetAm,
            Grund grund,
            @Nullable Wunsch wunsch) {}

    /** @param weitere ob es noch ältere gibt */
    record Uebersprungenseite(List<Uebersprungen> emails, boolean weitere) {}

    /** @param einlesen alles von dieser Adresse einlesen, sonst alles überspringen */
    record Absenderregel(UUID id, String adresse, boolean einlesen) {}

    record NeueAbsenderregel(
            @Nullable String adresse, @Nullable Boolean einlesen) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Postfachabruf abruf;
    private final boolean moeglich;

    Uebersprungene(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Postfachabruf abruf,
            @Value("${wuehlmaus.abholer.an}") boolean moeglich) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.abruf = abruf;
        this.moeglich = moeglich;
    }

    /**
     * Die neuesten zuerst. Ein Datum in der Zukunft hat sich der Absender ausgedacht, dann zählt der Tag des Lesens.
     *
     * @param vor Id einer Nachricht, dann kommen nur ältere
     */
    Uebersprungenseite liste(UUID ich, UUID postfach, @Nullable UUID vor) {
        return imPostfach(ich, postfach, () -> {
            List<Uebersprungen> emails = jdbc.sql("""
                            select * from email
                             where postfach_id = :postfach and uid is not null and (:vor::uuid is null
                                 or (least(gesendet_am, gelesen_am), id)
                                  < (select least(gesendet_am, gelesen_am), id from email where id = :vor::uuid))
                             order by least(gesendet_am, gelesen_am) desc, id desc limit :anzahl
                            """)
                    .param("postfach", postfach)
                    .param("vor", vor)
                    .param("anzahl", JE_SEITE + 1)
                    .query((satz, zeile) -> {
                        var am = satz.getObject("gesendet_am", OffsetDateTime.class);
                        String wunsch = satz.getString("wunsch");
                        return new Uebersprungen(
                                satz.getObject("id", UUID.class),
                                satz.getString("absender"),
                                satz.getString("adresse"),
                                satz.getString("betreff"),
                                am == null ? null : am.toInstant(),
                                Grund.valueOf(satz.getString("ergebnis").toUpperCase(Locale.ROOT)),
                                wunsch == null ? null : Wunsch.valueOf(wunsch.toUpperCase(Locale.ROOT)));
                    })
                    .list();
            boolean weitere = emails.size() > JE_SEITE;
            return new Uebersprungenseite(weitere ? emails.subList(0, JE_SEITE) : emails, weitere);
        });
    }

    /** Holt die Nachricht beim nächsten Abruf noch einmal, der sofort beginnt. Hier liegt sie ja nicht. */
    void liesDochEin(UUID ich, UUID postfach, UUID email) {
        if (!moeglich) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("postfach.problem.abholerAus"));
        }
        imPostfach(ich, postfach, () -> {
            boolean aktiv = jdbc.sql("select aktiv from quelle where id = ?")
                    .param(postfach)
                    .query(Boolean.class)
                    .single();
            if (!aktiv) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("postfach.fehler.abgeschaltet"));
            }
            int gemerkt = jdbc.sql("""
                            update email set wunsch = 'offen'
                             where id = ? and postfach_id = ? and uid is not null and ergebnis <> 'zu_gross'
                            """).params(email, postfach).update();
            if (gemerkt == 0) {
                throw new NichtGefunden();
            }
            jdbc.sql("update postfach set naechster_abruf_am = now() where id = ?")
                    .param(postfach)
                    .update();
            return null;
        });
        abruf.siehNach();
    }

    List<Absenderregel> absender(UUID ich, UUID postfach) {
        return imPostfach(
                ich,
                postfach,
                () -> jdbc.sql("select id, adresse, einlesen from absenderregel where postfach_id = ? order by adresse")
                        .param(postfach)
                        .query(Absenderregel.class)
                        .list());
    }

    /** Gilt für Nachrichten, die danach gelesen werden. */
    void merkeAbsender(UUID ich, UUID postfach, NeueAbsenderregel regel) {
        String adresse = regel.adresse() == null ? "" : regel.adresse().strip().toLowerCase(Locale.ROOT);
        if (!Postfaecher.istAdresse(adresse) || regel.einlesen() == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("postfach.fehler.adresse"));
        }
        imPostfach(ich, postfach, () -> {
            jdbc.sql("""
                            insert into absenderregel (postfach_id, adresse, einlesen) values (?, ?, ?)
                            on conflict (postfach_id, adresse) do update set einlesen = excluded.einlesen
                            """).params(postfach, adresse, regel.einlesen()).update();
            protokolliere(ich, postfach);
            return null;
        });
    }

    void vergissAbsender(UUID ich, UUID postfach, UUID regel) {
        imPostfach(ich, postfach, () -> {
            int geloescht = jdbc.sql("delete from absenderregel where id = ? and postfach_id = ?")
                    .params(regel, postfach)
                    .update();
            if (geloescht == 0) {
                throw new NichtGefunden();
            }
            protokolliere(ich, postfach);
            return null;
        });
    }

    @Override
    public String name() {
        return "uebersprungene_vergessen";
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.uebersprungeneVergessen");
    }

    @Override
    public Optional<LocalTime> taeglichUm() {
        return Optional.of(LocalTime.of(3, 50));
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) {
        return () -> jdbc.sql(VERGISS + " and gelesen_am < now() - ? * interval '1 day'")
                .param(TAGE)
                .update();
    }

    /** In einer Transaktion und nur, solange das Postfach verbunden ist und der Person gehört. */
    private <T> T imPostfach(UUID ich, UUID postfach, Supplier<T> arbeit) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql("""
                            select 1 from postfach p join quelle q on q.id = p.id
                             where p.id = ? and q.person_id = ? and p.zugang_id is not null for update of p
                            """).params(postfach, ich).query(Integer.class).optional().orElseThrow(NichtGefunden::new);
            return arbeit.get();
        }));
    }

    /** Ohne die Adresse, wie bei jeder Änderung an einem Postfach. */
    private void protokolliere(UUID ich, UUID postfach) {
        jdbc.sql("insert into protokoll (person_id, art, vorgang_id) values (?, 'postfach_absender_geaendert', ?)")
                .params(ich, postfach)
                .update();
    }
}
