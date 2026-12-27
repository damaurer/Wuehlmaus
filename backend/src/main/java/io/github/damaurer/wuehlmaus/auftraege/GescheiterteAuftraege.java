package io.github.damaurer.wuehlmaus.auftraege;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Was der Verwalter mit endgültig gescheiterten Aufträgen tun kann. Zu welchem Dokument einer gehört, steht nirgends:
 * Der Verwalter darf nicht jedes sehen. Wechselt selbst zu {@code Zugriff.alsDienst}.
 */
@Component
class GescheiterteAuftraege {

    static final int JE_SEITE = 50;

    private static final String NUR_VERWALTER = "hasRole('VERWALTER')";

    /** Neu angestoßene bleiben in der Liste, bis sie gelungen sind. */
    private static final String IN_DER_LISTE = """
             (zustand = 'gescheitert' and verworfen_am is null
               or zustand in ('bereit', 'laeuft') and wiederholt_am is not null)
            """;

    enum Lage {
        GESCHEITERT,
        /** Neu angestoßen und an der Reihe, sobald Platz ist */
        WARTET,
        /** Neu angestoßen, wartet aber noch auf das LLM */
        WARTET_AUF_LLM,
        /** Neu angestoßen und schon wieder gescheitert, der nächste Versuch kommt von selbst */
        PAUSE,
        LAEUFT
    }

    /**
     * @param gesamt alle in der Liste, auch neu angestoßene
     * @param arten nur solche, von denen noch etwas gescheitert ist, die häufigste zuerst
     */
    record Auftragsliste(long gesamt, List<Auftragsgruppe> arten, List<GescheiterterAuftrag> eintraege) {}

    /** @param anzahl ohne die neu angestoßenen */
    record Auftragsgruppe(String art, Text bezeichnung, long anzahl) {}

    /**
     * @param seit wann er scheiterte oder neu angestoßen wurde
     * @param versuche seit dem letzten Anstoß
     * @param naechster steht nur bei {@link Lage#PAUSE}
     * @param ursache steht auch nach dem Anstoßen noch da, sie gehört zum letzten Fehler
     * @param fehlerklassen Namen von Klassen, für die Fehlersuche
     */
    record GescheiterterAuftrag(
            UUID id,
            Text bezeichnung,
            Lage lage,
            Instant seit,
            int versuche,
            @Nullable Instant naechster,
            Text ursache,
            @Nullable String fehlerklassen) {}

