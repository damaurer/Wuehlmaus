package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsstand;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Alles rund um die Konten der Personen. Wechselt selbst zu {@code Zugriff.alsDienst}. */
@Component
public class Konten {

    private static final String NUR_VERWALTER = "hasRole('VERWALTER')";
    static final int NAME_HOECHSTENS = 100;
    /** Kürzel wie im Browser, etwa {@code pt} oder {@code pt-BR}. Dieselbe Regel steht in der Datenbank. */
    private static final Pattern SPRACHE = Pattern.compile("[a-z]{2,3}(-[A-Za-z0-9]{2,8}){0,3}");

    /** Ein Konto ohne den Passwort-Hash. */
    public record Konto(UUID id, String name, String anmeldename, Person.Rolle rolle, boolean aktiv) {}

    /** Was alle im Haushalt voneinander wissen. */
    public record Mitglied(UUID id, String name) {}

    /**
     * Das eigene Konto, samt der letzten Zurücksetzung durch den Verwalter oder am Gerät.
     *
     * @param sprache der Oberfläche, etwa {@code de}. Fehlt, solange die des Browsers gilt
     */
    public record EigenesKonto(
            UUID id,
            String name,
            String anmeldename,
            Person.Rolle rolle,
            boolean passwortVorlaeufig,
            @Nullable Zuruecksetzung passwortZurueckgesetzt,
            @Nullable String sprache) {}

    /** @param von fehlt, wenn es am Gerät geschah, siehe {@link Zugangsbefehl} */
    public record Zuruecksetzung(Instant am, @Nullable String von) {}

    private final PersonRepository personen;
    private final Sitzungen sitzungen;
    private final Einrichtungscodes einrichtungscodes;
    private final Einrichtungsstand einrichtungsstand;
    private final Passwoerter passwoerter;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Konten(
            PersonRepository personen,
            Sitzungen sitzungen,
            Einrichtungscodes einrichtungscodes,
            Einrichtungsstand einrichtungsstand,
            Passwoerter passwoerter,
            JdbcClient jdbc,
            TransactionTemplate transaktion) {
        this.personen = personen;
        this.sitzungen = sitzungen;
        this.einrichtungscodes = einrichtungscodes;
        this.einrichtungsstand = einrichtungsstand;
        this.passwoerter = passwoerter;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    boolean eingerichtet() {
        return alsDienst(() -> personen.count() > 0);
    }

    /** Das älteste Verwalterkonto, das nicht gesperrt ist. Leer vor der Ersteinrichtung. */
    public Optional<UUID> ersterVerwalter() {
        return alsDienst(() -> jdbc.sql("select id from person where rolle = 'verwalter' and aktiv order by id limit 1")
                .query(UUID.class)
                .optional());
    }

    /** Legt das erste Konto an, danach nie wieder. Den Code gibt es nur am Gerät. */
    void richteEin(
            @Nullable String code, @Nullable String name, @Nullable String anmeldename, @Nullable String passwort) {
        if (eingerichtet()) {
            throw schonEingerichtet();
        }
        // Zuerst, damit ohne Code auch niemand Passwörter verschlüsseln lässt. Eingelöst wird er erst
        // mit dem Konto, sonst wäre er nach einem zu kurzen Passwort verbraucht.
        alsDienst(() -> {
            einrichtungscodes.pruefe(code);
            return null;
        });
        Person verwalter = neu(name, anmeldename, passwort, Person.Rolle.VERWALTER, false);
        alsDienst(() -> {
            sperreAenderungen();
            if (personen.count() > 0) {
                throw schonEingerichtet();
            }
            einrichtungscodes.loeseEin(code);
            UUID id = personen.save(verwalter).id();
            protokolliere(id, "konto_angelegt", id);
            einrichtungsstand.beginne();
            return id;
        });
    }

    /** Ob die Oberfläche diese Person zuerst durch die Einrichtung führt. Das betrifft nur Verwalter. */
    boolean einrichtungLaeuft(EigenesKonto konto) {
        return konto.rolle() == Person.Rolle.VERWALTER
                && !konto.passwortVorlaeufig()
                && alsDienst(einrichtungsstand::laeuft);
    }

    /** @return der Wert für das Sitzungscookie */
    String meldeAn(@Nullable String anmeldename, @Nullable String passwort) {
        String gesucht = anmeldename == null ? "" : anmeldename.strip();
        if (gesucht.length() > NAME_HOECHSTENS) {
            throw anmeldungFalsch();
        }
        Person person = alsDienst(() -> personen.findeZumAnmelden(gesucht)).orElse(null);
        if (!passwoerter.passt(person, gesucht.toLowerCase(Locale.ROOT), passwort)) {
            throw anmeldungFalsch();
        }
        // Erst nach dem richtigen Passwort, sonst verriete die Meldung, wer hier ein Konto hat.
        return alsDienst(() -> sitzungen.beginne(person))
                .orElseThrow(() -> new Abgelehnt(HttpStatus.FORBIDDEN, Text.von("konto.fehler.gesperrtBeimAnmelden")));
    }

    void meldeAb(String sitzung) {
        alsDienst(() -> {
            sitzungen.beende(sitzung);
            return null;
        });
    }

    Optional<Angemeldet> zuSitzung(String sitzung) {
        return Zugriff.alsDienst(() -> sitzungen.finde(sitzung));
    }

    EigenesKonto eigenes(UUID ich) {
        return alsDienst(() -> {
            Person person = finde(ich);
            Zuruecksetzung letzte = jdbc.sql("""
                            select zeit, name from protokoll left join person on person.id = person_id
                             where betroffene_person_id = ? and art = 'passwort_zurueckgesetzt'
                             order by zeit desc limit 1
                            """)
                    .param(ich)
                    .query((satz, nummer) -> new Zuruecksetzung(
                            satz.getObject("zeit", OffsetDateTime.class).toInstant(), satz.getString("name")))
                    .optional()
                    .orElse(null);
            String sprache = jdbc.sql("select coalesce(sprache, '') from person where id = ?")
                    .param(ich)
                    .query(String.class)
                    .single();
            return new EigenesKonto(
                    ich,
                    person.name(),
                    person.anmeldename(),
                    person.rolle(),
                    person.passwortVorlaeufig(),
                    letzte,
                    sprache.isEmpty() ? null : sprache);
        });
    }

    /**
     * In dieser Sprache erscheint die Oberfläche auf allen Geräten der Person. Welche es gibt, weiß nur das
     * Frontend.
     */
    void setzeSprache(UUID ich, @Nullable String sprache) {
        if (sprache == null || !SPRACHE.matcher(sprache).matches()) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konto.fehler.sprache"));
        }
        alsDienst(() -> jdbc.sql("update person set sprache = ? where id = ?")
                .params(sprache, ich)
                .update());
    }

