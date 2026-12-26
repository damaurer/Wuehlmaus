package io.github.damaurer.wuehlmaus.versand;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Versandfassung;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.postfaecher.Postausgang;
import io.github.damaurer.wuehlmaus.postfaecher.Postausgang.Absender;
import io.github.damaurer.wuehlmaus.postfaecher.Posteingang;
import io.github.damaurer.wuehlmaus.postfaecher.Posteingang.Empfangen;
import io.github.damaurer.wuehlmaus.postfaecher.Versandfehler;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * E-Mails in ihrer endgültigen Fassung. Jede gehört genau einer Person, und nur sie sieht sie. Hinaus geht eine erst nach
 * ihrer {@link Bestaetigung}.
 */
@Component
class Versandkarten {

    static final int BETREFF_HOECHSTENS = 200;
    private static final int TEXT_HOECHSTENS = 50_000;

    /** Mehr nimmt kaum ein Anbieter an. */
    private static final long ANHAENGE_HOECHSTENS = 50L * 1024 * 1024;

    private static final int LISTE_HOECHSTENS = 200;

    enum Zustand {
        /** Niemand hat sie bestätigt, oder sie ging sicher nicht hinaus */
        OFFEN,
        /** Bestätigt und gleich an der Reihe */
        WARTET,
        LAEUFT,
        GESENDET,
        /** Vielleicht ging sie hinaus. Die Wühlmaus sieht im Postfach nach und schickt sie nie von selbst noch einmal */
        UNKLAR
    }

    /**
     * @param fehler warum sie zuletzt nicht hinausging. Fehlt, sobald jemand die Karte danach geändert hat
     * @param am wann sie hinausging, bestätigt oder zuletzt geändert wurde
     * @param fassungen Ids der ausgefüllten Fassungen im Anhang
     */
    record Versandeintrag(
            UUID id,
            String absender,
            String empfaenger,
            String betreff,
            int anhaenge,
            Zustand zustand,
            @Nullable Text fehler,
            Instant am,
            List<UUID> fassungen) {}

    /**
     * @param dokument die Nummer. Fehlt, wenn die Person es oder die Fassung nicht mehr sehen darf
     * @param fassung fehlt, wenn das Original selbst mitgeht
     * @param unterschrieben mit der eigenen Unterschrift
     * @param schreiben fehlt bei allem, was kein eigenes Schreiben ist
     */
    record Versandanhang(
            @Nullable Long dokument,
            @Nullable UUID fassung,
            String name,
            long groesse,
            boolean unterschrieben,
            @Nullable Schreibenart schreiben) {}

    /**
     * @param antwortAuf die E-Mail, auf die sie antwortet
     * @param erlaubt ob das Postfach senden darf
     * @param pruefwert was genau die Person mit ihrer Bestätigung gesehen hat
     * @param kopie ob sie im Postfach unter „Gesendet“ liegt
     * @param wirdGesucht ob die Wühlmaus dort von selbst noch einmal nach ihr oder nach ihrer Kopie sieht
     * @param ergaenzt Sätze im Text, die ein Modell geschrieben hat, ohne dass die Person das verlangt hat
     */
    record Versandkarte(
            UUID id,
            UUID postfach,
            @Nullable UUID antwortAuf,
            String absender,
            String empfaenger,
            String betreff,
            String text,
            List<Versandanhang> anhaenge,
            List<Text> warnungen,
            boolean erlaubt,
            String pruefwert,
            Zustand zustand,
            @Nullable Text fehler,
            Instant am,
            boolean kopie,
            boolean wirdGesucht,
            List<String> ergaenzt) {}

    /**
     * @param dokumente die Nummern der Dokumente, die mitgehen
     * @param ergaenzt siehe {@link Versandkarte}. Was so nicht mehr im Text steht, fällt weg
     * @param fassungen Ids ausgefüllter Fassungen, die mitgehen
     */
    record Versandangaben(
            @Nullable UUID postfach,
            @Nullable UUID antwortAuf,
            @Nullable String empfaenger,
            @Nullable String betreff,
            @Nullable String text,
            @Nullable List<Long> dokumente,
            @Nullable List<String> ergaenzt,
            @Nullable List<UUID> fassungen) {}