    private final Auftraege auftraege;
    private final Auftragsarten arten;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    GescheiterteAuftraege(Auftraege auftraege, Auftragsarten arten, JdbcClient jdbc, TransactionTemplate transaktion) {
        this.auftraege = auftraege;
        this.arten = arten;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    /** @param seite beginnt bei 0 */
    @PreAuthorize(NUR_VERWALTER)
    Auftragsliste uebersicht(int seite) {
        return Zugriff.alsDienst(() -> new Auftragsliste(
                jdbc.sql("select count(*) from auftrag where" + IN_DER_LISTE)
                        .query(Long.class)
                        .single(),
                jdbc.sql("""
                                select art, count(*) as anzahl from auftrag
                                 where zustand = 'gescheitert' and verworfen_am is null
                                 group by art order by anzahl desc, art
                                """)
                        .query((satz, zeile) -> new Auftragsgruppe(
                                satz.getString("art"),
                                arten.bezeichnung(satz.getString("art")),
                                satz.getLong("anzahl")))
                        .list(),
                jdbc.sql("""
                                select id, art, zustand, versuche, ursache, fehlerklassen, braucht_llm,
                                       coalesce(beendet_am, wiederholt_am) as seit,
                                       case when fruehestens_am > now() then fruehestens_am end as naechster
                                  from auftrag where""" + IN_DER_LISTE + """
                                 order by seit desc, id limit ? offset ?
                                """)
                        .params(JE_SEITE, (long) Math.max(seite, 0) * JE_SEITE)
                        .query((satz, zeile) -> eintrag(satz))
                        .list()));
    }

    /** Wirft {@link NichtGefunden}, wenn er nicht mehr gescheitert ist, auch beim zweiten von zwei Aufrufen. */
    @PreAuthorize(NUR_VERWALTER)
    void wiederhole(UUID ich, UUID id) {
        aendere(() -> {
            auftraege.versucheErneut(id);
            protokolliere(ich, "auftrag_wiederholt", id, art(id), 1);
            return null;
        });
    }

    /** @return wie viele es waren, beim zweiten von zwei Aufrufen also keiner */
    @PreAuthorize(NUR_VERWALTER)
    int wiederholeAlle(UUID ich, String art) {
        return aendere(() -> {
            int anzahl = jdbc.sql("""
                            update auftrag set zustand = 'bereit', versuche = 0, fruehestens_am = now(), beendet_am = null,
                                   wiederholt_am = now()
                             where art = ? and zustand = 'gescheitert' and verworfen_am is null
                            """).param(art).update();
            if (anzahl > 0) {
                protokolliere(ich, "auftrag_wiederholt", null, art, anzahl);
            }
            return anzahl;
        });
    }

    /**
     * Danach steht der Auftrag nicht mehr in der Liste und läuft nicht mehr von selbst. Beim Dokument bleibt der Grund
     * stehen, und wer es sieht, kann es dort noch einmal versuchen.
     */
    @PreAuthorize(NUR_VERWALTER)
    void verwirf(UUID ich, UUID id) {
        aendere(() -> {
            int verworfen = jdbc.sql("""
                            update auftrag set verworfen_am = now()
                             where id = ? and zustand = 'gescheitert' and verworfen_am is null
                            """).param(id).update();
            if (verworfen == 0) {
                throw new NichtGefunden();
            }
            protokolliere(ich, "auftrag_verworfen", id, art(id), 1);
            return null;
        });
    }

    private <T> T aendere(Supplier<T> arbeit) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> arbeit.get()));
    }

    private String art(UUID id) {
        return jdbc.sql("select art from auftrag where id = ?")
                .param(id)
                .query(String.class)
                .single();
    }

    /** @param id fehlt, wenn es um alle einer Art ging */
    private void protokolliere(UUID ich, String art, @Nullable UUID id, String auftragsart, int anzahl) {
        jdbc.sql("""
                        insert into protokoll (person_id, art, vorgang_id, nachher)
                        values (:ich, :art, :id::uuid, jsonb_build_object('auftragsart', :auftragsart::text, 'anzahl', :anzahl::int))
                        """)
                .param("ich", ich)
                .param("art", art)
                .param("id", id == null ? null : id.toString())
                .param("auftragsart", auftragsart)
                .param("anzahl", anzahl)
                .update();
    }

    private GescheiterterAuftrag eintrag(ResultSet satz) throws SQLException {
        OffsetDateTime naechster = satz.getObject("naechster", OffsetDateTime.class);
        Lage lage = lage(satz.getString("zustand"), naechster != null, satz.getBoolean("braucht_llm"));
        return new GescheiterterAuftrag(
                satz.getObject("id", UUID.class),
                arten.bezeichnung(satz.getString("art")),
                lage,
                satz.getObject("seit", OffsetDateTime.class).toInstant(),
                satz.getInt("versuche"),
                lage == Lage.PAUSE ? naechster.toInstant() : null,
                Fehlerursache.aus(satz.getString("ursache")).text(),
                satz.getString("fehlerklassen"));
    }

    private static Lage lage(String zustand, boolean pause, boolean brauchtLlm) {
        return switch (zustand.toUpperCase(Locale.ROOT)) {
            case "GESCHEITERT" -> Lage.GESCHEITERT;
            case "LAEUFT" -> Lage.LAEUFT;
            default -> pause ? Lage.PAUSE : brauchtLlm ? Lage.WARTET_AUF_LLM : Lage.WARTET;
        };
    }
}