    /**
     * Meldet alle Geräte ab.
     *
     * @return der Wert für das neue Sitzungscookie dieses Geräts
     */
    String aenderePasswort(UUID ich, @Nullable String bisher, @Nullable String neu) {
        Person person = alsDienst(() -> finde(ich));
        if (!passwoerter.passt(person, person.anmeldename(), bisher)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konto.fehler.passwortFalsch"));
        }
        if (neu != null && neu.equals(bisher)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konto.fehler.gleichesPasswort"));
        }
        String hash = passwoerter.verschluessele(neu);
        return alsDienst(() -> {
            // Hat der Verwalter das Passwort inzwischen zurückgesetzt, gilt seines.
            int geaendert =
                    jdbc.sql("""
                            update person set passwort_hash = ?, passwort_vorlaeufig = false
                             where id = ? and passwort_hash = ?
                            """).params(hash, ich, person.passwortHash()).update();
            if (geaendert == 0) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("konto.fehler.neuAnmelden"));
            }
            sitzungen.beendeAlle(ich);
            protokolliere(ich, "passwort_geaendert", ich);
            return sitzungen.beginne(finde(ich)).orElseThrow(NichtGefunden::new);
        });
    }

    /** Auch gesperrte, denn ihre Dokumente gibt es weiter. */
    public List<Mitglied> mitglieder() {
        return jdbc.sql("select id, name from person order by lower(name), id")
                .query(Mitglied.class)
                .list();
    }

    @PreAuthorize(NUR_VERWALTER)
    public List<Konto> alle() {
        return alsDienst(() -> personen.findAll().stream()
                .map(p -> new Konto(p.id(), p.name(), p.anmeldename(), p.rolle(), p.aktiv()))
                .sorted(Comparator.comparing(Konto::name, String.CASE_INSENSITIVE_ORDER))
                .toList());
    }

    /** Das Passwort ist vorläufig: Die Person muss bei der ersten Anmeldung ein eigenes festlegen. */
    @PreAuthorize(NUR_VERWALTER)
    public UUID legeAn(
            UUID ich,
            @Nullable String name,
            @Nullable String anmeldename,
            @Nullable String passwort,
            Person.@Nullable Rolle rolle) {
        if (rolle == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konto.fehler.rolleFehlt"));
        }
        Person person = neu(name, anmeldename, passwort, rolle, true);
        try {
            return alsDienst(() -> {
                UUID id = personen.save(person).id();
                protokolliere(ich, "konto_angelegt", id);
                return id;
            });
        } catch (DuplicateKeyException e) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("konto.fehler.anmeldenameVergeben"));
        }
    }

    /** Wirkt sofort, auch auf allen angemeldeten Geräten. */
    @PreAuthorize(NUR_VERWALTER)
    public void sperre(UUID ich, UUID id) {
        nichtSichSelbst(ich, id);
        alsDienst(() -> {
            sperreAenderungen();
            nochVerwalter(ich);
            setzeAktiv(ich, finde(id), false);
            sitzungen.beendeAlle(id);
            return null;
        });
    }

    @PreAuthorize(NUR_VERWALTER)
    public void entsperre(UUID ich, UUID id) {
        alsDienst(() -> {
            setzeAktiv(ich, finde(id), true);
            return null;
        });
    }

    /** Wirkt sofort, auch auf angemeldeten Geräten: Jede Anfrage liest die Rolle neu, siehe {@link Sitzungen}. */
    @PreAuthorize(NUR_VERWALTER)
    public void setzeRolle(UUID ich, UUID id, Person.@Nullable Rolle rolle) {
        if (rolle == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konto.fehler.rolleFehlt"));
        }
        nichtSichSelbst(ich, id);
        alsDienst(() -> {
            sperreAenderungen();
            nochVerwalter(ich);
            Person.Rolle bisher = finde(id).rolle();
            if (bisher != rolle) {
                jdbc.sql("update person set rolle = ? where id = ?")
                        .params(inDatenbank(rolle), id)
                        .update();
                jdbc.sql("""
                                insert into protokoll (person_id, art, betroffene_person_id, vorher, nachher)
                                values (?, 'rolle_geaendert', ?,
                                        jsonb_build_object('rolle', ?::text), jsonb_build_object('rolle', ?::text))
                                """)
                        .params(ich, id, inDatenbank(bisher), inDatenbank(rolle))
                        .update();
            }
            return null;
        });
    }

    /**
     * Meldet die Person überall ab und löst die Verknüpfung mit dem Anmeldedienst. Sie erfährt bei der nächsten Anmeldung, wer es
     * wann war.
     */
    @PreAuthorize(NUR_VERWALTER)
    public void setzePasswortZurueck(UUID ich, UUID id, @Nullable String passwort) {
        nichtSichSelbst(ich, id);
        String hash = passwoerter.verschluessele(passwort);
        alsDienst(() -> {
            int geaendert = jdbc.sql("update person set passwort_hash = ?, passwort_vorlaeufig = true where id = ?")
                    .params(hash, id)
                    .update();
            if (geaendert == 0) {
                throw new NichtGefunden();
            }
            sitzungen.beendeAlle(id);
            Anbieteranmeldung.loese(jdbc, id);
            protokolliere(ich, "passwort_zurueckgesetzt", id);
            return null;
        });
    }

    private Person neu(
            @Nullable String name,
            @Nullable String anmeldename,
            @Nullable String passwort,
            Person.Rolle rolle,
            boolean vorlaeufig) {
        String gueltigerName = gueltig(name, Text.von("konto.fehler.nameLaenge", "hoechstens", NAME_HOECHSTENS));
        String gueltigerAnmeldename =
                gueltig(anmeldename, Text.von("konto.fehler.anmeldenameLaenge", "hoechstens", NAME_HOECHSTENS));
        return new Person(
                null,
                gueltigerAnmeldename,
                gueltigerName,
                passwoerter.verschluessele(passwort),
                rolle,
                true,
                vorlaeufig);
    }

    static String gueltig(@Nullable String text, Text sonst) {
        String ergebnis = text == null ? "" : text.strip();
        if (ergebnis.isEmpty() || ergebnis.length() > NAME_HOECHSTENS) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, sonst);
        }
        return ergebnis;
    }

    private void setzeAktiv(UUID ich, Person person, boolean aktiv) {
        if (person.aktiv() != aktiv) {
            jdbc.sql("update person set aktiv = ? where id = ?")
                    .params(aktiv, person.id())
                    .update();
            protokolliere(ich, aktiv ? "konto_entsperrt" : "konto_gesperrt", person.id());
        }
    }

    /**
     * Erst nach {@link #sperreAenderungen}. Zwei Verwalter, die sich gleichzeitig gegenseitig sperren oder die Rolle
     * nehmen, ließen sonst keinen übrig.
     */
    private void nochVerwalter(UUID ich) {
        Person person = finde(ich);
        if (!person.aktiv()) {
            throw new Abgelehnt(HttpStatus.FORBIDDEN, Text.von("konto.fehler.gesperrt"));
        }
        if (person.rolle() != Person.Rolle.VERWALTER) {
            throw new Abgelehnt(HttpStatus.FORBIDDEN, Text.von("konto.fehler.keinVerwalterMehr"));
        }
    }

    private static String inDatenbank(Person.Rolle rolle) {
        return rolle.name().toLowerCase(Locale.ROOT);
    }

    private Person finde(UUID id) {
        return personen.findById(id).orElseThrow(NichtGefunden::new);
    }

    private void protokolliere(UUID ich, String art, UUID betroffen) {
        jdbc.sql("insert into protokoll (person_id, art, betroffene_person_id) values (?, ?, ?)")
                .params(ich, art, betroffen)
                .update();
    }

    /** Bis zum Ende der Transaktion ändert niemand sonst Konten. Lesen geht weiter. */
    private void sperreAenderungen() {
        jdbc.sql("lock table person in share row exclusive mode").update();
    }

    private <T> T alsDienst(Supplier<T> arbeit) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> arbeit.get()));
    }

    private static void nichtSichSelbst(UUID ich, UUID id) {
        if (ich.equals(id)) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("konto.fehler.eigenesKonto"));
        }
    }

    private static Abgelehnt schonEingerichtet() {
        return new Abgelehnt(HttpStatus.CONFLICT, Text.von("konto.fehler.schonEingerichtet"));
    }

    private static Abgelehnt anmeldungFalsch() {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konto.fehler.anmeldungFalsch"));
    }
}
