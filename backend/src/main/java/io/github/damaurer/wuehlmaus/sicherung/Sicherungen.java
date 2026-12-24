package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.einrichtung.Geraetebefehle;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsziel.Lage;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsziel.Zustand;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Einstellung und Verlauf der Sicherung, und wann sie eine Warnung braucht. */
@Component
public class Sicherungen {

    /**
     * @param zustand des Ziels, {@code text} erklärt ihn
     * @param zeile für die {@code .env}
     * @param befehle im Ordner {@code deploy} des Geräts, in dieser Reihenfolge
     * @param einrichtbar ob der Verwalter das Ziel jetzt bestätigen kann
     * @param warnung was nicht stimmt, auch wenn gerade eine Sicherung läuft
     */
    record Sicherungslage(
            Zustand zustand,
            Text text,
            @Nullable String ordner,
            boolean selberDatentraeger,
            @Nullable String zeile,
            List<String> befehle,
            boolean einrichtbar,
            boolean laeuft,
            @Nullable Instant letzte,
            long dateien,
            @Nullable Text warnung) {}

    /** Als Zeile in der Tabelle {@code einstellung}. */
    record Eingerichtet(UUID kennung, Instant seit) {}

    record Versuch(
            Instant beendet, boolean gelungen, @Nullable Text grund, long dateien, long fehlende) {}

    /** @param seit wann es nötig wurde */
    record Warnung(Text text, Instant seit) {}

    /** So lange darf die letzte gelungene zurückliegen. */
    static final Duration HOECHSTALTER = Duration.ofDays(3);

    private static final String NUR_VERWALTER = "hasRole('VERWALTER')";
    private static final String SCHLUESSEL = "sicherung";
    private static final Duration GEDULD = Duration.ofSeconds(5);
    private static final String BEISPIEL = "/mnt/sicherung/wuehlmaus";
    private static final int AUFHEBEN_TAGE = 400;

    private final Sicherungsziel ziel;
    private final Auftraege auftraege;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock uhr;
    private final TransactionTemplate transaktion;
    private final String ordner;

    /** @param ordner so wie er auf dem Gerät heißt */
    Sicherungen(
            Sicherungsziel ziel,
            Auftraege auftraege,
            JdbcClient jdbc,
            JsonMapper json,
            Clock uhr,
            TransactionTemplate transaktion,
            @Value("${wuehlmaus.auf-dem-geraet.sicherung}") String ordner) {
        this.ziel = ziel;
        this.auftraege = auftraege;
        this.jdbc = jdbc;
        this.json = json;
        this.uhr = uhr;
        this.transaktion = transaktion;
        this.ordner = Geraetebefehle.nurOrdner(ordner);
    }

    @PreAuthorize(NUR_VERWALTER)
    Sicherungslage lage() {
        Optional<Eingerichtet> eingerichtet = Zugriff.alsDienst(this::eingerichtet);
        Lage lage = ziel.pruefe(eingerichtet.map(Eingerichtet::kennung), GEDULD);
        return Zugriff.alsDienst(() -> {
            Optional<Versuch> gelungen = letzterVersuch(true);
            return new Sicherungslage(
                    lage.zustand(),
                    lage.zustand().text(),
                    ordner.isEmpty() ? null : ordner,
                    lage.selberDatentraeger(),
                    zeile(lage.zustand()),
                    befehle(lage.zustand()),
                    einrichtbar(lage.zustand()),
                    auftraege.faellig(SicherungErstellen.NAME),
                    gelungen.map(Versuch::beendet).orElse(null),
                    gelungen.map(Versuch::dateien).orElse(0L),
                    eingerichtet.isEmpty() ? null : warnung().map(Warnung::text).orElse(null));
        });
    }

