package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.modelle.Weckspeicher.Versuch;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Was der Verwalter am Wecken des LLM-PCs einstellen kann. Wechselt selbst zu {@code Zugriff.alsDienst}. */
@Component
class Weckeinstellungen {

    private static final String NUR_VERWALTER = "hasRole('VERWALTER')";
    private static final Pattern TRENNER = Pattern.compile("[:.\\-\\s]");
    private static final Pattern ZWOELF_ZIFFERN = Pattern.compile("[0-9a-f]{12}");
    private static final int MINUTEN_HOECHSTENS = 15;
    private static final int NACHLAUF_HOECHSTENS = 240;
    private static final int DOKUMENTE_HOECHSTENS = 10_000;

    /**
     * @param moeglich es ist ein LLM im Heimnetz eingestellt, nur das lässt sich wecken
     * @param weckerDa der Container „Wecker“ antwortet
     * @param letzter der letzte Versuch, auch einer, der noch läuft
     * @param programm fehlt, solange niemand das Programm für den PC heruntergeladen hat
     */
    record Weckuebersicht(
            boolean moeglich,
            boolean weckerDa,
            @Nullable Weckangaben angaben,
            @Nullable Versuch letzter,
            @Nullable Programm programm) {}

    /** @param zuletzt da hat es sich gemeldet. Fehlt, wenn es das seit dem Start des Backends nicht tat */
    record Programm(@Nullable Instant zuletzt) {}

    /**
     * Uhrzeiten wie 18:00.
     *
     * @param abDokumenten fehlt zusammen mit {@code taeglichUm}, wenn wartende Arbeit nicht wecken soll
     * @param ruheVon fehlt zusammen mit {@code ruheBis}, wenn es keine Ruhezeit gibt
     * @param nachlaufMinuten beim Speichern freiwillig
     */
    record Weckangaben(
            String mac,
            int hoechstensMinuten,
            @Nullable Integer abDokumenten,
            @Nullable String taeglichUm,
            @Nullable String ruheVon,
            @Nullable String ruheBis,
            @Nullable Integer nachlaufMinuten) {}

