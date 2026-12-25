package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme.Abgelegt;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme.Anlage;
import io.github.damaurer.wuehlmaus.dokumente.Ordnerschema;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Nachricht;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Teil;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Kopf;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Ordnerstand;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Behält von einer Nachricht, was ein Dokument ist. Die Nachricht, ihre Dokumente und wie weit der Ordner gelesen ist,
 * stehen nach einer einzigen Transaktion in der Datenbank. Bricht es vorher ab, kommt sie beim nächsten Abruf wieder.
 *
 * <p>Nur mit {@code Zugriff.alsDienst}.
 */
@Component
class Nachrichtenaufnahme {

    /** Jemand hat das Postfach mitten im Abruf getrennt, abgeschaltet oder neu verbunden. */
    static final class NichtMehrGefragt extends RuntimeException {}

    /** @param zugang ändert sich, wenn das Postfach getrennt und wieder verbunden wird */
    record Postfach(UUID id, UUID person, UUID zugang) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Anlagenaufnahme anlagen;
    private final Dateiablage dateiablage;

    Nachrichtenaufnahme(
            JdbcClient jdbc, TransactionTemplate transaktion, Anlagenaufnahme anlagen, Dateiablage dateiablage) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.anlagen = anlagen;
        this.dateiablage = dateiablage;
    }

    /** Ob die Nachricht noch nie angesehen wurde und nicht zu groß ist. Sonst ist sie damit erledigt. */
    boolean will(Postfach postfach, Kopf kopf) {
        if (bekannt(postfach, kopf)) {
            // Der Stand des Ordners folgt am Ende. Bis dahin genügt es, wenn sie noch einmal vorbeikommt.
            return false;
        }
        if (kopf.groesse() <= Abrufsprache.NACHRICHT_HOECHSTENS) {
            return true;
        }
        transaktion.executeWithoutResult(status -> {
            vermerke(postfach, kopf, "zu_gross", sperre(postfach));
            setzeStand(postfach, kopf.stand());
        });
        return false;
    }

    void nimm(Postfach postfach, Kopf kopf, Nachricht nachricht) throws IOException, InterruptedException {
        List<Teil> dokumente = nachricht.anhaenge();
        // Kein Anhang lässt sich lesen: Dann ist die Nachricht das Dokument, und es bleibt nicht unbemerkt.
        boolean selbst = dokumente.isEmpty()
                && (nachricht.ausgelassen() > 0 || Belegerkennung.istBeleg(kopf.betreff(), nachricht.text()));
        if (dokumente.isEmpty() && !selbst) {
            transaktion.executeWithoutResult(status -> {
                vermerke(postfach, kopf, "kein_beleg", sperre(postfach));
                setzeStand(postfach, kopf.stand());
            });
            return;
        }
        Teil original = nachricht.original();
        String betreff = kopf.betreff() == null ? "E-Mail" : kopf.betreff();
        if (selbst) {
            dokumente = List.of(new Teil(betreff + ".eml", original.datei(), original.inhalt(), original.groesse()));
        }
        Ablagepfad pfad = legeAb(original);
        // Nach Inhalt geordnet: Denselben Anhang gibt es nur einmal, und zwei Abrufe sperren sich nicht gegenseitig.
        Map<String, Abgelegt> abgelegte = new TreeMap<>();
        for (Teil teil : dokumente) {
            if (!abgelegte.containsKey(teil.inhalt().sha256())) {
                abgelegte.put(teil.inhalt().sha256(), anlagen.lege(teil.name(), teil.datei(), teil.inhalt()));
            }
        }
        transaktion.executeWithoutResult(status -> {
            boolean nurFuerSie = sperre(postfach);
            UUID email = vermerke(postfach, kopf, nurFuerSie, pfad, original, nachricht.ausgelassen());
            abgelegte.forEach((inhalt, datei) -> {
                UUID dokument = anlagen.nimmAuf(new Anlage(
                        postfach.id(),
                        kopf.schluessel() + ":" + inhalt,
                        datei,
                        selbst ? betreff : ohneEndung(datei.name()),
                        postfach.person(),
                        nurFuerSie));
                jdbc.sql("insert into email_dokument (email_id, dokument_id) values (?, ?) on conflict do nothing")
                        .params(email, dokument)
                        .update();
            });
            setzeStand(postfach, kopf.stand());
        });
    }

    void stand(Postfach postfach, Ordnerstand stand) {
        transaktion.executeWithoutResult(status -> {
            sperre(postfach);
            setzeStand(postfach, stand);
        });
    }

    private boolean bekannt(Postfach postfach, Kopf kopf) {
        return jdbc.sql("select exists (select from email where postfach_id = ? and schluessel = ?)")
                .params(postfach.id(), kopf.schluessel())
                .query(Boolean.class)
                .single();
    }

    /** @return ob nur die Person die Dokumente daraus sehen soll */
    private boolean sperre(Postfach postfach) {
        return jdbc.sql("""
                        select p.nur_fuer_mich from postfach p join quelle q on q.id = p.id
                         where p.id = ? and p.zugang_id = ? and q.aktiv for update of p
                        """)
                .params(postfach.id(), postfach.zugang())
                .query(Boolean.class)
                .optional()
                .orElseThrow(NichtMehrGefragt::new);
    }

    private void vermerke(Postfach postfach, Kopf kopf, String ergebnis, boolean nurFuerSie) {
        jdbc.sql("""
                        insert into email (postfach_id, schluessel, ergebnis, person_id, nur_fuer_mich)
                        values (?, ?, ?, ?, ?)
                        """)
                .params(postfach.id(), kopf.schluessel(), ergebnis, postfach.person(), nurFuerSie)
                .update();
    }

    private UUID vermerke(
            Postfach postfach, Kopf kopf, boolean nurFuerSie, Ablagepfad pfad, Teil original, int ausgelassen) {
        return jdbc.sql("""
                        insert into email (postfach_id, schluessel, ergebnis, person_id, nur_fuer_mich, absender, betreff,
                                           gesendet_am, ausgelassen, pfad, sha256, groesse)
                        values (:postfach, :schluessel, 'aufgenommen', :person, :nurFuerSie, :absender, :betreff,
                                :gesendetAm, :ausgelassen, :pfad, decode(:sha256, 'hex'), :groesse)
                        returning id
                        """)
                .param("postfach", postfach.id())
                .param("schluessel", kopf.schluessel())
                .param("person", postfach.person())
                .param("nurFuerSie", nurFuerSie)
                .param("absender", kopf.absender())
                .param("betreff", kopf.betreff())
                .param(
                        "gesendetAm",
                        kopf.gesendetAm() == null ? null : kopf.gesendetAm().atOffset(ZoneOffset.UTC))
                .param("ausgelassen", ausgelassen)
                .param("pfad", pfad.wert())
                .param("sha256", original.inhalt().sha256())
                .param("groesse", original.groesse())
                .query(UUID.class)
                .single();
    }

    private void setzeStand(Postfach postfach, Ordnerstand stand) {
        jdbc.sql("""
                        insert into postfach_ordner (postfach_id, name, gueltigkeit, letzte_uid) values (?, ?, ?, ?)
                        on conflict (postfach_id, name) do update
                          set gueltigkeit = excluded.gueltigkeit, letzte_uid = excluded.letzte_uid
                        """)
                .params(postfach.id(), stand.name(), stand.gueltigkeit(), stand.letzteUid())
                .update();
    }

    /** Unter der Prüfsumme, so trifft ein zweiter Versuch dieselbe Datei. */
    private Ablagepfad legeAb(Teil original) throws IOException {
        String summe = original.inhalt().sha256();
        Ablagepfad ziel = Ordnerschema.NACHRICHTEN.mit(summe.substring(0, 2)).mit(summe + ".eml");
        Ablage ablage = dateiablage.ablage();
        try (InputStream daten = Files.newInputStream(original.datei())) {
            ablage.schreibe(ziel, daten);
        } catch (FileAlreadyExistsException e) {
            if (!ablage.pruefsumme(ziel).equals(original.inhalt())) {
                throw e;
            }
        }
        return ziel;
    }

    private static String ohneEndung(String name) {
        int punkt = name.lastIndexOf('.');
        return punkt > 0 ? name.substring(0, punkt) : name;
    }
}
