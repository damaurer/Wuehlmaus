package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme.Abgelegt;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme.Anlage;
import io.github.damaurer.wuehlmaus.dokumente.AusgegebeneMappen;
import io.github.damaurer.wuehlmaus.dokumente.Ordnerschema;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Nachricht;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Teil;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Aelterestand;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Antwort;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Gewuenscht;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Kopf;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Ordnerstand;
import io.github.damaurer.wuehlmaus.postfaecher.Uebersprungene.Grund;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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

    /** Jemand hat das Postfach mitten im Abruf getrennt, abgeschaltet, neu verbunden oder die älteren angehalten. */
    static final class NichtMehrGefragt extends RuntimeException {}

    /** @param zugang ändert sich, wenn das Postfach getrennt und wieder verbunden wird */
    record Postfach(UUID id, UUID person, UUID zugang) {}

    /** Der Anfang genügt, um zu wissen, worum es geht. Das Ganze steht im Original. */
    private static final int TEXT_HOECHSTENS = 20_000;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Anlagenaufnahme anlagen;
    private final AusgegebeneMappen mappen;
    private final Dateiablage dateiablage;

    Nachrichtenaufnahme(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Anlagenaufnahme anlagen,
            AusgegebeneMappen mappen,
            Dateiablage dateiablage) {
        this.mappen = mappen;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.anlagen = anlagen;
        this.dateiablage = dateiablage;
    }

    /** Was mit einer Nachricht zu tun ist, bevor ihr Inhalt zählt. */
    private enum Lage {
        NEU,
        ERLEDIGT,
        /** Übersprungen, soll aber doch eingelesen werden */
        GEWUENSCHT
    }

    /** Ob ihr Inhalt gebraucht wird. Sonst ist die Nachricht damit erledigt. */
    Antwort will(Postfach postfach, Kopf kopf) {
        Lage lage = lage(postfach, kopf);
        if (lage == Lage.ERLEDIGT || selbstVerschickt(postfach, kopf)) {
            // Der Stand des Ordners folgt am Ende. Bis dahin genügt es, wenn sie noch einmal vorbeikommt.
            return Antwort.BEKANNT;
        }
        if (kopf.groesse() > Abrufsprache.NACHRICHT_HOECHSTENS) {
            ueberspringe(postfach, kopf, lage, Grund.ZU_GROSS);
            return Antwort.UEBERSPRINGEN;
        }
        if (lage == Lage.NEU && Boolean.FALSE.equals(absenderEinlesen(postfach, kopf))) {
            ueberspringe(postfach, kopf, lage, Grund.ABSENDER);
            return Antwort.UEBERSPRINGEN;
        }
        return Antwort.HOLEN;
    }

    void unlesbar(Postfach postfach, Kopf kopf) {
        ueberspringe(postfach, kopf, lage(postfach, kopf), Grund.UNLESBAR);
    }

    void nimm(Postfach postfach, Kopf kopf, Nachricht nachricht) throws IOException, InterruptedException {
        List<Teil> dokumente = nachricht.anhaenge();
        Lage lage = lage(postfach, kopf);
        if (dokumente.stream().anyMatch(teil -> mappen.enthalten(teil.inhalt()))) {
            // Auch die Nachricht selbst bliebe sonst samt Anhang liegen.
            ueberspringe(postfach, kopf, lage, Grund.NOTFALLMAPPE);
            return;
        }
        // Was die Person selbst will, zählt mehr als alles, was in der Nachricht steht.
        if (lage != Lage.GEWUENSCHT && !Boolean.TRUE.equals(absenderEinlesen(postfach, kopf))) {
            Optional<Grund> grund = Werbeerkennung.grund(
                    kopf.betreff(),
                    nachricht.text(),
                    dokumente.stream().map(Teil::name).toList(),
                    nachricht.ausgelassen(),
                    nachricht.newsletter());
            if (grund.isPresent()) {
                ueberspringe(postfach, kopf, lage, grund.get());
                return;
            }
        }
        // Lässt sich kein Anhang lesen, ist die Nachricht das Dokument, und es bleibt nicht unbemerkt.
        boolean selbst = dokumente.isEmpty();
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
            merkeInhalt(email, nachricht);
            abgelegte.forEach((inhalt, datei) -> {
                UUID dokument = anlagen.nimmAuf(new Anlage(
                                postfach.id(),
                                kopf.schluessel() + ":" + inhalt,
                                datei,
                                selbst ? betreff : ohneEndung(datei.name()),
                                postfach.person(),
                                nurFuerSie,
                                kopf.aelter()))
                        .dokument();
                jdbc.sql("insert into email_dokument (email_id, dokument_id) values (?, ?) on conflict do nothing")
                        .params(email, dokument)
                        .update();
            });
            setzeStand(postfach, kopf, lage);
        });
    }

    void nichtGefunden(Postfach postfach, Gewuenscht gewuenscht) {
        jdbc.sql("""
                        update email set wunsch = 'nicht_gefunden'
                         where postfach_id = ? and schluessel = ? and wunsch = 'offen'
                        """).params(postfach.id(), gewuenscht.schluessel()).update();
    }

    void stand(Postfach postfach, Ordnerstand stand) {
        transaktion.executeWithoutResult(status -> {
            sperre(postfach);
            setzeStand(postfach, stand);
        });
    }

    /** Beim nächsten Abruf beginnt er von vorn. Sonst fehlte, was ein Schub älterer Nachrichten hier übersehen hat. */
    void ordnerFehlt(Postfach postfach, String name) {
        transaktion.executeWithoutResult(status -> {
            sperre(postfach);
            jdbc.sql("delete from postfach_ordner where postfach_id = ? and name = ?")
                    .params(postfach.id(), name)
                    .update();
        });
    }

    /** @param bisher von wo an der Abholer liest. Steht dort inzwischen etwas anderes, beginnt es woanders neu */
    void aeltere(Postfach postfach, Instant bisher, Aelterestand stand) {
        transaktion.executeWithoutResult(status -> {
            sperre(postfach);
            int gemerkt = jdbc.sql("""
                            update postfach
                               set aeltere_bis = :bis, aeltere_gesehen = aeltere_gesehen + :gesehen,
                                   aeltere_gesamt = coalesce(aeltere_gesamt, :gesamt),
                                   aeltere_fertig_am = case when :fertig then now() end
                             where id = :id and aeltere_bis = :bisher and not aeltere_angehalten
                            """)
                    .param("bis", stand.bis().atOffset(ZoneOffset.UTC))
                    .param("gesehen", stand.gesehen())
                    .param("gesamt", stand.gesamt())
                    .param("fertig", stand.fertig())
                    .param("id", postfach.id())
                    .param("bisher", bisher.atOffset(ZoneOffset.UTC))
                    .update();
            if (gemerkt == 0) {
                throw new NichtMehrGefragt();
            }
        });
    }

    /** Hat die Person sie mit der Wühlmaus verschickt, ist alles daraus schon da. */
    private boolean selbstVerschickt(Postfach postfach, Kopf kopf) {
        return kopf.nachrichtId() != null
                && jdbc.sql("select exists (select from sendung where nachricht_id = ? and person_id = ?)")
                        .params(kopf.nachrichtId(), postfach.person())
                        .query(Boolean.class)
                        .single();
    }

    private Lage lage(Postfach postfach, Kopf kopf) {
        return jdbc.sql("select coalesce(wunsch = 'offen', false) from email where postfach_id = ? and schluessel = ?")
                .params(postfach.id(), kopf.schluessel())
                .query(Boolean.class)
                .optional()
                .map(gewuenscht -> gewuenscht ? Lage.GEWUENSCHT : Lage.ERLEDIGT)
                .orElse(Lage.NEU);
    }

    /** @return leer ohne Regel für diesen Absender */
    private @Nullable Boolean absenderEinlesen(Postfach postfach, Kopf kopf) {
        return kopf.adresse() == null
                ? null
                : jdbc.sql("select einlesen from absenderregel where postfach_id = ? and adresse = ?")
                        .params(postfach.id(), kopf.adresse())
                        .query(Boolean.class)
                        .optional()
                        .orElse(null);
    }

    private void ueberspringe(Postfach postfach, Kopf kopf, Lage lage, Grund grund) {
        transaktion.executeWithoutResult(status -> {
            vermerke(postfach, kopf, grund, sperre(postfach));
            setzeStand(postfach, kopf, lage);
        });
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

    /** Damit steht sie in der Liste der {@link Uebersprungene übersprungenen}. */
    private void vermerke(Postfach postfach, Kopf kopf, Grund grund, boolean nurFuerSie) {
        jdbc.sql("""
                        insert into email (postfach_id, schluessel, ergebnis, person_id, nur_fuer_mich, absender, adresse,
                                           betreff, gesendet_am, nachricht_id, ordner, gueltigkeit, uid)
                        values (:postfach, :schluessel, :ergebnis, :person, :nurFuerSie, :absender, :adresse,
                                :betreff, :gesendetAm, :nachrichtId, :ordner, :gueltigkeit, :uid)
                        on conflict (postfach_id, schluessel) do update set ergebnis = excluded.ergebnis, wunsch = null
                        """)
                .params(angaben(postfach, kopf, nurFuerSie))
                .param("ergebnis", grund.gespeichert())
                .param("nachrichtId", kopf.nachrichtId())
                .param("ordner", kopf.stand().name())
                .param("gueltigkeit", kopf.stand().gueltigkeit())
                .param("uid", kopf.stand().letzteUid())
                .update();
    }

    private UUID vermerke(
            Postfach postfach, Kopf kopf, boolean nurFuerSie, Ablagepfad pfad, Teil original, int ausgelassen) {
        return jdbc.sql("""
                        insert into email (postfach_id, schluessel, ergebnis, person_id, nur_fuer_mich, absender, adresse,
                                           betreff, gesendet_am, ausgelassen, pfad, sha256, groesse)
                        values (:postfach, :schluessel, 'aufgenommen', :person, :nurFuerSie, :absender, :adresse,
                                :betreff, :gesendetAm, :ausgelassen, :pfad, decode(:sha256, 'hex'), :groesse)
                        on conflict (postfach_id, schluessel) do update
                          set ergebnis = excluded.ergebnis, nur_fuer_mich = excluded.nur_fuer_mich, gelesen_am = now(),
                              ausgelassen = excluded.ausgelassen, pfad = excluded.pfad, sha256 = excluded.sha256,
                              groesse = excluded.groesse, nachricht_id = null, ordner = null, gueltigkeit = null,
                              uid = null, wunsch = null
                        returning id
                        """)
                .params(angaben(postfach, kopf, nurFuerSie))
                .param("ausgelassen", ausgelassen)
                .param("pfad", pfad.wert())
                .param("sha256", original.inhalt().sha256())
                .param("groesse", original.groesse())
                .query(UUID.class)
                .single();
    }

    /** Für eine Antwort darauf. */
    private void merkeInhalt(UUID email, Nachricht nachricht) {
        String text = nachricht.text();
        jdbc.sql("""
                        insert into email_inhalt (email_id, nachricht_id, verweise, antwort_an, text)
                        values (?, ?, ?, ?, ?)
                        on conflict (email_id) do update
                          set nachricht_id = excluded.nachricht_id, verweise = excluded.verweise,
                              antwort_an = excluded.antwort_an, text = excluded.text
                        """)
                .params(
                        email,
                        nachricht.antwortangaben().nachrichtId(),
                        nachricht.antwortangaben().verweise().toArray(String[]::new),
                        nachricht.antwortangaben().adresse(),
                        // PostgreSQL speichert keine Nullzeichen.
                        Nachrichtenteile.gekuerzt(text.replace("\0", ""), TEXT_HOECHSTENS))
                .update();
    }

    private static Map<String, @Nullable Object> angaben(Postfach postfach, Kopf kopf, boolean nurFuerSie) {
        Map<String, @Nullable Object> angaben = new HashMap<>();
        angaben.put("postfach", postfach.id());
        angaben.put("schluessel", kopf.schluessel());
        angaben.put("person", postfach.person());
        angaben.put("nurFuerSie", nurFuerSie);
        angaben.put("absender", kopf.absender());
        angaben.put("adresse", kopf.adresse());
        angaben.put("betreff", kopf.betreff());
        angaben.put(
                "gesendetAm",
                kopf.gesendetAm() == null ? null : kopf.gesendetAm().atOffset(ZoneOffset.UTC));
        return angaben;
    }

    private void setzeStand(Postfach postfach, Kopf kopf, Lage lage) {
        // Beide liegen weiter vorn. Ihr Ordner ist längst weiter gelesen.
        if (lage != Lage.GEWUENSCHT && !kopf.aelter()) {
            setzeStand(postfach, kopf.stand());
        }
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
