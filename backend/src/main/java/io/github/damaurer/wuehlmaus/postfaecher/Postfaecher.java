package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Quellenart;
import io.github.damaurer.wuehlmaus.einlesen.Quellen;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Empfaenger;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Gescheitert;
import io.github.damaurer.wuehlmaus.postfaecher.Abholung.Nachricht;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Aelterestand;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Antwort;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Auftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Fehlerart;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Gewuenscht;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Kopf;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Ordnerstand;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Versandauftrag;
import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Verschluesselung;
import io.github.damaurer.wuehlmaus.postfaecher.Anbieter.Server;
import io.github.damaurer.wuehlmaus.postfaecher.Postausgang.NichtVerschickt;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import io.github.damaurer.wuehlmaus.zugaenge.Geheimnis;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.io.InputStream;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Die Postfächer einer Person. Niemand sonst sieht oder ändert sie, auch der Verwalter nicht. Wechselt selbst zu {@code
 * Zugriff.alsDienst}.
 */
@Component
class Postfaecher implements Quellen.Auskunft {

    private static final int ADRESSE_HOECHSTENS = 254;
    private static final int PASSWORT_HOECHSTENS = 1000;
    private static final Pattern ADRESSE =
            Pattern.compile("[^\\s@<>\"\\p{Cc}]+@[^\\s@<>\"\\p{Cc}]+\\.[^\\s@<>\"\\p{Cc}]+");
    private static final Pattern RECHNER = Pattern.compile("[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?|[0-9a-f:]{2,45}");

    /** So zeigt Google App-Passwörter an, gemeint sind sie ohne Leerzeichen. */
    private static final Pattern IN_VIERERN = Pattern.compile("[a-z]{4}( [a-z]{4}){3}");

    /**
     * @param benutzer nur, wenn er anders heißt als die Adresse
     * @param laeuft wird gerade abgerufen
     * @param zuGross so viele Nachrichten waren zu groß zum Einlesen
     * @param uebersprungen so viele stehen in der Liste der {@link Uebersprungene übersprungenen}
     * @param senden ob die Person damit auch verschicken will. Jede E-Mail bestätigt sie trotzdem einzeln
     * @param sendeserver fehlt, solange Senden noch nie erlaubt war
     */
    record Postfach(
            UUID id,
            String adresse,
            String rechner,
            int port,
            Verschluesselung verschluesselung,
            String benutzer,
            boolean nurFuerMich,
            Instant verbundenAm,
            boolean laeuft,
            long zuGross,
            long uebersprungen,
            AeltereEmails aeltere,
            boolean senden,
            @Nullable Sendeserver sendeserver) {}

    /**
     * Womit das Postfach verschickt.
     *
     * @param benutzer nur, wenn er anders heißt als die Adresse
     */
    record Sendeserver(String rechner, int port, Verschluesselung verschluesselung, String benutzer) {}

    /**
     * @param passwort nur für einen Server, der weder zum Anbieter gehört noch das Postfach selbst führt
     * @param rechner fehlt, wenn sich der Server aus der Adresse ergeben soll. Dann zählen auch die drei danach nicht
     */
    record Sendeangaben(
            boolean erlaubt,
            @Nullable String passwort,
            @Nullable String rechner,
            @Nullable Integer port,
            @Nullable Verschluesselung verschluesselung,
            @Nullable String benutzer) {

        /** Ohne das Passwort. */
        @Override
        public String toString() {
            return "Sendeangaben";
        }
    }

    /**
     * Wie weit E-Mails nachgeholt sind, die schon vor dem Verbinden im Postfach lagen.
     *
     * @param bis alles, was danach ankam, ist gelesen
     * @param fertig es gibt keine älteren mehr
     * @param gesehen so viele Nachrichten sind durchgesehen
     * @param gesamt von ungefähr so vielen. Fehlt, bevor es losgeht
     * @param dokumente so viele kamen daraus ins Archiv
     */
    record AeltereEmails(
            Instant bis,
            boolean fertig,
            boolean angehalten,
            long gesehen,
            @Nullable Long gesamt,
            long dokumente) {}