    private final Weckspeicher speicher;
    private final Speicher llm;
    private final Weckdienst weckdienst;
    private final Wachhalten wachhalten;
    private final Wecksignal signal;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Weckeinstellungen(
            Weckspeicher speicher,
            Speicher llm,
            Weckdienst weckdienst,
            Wachhalten wachhalten,
            Wecksignal signal,
            JdbcClient jdbc,
            TransactionTemplate transaktion) {
        this.speicher = speicher;
        this.llm = llm;
        this.weckdienst = weckdienst;
        this.wachhalten = wachhalten;
        this.signal = signal;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    @PreAuthorize(NUR_VERWALTER)
    Weckuebersicht uebersicht() {
        return new Weckuebersicht(
                Zugriff.alsDienst(this::moeglich),
                signal.moeglich(),
                Zugriff.alsDienst(speicher::lies)
                        .map(Weckeinstellungen::angaben)
                        .orElse(null),
                weckdienst.letzter(),
                Zugriff.alsDienst(speicher::programm).isEmpty() ? null : new Programm(wachhalten.gemeldet()));
    }

    /** Ob der Container läuft, spielt beim Speichern keine Rolle, das zeigt der Test. */
    @PreAuthorize(NUR_VERWALTER)
    void speichere(UUID ich, Weckangaben angaben) {
        Weckeinstellung neu = pruefe(angaben);
        aendere(() -> {
            if (!moeglich()) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("llmPc.fehler.ohneLlm"));
            }
            speicher.schreibe(neu);
            protokolliere(ich, "wecken_eingestellt");
        });
    }

    @PreAuthorize(NUR_VERWALTER)
    void entferne(UUID ich) {
        aendere(() -> {
            speicher.lies().orElseThrow(NichtGefunden::new);
            speicher.loesche();
            protokolliere(ich, "wecken_entfernt");
        });
    }

    /** @return womit sich das Programm auf dem PC meldet, danach nirgends mehr nachzulesen. Ein früheres gilt nicht mehr */
    @PreAuthorize(NUR_VERWALTER)
    String gibProgrammAus(UUID ich) {
        String schluessel = Wachhalten.neuerSchluessel();
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            llm.sperre();
            speicher.lies().orElseThrow(NichtGefunden::new);
            speicher.schreibeProgramm(Wachhalten.kennung(schluessel));
            protokolliere(ich, "wecken_programm");
            return null;
        }));
        wachhalten.neuesProgramm();
        return schluessel;
    }

    /** Beginnt einen Versuch. Wie weit er ist, steht in {@link #uebersicht()}. */
    @PreAuthorize(NUR_VERWALTER)
    void teste() {
        weckdienst.teste();
    }

    private boolean moeglich() {
        return llm.lies().filter(e -> !e.ausserhalbBestaetigt()).isPresent();
    }

    private void aendere(Runnable arbeit) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            llm.sperre();
            arbeit.run();
            return null;
        }));
        weckdienst.neuEingestellt();
    }

    private void protokolliere(UUID ich, String art) {
        jdbc.sql("insert into protokoll (person_id, art) values (?, ?)")
                .params(ich, art)
                .update();
    }

    static Weckeinstellung pruefe(Weckangaben angaben) {
        String mac = mac(angaben.mac());
        if (angaben.hoechstensMinuten() < 1 || angaben.hoechstensMinuten() > MINUTEN_HOECHSTENS) {
            throw passtNicht(Text.von("llmPc.fehler.minuten", "hoechstens", MINUTEN_HOECHSTENS));
        }
        Integer ab = angaben.abDokumenten();
        if (ab != null && (ab < 1 || ab > DOKUMENTE_HOECHSTENS)) {
            throw passtNicht(Text.von("llmPc.fehler.dokumente", "hoechstens", DOKUMENTE_HOECHSTENS));
        }
        Integer nachlauf = angaben.nachlaufMinuten();
        if (nachlauf != null && (nachlauf < 1 || nachlauf > NACHLAUF_HOECHSTENS)) {
            throw passtNicht(Text.von("llmPc.fehler.nachlauf", "hoechstens", NACHLAUF_HOECHSTENS));
        }
        LocalTime taeglichUm = uhrzeit(angaben.taeglichUm());
        LocalTime ruheVon = uhrzeit(angaben.ruheVon());
        LocalTime ruheBis = uhrzeit(angaben.ruheBis());
        if ((ab == null) != (taeglichUm == null)) {
            throw passtNicht(Text.von("llmPc.fehler.aufgabenUnvollstaendig"));
        }
        if ((ruheVon == null) != (ruheBis == null) || ruheVon != null && ruheVon.equals(ruheBis)) {
            throw passtNicht(Text.von("llmPc.fehler.ruhezeit"));
        }
        Weckeinstellung neu =
                new Weckeinstellung(mac, angaben.hoechstensMinuten(), ab, taeglichUm, ruheVon, ruheBis, nachlauf);
        if (taeglichUm != null && neu.ruht(taeglichUm)) {
            throw passtNicht(Text.von("llmPc.fehler.terminInRuhezeit"));
        }
        return neu;
    }

    /** Nimmt sie so, wie Windows, Linux, macOS oder der Router sie anzeigen. */
    private static String mac(@Nullable String eingabe) {
        String ziffern =
                eingabe == null ? "" : TRENNER.matcher(eingabe).replaceAll("").toLowerCase(Locale.ROOT);
        if (!ZWOELF_ZIFFERN.matcher(ziffern).matches()
                || ziffern.equals("000000000000")
                // Adressen für mehrere Empfänger, auch die für alle, gehören keiner Netzwerkkarte.
                || (Integer.parseInt(ziffern.substring(0, 2), 16) & 1) == 1) {
            throw passtNicht(Text.von("llmPc.fehler.mac"));
        }
        return ziffern.replaceAll("..(?!$)", "$0:");
    }

    private static @Nullable LocalTime uhrzeit(@Nullable String eingabe) {
        if (eingabe == null || eingabe.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(eingabe.strip()).withSecond(0).withNano(0);
        } catch (DateTimeParseException e) {
            throw passtNicht(Text.von("llmPc.fehler.uhrzeit"));
        }
    }

    private static Weckangaben angaben(Weckeinstellung e) {
        return new Weckangaben(
                e.mac(),
                e.hoechstensMinuten(),
                e.abDokumenten(),
                text(e.taeglichUm()),
                text(e.ruheVon()),
                text(e.ruheBis()),
                (int) e.nachlauf().toMinutes());
    }

    private static @Nullable String text(@Nullable LocalTime zeit) {
        return zeit == null ? null : zeit.toString();
    }

    private static Abgelehnt passtNicht(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
