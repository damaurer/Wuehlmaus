package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.einrichtung.Geraetebefehle;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bringt vorhandene Dokumente nach einer Vorschau in dieselbe Ordnung wie neue. Hier entscheidet der Verwalter, die
 * Arbeit macht der {@link Umsortierungslauf}.
 *
 * <p>Gezeigt und gezählt wird nur, was die fragende Person sehen darf, und nur das zieht um.
 */
@Component
public class Umsortierung {

    /** Steht kleingeschrieben in der Datenbank. */
    enum Phase {
        /** Die Vorschau entsteht. */
        VORBEREITUNG,
        /** Sie wartet auf die Freigabe. */
        VORSCHAU,
        LAEUFT,
        FERTIG,
        NIMMT_ZURUECK,
        ZURUECKGENOMMEN
    }

    /** Warum eine Datei geblieben ist, wo sie war. Steht kleingeschrieben in der Datenbank. */
    enum Bleibegrund {
        /** Ihr Inhalt ist nicht mehr der von der Vorschau. */
        GEAENDERT,
        /** Ihr Dokument gehört inzwischen in einen anderen Ordner als in der Vorschau. */
        ANDERER_ORDNER,
        FEHLT,
        KEINE_RECHTE,
        /** Am alten Ort liegt inzwischen etwas anderes. */
        BELEGT,
        /** Das Dokument ist erst seit dem Umzug beschränkt. Am alten Ort könnten es alle sehen. */
        BESCHRAENKT,
        FEHLER
    }

    /** Wonach die Vorschau ihre Dateien zusammenfasst. */
    enum Gruppierung {
        NEU,
        ALT
    }

    /**
     * Ein Durchgang. Alle Zahlen zählen Dateien.
     *
     * @param angehalten lässt sich fortsetzen, {@code grund} fehlt, wenn es jemand wollte
     * @param offen was noch umziehen soll
     * @param verschoben liegt jetzt in der eigenen Ablage
     * @param geblieben ist nicht umgezogen
     * @param nichtZurueck liegt trotz Rücknahme noch in der eigenen Ablage
     */
    record Durchgang(
            UUID id,
            Phase phase,
            boolean angehalten,
            @Nullable Text grund,
            Instant erstelltAm,
            @Nullable Instant freigegebenAm,
            @Nullable Instant beendetAm,
            long offen,
            long ausgenommen,
            long verschoben,
            long geblieben,
            long zurueckgelegt,
            long nichtZurueck) {}

    /**
     * @param eingestellt es gibt einen Ordner mit vorhandenen Dokumenten
     * @param beschreibbar die Wühlmaus darf dort auch schreiben. Sonst stehen in {@code zeile} und {@code befehle}
     *     die Schritte am Gerät
     * @param ohneOrdner Dateien darin, deren Dokument noch keinem Ordner zugeordnet ist
     * @param aktuell der neueste Durchgang
     * @param fruehere ältere, aus denen noch Dateien in der eigenen Ablage liegen, neueste zuerst
     */
    record Umsortierungslage(
            boolean eingestellt,
            boolean beschreibbar,
            @Nullable String zeile,
            List<String> befehle,
            long ohneOrdner,
            @Nullable Durchgang aktuell,
            List<Durchgang> fruehere) {}

    /** @param ordner leer für den obersten im Bestand */
    record Ordnergruppe(String ordner, long dateien, long ausgenommen) {}

    record Ordnergruppen(long gesamt, List<Ordnergruppe> ordner) {}

    /**
     * @param id nur für die Auswahl
     * @param von Pfad im Ordner mit vorhandenen Dokumenten
     * @param nach Pfad in der eigenen Ablage
     */
    record Umzugsdatei(
            UUID id,
            long nummer,
            String titel,
            String von,
            String nach,
            boolean ausgenommen,
            @Nullable Bleibegrund grund) {}

    record Umzugsdateien(long gesamt, List<Umzugsdatei> dateien) {}

    static final int ORDNER_JE_SEITE = 50;
    static final int DATEIEN_JE_SEITE = 50;

    private static final String NUR_VERWALTER = "hasRole('VERWALTER')";