    /** @param moeglich ob der Abholer eingeschaltet ist. Sonst ruht auch, was schon verbunden ist */
    record Postfachuebersicht(boolean moeglich, List<Postfach> postfaecher) {}

    /**
     * @param passwort beim Ändern nur, wenn es ein neues ist
     * @param nurFuerMich wer die Dokumente daraus sieht. Dafür gibt es keine Vorgabe, die Person muss es sagen
     * @param rechner fehlt, wenn sich der Server aus der Adresse ergeben soll. Dann zählen auch die drei danach nicht
     */
    record Postfachangaben(
            @Nullable String adresse,
            @Nullable String passwort,
            @Nullable Boolean nurFuerMich,
            @Nullable String rechner,
            @Nullable Integer port,
            @Nullable Verschluesselung verschluesselung,
            @Nullable String benutzer) {

        /** Ohne das Passwort. */
        @Override
        public String toString() {
            return "Postfachangaben";
        }
    }

    private record Bisheriges(String adresse, UUID zugang, Server server) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Zugaenge zugaenge;
    private final Ausgang ausgang;
    private final Abholung abholung;
    private final Postfachabruf abruf;
    private final Postfachziele ziele;
    private final boolean moeglich;

    Postfaecher(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Zugaenge zugaenge,
            Ausgang ausgang,
            Abholung abholung,
            Postfachabruf abruf,
            Postfachziele ziele,
            @Value("${wuehlmaus.abholer.an}") boolean moeglich) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.zugaenge = zugaenge;
        this.ausgang = ausgang;
        this.abholung = abholung;
        this.abruf = abruf;
        this.ziele = ziele;
        this.moeglich = moeglich;
    }

    Postfachuebersicht uebersicht(UUID ich) {
        return new Postfachuebersicht(
                moeglich,
                Zugriff.alsDienst(() -> jdbc.sql("""
                        select p.*, q.name,
                               (select count(*) from email e where e.postfach_id = p.id and e.ergebnis = 'zu_gross'
                                                               and e.gelesen_am >= p.verbunden_am) as zu_gross,
                               (select count(*) from email e
                                 where e.postfach_id = p.id and e.uid is not null) as uebersprungen,
                               (select count(distinct h.dokument_id)
                                  from herkunft h join dokument d on d.id = h.dokument_id
                                 where h.quelle_id = p.id and d.altbestand) as aeltere_dokumente
                          from postfach p join quelle q on q.id = p.id
                         where q.person_id = ? and q.getrennt_am is null order by lower(q.name)
                        """)
                        .param(ich)
                        .query((satz, zeile) -> new Postfach(
                                satz.getObject("id", UUID.class),
                                satz.getString("name"),
                                satz.getString("rechner"),
                                satz.getInt("port"),
                                Verschluesselung.valueOf(
                                        satz.getString("verschluesselung").toUpperCase(Locale.ROOT)),
                                satz.getString("benutzer"),
                                satz.getBoolean("nur_fuer_mich"),
                                satz.getObject("verbunden_am", OffsetDateTime.class)
                                        .toInstant(),
                                abruf.laeuft(satz.getObject("id", UUID.class)),
                                satz.getLong("zu_gross"),
                                satz.getLong("uebersprungen"),
                                new AeltereEmails(
                                        satz.getObject("aeltere_bis", OffsetDateTime.class)
                                                .toInstant(),
                                        satz.getObject("aeltere_fertig_am") != null,
                                        satz.getBoolean("aeltere_angehalten"),
                                        satz.getLong("aeltere_gesehen"),
                                        satz.getObject("aeltere_gesamt", Long.class),
                                        satz.getLong("aeltere_dokumente")),
                                satz.getBoolean("senden_erlaubt"),
                                satz.getString("senden_rechner") == null
                                        ? null
                                        : new Sendeserver(
                                                satz.getString("senden_rechner"),
                                                satz.getInt("senden_port"),
                                                Verschluesselung.valueOf(satz.getString("senden_verschluesselung")
                                                        .toUpperCase(Locale.ROOT)),
                                                satz.getString("senden_benutzer"))))
                        .list()));
    }

    /** Meldet sich erst an und speichert nur, wenn das gelingt. */
    UUID verbinde(UUID ich, Postfachangaben angaben) {
        String adresse = adresse(angaben.adresse());
        boolean nurFuerMich = sicht(angaben);
        Server server = server(adresse, angaben);
        String passwort = passwort(angaben.passwort());
        if (passwort.isEmpty()) {
            throw passtNicht(Text.von("postfach.fehler.passwortFehlt"));
        }
        pruefeEinmalig(ich, adresse);
        pruefe(server, passwort);
        UUID id = Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql("select 1 from pg_advisory_xact_lock(hashtextextended('wuehlmaus.postfach', 0))")
                    .query(Integer.class)
                    .single();
            // Vielleicht hat die Person zweimal auf den Knopf gedrückt.
            pruefeEinmaligSofort(ich, adresse);
            UUID zugang = hinterlege(new Geheimnis(passwort));
            UUID neu = lege(ich, adresse);
            jdbc.sql("""
                            insert into postfach (id, rechner, port, verschluesselung, benutzer, zugang_id, nur_fuer_mich)
                            values (:id, :rechner, :port, :verschluesselung, :benutzer, :zugang, :nurFuerMich)
                            on conflict (id) do update
                              set rechner = excluded.rechner, port = excluded.port, benutzer = excluded.benutzer,
                                  verschluesselung = excluded.verschluesselung, zugang_id = excluded.zugang_id,
                                  nur_fuer_mich = excluded.nur_fuer_mich, verbunden_am = now(),
                                  naechster_abruf_am = now(), fehler = null, fehler_seit = null,
                                  aeltere_bis = now(), aeltere_fertig_am = null, aeltere_angehalten = false,
                                  aeltere_gesehen = 0, aeltere_gesamt = null, senden_erlaubt = false
                            """)
                    .param("id", neu)
                    .param("rechner", server.rechner())
                    .param("port", server.port())
                    .param("verschluesselung", gespeichert(server.verschluesselung()))
                    .param("benutzer", server.benutzer())
                    .param("zugang", zugang)
                    .param("nurFuerMich", nurFuerMich)
                    .update();
            jdbc.sql("delete from postfach_ordner where postfach_id = ?")
                    .param(neu)
                    .update();
            protokolliere(ich, "postfach_verbunden", neu, nurFuerMich);
            return neu;
        }));
        ausgang.aktualisiere();
        abruf.siehNach();
        return id;
    }

    /** Die Adresse bleibt. Gilt für Nachrichten, die danach abgerufen werden. */
    void aendere(UUID ich, UUID id, Postfachangaben angaben) {
        Bisheriges bisher = Zugriff.alsDienst(() -> bisheriges(ich, id));
        boolean nurFuerMich = sicht(angaben);
        Server server = angaben.rechner() == null || angaben.rechner().isBlank()
                ? bisher.server()
                : server(bisher.adresse(), angaben);
        String passwort = passwort(angaben.passwort());
        boolean neueAnmeldung = !passwort.isEmpty() || !server.equals(bisher.server());
        if (neueAnmeldung) {
            if (passwort.isEmpty()) {
                // Sonst ginge das hinterlegte an einen Server, für den es nie gedacht war.
                throw passtNicht(Text.von("postfach.fehler.passwortZumServer"));
            }
            pruefe(server, passwort);
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            Bisheriges jetzt = bisheriges(ich, id);
            if (neueAnmeldung) {
                ersetze(jetzt.zugang(), new Geheimnis(passwort));
            }
            jdbc.sql("""
                            update postfach
                               set rechner = :rechner, port = :port, verschluesselung = :verschluesselung,
                                   benutzer = :benutzer, nur_fuer_mich = :nurFuerMich,
                                   naechster_abruf_am = case when :neu then now() else naechster_abruf_am end,
                                   fehler = case when not :neu then fehler end,
                                   fehler_seit = case when not :neu then fehler_seit end
                             where id = :id
                            """)
                    .param("rechner", server.rechner())
                    .param("port", server.port())
                    .param("verschluesselung", gespeichert(server.verschluesselung()))
                    .param("benutzer", server.benutzer())
                    .param("nurFuerMich", nurFuerMich)
                    .param("neu", neueAnmeldung)
                    .param("id", id)
                    .update();
            if (!server.rechner().equals(jetzt.server().rechner())
                    || !server.benutzer().equals(jetzt.server().benutzer())) {
                // Dort heißen und zählen Ordner womöglich genauso, obwohl anderes darin liegt.
                jdbc.sql("delete from postfach_ordner where postfach_id = ?")
                        .param(id)
                        .update();
                jdbc.sql("""
                                update postfach set aeltere_bis = verbunden_am, aeltere_fertig_am = null,
                                       aeltere_gesehen = 0, aeltere_gesamt = null, senden_erlaubt = false
                                 where id = ?
                                """).param(id).update();
            }
            protokolliere(ich, "postfach_geaendert", id, nurFuerMich);
            return null;
        }));
        ausgang.aktualisiere();
        abruf.siehNach();
    }

    /** Vergisst die Anmeldung. Was schon eingelesen ist, bleibt samt seiner Herkunft. */
    void trenne(UUID ich, UUID id) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            Bisheriges bisher = bisheriges(ich, id);
            jdbc.sql("""
                            update postfach set zugang_id = null, fehler = null, fehler_seit = null, senden_erlaubt = false
                             where id = ?
                            """).param(id).update();
            jdbc.sql("update quelle set getrennt_am = now(), aktiv = false where id = ?")
                    .param(id)
                    .update();
            // Ohne Anmeldung lässt sich auch nichts davon mehr nachholen.
            jdbc.sql(Uebersprungene.VERGISS + " and postfach_id = ?").param(id).update();
            zugaenge.loesche(bisher.zugang());
            protokolliere(ich, "postfach_getrennt", id, null);
            return null;
        }));
        ausgang.aktualisiere();
    }

    /** Meldet sich vor dem Erlauben beim Server an. Verschickt wird dabei nichts. */
    void erlaubeSenden(UUID ich, UUID id, Sendeangaben angaben) {
        Bisheriges bisher = Zugriff.alsDienst(() -> bisheriges(ich, id));
        Server server = angaben.erlaubt() ? sendeserver(bisher, angaben) : null;
        if (server != null) {
            pruefeSenden(server, bisher, angaben.passwort());
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            Bisheriges jetzt = bisheriges(ich, id);
            if (server == null) {
                jdbc.sql("update postfach set senden_erlaubt = false where id = ?")
                        .param(id)
                        .update();
            } else {
                if (!jetzt.zugang().equals(bisher.zugang())) {
                    throw new NichtGefunden();
                }
                jdbc.sql("""
                                update postfach
                                   set senden_erlaubt = true, senden_rechner = :rechner, senden_port = :port,
                                       senden_verschluesselung = :verschluesselung, senden_benutzer = :benutzer
                                 where id = :id
                                """)
                        .param("rechner", server.rechner())
                        .param("port", server.port())
                        .param("verschluesselung", gespeichert(server.verschluesselung()))
                        .param("benutzer", server.benutzer())
                        .param("id", id)
                        .update();
            }
            protokolliere(ich, server == null ? "postfach_senden_verboten" : "postfach_senden_erlaubt", id, null);
            return null;
        }));
        ausgang.aktualisiere();
    }

    private static Server sendeserver(Bisheriges postfach, Sendeangaben angaben) {
        String rechner =
                angaben.rechner() == null ? "" : angaben.rechner().strip().toLowerCase(Locale.ROOT);
        if (rechner.isEmpty()) {
            return Anbieter.sendeserver(postfach.adresse())
                    .orElseThrow(() -> passtNicht(Text.von("postfach.fehler.sendeserverUnbekannt")));
        }
        return server(
                rechner,
                angaben.port() == null ? 465 : angaben.port(),
                angaben.verschluesselung(),
                angaben.benutzer(),
                postfach.server().benutzer(),
                Text.von("postfach.fehler.sendeserver"));
    }

    private void pruefeSenden(Server server, Bisheriges postfach, @Nullable String eingabe) {
        if (!moeglich) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("postfach.problem.abholerAus"));
        }
        String passwort;
        try {
            passwort = Zugriff.alsDienst(() -> zugaenge.lies(postfach.zugang()).klartext());
        } catch (IllegalStateException e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, text(Fehlerart.OHNE_SCHLUESSEL));
        }
        boolean bekannt = server.rechner().equals(postfach.server().rechner())
                || Anbieter.sendeserver(postfach.adresse())
                        .filter(eigener -> eigener.rechner().equals(server.rechner()))
                        .isPresent();
        if (!bekannt && !passwort(eingabe).equals(passwort)) {
            // Wie beim Ändern: An einen anderen Server geht das hinterlegte nur, wenn jemand es auch kennt.
            throw passtNicht(Text.von("postfach.fehler.passwortZumSenden"));
        }
        UUID vorlaeufig = ziele.merke(new Postfachziele.Server(server.rechner(), server.port()));
        try {
            ausgang.aktualisiere();
            abholung.verschicke(
                    new Versandauftrag(
                            server.rechner(),
                            server.port(),
                            server.verschluesselung(),
                            server.benutzer(),
                            passwort,
                            postfach.adresse(),
                            "",
                            true),
                    InputStream::nullInputStream,
                    () -> false);
        } catch (NichtVerschickt e) {
            throw new Abgelehnt(HttpStatus.UNPROCESSABLE_CONTENT, Postausgang.text(e.art()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Postausgang.text(Versandfehler.ABGEBROCHEN));
        } finally {
            ziele.vergiss(vorlaeufig);
            ausgang.aktualisiere();
        }
    }

    void rufeAb(UUID ich, UUID id) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            bisheriges(ich, id);
            boolean aktiv = jdbc.sql("select aktiv from quelle where id = ?")
                    .param(id)
                    .query(Boolean.class)
                    .single();
            if (!aktiv) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("postfach.fehler.abgeschaltet"));
            }
            jdbc.sql("update postfach set naechster_abruf_am = now() where id = ?")
                    .param(id)
                    .update();
            return null;
        }));
        abruf.siehNach();
    }

    /** Hält das Nachholen älterer E-Mails an oder setzt es fort, wo es stehen geblieben ist. */
    void halteAeltereAn(UUID ich, UUID id, boolean angehalten) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            bisheriges(ich, id);
            int geaendert = jdbc.sql("""
                            update postfach set aeltere_angehalten = :angehalten, naechster_abruf_am = now()
                             where id = :id and aeltere_angehalten <> :angehalten
                            """)
                    .param("angehalten", angehalten)
                    .param("id", id)
                    .update();
            if (geaendert > 0) {
                protokolliere(ich, "postfach_geaendert", id, null);
            }
            return null;
        }));
        abruf.siehNach();
    }

    @Override
    public Quellenart art() {
        return Quellenart.POSTFACH;
    }

    @Override
    public Optional<Text> problem(UUID quelle) {
        if (!moeglich) {
            return Optional.of(Text.von("postfach.problem.abholerAus"));
        }
        return jdbc.sql("select fehler from postfach where id = ? and fehler is not null")
                .param(quelle)
                .query(String.class)
                .optional()
                .map(fehler -> text(Fehlerart.valueOf(fehler.toUpperCase(Locale.ROOT))));
    }

    static Text text(Fehlerart art) {
        return switch (art) {
            case UNBEKANNT -> Text.von("postfach.problem.unbekannt");
            case NICHT_ERREICHBAR -> Text.von("postfach.problem.nichtErreichbar");
            case VERSCHLUESSELUNG -> Text.von("postfach.problem.verschluesselung");
            case KEIN_POSTFACH -> Text.von("postfach.problem.keinPostfach");
            case ANMELDUNG -> Text.von("postfach.problem.anmeldung");
            case ABGEBROCHEN -> Text.von("postfach.problem.abgebrochen");
            case OHNE_ABHOLER -> Text.von("postfach.problem.ohneAbholer");
            case NICHT_GESPEICHERT -> Text.von("postfach.problem.nichtGespeichert");
            case OHNE_SCHLUESSEL -> Text.von("postfach.problem.ohneSchluessel");
        };
    }

    private void pruefe(Server server, String passwort) {
        if (!moeglich) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("postfach.problem.abholerAus"));
        }
        UUID vorlaeufig = ziele.merke(new Postfachziele.Server(server.rechner(), server.port()));
        try {
            ausgang.aktualisiere();
            abholung.rufeAb(
                    new Auftrag(
                            server.rechner(),
                            server.port(),
                            server.verschluesselung(),
                            server.benutzer(),
                            passwort,
                            Instant.now(),
                            List.of(),
                            List.of(),
                            null,
                            true),
                    NICHTS);
        } catch (Gescheitert e) {
            throw new Abgelehnt(HttpStatus.UNPROCESSABLE_CONTENT, text(e.art()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, text(Fehlerart.ABGEBROCHEN));
        } finally {
            ziele.vergiss(vorlaeufig);
            ausgang.aktualisiere();
        }
    }

    /** Beim Prüfen kommt nichts an. */
    private static final Empfaenger NICHTS = new Empfaenger() {
        @Override
        public Antwort will(Kopf kopf) {
            return Antwort.BEKANNT;
        }

        @Override
        public void nimm(Kopf kopf, Nachricht nachricht) {}

        @Override
        public void nichtGefunden(Gewuenscht gewuenscht) {}

        @Override
        public void unlesbar(Kopf kopf) {}

        @Override
        public void stand(Ordnerstand stand) {}

        @Override
        public void ordnerFehlt(String name) {}

        @Override
        public void aeltere(Aelterestand stand) {}
    };

    /** Wer das Postfach schon einmal verbunden hatte, bekommt dieselbe Quelle wieder. So kommt nichts doppelt. */
    private UUID lege(UUID ich, String adresse) {
        Optional<UUID> frueher =
                jdbc.sql("""
                        update quelle set getrennt_am = null, aktiv = true, nachgesehen_am = null
                         where art = 'postfach' and person_id = ? and lower(name) = lower(?) returning id
                        """).params(ich, adresse).query(UUID.class).optional();
        return frueher.orElseGet(
                () -> jdbc.sql("""
                        insert into quelle (art, name, besitz, person_id, erfasst_am)
                        values ('postfach', ?, 'person', ?, now()) returning id
                        """).params(adresse, ich).query(UUID.class).single());
    }

    private void pruefeEinmalig(UUID ich, String adresse) {
        Zugriff.alsDienst(() -> {
            pruefeEinmaligSofort(ich, adresse);
            return null;
        });
    }

    private void pruefeEinmaligSofort(UUID ich, String adresse) {
        boolean verbunden =
                jdbc.sql("""
                        select exists (select from quelle where art = 'postfach' and person_id = ?
                                                           and lower(name) = lower(?) and getrennt_am is null)
                        """).params(ich, adresse).query(Boolean.class).single();
        if (verbunden) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("postfach.fehler.schonVerbunden"));
        }
    }

    private Bisheriges bisheriges(UUID ich, UUID id) {
        return jdbc.sql("""
                        select p.*, q.name from postfach p join quelle q on q.id = p.id
                         where p.id = ? and q.person_id = ? and p.zugang_id is not null for update
                        """)
                .params(id, ich)
                .query((satz, zeile) -> new Bisheriges(
                        satz.getString("name"),
                        satz.getObject("zugang_id", UUID.class),
                        new Server(
                                satz.getString("rechner"),
                                satz.getInt("port"),
                                Verschluesselung.valueOf(
                                        satz.getString("verschluesselung").toUpperCase(Locale.ROOT)),
                                satz.getString("benutzer"))))
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    private UUID hinterlege(Geheimnis geheimnis) {
        try {
            return zugaenge.speichere(geheimnis);
        } catch (IllegalStateException e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, text(Fehlerart.OHNE_SCHLUESSEL));
        }
    }

    private void ersetze(UUID zugang, Geheimnis geheimnis) {
        try {
            zugaenge.ersetze(zugang, geheimnis);
        } catch (IllegalStateException e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, text(Fehlerart.OHNE_SCHLUESSEL));
        }
    }

    /** Ohne Adresse und Server: Das Protokoll sieht auch, wer das Postfach nicht kennen soll. */
    private void protokolliere(UUID ich, String art, UUID postfach, @Nullable Boolean nurFuerMich) {
        jdbc.sql("""
                        insert into protokoll (person_id, art, vorgang_id, nachher)
                        values (?, ?, ?, jsonb_strip_nulls(jsonb_build_object('nurFuerMich', ?::boolean)))
                        """).params(ich, art, postfach, nurFuerMich).update();
    }

    private static String adresse(@Nullable String eingabe) {
        String adresse = eingabe == null ? "" : eingabe.strip();
        if (!istAdresse(adresse)) {
            throw passtNicht(Text.von("postfach.fehler.adresse"));
        }
        return adresse;
    }

    static boolean istAdresse(String eingabe) {
        return eingabe.length() <= ADRESSE_HOECHSTENS
                && ADRESSE.matcher(eingabe).matches();
    }

    private static boolean sicht(Postfachangaben angaben) {
        if (angaben.nurFuerMich() == null) {
            throw passtNicht(Text.von("postfach.fehler.sichtFehlt"));
        }
        return angaben.nurFuerMich();
    }

    private static String passwort(@Nullable String eingabe) {
        String passwort = eingabe == null ? "" : eingabe.strip();
        if (passwort.length() > PASSWORT_HOECHSTENS || passwort.chars().anyMatch(Character::isISOControl)) {
            throw passtNicht(Text.von("postfach.fehler.passwortZeichen"));
        }
        return IN_VIERERN.matcher(passwort).matches() ? passwort.replace(" ", "") : passwort;
    }

    private static Server server(String adresse, Postfachangaben angaben) {
        String rechner =
                angaben.rechner() == null ? "" : angaben.rechner().strip().toLowerCase(Locale.ROOT);
        if (Anbieter.nurOauth(adresse, rechner)) {
            throw passtNicht(Text.von("postfach.fehler.nurOauth"));
        }
        if (rechner.isEmpty()) {
            return Anbieter.server(adresse).orElseThrow(() -> passtNicht(Text.von("postfach.fehler.serverUnbekannt")));
        }
        return server(
                rechner,
                angaben.port() == null ? 993 : angaben.port(),
                angaben.verschluesselung(),
                angaben.benutzer(),
                adresse,
                Text.von("postfach.fehler.server"));
    }

    /** @param sonst der Benutzer, wenn keiner angegeben ist */
    private static Server server(
            String rechner,
            int port,
            @Nullable Verschluesselung verschluesselung,
            @Nullable String benutzer,
            String sonst,
            Text fehler) {
        String name = benutzer == null ? "" : benutzer.strip();
        if (!RECHNER.matcher(rechner).matches()
                || port < 1
                || port > 65535
                || name.length() > ADRESSE_HOECHSTENS
                || name.chars().anyMatch(Character::isISOControl)) {
            throw passtNicht(fehler);
        }
        return new Server(
                rechner,
                port,
                verschluesselung == null ? Verschluesselung.TLS : verschluesselung,
                name.isEmpty() ? sonst : name);
    }

    private static String gespeichert(Verschluesselung verschluesselung) {
        return verschluesselung.name().toLowerCase(Locale.ROOT);
    }

    private static Abgelehnt passtNicht(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