    /**
     * Ein Anhang mit genau dem Inhalt, der gemeint ist.
     *
     * @param fassung fehlt beim Original
     */
    record Beilage(
            Dokument dokument,
            Original original,
            String name,
            @Nullable Versandfassung fassung) {}

    /** Was auf der Karte steht, ohne Warnungen. */
    record Fassung(
            UUID postfach,
            @Nullable UUID antwortAuf,
            String empfaenger,
            String betreff,
            String text,
            List<Beilage> anhaenge,
            List<String> ergaenzt) {}

    private static final TypeReference<List<Text>> TEXTE = new TypeReference<>() {};

    /** Die jüngste Sendung sagt, wie es um die Karte steht. */
    private static final String ABFRAGE = """
            select k.*, q.name as absender, s.zustand, s.kopie_am is not null as kopie,
                   s.nachsehen_am is not null as wird_gesucht, p.senden_erlaubt, versand_pruefwert(k.id) as pruefwert,
                   case when s.beendet_am >= k.geaendert_am then s.fehler end as fehler,
                   (select count(*) from versandanhang a where a.karte_id = k.id) as anhaenge,
                   array(select a.fassung_id from versandanhang a
                          where a.karte_id = k.id and a.fassung_id is not null order by a.nr) as fassungen,
                   greatest(k.geaendert_am, s.bestaetigt_am, s.uebergabe_am) as am
              from versandkarte k join quelle q on q.id = k.postfach_id join postfach p on p.id = k.postfach_id
              left join lateral (select * from sendung where karte_id = k.id order by bestaetigt_am desc limit 1) s on true
             where k.person_id = :ich
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final JsonMapper json;
    private final Dokumente dokumente;
    private final Originale originale;
    private final Faktenauskunft fakten;
    private final Postausgang postausgang;
    private final Posteingang posteingang;
    private final Fassungen fassungen;
    private final List<Anhangpruefung> pruefungen;

    Versandkarten(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            JsonMapper json,
            Dokumente dokumente,
            Originale originale,
            Faktenauskunft fakten,
            Postausgang postausgang,
            Posteingang posteingang,
            Fassungen fassungen,
            List<Anhangpruefung> pruefungen) {
        this.fassungen = fassungen;
        this.pruefungen = pruefungen;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.json = json;
        this.dokumente = dokumente;
        this.originale = originale;
        this.fakten = fakten;
        this.postausgang = postausgang;
        this.posteingang = posteingang;
    }

    /** Offene zuerst, danach die neuesten. */
    List<Versandeintrag> alle(UUID ich) {
        return Zugriff.alsDienst(() -> jdbc.sql(ABFRAGE + """
                                 order by coalesce(s.zustand, 'gescheitert') = 'gesendet', am desc limit :hoechstens
                                """)
                .param("ich", ich)
                .param("hoechstens", LISTE_HOECHSTENS)
                .query((satz, nr) -> eintrag(satz))
                .list());
    }

    /** Womit die Person ein Dokument verschickt hat oder gerade verschickt. */
    List<Versandeintrag> zuDokument(UUID ich, long nummer) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        return Zugriff.alsDienst(() -> jdbc.sql(ABFRAGE + """
                                 and s.zustand <> 'gescheitert' and exists (
                                   select from versandanhang a where a.karte_id = k.id and a.dokument_id = :dokument)
                                 order by am desc
                                """)
                .param("ich", ich)
                .param("dokument", dokument)
                .query((satz, nr) -> eintrag(satz))
                .list());
    }

    Versandkarte finde(UUID ich, UUID id) {
        List<Versandanhang> anhaenge = jdbc.sql("""
                        select case when a.fassung_id is null or f.id is not null then d.nummer end as nummer, a.fassung_id,
                               a.name, a.groesse, coalesce(f.unterschrieben, false) as unterschrieben, f.schreiben
                          from versandanhang a left join dokument d on d.id = a.dokument_id
                          left join datei f on f.id = a.fassung_id
                         where a.karte_id = ? order by a.nr
                        """)
                .param(id)
                .query((satz, nr) -> new Versandanhang(
                        satz.getObject("nummer", Long.class),
                        satz.getObject("fassung_id", UUID.class),
                        satz.getString("name"),
                        satz.getLong("groesse"),
                        satz.getBoolean("unterschrieben"),
                        Schreibenart.aus(satz.getString("schreiben"))))
                .list();
        return Zugriff.alsDienst(() -> jdbc.sql(ABFRAGE + " and k.id = :id")
                .param("ich", ich)
                .param("id", id)
                .query((satz, nr) -> new Versandkarte(
                        satz.getObject("id", UUID.class),
                        satz.getObject("postfach_id", UUID.class),
                        satz.getObject("antwort_auf", UUID.class),
                        satz.getString("absender"),
                        satz.getString("empfaenger"),
                        satz.getString("betreff"),
                        satz.getString("text"),
                        anhaenge,
                        json.readValue(satz.getString("warnungen"), TEXTE),
                        satz.getBoolean("senden_erlaubt"),
                        satz.getString("pruefwert"),
                        zustand(satz),
                        fehler(satz),
                        satz.getObject("am", OffsetDateTime.class).toInstant(),
                        satz.getBoolean("kopie"),
                        satz.getBoolean("wird_gesucht"),
                        List.of((String[]) satz.getArray("ergaenzt").getArray())))
                .optional()
                .orElseThrow(NichtGefunden::new));
    }

    UUID lege(UUID ich, Versandangaben angaben) {
        return speichere(ich, null, null, fassung(ich, angaben));
    }

    /** @param id die der neuen Karte */
    UUID lege(UUID ich, UUID id, Versandangaben angaben) {
        return speichere(ich, id, true, null, fassung(ich, angaben));
    }

    /** Wirft {@link Abgelehnt}, wenn sich damit keine Karte anlegen lässt. */
    void pruefe(UUID ich, Versandangaben angaben) {
        fassung(ich, angaben);
    }

    /** Danach gilt keine frühere Bestätigung mehr. */
    void aendere(UUID ich, UUID id, Versandangaben angaben) {
        pruefeOffen(finde(ich, id));
        speichere(ich, id, null, fassung(ich, ohneVerschwundene(ich, angaben)));
    }

    void verwirf(UUID ich, UUID id) throws IOException, InterruptedException {
        pruefeOffen(finde(ich, id));
        int weg = Zugriff.alsDienst(() -> jdbc.sql("""
                        delete from versandkarte k where id = ? and person_id = ? and not exists (
                          select from sendung s where s.karte_id = k.id and s.zustand <> 'gescheitert')
                        """).params(id, ich).update());
        if (weg > 0) {
            fassungen.verwirfEntwuerfe(ich, id);
        }
    }

    static void pruefeOffen(Versandkarte karte) {
        if (karte.zustand() != Zustand.OFFEN) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("versand.fehler.schonBestaetigt"));
        }
    }

    /**
     * Prüft Anhänge und Warnungen noch einmal so, wie sie jetzt sind.
     *
     * @return ob sich dabei etwas geändert hat. Dann muss die Person es erst sehen
     */
    boolean frischeAuf(UUID ich, Versandkarte karte, Fassung jetzt) {
        speichere(ich, karte.id(), karte.pruefwert(), jetzt);
        return !finde(ich, karte.id()).pruefwert().equals(karte.pruefwert());
    }

    /** Die Karte mit ihren Anhängen, wie sie jetzt im Archiv liegen. */
    Fassung fassung(UUID ich, Versandkarte karte) {
        List<Long> nummern = new ArrayList<>();
        List<UUID> ausgefuellte = new ArrayList<>();
        for (Versandanhang anhang : karte.anhaenge()) {
            if (anhang.dokument() == null) {
                throw anhangFehlt(anhang.name());
            }
            if (anhang.fassung() == null) {
                nummern.add(anhang.dokument());
            } else {
                ausgefuellte.add(anhang.fassung());
            }
        }
        return fassung(
                ich,
                ohneVerschwundene(
                        ich,
                        new Versandangaben(
                                karte.postfach(),
                                karte.antwortAuf(),
                                karte.empfaenger(),
                                karte.betreff(),
                                karte.text(),
                                nummern,
                                karte.ergaenzt(),
                                ausgefuellte)));
    }

    /** Ist die beantwortete E-Mail inzwischen gelöscht, wird daraus eine gewöhnliche, und die Person sieht es. */
    private Versandangaben ohneVerschwundene(UUID ich, Versandangaben angaben) {
        return angaben.antwortAuf() == null
                        || posteingang.finde(ich, angaben.antwortAuf()).isPresent()
                ? angaben
                : new Versandangaben(
                        angaben.postfach(),
                        null,
                        angaben.empfaenger(),
                        angaben.betreff(),
                        angaben.text(),
                        angaben.dokumente(),
                        angaben.ergaenzt(),
                        angaben.fassungen());
    }

    private Fassung fassung(UUID ich, Versandangaben angaben) {
        UUID postfach = angaben.postfach();
        if (postfach == null) {
            throw passtNicht(Text.von("versand.fehler.postfach"));
        }
        Absender absender =
                Zugriff.alsDienst(() -> postausgang.absender(ich, postfach)).orElseThrow(NichtGefunden::new);
        if (!absender.erlaubt()) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Postausgang.text(Versandfehler.NICHT_ERLAUBT));
        }
        String empfaenger = Postausgang.adresse(angaben.empfaenger())
                .orElseThrow(() -> passtNicht(Text.von("versand.fehler.adresse")));
        String betreff = angaben.betreff() == null
                ? ""
                : angaben.betreff().replaceAll("[\\s\\p{Cc}\\p{Z}]+", " ").strip();
        if (betreff.isEmpty() || betreff.length() > BETREFF_HOECHSTENS) {
            throw passtNicht(Text.von("versand.fehler.betreff", "hoechstens", BETREFF_HOECHSTENS));
        }
        String text = angaben.text() == null
                ? ""
                : angaben.text()
                        .replaceAll("\\R", "\n")
                        .replaceAll("[\\p{Cc}&&[^\\n\\t]]", "")
                        .strip();
        if (text.isEmpty() || text.length() > TEXT_HOECHSTENS) {
            throw passtNicht(Text.von("versand.fehler.text", "hoechstens", TEXT_HOECHSTENS));
        }
        if (angaben.antwortAuf() != null) {
            Empfangen gefragt = posteingang.finde(ich, angaben.antwortAuf()).orElseThrow(NichtGefunden::new);
            if (!gefragt.postfach().equals(postfach)) {
                throw passtNicht(Text.von("versand.fehler.anderesPostfach"));
            }
        }
        List<String> ergaenzt = angaben.ergaenzt() == null
                ? List.of()
                : angaben.ergaenzt().stream()
                        .filter(satz -> !satz.isBlank() && text.contains(satz))
                        .distinct()
                        .toList();
        return new Fassung(postfach, angaben.antwortAuf(), empfaenger, betreff, text, beilagen(ich, angaben), ergaenzt);
    }

    private List<Beilage> beilagen(UUID ich, Versandangaben angaben) {
        List<Beilage> beilagen = new ArrayList<>();
        long gesamt = 0;
        for (UUID id : angaben.fassungen() == null
                ? List.<UUID>of()
                : angaben.fassungen().stream().distinct().toList()) {
            Versandfassung fassung = fassungen.zumVersand(ich, id).orElseThrow(NichtGefunden::new);
            gesamt += fassung.datei().groesse();
            beilagen.add(new Beilage(fassung.dokument(), fassung.datei(), fassung.name(), fassung));
        }
        for (long nummer : angaben.dokumente() == null
                ? List.<Long>of()
                : angaben.dokumente().stream().distinct().toList()) {
            Dokument dokument = dokumente.finde(ich, nummer);
            Original original = originale.zu(dokument.id()).stream()
                    .findFirst()
                    .orElseThrow(() -> passtNicht(Text.von("versand.fehler.ohneDatei", "titel", dokument.titel())));
            gesamt += original.groesse();
            beilagen.add(new Beilage(dokument, original, original.name(), null));
        }
        if (gesamt > ANHAENGE_HOECHSTENS) {
            throw passtNicht(Text.von("versand.fehler.anhaengeZuGross", "mb", ANHAENGE_HOECHSTENS / 1024 / 1024));
        }
        return beilagen;
    }

    /** Was über „Senden“ steht, damit es niemand übersieht. */
    private List<Text> warnungen(UUID ich, Fassung fassung) {
        List<Text> warnungen = new ArrayList<>();
        String empfaenger = fassung.empfaenger();
        for (Beilage beilage : fassung.anhaenge()) {
            if (beilage.fassung() != null) {
                for (Anhangpruefung pruefung : pruefungen) {
                    warnungen.addAll(pruefung.warnungen(ich, empfaenger, beilage.fassung()));
                }
            }
        }
        Empfangen gefragt = fassung.antwortAuf() == null
                ? null
                : posteingang.finde(ich, fassung.antwortAuf()).orElse(null);
        if (gefragt != null && gefragt.adresse() != null && !gefragt.adresse().equalsIgnoreCase(empfaenger)) {
            warnungen.add(Text.von("versand.warnung.andereAdresse", "adresse", gefragt.adresse()));
        }
        if (!bekannt(ich, empfaenger)) {
            warnungen.add(Text.von("versand.warnung.unbekannt", "adresse", empfaenger));
        }
        if (gefragt != null
                && (gefragt.nachrichtId() == null
                        || !Antwortbetreff.gleicherVerlauf(gefragt.betreff(), fassung.betreff()))) {
            warnungen.add(
                    gefragt.nachrichtId() == null
                            ? Text.von("versand.warnung.ohneVerlauf")
                            : Text.von("versand.warnung.andererBetreff"));
        }
        for (String satz : fassung.ergaenzt()) {
            warnungen.add(Text.von("versand.warnung.ergaenzt", "satz", satz));
        }
        for (Beilage beilage : fassung.anhaenge()) {
            boolean beschraenkt = jdbc.sql("select beschraenkt from dokument where id = ?")
                    .param(beilage.dokument().id())
                    .query(Boolean.class)
                    .single();
            if (beschraenkt) {
                warnungen.add(Text.von(
                        "versand.warnung.beschraenkt",
                        "titel",
                        beilage.dokument().titel()));
            }
        }
        for (var fund : fakten.imText(ich, fassung.betreff() + "\n" + fassung.text())) {
            warnungen.add(Text.von("versand.warnung.angabe", "was", fund.was(), "wert", fund.wert()));
        }
        return warnungen;
    }

    private boolean bekannt(UUID ich, String adresse) {
        return Zugriff.alsDienst(() -> postausgang.bekannt(ich, adresse)
                || jdbc.sql("""
                                select exists (
                                  select from sendung s join versandkarte k on k.id = s.karte_id
                                   where k.person_id = ? and lower(k.empfaenger) = lower(?) and s.zustand = 'gesendet')
                                """).params(ich, adresse).query(Boolean.class).single());
    }

    /**
     * @param id {@code null} für eine neue
     * @param bisher so muss die Karte noch aussehen. {@code null}, wenn es darauf nicht ankommt
     */
    private UUID speichere(UUID ich, @Nullable UUID id, @Nullable String bisher, Fassung fassung) {
        return speichere(ich, id == null ? UUID.randomUUID() : id, id == null, bisher, fassung);
    }

    private UUID speichere(UUID ich, UUID id, boolean neu, @Nullable String bisher, Fassung fassung) {
        String warnungen = json.writeValueAsString(warnungen(ich, fassung));
        return Zugriff.alsDienst(() -> transaktion.execute(status -> {
            var angaben = jdbc.sql(neu ? """
                            insert into versandkarte (id, person_id, postfach_id, antwort_auf, empfaenger, betreff, text, ergaenzt,
                                                      warnungen)
                            values (:id, :ich, :postfach, cast(:antwortAuf as uuid), :empfaenger, :betreff, :text,
                                    :ergaenzt, :warnungen::jsonb)
                            returning id
                            """ : """
                            update versandkarte k
                               set postfach_id = :postfach, antwort_auf = :antwortAuf, empfaenger = :empfaenger,
                                   betreff = :betreff, text = :text, ergaenzt = :ergaenzt, warnungen = :warnungen::jsonb,
                                   geaendert_am = now()
                             where id = :id and person_id = :ich
                               and (cast(:bisher as text) is null or :bisher = versand_pruefwert(id)) and not exists (
                               select from sendung s where s.karte_id = k.id and s.zustand <> 'gescheitert')
                            returning id
                            """)
                    .param("id", id)
                    .param("ich", ich)
                    .param("postfach", fassung.postfach())
                    .param("antwortAuf", fassung.antwortAuf())
                    .param("empfaenger", fassung.empfaenger())
                    .param("betreff", fassung.betreff())
                    .param("text", fassung.text())
                    .param("ergaenzt", fassung.ergaenzt().toArray(String[]::new))
                    .param("warnungen", warnungen);
            UUID karte = (neu ? angaben : angaben.param("bisher", bisher))
                    .query(UUID.class)
                    .optional()
                    .orElseThrow(() -> veraendert());
            jdbc.sql("delete from versandanhang where karte_id = ?")
                    .param(karte)
                    .update();
            int nr = 0;
            for (Beilage beilage : fassung.anhaenge()) {
                jdbc.sql("""
                                insert into versandanhang (karte_id, dokument_id, nr, name, sha256, groesse, fassung_id)
                                values (?, ?, ?, ?, decode(?, 'hex'), ?, ?)
                                """)
                        .params(
                                karte,
                                beilage.dokument().id(),
                                ++nr,
                                beilage.name(),
                                beilage.original().pruefsumme().sha256(),
                                beilage.original().groesse(),
                                beilage.fassung() == null
                                        ? null
                                        : beilage.fassung().id())
                        .update();
            }
            return karte;
        }));
    }

    static Abgelehnt veraendert() {
        return new Abgelehnt(HttpStatus.CONFLICT, Text.von("versand.fehler.geaendert"));
    }

    static Abgelehnt anhangFehlt(String name) {
        return new Abgelehnt(HttpStatus.CONFLICT, Text.von("versand.fehler.anhangFehlt", "name", name));
    }

    private static Versandeintrag eintrag(ResultSet satz) throws SQLException {
        return new Versandeintrag(
                satz.getObject("id", UUID.class),
                satz.getString("absender"),
                satz.getString("empfaenger"),
                satz.getString("betreff"),
                satz.getInt("anhaenge"),
                zustand(satz),
                fehler(satz),
                satz.getObject("am", OffsetDateTime.class).toInstant(),
                List.of((UUID[]) satz.getArray("fassungen").getArray()));
    }

    private static Zustand zustand(ResultSet satz) throws SQLException {
        String gespeichert = satz.getString("zustand");
        return gespeichert == null || gespeichert.equals("gescheitert")
                ? Zustand.OFFEN
                : Zustand.valueOf(gespeichert.toUpperCase(Locale.ROOT));
    }

    private static @Nullable Text fehler(ResultSet satz) throws SQLException {
        String gespeichert = satz.getString("fehler");
        return gespeichert == null ? null : Postausgang.text(Versandfehler.aus(gespeichert));
    }

    private static Abgelehnt passtNicht(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