    /** Bestätigt den Ordner und beginnt sofort mit der ersten Sicherung. */
    @PreAuthorize(NUR_VERWALTER)
    void richteEin() {
        Eingerichtet bisher = Zugriff.alsDienst(this::eingerichtet).orElse(null);
        Eingerichtet neu = bisher == null ? new Eingerichtet(UUID.randomUUID(), uhr.instant()) : bisher;
        Zustand zustand =
                ziel.eingestellt() ? ziel.richteEin(neu.kennung(), GEDULD).zustand() : Zustand.KEINES;
        if (zustand != Zustand.BEREIT) {
            throw new Abgelehnt(HttpStatus.CONFLICT, zustand.text());
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            jdbc.sql("insert into einstellung (schluessel, wert) values (?, ?::jsonb) on conflict do nothing")
                    .params(SCHLUESSEL, json.writeValueAsString(neu))
                    .update();
            stelleEin();
            return null;
        }));
    }

    /** Läuft schon eine, ändert sich nichts. */
    @PreAuthorize(NUR_VERWALTER)
    void beginne() {
        Zugriff.alsDienst(() -> {
            if (eingerichtet().isEmpty()) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("sicherung.nichtEingerichtet"));
            }
            stelleEin();
            return null;
        });
    }

    /** Was an der Sicherung fehlt. Fragt nur die Datenbank, nicht das Ziel. Nur in {@code Zugriff.alsDienst}. */
    public Optional<Text> hinweis() {
        return warnung().map(Warnung::text);
    }

    Optional<Warnung> warnung() {
        Eingerichtet eingerichtet = eingerichtet().orElse(null);
        if (eingerichtet == null) {
            return Optional.of(new Warnung(Text.von("sicherung.nichtEingerichtet"), Instant.EPOCH));
        }
        Instant jetzt = uhr.instant();
        Optional<Versuch> gelungen = letzterVersuch(true);
        Versuch letzter = letzterVersuch(false).orElse(null);
        if (letzter != null && !letzter.gelungen()) {
            Text grund = letzter.grund();
            return Optional.of(new Warnung(Text.von("sicherung.gescheitert").dann(grund), letzter.beendet()));
        }
        Instant zuletzt = gelungen.map(Versuch::beendet).orElse(eingerichtet.seit());
        Duration alter = Duration.between(zuletzt, jetzt);
        if (alter.compareTo(HOECHSTALTER) > 0) {
            return Optional.of(new Warnung(
                    Text.von("sicherung.veraltet", "tage", alter.toDays()),
                    // Jeden Tag von Neuem, solange es dabei bleibt
                    zuletzt.plus(Duration.ofDays(alter.toDays()))));
        }
        return gelungen.filter(versuch -> versuch.fehlende() > 0)
                .map(versuch -> new Warnung(
                        Text.von("sicherung.dateienFehlen", "anzahl", versuch.fehlende()), versuch.beendet()));
    }

    Optional<Eingerichtet> eingerichtet() {
        if (!ziel.eingestellt()) {
            return Optional.empty();
        }
        return jdbc.sql("select wert from einstellung where schluessel = ?")
                .param(SCHLUESSEL)
                .query(String.class)
                .optional()
                .map(wert -> json.readValue(wert, Eingerichtet.class));
    }

    Optional<Versuch> letzterVersuch(boolean nurGelungene) {
        return jdbc.sql("""
                        select beendet_am, gelungen, grund, dateien, fehlende from sicherung
                         where gelungen or not ? order by beendet_am desc limit 1
                        """)
                .param(nurGelungene)
                .query((satz, nummer) -> new Versuch(
                        satz.getObject("beendet_am", OffsetDateTime.class).toInstant(),
                        satz.getBoolean("gelungen"),
                        satz.getString("grund") == null ? null : json.readValue(satz.getString("grund"), Text.class),
                        satz.getLong("dateien"),
                        satz.getLong("fehlende")))
                .optional();
    }

    void vermerke(Instant begonnen, @Nullable Text grund, long dateien, long fehlende) {
        OffsetDateTime jetzt = uhr.instant().atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                        insert into sicherung (begonnen_am, beendet_am, gelungen, grund, dateien, fehlende)
                        values (:begonnen, :beendet, :gelungen, :grund::jsonb, :dateien, :fehlende)
                        """)
                .param("begonnen", begonnen.atOffset(ZoneOffset.UTC))
                .param("beendet", jetzt)
                .param("gelungen", grund == null)
                .param("grund", grund == null ? null : json.writeValueAsString(grund), Types.VARCHAR)
                .param("dateien", dateien)
                .param("fehlende", fehlende)
                .update();
        jdbc.sql("delete from sicherung where beendet_am < ?")
                .param(jetzt.minusDays(AUFHEBEN_TAGE))
                .update();
    }

    private void stelleEin() {
        if (!auftraege.faellig(SicherungErstellen.NAME)) {
            auftraege.stelleEin(NeuerAuftrag.fuer(SicherungErstellen.NAME));
        }
    }

    private static boolean einrichtbar(Zustand zustand) {
        return zustand == Zustand.NEU || zustand == Zustand.KENNZEICHEN_FEHLT;
    }

    private @Nullable String zeile(Zustand zustand) {
        if (zustand == Zustand.KEINES) {
            return "WUEHLMAUS_SICHERUNG=" + BEISPIEL;
        }
        boolean inOrdnung = zustand == Zustand.BEREIT || zustand == Zustand.NEU;
        return inOrdnung || ordner.isEmpty() ? null : "WUEHLMAUS_SICHERUNG=" + ordner;
    }

    private List<String> befehle(Zustand zustand) {
        return switch (zustand) {
            case KEINES ->
                List.of("sudo mkdir -p " + BEISPIEL, Geraetebefehle.gibRechte(BEISPIEL), Geraetebefehle.STARTE);
            case KEINE_RECHTE -> ordner.isEmpty() ? List.of() : List.of(Geraetebefehle.gibRechte(ordner));
            // Eine später eingehängte Freigabe sieht das Backend erst nach einem Neustart.
            case NICHT_DA, KENNZEICHEN_FEHLT -> List.of(Geraetebefehle.STARTE_BACKEND_NEU);
            case NEU, FREMD, IST_DIE_ABLAGE, ANTWORTET_NICHT, BEREIT -> List.of();
        };
    }
}
