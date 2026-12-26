package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Die Tabellen {@code formular} und {@code formularfeld}. Es gelten die Rechte des Aufrufers. */
@Component
class Formulare {

    /**
     * @param datei Prüfsumme der Datei, zu der die Nummern der Felder gehören
     * @param zugeordnet steht fest, was in welches Feld gehört
     * @param angaben Nummern der Felder und was hineingehört. Bis alles zugeordnet ist, nur ungeprüft vom LLM
     */
    record Formular(
            UUID dokument,
            Pruefsumme datei,
            boolean zugeordnet,
            Formularinhalt inhalt,
            Map<Integer, Formularangabe> angaben) {

        /** Felder, um die es hier geht. Alles andere entscheidet die Person selbst. */
        List<Formularfeld> leereTextfelder() {
            return inhalt.felder().stream()
                    .filter(feld -> feld.art() == Feldart.TEXT && feld.eingetragen() == null)
                    .toList();
        }
    }

    private record Kopf(Pruefsumme datei, boolean gesperrt, boolean unvollstaendig, String text, boolean zugeordnet) {}

    private record Zeile(Formularfeld feld, @Nullable Formularangabe angabe) {}

    private final JdbcClient jdbc;
    private final JdbcTemplate stapel;

    Formulare(JdbcClient jdbc, JdbcTemplate stapel) {
        this.jdbc = jdbc;
        this.stapel = stapel;
    }

    /** Leer, wenn das Dokument kein Formular ist oder noch nicht danach aussieht. */
    Optional<Formular> zu(UUID dokument) {
        return jdbc.sql(
                        "select encode(sha256, 'hex') as datei, gesperrt, unvollstaendig, text, zugeordnet from formular where dokument_id = ?")
                .param(dokument)
                .query((satz, nr) -> new Kopf(
                        new Pruefsumme(satz.getString("datei")),
                        satz.getBoolean("gesperrt"),
                        satz.getBoolean("unvollstaendig"),
                        satz.getString("text"),
                        satz.getBoolean("zugeordnet")))
                .optional()
                .map(kopf -> {
                    List<Zeile> zeilen = jdbc.sql("select * from formularfeld where dokument_id = ? order by nr")
                            .param(dokument)
                            .query((satz, nr) -> new Zeile(
                                    new Formularfeld(
                                            satz.getInt("nr"),
                                            satz.getInt("seite"),
                                            Feldart.valueOf(
                                                    satz.getString("art").toUpperCase(Locale.ROOT)),
                                            satz.getString("beschriftung"),
                                            satz.getString("eingetragen"),
                                            satz.getObject("laenge", Integer.class),
                                            List.of((String[])
                                                    satz.getArray("optionen").getArray()),
                                            satz.getBoolean("mehrzeilig"),
                                            satz.getArray("lage") == null
                                                    ? null
                                                    : List.of((Integer[]) satz.getArray("lage")
                                                            .getArray())),
                                    satz.getString("angabe") == null
                                            ? null
                                            : Formularangabe.valueOf(
                                                    satz.getString("angabe").toUpperCase(Locale.ROOT))))
                            .list();
                    return new Formular(
                            dokument,
                            kopf.datei(),
                            kopf.zugeordnet(),
                            new Formularinhalt(
                                    kopf.gesperrt(),
                                    kopf.unvollstaendig(),
                                    zeilen.stream().map(Zeile::feld).toList(),
                                    kopf.text()),
                            zeilen.stream()
                                    .filter(zeile -> zeile.angabe() != null)
                                    .collect(Collectors.toMap(
                                            zeile -> zeile.feld().nr(), Zeile::angabe)));
                });
    }

    /**
     * Ersetzt, was von einer früheren Fassung da war.
     *
     * @param inhalt {@code null}, wenn das Dokument kein Formular ist
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ersetze(UUID dokument, Pruefsumme datei, @Nullable Formularinhalt inhalt) {
        // Liest die App dieselbe Datei noch einmal, ist das Formular nicht neu.
        OffsetDateTime seit = jdbc.sql(
                        "select zugeordnet_am from formular where dokument_id = ? and sha256 = ? and zugeordnet_am is not null")
                .params(dokument, HexFormat.of().parseHex(datei.sha256()))
                .query(OffsetDateTime.class)
                .optional()
                .orElse(null);
        jdbc.sql("delete from formular where dokument_id = ?").param(dokument).update();
        if (inhalt == null) {
            return;
        }
        jdbc.sql("""
                        insert into formular (dokument_id, sha256, gesperrt, unvollstaendig, text, zugeordnet,
                                              zugeordnet_am)
                        values (?, ?, ?, ?, ?, false, ?)
                        """)
                .params(
                        dokument,
                        HexFormat.of().parseHex(datei.sha256()),
                        inhalt.gesperrt(),
                        inhalt.unvollstaendig(),
                        inhalt.text(),
                        seit)
                .update();
        stapel.batchUpdate(
                """
                insert into formularfeld (dokument_id, nr, seite, art, beschriftung, eingetragen, laenge,
                                          optionen, mehrzeilig, lage)
                values (?, ?, ?, ?, ?, ?, ?, cast(? as text[]), ?, cast(? as int[]))
                """,
                inhalt.felder().stream()
                        .map(feld -> new Object[] {
                            dokument,
                            feld.nr(),
                            feld.seite(),
                            feld.art().name().toLowerCase(Locale.ROOT),
                            feld.beschriftung(),
                            feld.eingetragen(),
                            feld.laenge(),
                            feld.optionen().toArray(String[]::new),
                            feld.mehrzeilig(),
                            feld.lage() == null ? null : feld.lage().toArray(Integer[]::new)
                        })
                        .toList());
    }

    /**
     * Merkt sich die Antwort des LLM zu einem Teil der Felder.
     *
     * @return {@code false}, wenn das Dokument inzwischen eine andere Datei hat
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean merkeVor(UUID dokument, Pruefsumme datei, Map<Integer, Formularangabe> angaben) {
        boolean gilt = jdbc.sql(
                        "select true from formular where dokument_id = ? and sha256 = ? and not zugeordnet for update")
                .params(dokument, HexFormat.of().parseHex(datei.sha256()))
                .query(Boolean.class)
                .optional()
                .isPresent();
        if (gilt) {
            schreibe(dokument, angaben);
        }
        return gilt;
    }

    /** Erst damit sehen Personen etwas davon. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ordneZu(UUID dokument, Map<Integer, Formularangabe> angaben) {
        jdbc.sql("update formularfeld set angabe = null where dokument_id = ? and angabe is not null")
                .param(dokument)
                .update();
        schreibe(dokument, angaben);
        jdbc.sql(
                        "update formular set zugeordnet = true, zugeordnet_am = coalesce(zugeordnet_am, now()) where dokument_id = ?")
                .param(dokument)
                .update();
    }

    private void schreibe(UUID dokument, Map<Integer, Formularangabe> angaben) {
        stapel.batchUpdate(
                "update formularfeld set angabe = ? where dokument_id = ? and nr = ?",
                angaben.entrySet().stream()
                        .map(eine ->
                                new Object[] {eine.getValue().name().toLowerCase(Locale.ROOT), dokument, eine.getKey()})
                        .toList());
    }
}
