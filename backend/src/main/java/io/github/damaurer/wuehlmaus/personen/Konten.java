package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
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
    private static final int NAME_HOECHSTENS = 100;

    /** Ein Konto ohne den Passwort-Hash. */
    public record Konto(UUID id, String name, String anmeldename, Person.Rolle rolle, boolean aktiv) {}

    /** Was alle im Haushalt voneinander wissen. */
    public record Mitglied(UUID id, String name) {}

    /** Das eigene Konto, samt der letzten Zurücksetzung durch den Verwalter. */
    public record EigenesKonto(
            UUID id,
            String name,
            String anmeldename,
            Person.Rolle rolle,
            boolean passwortVorlaeufig,
            @Nullable Zuruecksetzung passwortZurueckgesetzt) {}

    public record Zuruecksetzung(Instant am, String von) {}

    private final PersonRepository personen;
    private final Sitzungen sitzungen;
    private final Passwoerter passwoerter;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Konten(
            PersonRepository personen,
            Sitzungen sitzungen,
            Passwoerter passwoerter,
            JdbcClient jdbc,
            TransactionTemplate transaktion) {
        this.personen = personen;
        this.sitzungen = sitzungen;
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

    /** Legt das erste Konto an, danach nie wieder. */
    void richteEin(@Nullable String name, @Nullable String anmeldename, @Nullable String passwort) {
        if (eingerichtet()) {
            throw schonEingerichtet();
        }
        Person verwalter = neu(name, anmeldename, passwort, Person.Rolle.VERWALTER, false);
        alsDienst(() -> {
            sperreAenderungen();
            if (personen.count() > 0) {
                throw schonEingerichtet();
            }
            UUID id = personen.save(verwalter).id();
            protokolliere(id, "konto_angelegt", id);
            return id;
        });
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
                .orElseThrow(() -> new Abgelehnt(
                        HttpStatus.FORBIDDEN, "Konto gesperrt", "Dein Konto ist gesperrt. Frag den Verwalter."));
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
                            select zeit, name from protokoll join person on person.id = person_id
                             where betroffene_person_id = ? and art = 'passwort_zurueckgesetzt'
                             order by zeit desc limit 1
                            """)
                    .param(ich)
                    .query((satz, nummer) -> new Zuruecksetzung(
                            satz.getObject("zeit", OffsetDateTime.class).toInstant(), satz.getString("name")))
                    .optional()
                    .orElse(null);
            return new EigenesKonto(
                    ich, person.name(), person.anmeldename(), person.rolle(), person.passwortVorlaeufig(), letzte);
        });
    }

    /**
     * Meldet alle Geräte ab.
     *
     * @return der Wert für das neue Sitzungscookie dieses Geräts
     */
    String aenderePasswort(UUID ich, @Nullable String bisher, @Nullable String neu) {
        Person person = alsDienst(() -> finde(ich));
        if (!passwoerter.passt(person, person.anmeldename(), bisher)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, "Passwort falsch", "Das bisherige Passwort stimmt nicht.");
        }
        if (neu != null && neu.equals(bisher)) {
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST, "Passwort passt nicht", "Wähle ein anderes Passwort als das bisherige.");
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
                throw new Abgelehnt(
                        HttpStatus.CONFLICT,
                        "Passwort nicht geändert",
                        "Melde dich neu an und versuche es noch einmal.");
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
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, "Rolle fehlt", "Wähle eine Rolle.");
        }
        Person person = neu(name, anmeldename, passwort, rolle, true);
        try {
            return alsDienst(() -> {
                UUID id = personen.save(person).id();
                protokolliere(ich, "konto_angelegt", id);
                return id;
            });
        } catch (DuplicateKeyException e) {
            throw new Abgelehnt(
                    HttpStatus.CONFLICT,
                    "Anmeldename vergeben",
                    "Diesen Anmeldenamen gibt es schon. Wähle einen anderen.");
        }
    }

    /** Wirkt sofort, auch auf allen angemeldeten Geräten. */
    @PreAuthorize(NUR_VERWALTER)
    public void sperre(UUID ich, UUID id) {
        nichtSichSelbst(ich, id);
        alsDienst(() -> {
            sperreAenderungen();
            // Zwei Verwalter, die sich gleichzeitig gegenseitig sperren, ließen sonst keinen übrig.
            if (!finde(ich).aktiv()) {
                throw new Abgelehnt(HttpStatus.FORBIDDEN, "Konto gesperrt", "Dein Konto ist gesperrt.");
            }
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

    /** Meldet die Person überall ab. Sie erfährt bei der nächsten Anmeldung, wer es wann war. */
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
        String gueltigerName = gueltig(name, "Der Name");
        String gueltigerAnmeldename = gueltig(anmeldename, "Der Anmeldename");
        return new Person(
                null,
                gueltigerAnmeldename,
                gueltigerName,
                passwoerter.verschluessele(passwort),
                rolle,
                true,
                vorlaeufig);
    }

    private static String gueltig(@Nullable String text, String feld) {
        String ergebnis = text == null ? "" : text.strip();
        if (ergebnis.isEmpty() || ergebnis.length() > NAME_HOECHSTENS) {
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST,
                    "Angabe passt nicht",
                    feld + " braucht 1 bis " + NAME_HOECHSTENS + " Zeichen.");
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
            throw new Abgelehnt(HttpStatus.CONFLICT, "Eigenes Konto", "Das geht nicht mit deinem eigenen Konto.");
        }
    }

    private static Abgelehnt schonEingerichtet() {
        return new Abgelehnt(HttpStatus.CONFLICT, "Schon eingerichtet", "Es gibt schon ein Konto. Melde dich an.");
    }

    private static Abgelehnt anmeldungFalsch() {
        return new Abgelehnt(
                HttpStatus.BAD_REQUEST, "Anmeldung fehlgeschlagen", "Anmeldename oder Passwort stimmt nicht.");
    }
}