    /** Mit der Tabelle {@code umsortierung_datei} als {@code z}. */
    private static final String SICHTBARE = """
             from umsortierung_datei z join datei f on f.id = z.datei_id join dokument d on d.id = f.dokument_id
            where z.umsortierung_id = :durchgang and
            """ + Dokumente.SICHTBAR;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Auftraege auftraege;
    private final Bestandsordner bestand;
    private final JsonMapper json;
    private final String ordner;

    /** @param ordner der Bestand, so wie er auf dem Gerät heißt */
    Umsortierung(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Auftraege auftraege,
            Bestandsordner bestand,
            JsonMapper json,
            @Value("${wuehlmaus.auf-dem-geraet.bestand}") String ordner) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.auftraege = auftraege;
        this.bestand = bestand;
        this.json = json;
        this.ordner = Geraetebefehle.nurOrdner(ordner);
    }

    @PreAuthorize(NUR_VERWALTER)
    Umsortierungslage lage(UUID ich) {
        boolean eingestellt = bestand.quelle().isPresent();
        boolean beschreibbar = bestand.beschreibbar();
        boolean erklaeren = eingestellt && !beschreibbar;
        return Zugriff.alsDienst(() -> {
            List<UUID> alle = jdbc.sql("""
                            select u.id from umsortierung u
                             where u.id = (select id from umsortierung order by id desc limit 1)
                                or exists (select from umsortierung_datei z join datei f on f.id = z.datei_id
                                            where z.umsortierung_id = u.id and f.ablage_id is not null
                                              and z.zustand in ('verschoben', 'nicht_zurueck'))
                             order by u.id desc
                            """).query(UUID.class).list();
            UUID neueste = alle.isEmpty() ? null : alle.getFirst();
            return new Umsortierungslage(
                    eingestellt,
                    beschreibbar,
                    erklaeren ? "WUEHLMAUS_BESTAND_RECHTE=rw" : null,
                    erklaeren ? befehle() : List.of(),
                    ohneOrdner(ich),
                    neueste == null ? null : durchgang(ich, neueste),
                    alle.stream().skip(1).map(id -> durchgang(ich, id)).toList());
        });
    }

    /**
     * Zurückgelegte Dateien gehören danach der Wühlmaus. Damit ihr bisheriger Besitzer sie weiter nutzen kann,
     * bekommt er in jedem Ordner die Rechte an allem, was darin neu entsteht.
     */
    private List<String> befehle() {
        if (ordner.isEmpty()) {
            return List.of(Geraetebefehle.STARTE);
        }
        String pfad = Geraetebefehle.inAnfuehrung(ordner);
        String wir = "u:" + Geraetebefehle.KENNUNG + ":rwX";
        return List.of(
                "sudo setfacl -R -m \"" + wir + ",d:" + wir + ",d:u:$(stat -c %u " + pfad + "):rwX\" " + pfad,
                Geraetebefehle.STARTE);
    }

    private long ohneOrdner(UUID ich) {
        return jdbc.sql("""
                        select count(*) from datei f join quelle q on q.id = f.quelle_id
                          join dokument d on d.id = f.dokument_id
                         where q.art = 'bestand' and f.vermisst_seit is null and d.ordner_id is null and
                        """ + Dokumente.SICHTBAR)
                .param("ich", ich)
                .query(Long.class)
                .single();
    }

    private Durchgang durchgang(UUID ich, UUID id) {
        record Zahlen(long offen, long ausgenommen, long verschoben, long geblieben, long zurueckgelegt, long nicht) {}
        Zahlen zahlen = jdbc.sql("""
                        select count(*) filter (where z.zustand = 'offen') as offen,
                               count(*) filter (where z.zustand = 'ausgenommen') as ausgenommen,
                               count(*) filter (where z.zustand = 'verschoben') as verschoben,
                               count(*) filter (where z.zustand = 'geblieben') as geblieben,
                               count(*) filter (where z.zustand = 'zurueckgelegt') as zurueckgelegt,
                               count(*) filter (where z.zustand = 'nicht_zurueck') as nicht
                        """ + SICHTBARE)
                .param("durchgang", id)
                .param("ich", ich)
                .query(Zahlen.class)
                .single();
        return jdbc.sql("select * from umsortierung where id = ?")
                .param(id)
                .query((satz, zeile) -> {
                    Phase phase = Phase.valueOf(satz.getString("zustand").toUpperCase(Locale.ROOT));
                    String grund = satz.getString("grund");
                    boolean angehalten = satz.getBoolean("angehalten");
                    // Ist auch der letzte Versuch gescheitert, geht es erst nachts oder von Hand weiter.
                    boolean steht = !angehalten
                            && (phase == Phase.LAEUFT || phase == Phase.NIMMT_ZURUECK || phase == Phase.VORBEREITUNG)
                            && !auftraege.offen(Umsortierungslauf.NAME);
                    return new Durchgang(
                            id,
                            phase,
                            angehalten || steht,
                            steht
                                    ? Text.von("umsortierung.grund.fehler")
                                    : grund == null ? null : json.readValue(grund, Text.class),
                            zeitpunkt(satz.getObject("erstellt_am", OffsetDateTime.class)),
                            zeitpunkt(satz.getObject("freigegeben_am", OffsetDateTime.class)),
                            zeitpunkt(satz.getObject("beendet_am", OffsetDateTime.class)),
                            zahlen.offen(),
                            zahlen.ausgenommen(),
                            zahlen.verschoben(),
                            zahlen.geblieben(),
                            zahlen.zurueckgelegt(),
                            zahlen.nicht());
                })
                .single();
    }

    private static @Nullable Instant zeitpunkt(@Nullable OffsetDateTime zeit) {
        return zeit == null ? null : zeit.toInstant();
    }

    /** Die Ordner der Vorschau, nach Namen. */
    @PreAuthorize(NUR_VERWALTER)
    Ordnergruppen ordner(UUID ich, Gruppierung nach, int seite) {
        String spalte = spalte(nach);
        return Zugriff.alsDienst(() -> {
            UUID durchgang = mitPhase(Phase.VORSCHAU);
            long gesamt = jdbc.sql("select count(distinct " + spalte + ")" + SICHTBARE)
                    .param("durchgang", durchgang)
                    .param("ich", ich)
                    .query(Long.class)
                    .single();
            return new Ordnergruppen(
                    gesamt,
                    jdbc.sql("select " + spalte + " as ordner, count(*) as dateien,"
                                    + " count(*) filter (where z.zustand = 'ausgenommen') as ausgenommen" + SICHTBARE
                                    + " group by " + spalte + " order by " + spalte + " limit :anzahl offset :ab")
                            .param("durchgang", durchgang)
                            .param("ich", ich)
                            .param("anzahl", ORDNER_JE_SEITE)
                            .param("ab", (long) Math.max(0, seite) * ORDNER_JE_SEITE)
                            .query(Ordnergruppe.class)
                            .list());
        });
    }

    /** Die Dateien eines Ordners der Vorschau. */
    @PreAuthorize(NUR_VERWALTER)
    Umzugsdateien dateien(UUID ich, Gruppierung nach, String ordner, int seite) {
        return Zugriff.alsDienst(
                () -> dateien(ich, mitPhase(Phase.VORSCHAU), " and " + spalte(nach) + " = :wert", ordner, seite));
    }

    /** Was in einem Durchgang nicht umgezogen oder nicht zurückgekommen ist. */
    @PreAuthorize(NUR_VERWALTER)
    Umzugsdateien gebliebene(UUID ich, UUID durchgang, int seite) {
        return Zugriff.alsDienst(() ->
                dateien(ich, durchgang, " and z.zustand in ('geblieben', 'nicht_zurueck') and :wert = ''", "", seite));
    }

    private Umzugsdateien dateien(UUID ich, UUID durchgang, String bedingung, String wert, int seite) {
        long gesamt = jdbc.sql("select count(*)" + SICHTBARE + bedingung)
                .param("durchgang", durchgang)
                .param("ich", ich)
                .param("wert", wert)
                .query(Long.class)
                .single();
        return new Umzugsdateien(
                gesamt,
                jdbc.sql("select z.*, d.nummer, d.titel" + SICHTBARE + bedingung
                                + " order by z.von_ordner, z.von_name, z.id limit :anzahl offset :ab")
                        .param("durchgang", durchgang)
                        .param("ich", ich)
                        .param("wert", wert)
                        .param("anzahl", DATEIEN_JE_SEITE)
                        .param("ab", (long) Math.max(0, seite) * DATEIEN_JE_SEITE)
                        .query((satz, zeile) -> new Umzugsdatei(
                                satz.getObject("id", UUID.class),
                                satz.getLong("nummer"),
                                satz.getString("titel"),
                                pfad(satz.getString("von_ordner"), satz.getString("von_name")),
                                pfad(satz.getString("nach_ordner"), satz.getString("nach_name")),
                                satz.getString("zustand").equals("ausgenommen"),
                                satz.getString("grund") == null
                                        ? null
                                        : Bleibegrund.valueOf(
                                                satz.getString("grund").toUpperCase(Locale.ROOT))))
                        .list());
    }

    static String pfad(String ordner, String name) {
        return ordner.isEmpty() ? name : ordner + "/" + name;
    }

    private static String spalte(Gruppierung nach) {
        return nach == Gruppierung.ALT ? "z.von_ordner" : "z.nach_ordner";
    }

    /**
     * Beginnt eine Vorschau. Eine vorhandene entfällt, aber was darin oder im letzten Durchgang ausgenommen war,
     * bleibt es.
     */
    @PreAuthorize(NUR_VERWALTER)
    void beginne(UUID ich) {
        if (bestand.quelle().isEmpty()) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("umsortierung.fehler.keinBestand"));
        }
        alsDienst(() -> {
            pruefeKeinerLaeuft();
            // Die Ausnahmen übernimmt der Lauf. Dafür bleibt die bisherige Vorschau, bis die neue sie hat.
            jdbc.sql("""
                            update umsortierung set zustand = 'zurueckgenommen', beendet_am = now()
                             where zustand in ('vorbereitung', 'vorschau')
                            """).update();
            UUID neu = jdbc.sql("insert into umsortierung (erstellt_von) values (?) returning id")
                    .param(ich)
                    .query(UUID.class)
                    .single();
            stelleEin(neu);
        });
    }

    private void pruefeKeinerLaeuft() {
        boolean laeuft = jdbc.sql(
                        "select exists (select from umsortierung where zustand in ('laeuft', 'nimmt_zurueck'))")
                .query(Boolean.class)
                .single();
        if (laeuft) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("umsortierung.fehler.laeuft"));
        }
    }

    /** Verwirft die Vorschau. Es ist noch nichts umgezogen. */
    @PreAuthorize(NUR_VERWALTER)
    void verwirf() {
        alsDienst(() -> jdbc.sql("delete from umsortierung where freigegeben_am is null")
                .update());
    }

    /**
     * Nimmt etwas aus oder wieder auf: eine Datei oder einen ganzen Ordner der Vorschau.
     *
     * @param datei {@code null} für den ganzen Ordner
     * @param ordner zählt nur ohne {@code datei}
     */
    @PreAuthorize(NUR_VERWALTER)
    void waehle(UUID ich, @Nullable UUID datei, Gruppierung nach, @Nullable String ordner, boolean ausgenommen) {
        if (datei == null && ordner == null) {
            throw new NichtGefunden();
        }
        alsDienst(() -> {
            UUID durchgang = in(Phase.VORSCHAU);
            int geaendert = jdbc.sql("update umsortierung_datei set zustand = :zustand where id in (select z.id"
                            + SICHTBARE + " and "
                            + (datei != null ? "z.id = cast(:wert as uuid)" : spalte(nach) + " = :wert") + ")")
                    .param("zustand", ausgenommen ? "ausgenommen" : "offen")
                    .param("durchgang", durchgang)
                    .param("ich", ich)
                    .param("wert", datei != null ? datei.toString() : ordner)
                    .update();
            if (geaendert == 0) {
                throw new NichtGefunden();
            }
        });
    }

    /**
     * Gibt die Vorschau als Ganzes frei. Erst danach ändert sich eine Datei.
     *
     * @param dateien so viele sollen es laut Oberfläche sein. Hat inzwischen jemand die Auswahl geändert, kommt 412
     */
    @PreAuthorize(NUR_VERWALTER)
    void gibFrei(UUID ich, UUID durchgang, long dateien) {
        if (!bestand.beschreibbar()) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("umsortierung.fehler.nurLesend"));
        }
        alsDienst(() -> {
            if (!in(Phase.VORSCHAU).equals(durchgang)
                    || durchgang(ich, durchgang).offen() != dateien) {
                throw new Abgelehnt(HttpStatus.PRECONDITION_FAILED, Text.von("umsortierung.fehler.veraltet"));
            }
            if (dateien == 0) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("umsortierung.fehler.nichts"));
            }
            // Niemand gibt etwas frei, das er nicht sieht. Die Vorschau kann ein anderer Verwalter begonnen haben.
            jdbc.sql("delete from umsortierung_datei where umsortierung_id = :durchgang and id not in (select z.id"
                            + SICHTBARE + ")")
                    .param("durchgang", durchgang)
                    .param("ich", ich)
                    .update();
            jdbc.sql("update umsortierung set zustand = 'laeuft', freigegeben_am = now() where id = ?")
                    .param(durchgang)
                    .update();
            stelleEin(durchgang);
        });
    }

    /** Die Datei, die gerade umzieht, kommt noch an. */
    @PreAuthorize(NUR_VERWALTER)
    void halteAn() {
        alsDienst(() -> {
            UUID durchgang = in(Phase.LAEUFT, Phase.NIMMT_ZURUECK);
            jdbc.sql("update umsortierung set angehalten = true, grund = null where id = ? and not angehalten")
                    .param(durchgang)
                    .update();
        });
    }

    @PreAuthorize(NUR_VERWALTER)
    void setzeFort() {
        alsDienst(() -> {
            UUID durchgang = in(Phase.LAEUFT, Phase.NIMMT_ZURUECK, Phase.VORBEREITUNG);
            jdbc.sql("update umsortierung set angehalten = false, grund = null where id = ?")
                    .param(durchgang)
                    .update();
            stelleEin(durchgang);
        });
    }

    /**
     * Bringt alle Dateien eines Durchgangs an ihren alten Ort zurück, auch wenn er noch läuft. Was beim letzten
     * Versuch nicht zurückkonnte, versucht es noch einmal.
     */
    @PreAuthorize(NUR_VERWALTER)
    void nimmZurueck(UUID durchgang) {
        if (!bestand.beschreibbar()) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("umsortierung.fehler.nurLesend"));
        }
        alsDienst(() -> {
            boolean andererLaeuft =
                    jdbc.sql("""
                            select exists (select from umsortierung
                                            where zustand in ('laeuft', 'nimmt_zurueck') and id <> ?)
                            """).param(durchgang).query(Boolean.class).single();
            if (andererLaeuft) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("umsortierung.fehler.laeuft"));
            }
            jdbc.sql("""
                            update umsortierung_datei set zustand = 'verschoben', grund = null
                             where umsortierung_id = ? and zustand = 'nicht_zurueck'
                            """).param(durchgang).update();
            // Eine Vorschau stimmte danach nicht mehr.
            jdbc.sql("delete from umsortierung where freigegeben_am is null").update();
            int geaendert = jdbc.sql("""
                            update umsortierung set zustand = 'nimmt_zurueck', angehalten = false, grund = null
                             where id = ? and zustand in ('laeuft', 'fertig', 'zurueckgenommen')
                               and freigegeben_am is not null
                            """).param(durchgang).update();
            if (geaendert == 0) {
                throw new NichtGefunden();
            }
            stelleEin(durchgang);
        });
    }

    private void stelleEin(UUID durchgang) {
        // Ein offener Auftrag sieht am Ende selbst nach, ob es weitergeht.
        if (!auftraege.offen(Umsortierungslauf.NAME)) {
            auftraege.stelleEin(Umsortierungslauf.fuer(durchgang));
        }
    }

    private UUID mitPhase(Phase phase) {
        return jdbc.sql("select id from umsortierung where zustand = ?")
                .param(phase.name().toLowerCase(Locale.ROOT))
                .query(UUID.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    private UUID in(Phase... phasen) {
        return jdbc.sql("select id from umsortierung where zustand in (:phasen) ")
                .param(
                        "phasen",
                        List.of(phasen).stream()
                                .map(phase -> phase.name().toLowerCase(Locale.ROOT))
                                .toList())
                .query(UUID.class)
                .optional()
                .orElseThrow(
                        () -> new Abgelehnt(HttpStatus.PRECONDITION_FAILED, Text.von("umsortierung.fehler.veraltet")));
    }

    private void alsDienst(Runnable arbeit) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            Umsortierungslauf.sperre(jdbc);
            arbeit.run();
            return null;
        }));
    }
}
